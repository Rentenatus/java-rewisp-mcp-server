/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.analysis.ReferenceFinder;
import de.jare.rewisp.api.RewispDriver.EditResult;
import de.jare.rewisp.api.RewispDriver.MoveClassRequest;
import de.jare.rewisp.api.RewispDriver.MoveClassResult;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.edit.SourceCodeUtils;
import de.jare.rewisp.lite.LiteEditSupport;
import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.rewrite.RewriteEngine;
import de.jare.rewisp.rewrite.RewrittenFile;
import de.jare.rewisp.rewrite.RewriteResult;
import de.jare.rewisp.snapshot.ContentHasher;
import de.jare.rewisp.util.JavaNames;
import de.jare.rewisp.util.PathUtils;
import de.jare.rewisp.util.ProjectLayout;

import spoon.reflect.declaration.CtType;
import spoon.reflect.reference.CtTypeParameterReference;
import spoon.reflect.reference.CtTypeReference;
import spoon.reflect.visitor.filter.TypeFilter;

import static de.jare.rewisp.api.EditSupport.ctx;

/**
 * {@code move_class}: moves a class to another package. Spoon is used only for pre-edit analysis
 * (class existence, package, source file); the content change (package declaration, imports,
 * fully qualified references) happens via REWRITE Lite (package decl on the lite model,
 * typisierte Referenz-Splices); the physical file move via the
 * {@link EditManager}.
 *
 * @author Janusch Rentenatus
 */
final class MoveClassOperations {

    private MoveClassOperations() {
    }

    static MoveClassResult move(ProjectManager manager, EditManager editManager, RewriteEngine engine,
            EditPipeline pipeline, ProjectEntry entry, MoveClassRequest request) throws IOException {
        String className = request.className();
        String newPackage = request.newPackage();

        EditPipeline.requireEditable(entry);

        // ========== PHASE 1: SPOON PRE-ANALYSIS (read-only) ==========
        CtType<?> targetType = EditSupport.requireType(entry, className);

        Path oldFile = EditSupport.sourceFile(targetType);
        if (oldFile == null) {
            throw new RewispException(ErrorType.NO_SOURCE_FILE,
                    "Cannot determine source file for class '" + className + "'.",
                    ctx("className", className, "newPackage", newPackage));
        }

        String oldPackage = targetType.getPackage() != null
                ? targetType.getPackage().getQualifiedName() : "";
        String simpleName = targetType.getSimpleName();

        if (oldPackage.equals(newPackage)) {
            return new MoveClassResult(entry.name(), true, null, 0, false, null);
        }

        // Ziel-Verzeichnis: gegen den Source-Root auflösen (nicht projectDir)
        Path srcDir = ProjectManager.resolveSourceRoot(entry);
        if (srcDir == null) srcDir = entry.projectDir();
        if (srcDir == null) srcDir = entry.originalProjectDir();
        if (srcDir == null) {
            throw new RewispException(ErrorType.NO_SOURCE_ROOT,
                    "Cannot determine source directory for project: " + request.project(),
                    ctx("className", className, "newPackage", newPackage));
        }
        // ED:E-51: newPackage is user input that becomes a path — validate as a Java package
        // name (an absolute path like C:\evil or /tmp/evil is not a valid package name) and
        // additionally enforce containment of the resolved target file.
        if (newPackage == null) {
            throw new RewispException(ErrorType.DOMAIN_ERROR,
                    "newPackage is required (use the empty string for the default package).",
                    ctx("className", className));
        }
        if (!newPackage.isEmpty() && !JavaNames.isValidPackageName(newPackage)) {
            throw new RewispException(ErrorType.SECURITY_ERROR,
                    "Invalid package name for move_class: '" + newPackage + "'",
                    ctx("className", className, "newPackage", newPackage));
        }
        Path newPackageDir = srcDir.resolve(newPackage.replace(".", "/"));
        Path newFile = newPackageDir.resolve(simpleName + ProjectLayout.JAVA_EXTENSION);
        if (!EditSupport.isInsideProject(entry, newFile)) {
            throw new RewispException(ErrorType.SECURITY_ERROR,
                    "Target is outside the project and cannot be written: " + newFile,
                    ctx("className", className, "newPackage", newPackage));
        }

        // Nichts ueberschreiben: Zieldatei auf Platte, gepufferte Zieldatei oder Zieltyp im Modell
        String newQualifiedName = newPackage.isEmpty() ? simpleName : newPackage + "." + simpleName;
        boolean targetExists = Files.exists(newFile)
                || editManager.getPendingChanges().containsKey(PathUtils.canonical(newFile))
                || entry.model().getAllTypes().stream()
                        .anyMatch(t -> t.getQualifiedName().equals(newQualifiedName));
        if (targetExists) {
            throw new RewispException(ErrorType.CLASS_EXISTS,
                    "Target class already exists: " + newQualifiedName + " (" + newFile + ")",
                    ctx("className", className, "newPackage", newPackage));
        }

        // Gleiche-Package-Referenzen der verschobenen Klasse (z.B. Superklassen)
        // waren vorher implizit — nach dem Move brauchen sie explizite Importe.
        Set<String> samePackageImports = collectSamePackageImports(targetType, oldPackage, simpleName);

        // ========== PHASE 2/3: REWRITE-LITE EDIT + APPLY (OpenRewrite in der Edit-Schicht abgelöst) ==========
        String oldFqn = oldPackage.isEmpty() ? simpleName : oldPackage + "." + simpleName;
        String newFqn = newPackage.isEmpty() ? simpleName : newPackage + "." + simpleName;
        Path targetKey = PathUtils.canonical(oldFile);
        Map<Path, String> pending = editManager.getPendingChanges();

        // Typ-Referenzen auf die verschobene Klasse (Spoon, typisiert), gruppiert nach Datei
        List<ReferenceFinder.Reference> refs = ReferenceFinder.find(entry.model(), targetType, null, "type",
                null, entry.originalProjectDir());
        Map<Path, List<LiteEditSupport.RefSite>> sitesByFile = new LinkedHashMap<>();
        for (ReferenceFinder.Reference r : refs) {
            if (r.file() == null || r.line() <= 0) continue;
            Path f = PathUtils.canonical(entry.originalProjectDir().resolve(r.file()));
            sitesByFile.computeIfAbsent(f, k -> new ArrayList<>())
                    .add(new LiteEditSupport.RefSite(r.line(), r.column()));
        }

        Map<Path, String> writes = new LinkedHashMap<>();
        int importsUpdated = 0;
        for (Map.Entry<Path, List<LiteEditSupport.RefSite>> e : sitesByFile.entrySet()) {
            Path f = e.getKey();
            if (!Files.isRegularFile(f)) continue;
            String src = pending.containsKey(f) ? pending.get(f) : de.jare.rewisp.util.SourceFiles.readText(f);
            LiteEditSupport.ClassRefUpdate upd = LiteEditSupport.retargetClassRefs(src, oldFqn, newFqn,
                    simpleName, e.getValue());
            String content = upd.content();
            boolean importAdded = false;
            if (upd.needsImport() && !content.contains("import " + newFqn + ";")) {
                content = SourceCodeUtils.insertImports(content, List.of(newFqn));
                importAdded = true;
            }
            if (f.equals(targetKey)) {
                // Zieldatei: Package-Deklaration umstellen + Same-Package-Imports ergänzen
                content = LiteEditSupport.moveClassDecl(content, oldPackage, newPackage, new ArrayList<>(samePackageImports));
                writes.put(newFile, content);
            } else if (upd.count() > 0 || importAdded) {
                writes.put(f, content);
                // Pro Datei nur einmal zaehlen — nur wirkliche Import-Aenderungen
                if (importAdded) importsUpdated++;
            }
        }
        // Zieldatei auch ohne Referenz-Sites anlegen (reiner Package-Wechsel)
        if (!writes.containsKey(newFile)) {
            String src = pending.containsKey(targetKey) ? pending.get(targetKey) : de.jare.rewisp.util.SourceFiles.readText(oldFile);
            writes.put(newFile, LiteEditSupport.moveClassDecl(src, oldPackage, newPackage, new ArrayList<>(samePackageImports)));
        }

        Map<Path, RewrittenFile> changed = new LinkedHashMap<>();
        ContentHasher hasher = new ContentHasher();
        for (Map.Entry<Path, String> e : writes.entrySet()) {
            changed.put(e.getKey(), new RewrittenFile(e.getValue(), hasher.sha256(e.getValue()),
                    e.getKey().equals(newFile) ? "CREATE" : "MODIFY"));
        }
        RewriteResult previewResult = new RewriteResult(changed, Set.of(), Set.of(), List.of());
        EditSupport.requireCompiles(pipeline, entry, new RewriteResult(changed, Set.of(oldFile), Set.of(), List.of()),
                Map.of(), EditSupport.DEFAULT_COMPILE_HINT);

        if (request.dryRun()) {
            return new MoveClassResult(entry.name(), false, newPackage + "." + simpleName, 0, false,
                    new EditResult(entry.name(), previewResult, null, true,
                            entry.modulesDetected(), entry.modulesLoaded(), List.of()));
        }

        // Die Zieldatei wird am NEUEN Ort geschrieben; alle anderen geänderten
        // Dateien (Import-Updates) an Ort und Stelle.
        editManager.createDirectories(newPackageDir);
        editManager.inheritCharset(oldFile, newFile);
        entry = pipeline.writeAll(entry, editManager, writes);
        editManager.logEdit("move_class (lite): " + className + " from " + oldPackage + " to " + newPackage
                + " [" + writes.size() + " file(s)]");

        // Alte Datei löschen — transaktionsbewusst: innerhalb einer Transaktion
        // puffert deleteFile die Löschung, sie wird erst beim Commit ausgeführt
        // und bei einem Rollback verworfen.
        editManager.deleteFile(oldFile);
        int oldLevels = oldPackage.isEmpty() ? 0 : oldPackage.split("\\.").length;
        editManager.pruneEmptyPackageDirs(oldFile.getParent(), oldLevels);
        manager.markDirty(entry.name());

        return new MoveClassResult(entry.name(), false, newPackage + "." + simpleName, importsUpdated,
                editManager.isInTransaction(),
                new EditResult(entry.name(), previewResult, null, false, entry.modulesDetected(),
                        entry.modulesLoaded(), List.of()));
    }

    /**
     * SPOON PRE-ANALYSIS: fully qualified type references of the moved class
     * that lie in the OLD package and need an explicit import after the move.
     */
    private static Set<String> collectSamePackageImports(CtType<?> targetType, String oldPackage,
            String simpleName) {
        Set<String> imports = new LinkedHashSet<>();
        String oldQualified = oldPackage + "." + simpleName;
        for (var ref : targetType.getElements(new TypeFilter<>(CtTypeReference.class))) {
            // Typparameter (T, E ...) sind keine importierbaren Typen
            if (ref instanceof CtTypeParameterReference) continue;
            // Importiert wird immer der Top-Level-Typ, auch bei Zugriff auf einen verschachtelten Typ
            var top = ref.getTopLevelType();
            if (top == null || top.getQualifiedName() == null) continue;
            String topName = top.getQualifiedName();
            if (topName.equals(oldQualified)) continue;
            String refPackage = top.getPackage() != null ? top.getPackage().getQualifiedName() : "";
            if (!refPackage.equals(oldPackage)) continue;
            if ("java.lang".equals(refPackage)) continue;
            imports.add(topName);
        }
        return imports;
    }
}
