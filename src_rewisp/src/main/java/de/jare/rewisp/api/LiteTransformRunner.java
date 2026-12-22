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

import de.jare.javaparser.lite.JavaLiteParserService;
import de.jare.javaparser.lite.LiteCompilationUnit;
import de.jare.javaparser.lite.MethodDecl;
import de.jare.javaparser.lite.TypeDecl;
import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.analysis.ReferenceFinder;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.lite.LiteEditSupport;
import de.jare.rewisp.lite.LiteSignatureMatcher;
import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.util.PathUtils;
import de.jare.rewisp.util.ProjectLayout;
import de.jare.rewisp.util.SourceFiles;

import spoon.reflect.declaration.CtType;

import static de.jare.rewisp.api.EditSupport.ctx;

/**
 * Executes the REWRITE-Lite recipe catalog ({@link de.jare.rewisp.lite.LiteRecipeCatalog}) over a
 * project (or a scope subset) for {@code transform_project}. All edits go through
 * {@link LiteEditSupport}; Spoon is used only for typed reference positions (rename, move-class).
 *
 * @author Janusch Rentenatus
 */
final class LiteTransformRunner {

    /** Result of a catalog run: files to write plus files to delete (move-class). */
    record RunOutcome(Map<Path, String> writes, Set<Path> deletes) { }

    private LiteTransformRunner() { }

    static RunOutcome run(ProjectManager manager, ProjectEntry entry, EditManager editManager,
            String recipeId, Map<String, String> params, Set<Path> scopeRel) throws IOException {
        Map<String, Object> errorContext = ctx("tool", "transform_project", "recipeId", recipeId);
        Set<Path> files = scopeFiles(entry, scopeRel);
        Map<Path, String> writes = new LinkedHashMap<>();
        Set<Path> deletes = new LinkedHashSet<>();
        switch (recipeId) {
            case "replace-method-body" -> replaceMethodBody(entry, editManager, files, params, writes, errorContext);
            case "remove-member" -> removeMember(entry, editManager, files, params, writes, errorContext);
            case "rename-symbol" -> renameSymbol(entry, editManager, files, params, writes, errorContext);
            case "add-field" -> addField(entry, editManager, files, params, writes);
            case "add-method" -> addMethod(entry, editManager, files, params, writes);
            case "add-annotation" -> annotation(entry, editManager, files, params, writes, "add");
            case "edit-annotation" -> annotation(entry, editManager, files, params, writes, "edit");
            case "remove-annotation" -> annotation(entry, editManager, files, params, writes, "remove");
            case "rewrite-signature" -> rewriteSignature(entry, editManager, files, params, writes, errorContext);
            case "move-class" -> moveClass(entry, editManager, files, params, writes, deletes, errorContext);
            default -> throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Unknown lite recipe: " + recipeId + " (see list_recipes).", errorContext);
        }
        return new RunOutcome(writes, deletes);
    }

    // ========== scope / io helpers ==========

    private static Set<Path> scopeFiles(ProjectEntry entry, Set<Path> scopeRel) {
        Set<Path> out = new LinkedHashSet<>();
        if (scopeRel.isEmpty()) {
            for (CtType<?> t : entry.model().getAllTypes()) {
                if (t.getPosition() != null && t.getPosition().getFile() != null) {
                    out.add(PathUtils.canonical(t.getPosition().getFile().toPath()));
                }
            }
            return out;
        }
        for (Path rel : scopeRel) {
            out.add(PathUtils.canonical(entry.originalProjectDir().resolve(rel)));
        }
        return out;
    }

    private static String read(EditManager editManager, Path file) throws IOException {
        Path key = PathUtils.canonical(file);
        Map<Path, String> pending = editManager.getPendingChanges();
        return pending.containsKey(key) ? pending.get(key) : SourceFiles.readText(file);
    }

    private static List<String> splitImports(String imports) {
        if (imports == null || imports.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        for (String s : imports.split(",")) {
            if (!s.isBlank()) out.add(s.trim());
        }
        return out;
    }

    /** All types (recursive) of a parsed unit with their FQN. */
    private static void collectTypes(List<TypeDecl> types, String prefix, List<Map.Entry<String, TypeDecl>> out) {
        for (TypeDecl t : types) {
            String fqn = prefix.isEmpty() ? t.getName() : prefix + "." + t.getName();
            out.add(Map.entry(fqn, t));
            collectAnonTypes(t, fqn, out);
            collectTypes(t.getNestedTypes(), fqn, out);
        }
    }

    /**
     * Anonymous classes ({@code new X() { ... }}) on field initializers / enum constants are their
     * own TypeDecl (kind ANONYMOUS) on the field. They are collected as {@code Owner$1}, {@code Owner$2}, ...
     * (numbered per owner in declaration order), mirroring {@code LiteEditSupport.findType} addressing.
     */
    private static void collectAnonTypes(TypeDecl owner, String ownerFqn, List<Map.Entry<String, TypeDecl>> out) {
        int n = 0;
        for (var f : owner.getFields()) {
            TypeDecl anon = f.getAnonymousClass();
            if (anon == null) continue;
            n++;
            String anonFqn = ownerFqn + "$" + n;
            out.add(Map.entry(anonFqn, anon));
            collectAnonTypes(anon, anonFqn, out);
            collectTypes(anon.getNestedTypes(), anonFqn, out);
        }
    }

    private static List<Map.Entry<String, TypeDecl>> typesOf(String source) {
        LiteCompilationUnit unit = JavaLiteParserService.parse(source);
        String pkg = unit.getPackageName() == null ? "" : unit.getPackageName();
        List<Map.Entry<String, TypeDecl>> out = new ArrayList<>();
        collectTypes(unit.getTypes(), pkg, out);
        return out;
    }

    // ========== member recipes with pattern support ==========

    private static void replaceMethodBody(ProjectEntry entry, EditManager editManager, Set<Path> files,
            Map<String, String> params, Map<Path, String> writes, Map<String, Object> errorContext)
            throws IOException {
        String className = params.get("className");
        String methodName = params.get("methodName");
        String signature = params.get("signature");
        String newBody = params.getOrDefault("newBody", "");
        List<String> imports = splitImports(params.get("imports"));
        LiteSignatureMatcher matcher = params.get("pattern") == null ? null
                : LiteSignatureMatcher.parse(params.get("pattern"), errorContext);
        for (Path f : files) {
            if (!Files.isRegularFile(f)) continue;
            String cur = read(editManager, f);
            Set<String> done = new LinkedHashSet<>();
            while (true) {
                String content = cur;
                String hitType = null, hitName = null, hitSig = null;
                for (var e : typesOf(content)) {
                    String fqn = e.getKey();
                    String simple = e.getValue().getName();
                    String lastSeg = fqn.substring(fqn.lastIndexOf('.') + 1);
                    if (className != null && !className.equals(simple) && !className.equals(fqn)
                            && !className.equals(fqn.replace('.', '$')) && !className.equals(lastSeg)) continue;
                    if (matcher != null && !matcher.matchesType(fqn)) continue;
                    for (MethodDecl m : e.getValue().getMethods()) {
                        if (methodName != null && !m.getName().equals(methodName)) continue;
                        List<String> erased = m.getParams().stream()
                                .map(p -> LiteSignatureMatcher.erase(p.getType())).toList();
                        if (matcher != null && !matcher.matches(fqn, m.getName(), erased)) continue;
                        String sig = signature != null && !signature.isBlank() ? signature
                                : String.join(",", m.getParams().stream().map(p -> p.getType()).toList());
                        String key = fqn + "#" + m.getName() + "(" + sig + ")";
                        if (done.contains(key)) continue;
                        hitType = fqn;
                        hitName = m.getName();
                        hitSig = sig;
                        done.add(key);
                        break;
                    }
                    if (hitType != null) break;
                }
                if (hitType == null) break;
                cur = LiteEditSupport.replaceMethodBody(cur, hitType, hitName, hitSig, newBody, imports);
            }
            if (!cur.equals(read(editManager, f))) {
                writes.put(f, cur);
            } else {
                // Fallback: anonyme Klassen, die lokal in Methodenrümpfen erzeugt werden
                // (Runnable r = new Runnable() { ... }), bleiben im Lite-Modell opaque Blobs —
                // Method Bodies dort per Raw-Text-Splice ersetzen. Feld-level anonyme Klassen
                // (Owner$1) werden dagegen oben bereits modellbasiert adressiert.
                String name = methodName != null ? methodName
                        : (matcher != null ? matcher.namePattern() : null);
                if (name != null && !name.equals("*")
                        && (matcher != null || (className != null && className.matches(".*\\$\\d+")))) {
                    String replaced = replaceInAnonymousBlocks(cur, name, newBody);
                    if (!replaced.equals(cur)) {
                        writes.put(f, replaced);
                    }
                }
            }
        }
    }

    /**
     * Replaces the body of every method named {@code methodName} inside anonymous class bodies
     * ({@code new X() { ... }}) via masked raw-text splice. Field-level anonymous classes are
     * already handled on the model (addressable as {@code Owner$1}); this fallback covers the
     * remaining ones — anonymous classes created locally inside method bodies stay opaque
     * initializer blobs in the lite model, so the splice works directly on the text.
     */
    private static String replaceInAnonymousBlocks(String content, String methodName, String newBody) {
        String masked = LiteEditSupport.maskLiteralsAndComments(content);
        java.util.regex.Pattern anon = java.util.regex.Pattern
                .compile("\\bnew\\s+[\\w.$]+(?:\\s*<[^>{}]*>)?\\s*\\([^()]*\\)\\s*\\{");
        java.util.regex.Matcher am = anon.matcher(masked);
        List<int[]> edits = new ArrayList<>();
        List<String> repls = new ArrayList<>();
        while (am.find()) {
            int open = am.end() - 1;
            int[] block = LiteEditSupport.matchBraces(masked, open);
            if (block == null) continue;
            java.util.regex.Pattern mp = java.util.regex.Pattern.compile(
                    "\\b" + java.util.regex.Pattern.quote(methodName)
                            + "\\s*\\([^()]*\\)\\s*(?:throws\\s+[\\w.$]+(?:\\s*,\\s*[\\w.$]+)*\\s*)?\\{");
            java.util.regex.Matcher mm = mp.matcher(masked);
            mm.region(block[0] + 1, block[1]);
            while (mm.find()) {
                int mOpen = mm.end() - 1;
                int[] body = LiteEditSupport.matchBraces(masked, mOpen);
                if (body == null) continue;
                int ls = masked.lastIndexOf('\n', mOpen - 1) + 1;
                int p = ls;
                while (p < mOpen && (masked.charAt(p) == ' ' || masked.charAt(p) == '\t')) p++;
                String ind = content.substring(ls, p);
                String inner = "\n" + indentLines(newBody, ind + "    ") + ind;
                edits.add(new int[] { mOpen + 1, body[1] });
                repls.add(inner);
            }
        }
        if (edits.isEmpty()) return content;
        StringBuilder sb = new StringBuilder(content);
        for (int i = edits.size() - 1; i >= 0; i--) {
            sb.replace(edits.get(i)[0], edits.get(i)[1], repls.get(i));
        }
        return sb.toString();
    }

    private static String indentLines(String body, String prefix) {
        StringBuilder sb = new StringBuilder();
        for (String line : (body == null ? "" : body).split("\r?\n", -1)) {
            sb.append(line.isBlank() ? "\n" : prefix + line + "\n");
        }
        return sb.toString();
    }

    private static void removeMember(ProjectEntry entry, EditManager editManager, Set<Path> files,
            Map<String, String> params, Map<Path, String> writes, Map<String, Object> errorContext)
            throws IOException {
        String className = params.get("className");
        String memberName = params.get("memberName");
        String scope = params.get("scope");
        if (scope == null || (!scope.equals("method") && !scope.equals("field"))) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Recipe 'remove-member' requires the parameter 'scope' (method|field).",
                    ctx("recipeId", "remove-member", "scope", String.valueOf(scope)));
        }
        String signature = params.get("signature");
        LiteSignatureMatcher matcher = params.get("pattern") == null ? null
                : LiteSignatureMatcher.parse(params.get("pattern"), errorContext);
        for (Path f : files) {
            if (!Files.isRegularFile(f)) continue;
            String cur = read(editManager, f);
            String original = cur;
            boolean changed = false;
            while (true) {
                String content = cur;
                String hitType = null, hitMember = null, hitSig = null;
                for (var e : typesOf(content)) {
                    String fqn = e.getKey();
                    String simple = e.getValue().getName();
                    String lastSeg = fqn.substring(fqn.lastIndexOf('.') + 1);
                    if (className != null && !className.equals(simple) && !className.equals(fqn)
                            && !className.equals(lastSeg)) continue;
                    if (matcher != null && !matcher.matchesType(fqn)) continue;
                    if ("field".equals(scope)) {
                        for (var fd : e.getValue().getFields()) {
                            if (memberName != null && !fd.getName().equals(memberName)) continue;
                            if (matcher != null && !matcher.matches(fqn, fd.getName(), List.of())) continue;
                            hitType = fqn; hitMember = fd.getName(); hitSig = null;
                            break;
                        }
                    } else {
                        for (MethodDecl m : e.getValue().getMethods()) {
                            if (memberName != null && !m.getName().equals(memberName)) continue;
                            List<String> erased = m.getParams().stream()
                                    .map(p -> LiteSignatureMatcher.erase(p.getType())).toList();
                            if (matcher != null && !matcher.matches(fqn, m.getName(), erased)) continue;
                            hitType = fqn; hitMember = m.getName();
                            hitSig = signature != null && !signature.isBlank() ? signature
                                    : String.join(",", m.getParams().stream().map(p -> p.getType()).toList());
                            break;
                        }
                    }
                    if (hitType != null) break;
                }
                if (hitType == null) break;
                cur = LiteEditSupport.removeMember(cur, hitType, hitMember, scope, hitSig);
                changed = true;
            }
            if (changed) {
                writes.put(f, cur);
                if (!original.equals(cur)) { /* changed */ }
            }
        }
    }

    private static void renameSymbol(ProjectEntry entry, EditManager editManager, Set<Path> files,
            Map<String, String> params, Map<Path, String> writes, Map<String, Object> errorContext)
            throws IOException {
        String className = params.get("className");
        String oldName = params.get("oldName");
        String newName = params.get("newName");
        String scope = params.getOrDefault("scope", "method");
        boolean updateCallers = !"false".equalsIgnoreCase(params.getOrDefault("updateCallers", "true"));
        LiteSignatureMatcher matcher = params.get("pattern") == null ? null
                : LiteSignatureMatcher.parse(params.get("pattern"), errorContext);
        if (oldName == null || newName == null) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "rename-symbol requires oldName and newName.", errorContext);
        }
        // Ziel-Typen aus dem Spoon-Modell (className oder pattern)
        List<CtType<?>> targets = new ArrayList<>();
        for (CtType<?> t : entry.model().getAllTypes()) {
            if (className != null) {
                if (t.getQualifiedName().equals(className) || t.getSimpleName().equals(className)) {
                    targets.add(t);
                }
            } else if (matcher != null && matcher.matchesType(t.getQualifiedName())) {
                targets.add(t);
            }
        }
        if (targets.isEmpty() && className != null) {
            throw new RewispException(ErrorType.TYPE_NOT_FOUND, "Type not found: " + className,
                    Map.of("className", className));
        }
        Map<Path, String> pending = editManager.getPendingChanges();
        Map<Path, List<LiteEditSupport.RefSite>> sitesByFile = new LinkedHashMap<>();
        for (CtType<?> target : targets) {
            List<ReferenceFinder.Reference> refs;
            if ("class".equals(scope)) {
                refs = new ArrayList<>(ReferenceFinder.find(entry.model(), target, null, "type", null,
                        entry.originalProjectDir()));
                refs.addAll(ReferenceFinder.find(entry.model(), target, "<init>", "constructor", null,
                        entry.originalProjectDir()));
            } else {
                refs = new ArrayList<>(ReferenceFinder.find(entry.model(), target, oldName, scope, null,
                        entry.originalProjectDir()));
                if ("method".equals(scope)) {
                    refs.addAll(ReferenceFinder.findOverrides(entry.model(), target, oldName,
                            entry.originalProjectDir()));
                }
            }
            for (ReferenceFinder.Reference r : refs) {
                if (r.file() == null || r.line() <= 0) continue;
                Path f = PathUtils.canonical(entry.originalProjectDir().resolve(r.file()));
                sitesByFile.computeIfAbsent(f, k -> new ArrayList<>())
                        .add(new LiteEditSupport.RefSite(r.line(), r.column()));
            }
        }
        // Deklarationen in den Ziel-Dateien umbenennen + Referenzen splicen (nur innerhalb des Scopes)
        for (CtType<?> target : targets) {
            if (target.getPosition() == null || target.getPosition().getFile() == null) continue;
            Path tf = PathUtils.canonical(target.getPosition().getFile().toPath());
            if (!files.isEmpty() && !files.contains(tf)) continue;
            String cur = pending.containsKey(tf) ? pending.get(tf) : SourceFiles.readText(tf);
            String spliced = LiteEditSupport.renameAtReferences(cur, oldName, newName,
                    sitesByFile.getOrDefault(tf, List.of())).content();
            String renamed = LiteEditSupport.renameMember(spliced, target.getQualifiedName(), oldName, newName, scope);
            writes.put(tf, renamed);
            pending = new LinkedHashMap<>(pending);
            pending.put(tf, renamed);
        }
        if (updateCallers) {
            for (var e : sitesByFile.entrySet()) {
                if (writes.containsKey(e.getKey())) continue;
                if (!files.isEmpty() && !files.contains(e.getKey())) continue;
                if (!Files.isRegularFile(e.getKey())) continue;
                String src = pending.containsKey(e.getKey()) ? pending.get(e.getKey())
                        : SourceFiles.readText(e.getKey());
                var occ = LiteEditSupport.renameAtReferences(src, oldName, newName, e.getValue());
                if (occ.count() > 0) {
                    writes.put(e.getKey(), occ.content());
                }
            }
        }
    }

    // ========== single-class recipes ==========

    private static Path fileOfClass(ProjectEntry entry, Set<Path> files, EditManager editManager,
            String className, Map<Path, String> writes) throws IOException {
        CtType<?> type = EditSupport.requireType(entry, className);
        if (type.getPosition() == null || type.getPosition().getFile() == null) {
            throw new RewispException(ErrorType.NO_SOURCE_FILE, "Cannot determine source file for " + className,
                    ctx("className", className));
        }
        Path f = PathUtils.canonical(type.getPosition().getFile().toPath());
        if (!files.isEmpty() && !files.contains(f)) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Class '" + className + "' is outside the scopeFiles.", ctx("className", className));
        }
        return f;
    }

    private static void addField(ProjectEntry entry, EditManager editManager, Set<Path> files,
            Map<String, String> params, Map<Path, String> writes) throws IOException {
        String className = params.get("className");
        Path f = fileOfClass(entry, files, editManager, className, writes);
        Integer index = params.get("index") == null || params.get("index").isBlank() ? null
                : Integer.valueOf(params.get("index").trim());
        String cur = LiteEditSupport.addField(writes.containsKey(f) ? writes.get(f) : read(editManager, f),
                className, params.get("fieldName"),
                params.get("type"), params.get("modifiers"), params.get("initializer"), index,
                splitImports(params.get("imports")));
        writes.put(f, cur);
    }

    private static void addMethod(ProjectEntry entry, EditManager editManager, Set<Path> files,
            Map<String, String> params, Map<Path, String> writes) throws IOException {
        String className = params.get("className");
        Path f = fileOfClass(entry, files, editManager, className, writes);
        String cur = LiteEditSupport.addMethod(writes.containsKey(f) ? writes.get(f) : read(editManager, f),
                className, params.get("methodName"),
                params.get("returnType"), params.get("parameters"), params.get("modifiers"), params.get("body"),
                splitImports(params.get("imports")));
        writes.put(f, cur);
    }

    private static void annotation(ProjectEntry entry, EditManager editManager, Set<Path> files,
            Map<String, String> params, Map<Path, String> writes, String mode) throws IOException {
        String className = params.get("className");
        Path f = fileOfClass(entry, files, editManager, className, writes);
        String attributes = mode.equals("edit") ? params.get("newAttributes") : params.get("attributes");
        String cur = LiteEditSupport.editAnnotation(writes.containsKey(f) ? writes.get(f) : read(editManager, f),
                className, params.getOrDefault("targetType", "class"), params.get("targetName"), mode,
                params.get("annotation"), attributes, null);
        writes.put(f, cur);
    }

    private static void rewriteSignature(ProjectEntry entry, EditManager editManager, Set<Path> files,
            Map<String, String> params, Map<Path, String> writes, Map<String, Object> errorContext)
            throws IOException {
        String className = params.get("className");
        String methodName = params.get("methodName");
        Path f = fileOfClass(entry, files, editManager, className, writes);
        String mode = params.getOrDefault("mode", "signature_and_callers");
        String cur = writes.containsKey(f) ? writes.get(f) : read(editManager, f);
        if ("signature_and_callers".equals(mode)) {
            CtType<?> type = EditSupport.requireType(entry, className);
            List<ReferenceFinder.Reference> refs = ReferenceFinder.find(entry.model(), type, methodName, "method",
                    null, entry.originalProjectDir());
            List<LiteEditSupport.RefSite> sites = new ArrayList<>();
            for (ReferenceFinder.Reference r : refs) {
                if (r.file() != null && r.line() > 0) sites.add(new LiteEditSupport.RefSite(r.line(), r.column()));
            }
            cur = LiteEditSupport.markCallers(cur, methodName, sites);
        }
        cur = LiteEditSupport.rewriteSignature(cur, className, methodName, params.get("newReturnType"),
                params.get("newParameters"), splitImports(params.get("imports")));
        writes.put(f, cur);
    }

    private static void moveClass(ProjectEntry entry, EditManager editManager, Set<Path> files,
            Map<String, String> params, Map<Path, String> writes, Set<Path> deletes,
            Map<String, Object> errorContext) throws IOException {
        String className = params.get("fullyQualifiedClassName") != null
                ? params.get("fullyQualifiedClassName") : params.get("className");
        String newPackage = params.get("targetPackage") != null ? params.get("targetPackage") : params.get("newPackage");
        CtType<?> type = EditSupport.requireType(entry, className);
        if (type.getPosition() == null || type.getPosition().getFile() == null) {
            throw new RewispException(ErrorType.NO_SOURCE_FILE, "Cannot determine source file for " + className,
                    ctx("className", className));
        }
        Path oldFile = PathUtils.canonical(type.getPosition().getFile().toPath());
        String oldPackage = type.getPackage() != null ? type.getPackage().getQualifiedName() : "";
        String simpleName = type.getSimpleName();
        Path srcDir = ProjectManager.resolveSourceRoot(entry);
        if (srcDir == null) srcDir = entry.originalProjectDir();
        Path newFile = srcDir.resolve((newPackage == null ? "" : newPackage.replace(".", "/")))
                .resolve(simpleName + ProjectLayout.JAVA_EXTENSION);
        String oldFqn = oldPackage.isEmpty() ? simpleName : oldPackage + "." + simpleName;
        String newFqn = newPackage == null || newPackage.isEmpty() ? simpleName : newPackage + "." + simpleName;

        List<ReferenceFinder.Reference> refs = ReferenceFinder.find(entry.model(), type, null, "type", null,
                entry.originalProjectDir());
        Map<Path, List<LiteEditSupport.RefSite>> sitesByFile = new LinkedHashMap<>();
        for (ReferenceFinder.Reference r : refs) {
            if (r.file() == null || r.line() <= 0) continue;
            Path f = PathUtils.canonical(entry.originalProjectDir().resolve(r.file()));
            sitesByFile.computeIfAbsent(f, k -> new ArrayList<>())
                    .add(new LiteEditSupport.RefSite(r.line(), r.column()));
        }
        for (var e : sitesByFile.entrySet()) {
            if (!Files.isRegularFile(e.getKey())) continue;
            String src = read(editManager, e.getKey());
            var upd = LiteEditSupport.retargetClassRefs(src, oldFqn, newFqn, simpleName, e.getValue());
            String content = upd.content();
            if (upd.needsImport() && !content.contains("import " + newFqn + ";")) {
                content = de.jare.rewisp.edit.SourceCodeUtils.insertImports(content, List.of(newFqn));
            }
            if (e.getKey().equals(oldFile)) {
                writes.put(newFile, LiteEditSupport.moveClassDecl(content, oldPackage,
                        newPackage == null ? "" : newPackage, List.of()));
            } else if (upd.count() > 0 || !content.equals(src)) {
                writes.put(e.getKey(), content);
            }
        }
        if (!writes.containsKey(newFile)) {
            String src = read(editManager, oldFile);
            writes.put(newFile, LiteEditSupport.moveClassDecl(src, oldPackage,
                    newPackage == null ? "" : newPackage, List.of()));
        }
        deletes.add(oldFile);
    }
}
