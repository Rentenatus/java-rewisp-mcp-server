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

import de.jare.rewisp.api.RewispDriver.EditResult;
import de.jare.rewisp.api.RewispDriver.ReplaceBodyRequest;
import de.jare.rewisp.edit.AutoImportResolver;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.edit.SourceCodeUtils;
import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.rewrite.RewriteEngine;
import de.jare.rewisp.util.JavaNames;

import spoon.reflect.declaration.CtConstructor;
import spoon.reflect.declaration.CtExecutable;
import spoon.reflect.declaration.CtType;
import spoon.reflect.visitor.filter.TypeFilter;

import static de.jare.rewisp.api.EditSupport.ctx;

/**
 * {@code replace_method_body}: replaces the entire body of a method. Spoon is used only for pre-edit analysis
 * (method existence, signature disambiguation, abstract check, auto-import); the change happens
 * via REWRITE Lite as an offset splice on the body extent (byte-exact rest of file).
 *
 * @author Janusch Rentenatus
 */
final class ReplaceMethodBodyOperations {

    private ReplaceMethodBodyOperations() {
    }

    static EditResult replace(de.jare.rewisp.ProjectManager manager, EditManager editManager,
            RewriteEngine engine, EditPipeline pipeline, ProjectEntry entry, ReplaceBodyRequest request) throws IOException {
        String className = request.className();
        String methodName = request.methodName();
        String signature = request.signature();
        String newBody = request.newBody();

        EditPipeline.requireEditable(entry);

        String bad = null;
        if (!JavaNames.isBalancedSnippet(newBody)) {
            bad = "The new body has unbalanced braces/parentheses or an unterminated string/comment; it must be a self-contained block body (without enclosing braces)";
        } else if (signature != null && !signature.isBlank() && !signature.trim().equals("()")) {
            for (String t : signature.split(",(?![^<]*>)")) {
                String typeText = t.trim().endsWith("...") ? t.trim().substring(0, t.trim().length() - 3) : t;
                if (!JavaNames.isValidTypeExpression(typeText)) {
                    bad = "Not a valid signature type list: '" + signature + "' (expected e.g. 'int, String')";
                    break;
                }
            }
        }
        if (bad != null) {
            throw new RewispException(ErrorType.INVALID_PARAMS, bad,
                    ctx("className", className, "methodName", String.valueOf(methodName)));
        }

        // ========== PHASE 1: SPOON PRE-ANALYSIS (read-only) ==========
        CtType<?> targetType = EditSupport.requireType(entry, className);

        Path targetFile = EditSupport.sourceFile(targetType);
        if (targetFile == null) {
            throw new RewispException(ErrorType.NO_SOURCE_FILE,
                    "Cannot determine source file for class " + targetType.getSimpleName(),
                    ctx("className", className, "methodName", methodName));
        }

        // Methoden-Existenz + Signatur-Disambiguierung; N116: methodName == Klassenname oder
        // "<init>" adressiert Konstruktoren (Spoon fuehrt sie nicht als CtMethod)
        boolean ctorRequested = methodName.equals(targetType.getSimpleName()) || "<init>".equals(methodName);
        List<CtExecutable<?>> ctorCandidates = new ArrayList<>();
        for (CtConstructor<?> c : targetType.getElements(new TypeFilter<>(CtConstructor.class))) {
            ctorCandidates.add(c);
        }
        List<? extends CtExecutable<?>> candidates = ctorRequested
                ? ctorCandidates
                : targetType.getMethods().stream()
                        .filter(m -> m.getSimpleName().equals(methodName))
                        .collect(Collectors.toList());
        if (candidates.isEmpty()) {
            throw new RewispException(ErrorType.METHOD_NOT_FOUND,
                    "No " + (ctorRequested ? "constructor" : "method") + " named '" + methodName
                            + "' found in class " + targetType.getSimpleName(),
                    ctx("className", className, "methodName", methodName));
        }
        CtExecutable<?> target;
        if (signature != null && !signature.isBlank()) {
            List<String> sigParams = SourceCodeUtils.splitTopLevelCommas(signature);
            target = candidates.stream().filter(m -> paramsMatch(m, sigParams)).findFirst().orElse(null);
            if (target == null) {
                throw new RewispException(ErrorType.SIGNATURE_NOT_FOUND,
                        "No " + (ctorRequested ? "constructor" : "method") + " matching signature '"
                                + methodName + "(" + signature + ")' found in class "
                                + targetType.getSimpleName() + ". Available: " + listAvailableSignatures(candidates),
                        ctx("className", className, "methodName", methodName, "signature", signature));
            }
        } else if (candidates.size() == 1) {
            target = candidates.get(0);
        } else {
            throw new RewispException(ErrorType.OVERLOADED_METHOD,
                    "Multiple " + (ctorRequested ? "constructors" : "methods") + " named '" + methodName
                            + "' found. Specify signature. Available: "
                            + listAvailableSignatures(candidates),
                    ctx("className", className, "methodName", methodName,
                            "suggestion", "Provide the 'signature' parameter to disambiguate."));
        }
        if (target.getBody() == null) {
            throw new RewispException(ErrorType.NO_BODY,
                    (ctorRequested ? "Constructor '" : "Method '") + methodName + "' has no body. "
                            + "Cannot replace the body of an element without one.",
                    ctx("className", className, "methodName", methodName));
        }

        // Auto-Import-Resolution für den neuen Rumpf
        var importResult = new AutoImportResolver().resolve(entry, targetType, newBody, request.imports());
        if (!importResult.unresolvedTypes().isEmpty()) {
            throw new RewispException(ErrorType.UNRESOLVED_TYPES,
                    "Cannot resolve type(s) in method body: " + importResult.unresolvedTypes()
                            + ". No matching import found in project or declared dependencies. "
                            + AutoImportResolver.importHint(importResult.unresolvedTypes()),
                    ctx("className", className, "methodName", methodName,
                            "unresolvedTypes", importResult.unresolvedTypes().toString()));
        }

        // ========== PHASE 2/3: REWRITE-LITE EDIT + APPLY (Offset-Splice auf bodyStart/bodyEnd —
        // der Rest der Datei bleibt byte-exakt; OpenRewrite in der Edit-Schicht abgelöst) ==========
        String newContent = de.jare.rewisp.lite.LiteEditSupport.replaceMethodBody(EditSupport.readCurrent(editManager, targetFile),
                className, methodName, signature, newBody, importResult.importsToAdd());
        var rewritten = new de.jare.rewisp.rewrite.RewrittenFile(newContent,
                new de.jare.rewisp.snapshot.ContentHasher().sha256(newContent), "MODIFY");
        var preview = new de.jare.rewisp.rewrite.RewriteResult(Map.of(targetFile, rewritten),
                java.util.Set.of(), java.util.Set.of(), java.util.List.of());
        EditSupport.requireCompiles(pipeline, entry, preview, Map.of(), EditSupport.DEFAULT_COMPILE_HINT);
        if (request.dryRun()) {
            return new EditResult(entry.name(), preview, null, true,
                    entry.modulesDetected(), entry.modulesLoaded(), importResult.importsToAdd());
        }
        ProjectEntry updated = editManager.writeFile(entry, targetFile, newContent, null);
        manager.updateEntry(updated);
        editManager.logEdit("replace_method_body (lite): " + className + "." + methodName);
        return new EditResult(updated.name(), preview, null, false,
                updated.modulesDetected(), updated.modulesLoaded(), importResult.importsToAdd());
    }

    // ========== SPOON PRE-ANALYSIS Helpers ==========

    /** Compares the parameter types of a method/constructor with a signature list. */
    private static boolean paramsMatch(spoon.reflect.declaration.CtExecutable<?> exec, List<String> sigParams) {
        if (exec.getParameters().size() != sigParams.size()) return false;
        for (int i = 0; i < sigParams.size(); i++) {
            String expected = eraseType(sigParams.get(i));
            String actual = exec.getParameters().get(i).getType() != null
                    ? exec.getParameters().get(i).getType().getSimpleName() : "";
            if (!actual.equals(expected)) return false;
        }
        return true;
    }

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

    private static String listAvailableSignatures(List<? extends spoon.reflect.declaration.CtExecutable<?>> methods) {
        return methods.stream()
                .map(m -> m.getParameters().stream()
                        .map(p -> p.getType() != null ? p.getType().getSimpleName() : "?")
                        .collect(Collectors.joining(", ")))
                .map(sig -> sig.isEmpty() ? "()" : "(" + sig + ")")
                .collect(Collectors.joining(", "));
    }
}
