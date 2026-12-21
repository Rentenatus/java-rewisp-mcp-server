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
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.analysis.ReferenceFinder;
import de.jare.rewisp.analysis.TypeLookup;
import de.jare.rewisp.analysis.TypeNotFoundException;
import de.jare.rewisp.api.RewispDriver.RenameRequest;
import de.jare.rewisp.api.RewispDriver.RenameResult;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.edit.StringLiteralScanner;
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

/**
 * {@code rename_symbol}: rename a class, method or field, including all callers. Spoon is used only for
 * pre-edit analysis (symbol validation, overload check, counting, string literal scan); the change itself
 * happens via REWRITE Lite: the declaration is renamed on the lite model, caller updates are a Layer-3
 * heuristic over masked raw text (see {@link LiteEditSupport#renameReferences}).
 *
 * @author Janusch Rentenatus
 */
final class RenameOperations {

    private RenameOperations() {
    }

    static RenameResult rename(ProjectManager manager, EditManager editManager, RewriteEngine engine,
            EditPipeline pipeline, ProjectEntry entry, RenameRequest request) throws IOException {
        String className = request.className();
        String oldName = request.oldName();
        String newName = request.newName();
        String scope = request.scope() == null ? "method" : request.scope();
        boolean updateCallers = request.updateCallers() == null || request.updateCallers();

        EditPipeline.requireEditable(entry);

        if (!"method".equals(scope) && !"field".equals(scope) && !"class".equals(scope)) {
            throw new RewispException(ErrorType.INVALID_SCOPE,
                    "scope must be 'method', 'field', or 'class'",
                    Map.of("scope", scope, "validScopes", "method, field, class"));
        }
        if (!JavaNames.isValidIdentifier(newName)) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Not a valid Java identifier: '" + newName + "'",
                    Map.of("className", className, "oldName", oldName, "newName", String.valueOf(newName)));
        }

        // ========== PHASE 1: SPOON PRE-ANALYSIS (read-only) ==========
        CtType<?> targetType;
        try {
            targetType = TypeLookup.require(entry.model(), className, "Type not found: ");
        } catch (TypeNotFoundException e) {
            throw new RewispException(ErrorType.TYPE_NOT_FOUND, e.getMessage(), Map.of("className", e.typeName()));
        }

        Path targetFile = targetType.getPosition().getFile() != null
                ? targetType.getPosition().getFile().toPath() : null;
        if (targetFile == null) {
            throw new RewispException(ErrorType.NO_SOURCE_FILE,
                    "Cannot determine source file for class '" + className + "'.",
                    Map.of("className", className, "oldName", oldName));
        }

        validateSymbol(targetType, className, oldName, scope, updateCallers);

        // Zaehlung fuer die Antwort: umbenannte Deklarationen und Aufrufstellen getrennt
        int declarationsRenamed = countDeclarations(targetType, oldName, scope);

        // Typisierte Referenz-Positionen (Spoon) — Basis fuer den maskierten Splice der Caller-Updates
        List<ReferenceFinder.Reference> refs;
        if (updateCallers) {
            Path root = entry.originalProjectDir();
            if ("class".equals(scope)) {
                List<ReferenceFinder.Reference> all = new ArrayList<>(
                        ReferenceFinder.find(entry.model(), targetType, null, "type", null, root));
                all.addAll(ReferenceFinder.find(entry.model(), targetType, "<init>", "constructor", null, root));
                refs = all;
            } else {
                refs = new ArrayList<>(ReferenceFinder.find(entry.model(), targetType, oldName, scope, null, root));
                if ("method".equals(scope)) {
                    // overriding declarations in subclasses / interface implementations mitnehmen (Splice),
                    // aber nicht als Caller zaehlen
                    refs.addAll(ReferenceFinder.findOverrides(entry.model(), targetType, oldName, root));
                }
            }
        } else {
            refs = List.of();
        }
        int callersUpdated = "method".equals(scope) && updateCallers
                ? ReferenceFinder.find(entry.model(), targetType, oldName, scope, null, entry.originalProjectDir()).size()
                : refs.size();

        // ========== PHASE 2/3: REWRITE-LITE EDIT + APPLY (OpenRewrite in der Edit-Schicht abgelöst) ==========
        // Klassen-Rename verschiebt die Quelldatei: Kollision vor dem ersten Schreiben pruefen
        if ("class".equals(scope)) {
            Path collision = targetFile.resolveSibling(newName + ProjectLayout.JAVA_EXTENSION);
            if (!targetFile.equals(collision)
                    && (Files.exists(collision)
                        || editManager.getPendingChanges().containsKey(PathUtils.canonical(collision)))) {
                throw new RewispException(ErrorType.CLASS_EXISTS,
                        "Cannot rename class: target file already exists: " + collision,
                        Map.of("className", className, "oldName", oldName, "newName", newName));
            }
        }

        // Referenz-Sites pro Datei gruppieren (canonical paths)
        Path targetKey = PathUtils.canonical(targetFile);
        Map<Path, String> pending = editManager.getPendingChanges();
        Map<Path, List<LiteEditSupport.RefSite>> sitesByFile = new LinkedHashMap<>();
        for (ReferenceFinder.Reference r : refs) {
            if (r.file() == null || r.line() <= 0) continue;
            Path f = PathUtils.canonical(entry.originalProjectDir().resolve(r.file()));
            sitesByFile.computeIfAbsent(f, k -> new ArrayList<>())
                    .add(new LiteEditSupport.RefSite(r.line(), r.column()));
        }

        // Zieldatei: erst Referenz-Splices auf dem Original, dann Deklarations-Rename auf dem Lite-Modell
        // (Reihenfolge wichtig: das Lite-Reprint normalisiert das Format, danach gelten die
        // Spoon-Zeilen/-Spalten nicht mehr)
        String targetSrc = pending.containsKey(targetKey) ? pending.get(targetKey) : de.jare.rewisp.util.SourceFiles.readText(targetFile);
        String targetSpliced = LiteEditSupport
                .renameAtReferences(targetSrc, oldName, newName,
                        sitesByFile.getOrDefault(targetKey, List.of()))
                .content();
        String targetContent = LiteEditSupport.renameMember(targetSpliced, className, oldName, newName, scope);

        Map<Path, String> changes = new LinkedHashMap<>();
        changes.put(targetFile, targetContent);
        // Weitere Dateien: byte-exakter Splice nur an den Referenz-Positionen
        for (Map.Entry<Path, List<LiteEditSupport.RefSite>> e : sitesByFile.entrySet()) {
            if (e.getKey().equals(targetKey) || !Files.isRegularFile(e.getKey())) continue;
            String src = pending.containsKey(e.getKey()) ? pending.get(e.getKey()) : de.jare.rewisp.util.SourceFiles.readText(e.getKey());
            LiteEditSupport.RenameOccurrences occ =
                    LiteEditSupport.renameAtReferences(src, oldName, newName, e.getValue());
            if (occ.count() > 0) {
                changes.put(e.getKey(), occ.content());
            }
        }

        Map<Path, RewrittenFile> changedFiles = new LinkedHashMap<>();
        ContentHasher hasher = new ContentHasher();
        for (Map.Entry<Path, String> e : changes.entrySet()) {
            changedFiles.put(e.getKey(), new RewrittenFile(e.getValue(), hasher.sha256(e.getValue()), "MODIFY"));
        }
        RewriteResult previewResult = new RewriteResult(changedFiles, Set.of(), Set.of(), java.util.List.of());
        Map<Path, Path> fileMoves = "class".equals(scope)
                ? Map.of(targetFile, targetFile.resolveSibling(newName + ProjectLayout.JAVA_EXTENSION))
                : Map.of();
        EditSupport.requireCompiles(pipeline, entry, previewResult, fileMoves, EditSupport.DEFAULT_COMPILE_HINT);

        if (request.dryRun()) {
            return new RenameResult(entry.name(), declarationsRenamed, callersUpdated, updateCallers,
                    previewResult, manager.effectiveSnapshot(entry), true, null, entry.modulesDetected(), entry.modulesLoaded());
        }

        // writeAll macht den Fingerprint-Precheck fuer ALLE Zieldateien vor dem ersten Schreiben
        ProjectEntry updated = pipeline.writeAll(entry, editManager, changes);
        editManager.logEdit("rename_symbol (lite): " + scope + " " + oldName + " -> " + newName
                + " in " + className + " [" + changes.size() + " file(s)]");

        // Bei Klassen-Renames: Quelldatei an den neuen Klassennamen anpassen
        if ("class".equals(scope)) {
            Path newFile = targetFile.resolveSibling(newName + ProjectLayout.JAVA_EXTENSION);
            if (!targetFile.equals(newFile)) {
                editManager.moveFile(targetFile, newFile);
                editManager.logEdit("rename_symbol: renamed file "
                        + targetFile.getFileName() + " -> " + newFile.getFileName());
            }
        }

        StringLiteralScanner.Result unresolved = StringLiteralScanner.scan(updated.model(), oldName);
        return new RenameResult(updated.name(), declarationsRenamed, callersUpdated, updateCallers, previewResult,
                null, false, unresolved, updated.modulesDetected(), updated.modulesLoaded());
    }

    /** Validates the symbol existence and the declaration-only overload case. */
    private static void validateSymbol(CtType<?> targetType, String className, String oldName, String scope,
            boolean updateCallers) {
        Map<String, Object> ctx = Map.of("className", className, "oldName", oldName, "scope", scope);
        switch (scope) {
            case "method" -> {
                long methodCount = targetType.getMethods().stream()
                        .filter(m -> m.getSimpleName().equals(oldName))
                        .count();
                if (methodCount == 0) {
                    throw new RewispException(ErrorType.SYMBOL_NOT_FOUND,
                            "Method '" + oldName + "' not found in " + targetType.getQualifiedName(), ctx);
                }
                if (!updateCallers && methodCount > 1) {
                    throw new RewispException(ErrorType.OVERLOADED_METHOD,
                            "Cannot rename method '" + oldName + "' in declaration-only mode "
                                    + "(updateCallers=false) when overloaded methods exist (" + methodCount
                                    + " overloads). Use updateCallers=true to rename all overloads globally.", ctx);
                }
            }
            case "field" -> {
                boolean found = targetType.getFields().stream().anyMatch(f -> f.getSimpleName().equals(oldName));
                if (!found) {
                    throw new RewispException(ErrorType.SYMBOL_NOT_FOUND,
                            "Field '" + oldName + "' not found in " + targetType.getQualifiedName(), ctx);
                }
            }
            case "class" -> {
                if (!targetType.getSimpleName().equals(oldName)) {
                    throw new RewispException(ErrorType.SYMBOL_NOT_FOUND,
                            "Class '" + targetType.getQualifiedName() + "' is not named '" + oldName + "'.", ctx);
                }
            }
            default -> throw new RewispException(ErrorType.INVALID_SCOPE,
                    "scope must be 'method', 'field', or 'class'", ctx);
        }
    }

    /** Declarations for the response; the call sites come from the shared {@link ReferenceFinder} search. */
    private static int countDeclarations(CtType<?> targetType, String oldName, String scope) {
        if ("class".equals(scope)) return 1;
        return "method".equals(scope)
                ? (int) targetType.getMethods().stream().filter(m -> m.getSimpleName().equals(oldName)).count()
                : (int) targetType.getFields().stream().filter(f -> f.getSimpleName().equals(oldName)).count();
    }

}
