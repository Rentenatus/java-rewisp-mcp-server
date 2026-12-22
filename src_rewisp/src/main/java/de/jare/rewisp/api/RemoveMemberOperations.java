/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import de.jare.rewisp.analysis.ReferenceFinder;
import de.jare.rewisp.api.RewispDriver.EditResult;
import de.jare.rewisp.api.RewispDriver.RemoveMemberRequest;
import de.jare.rewisp.api.RewispDriver.RemoveMemberResult;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.edit.SourceCodeUtils;
import de.jare.rewisp.edit.StringLiteralScanner;
import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.rewrite.RewriteEngine;

import spoon.reflect.declaration.CtMethod;
import spoon.reflect.declaration.CtType;

import static de.jare.rewisp.api.EditSupport.ctx;

/**
 * {@code remove_member}: removes a method or field. Spoon is used only for pre-edit analysis
 * (reference search for safe mode, signature disambiguation, string literal scan); the change happens
 * exclusively via OpenRewrite.
 *
 * @author Janusch Rentenatus
 */
final class RemoveMemberOperations {

    /** Recipe-ID in application.yaml. */
    private static final String RECIPE_ID = "remove-member";

    private RemoveMemberOperations() {
    }

    static RemoveMemberResult remove(de.jare.rewisp.ProjectManager manager, EditManager editManager,
            RewriteEngine engine, EditPipeline pipeline, ProjectEntry entry, RemoveMemberRequest request)
            throws IOException {
        String className = request.className();
        String memberName = request.memberName();
        String scope = request.scope(); // null = auto-detect aus dem Modell (siehe unten)
        String signature = request.signature();
        // N105: a typo in mode ("haerd") must not silently become "safe" — reject unknown values
        if (request.mode() != null && !"safe".equals(request.mode()) && !"hard".equals(request.mode())) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "mode must be 'safe' or 'hard', got '" + request.mode() + "'",
                    ctx("tool", "remove_member", "mode", request.mode()));
        }
        boolean hard = "hard".equals(request.mode());

        EditPipeline.requireEditable(entry);

        // ========== PHASE 1: SPOON PRE-ANALYSIS (read-only) ==========
        CtType<?> targetType = EditSupport.requireType(entry, className);

        // scope null = auto-erkenne anhand des Modells: Feld ohne gleichnamige Methode -> "field"
        if (scope == null) {
            boolean hasField = targetType.getFields().stream().anyMatch(f -> f.getSimpleName().equals(memberName));
            boolean hasMethod = targetType.getMethods().stream().anyMatch(m -> m.getSimpleName().equals(memberName));
            scope = hasField && !hasMethod ? "field" : "method";
        }

        Path targetFile = EditSupport.sourceFile(targetType);
        if (targetFile == null) {
            throw new RewispException(ErrorType.NO_SOURCE_FILE,
                    "Cannot determine source file for class '" + className + "'.",
                    ctx("className", className, "memberName", memberName));
        }

        if (!"method".equals(scope) && !"field".equals(scope)) {
            throw new RewispException(ErrorType.INVALID_SCOPE,
                    "scope must be 'method' or 'field'",
                    ctx("scope", scope == null ? "" : scope, "validScopes", "method, field"));
        }

        // Referenz-Suche (Safe Mode verweigert bei Referenzen)
        List<String> references = findReferences(entry, targetType, memberName, scope, signature);
        if (!hard && !references.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            sb.append("Cannot remove '").append(memberName).append("' — ").append(references.size())
                    .append(" reference(s) found:\n");
            for (String ref : references) sb.append("  ").append(ref).append("\n");
            sb.append("Use mode='hard' to remove anyway (dangling references will break compilation).");
            throw new RewispException(ErrorType.REFERENCES_EXIST, sb.toString(),
                    ctx("className", className, "memberName", memberName,
                            "referenceCount", references.size(),
                            "suggestion", "Remove the references first or use mode='hard'."));
        }

        // Member-Existenz + Signatur-Disambiguierung
        String[] analysisError = validateMember(targetType, memberName, scope, signature);
        if (analysisError != null) {
            throw new RewispException(analysisError[0], analysisError[1],
                    ctx("className", className, "memberName", memberName, "scope", scope));
        }

        // ========== PHASE 2/3: REWRITE-LITE EDIT + APPLY (OpenRewrite in der Edit-Schicht abgelöst) ==========
        String newContent = de.jare.rewisp.lite.LiteEditSupport.removeMember(EditSupport.readCurrent(editManager, targetFile),
                className, memberName, scope, signature);
        var rewritten = new de.jare.rewisp.rewrite.RewrittenFile(newContent,
                new de.jare.rewisp.snapshot.ContentHasher().sha256(newContent), "MODIFY");
        var preview = new de.jare.rewisp.rewrite.RewriteResult(Map.of(targetFile, rewritten),
                java.util.Set.of(), java.util.Set.of(), java.util.List.of());
        // hard-Modus: Compile-Check überspringen (dangling references sind beabsichtigt)
        if (!hard) {
            EditSupport.requireCompiles(pipeline, entry, preview, Map.of(), EditSupport.DEFAULT_COMPILE_HINT);
        }
        if (request.dryRun()) {
            return new RemoveMemberResult(new EditResult(entry.name(), preview, null,
                    true, entry.modulesDetected(), entry.modulesLoaded(), List.of()), hard, references, List.of());
        }
        ProjectEntry updated = editManager.writeFile(entry, targetFile, newContent, null);
        manager.updateEntry(updated);
        editManager.logEdit("remove_member (lite): " + scope + " " + memberName + " in " + className);

        // Unresolved string-literal references
        List<String> stringRefs = scanStringLiterals(updated, memberName);
        return new RemoveMemberResult(new EditResult(updated.name(), preview, null, false,
                updated.modulesDetected(), updated.modulesLoaded(), List.of()), hard, references, stringRefs);
    }

    /**
     * Validates member existence and signature disambiguation.
     *
     * @return null when valid, otherwise {errorCode, message}
     */
    private static String[] validateMember(CtType<?> targetType, String memberName, String scope,
            String signature) {
        if ("method".equals(scope)) {
            List<CtMethod<?>> matching = targetType.getMethods().stream()
                    .filter(m -> m.getSimpleName().equals(memberName))
                    .collect(Collectors.toList());
            if (matching.isEmpty()) {
                boolean fieldExists = targetType.getFields().stream().anyMatch(f -> f.getSimpleName().equals(memberName));
                return new String[]{ErrorType.MEMBER_NOT_FOUND.name(),
                        "Method '" + memberName + "' not found in " + targetType.getQualifiedName()
                        + (fieldExists ? " — but a field '" + memberName + "' exists; use scope=\"field\"" : "")};
            }
            if (signature != null && !signature.isBlank()) {
                List<String> sigParams = SourceCodeUtils.splitTopLevelCommas(signature);
                boolean anyMatch = matching.stream().anyMatch(m -> paramsMatch(m, sigParams));
                if (!anyMatch) {
                    return new String[]{ErrorType.SIGNATURE_NOT_FOUND.name(),
                            "No method matching signature '" + memberName + "(" + signature
                                    + ")' found in " + targetType.getQualifiedName()};
                }
            } else if (matching.size() > 1) {
                return new String[]{ErrorType.OVERLOADED_METHOD.name(),
                        "Multiple methods named '" + memberName + "' in " + targetType.getQualifiedName()
                                + ". Provide the 'signature' parameter to disambiguate."};
            }
        } else if ("field".equals(scope)) {
            boolean found = targetType.getFields().stream()
                    .anyMatch(f -> f.getSimpleName().equals(memberName));
            if (!found) {
                boolean methodExists = targetType.getMethods().stream().anyMatch(m -> m.getSimpleName().equals(memberName));
                return new String[]{ErrorType.MEMBER_NOT_FOUND.name(),
                        "Field '" + memberName + "' not found in " + targetType.getQualifiedName()
                        + (methodExists ? " — but a method '" + memberName + "' exists; use scope=\"method\"" : "")};
            }
        }
        return null;
    }

    /**
     * Reference search over the whole type (shared {@link ReferenceFinder} logic like find_references).
     * If a signature is given, only references to exactly that overload count; references within
     * the member to be removed itself (recursion, self-reference) do not block the removal.
     */
    private static List<String> findReferences(ProjectEntry entry, CtType<?> targetType, String memberName,
            String scope, String signature) {
        List<String> parameterTypes = null;
        if ("method".equals(scope) && signature != null && !signature.isBlank()) {
            parameterTypes = SourceCodeUtils.splitTopLevelCommas(signature).stream()
                    .map(RemoveMemberOperations::eraseType).toList();
        }
        String selfOwner = targetType.getSimpleName() + "." + memberName;
        List<String> refs = new ArrayList<>();
        for (var r : ReferenceFinder.find(entry.model(), targetType, memberName, scope,
                parameterTypes, entry.originalProjectDir())) {
            boolean inside = "method".equals(scope) ? r.owner().startsWith(selfOwner + "(") : r.owner().equals(selfOwner);
            if (inside) continue;
            refs.add(r.location() + " in " + r.owner() + " " + r.description());
        }
        if ("method".equals(scope)) refs.addAll(overridingMethods(entry, targetType, memberName, parameterTypes));
        return refs;
    }

    /**
     * Methods in subtypes that override or implement the method to be removed: without the
     * declaration their {@code @Override} fails (or they lose their base), even if never called.
     */
    private static List<String> overridingMethods(ProjectEntry entry, CtType<?> targetType, String memberName,
            List<String> parameterTypes) {
        List<CtMethod<?>> targets = targetType.getMethods().stream()
                .filter(m -> m.getSimpleName().equals(memberName))
                .filter(m -> parameterTypes == null || paramsMatch(m, parameterTypes))
                .collect(Collectors.toList());
        List<String> result = new ArrayList<>();
        if (targets.isEmpty()) return result;
        for (CtType<?> sub : entry.model().getAllTypes()) {
            if (sub.equals(targetType) || !sub.isSubtypeOf(targetType.getReference())) continue;
            for (CtMethod<?> m : sub.getMethods()) {
                if (!m.getSimpleName().equals(memberName)) continue;
                if (targets.stream().noneMatch(m::isOverriding)) continue;
                String where = m.getPosition() != null && m.getPosition().isValidPosition()
                        ? m.getPosition().getFile().getName() + ":" + m.getPosition().getLine() : sub.getQualifiedName();
                result.add(where + " in " + sub.getSimpleName() + "." + memberName + " (overrides/implements " + targetType.getSimpleName() + "." + memberName + ")");
            }
        }
        return result;
    }

    /** Scans string literals for mentions of the member (unresolved-reference warning). */
    private static List<String> scanStringLiterals(ProjectEntry entry, String memberName) {
        StringLiteralScanner.Result scan = StringLiteralScanner.scan(entry.model(), memberName);
        List<String> result = new ArrayList<>();
        for (StringLiteralScanner.Hit h : scan.hits()) {
            result.add(h.file() + ":" + (h.line() > 0 ? String.valueOf(h.line()) : "?") + " — " + h.text());
        }
        if (scan.omitted() > 0) result.add("... and " + scan.omitted() + " more");
        return result;
    }

    /** Compares the parameter types of a method with a signature list (P54). */
    private static boolean paramsMatch(CtMethod<?> method, List<String> sigParams) {
        if (method.getParameters().size() != sigParams.size()) return false;
        for (int i = 0; i < sigParams.size(); i++) {
            String expected = eraseType(sigParams.get(i));
            String actual = method.getParameters().get(i).getType() != null
                    ? method.getParameters().get(i).getType().getSimpleName() : "";
            if (!actual.equals(expected)) return false;
        }
        return true;
    }

    /** Strips Generics/Paket; normalisiert Varargs zu "[]". */
    private static String eraseType(String type) {
        String t = type.trim();
        if (t.endsWith("...")) {
            t = t.substring(0, t.length() - 3) + "[]";
        }
        int lt = t.indexOf('<');
        if (lt >= 0) t = t.substring(0, lt).trim();
        int lastDot = t.lastIndexOf('.');
        if (lastDot >= 0) t = t.substring(lastDot + 1);
        return t;
    }
}
