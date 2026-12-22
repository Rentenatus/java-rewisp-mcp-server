/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import java.io.IOException;
import java.util.Map;
import java.nio.file.Path;

import de.jare.rewisp.api.RewispDriver.AddFieldRequest;
import de.jare.rewisp.api.RewispDriver.EditResult;
import de.jare.rewisp.edit.AutoImportResolver;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.rewrite.RewriteEngine;
import de.jare.rewisp.util.JavaNames;

import spoon.reflect.declaration.CtType;

import static de.jare.rewisp.api.EditSupport.ctx;

/**
 * {@code add_field}: adds a field to a class. Spoon is used only for pre-edit analysis (duplicate check,
 * auto-import, unresolved-type detection); the change happens exclusively via OpenRewrite.
 *
 * @author Janusch Rentenatus
 */
final class AddFieldOperations {


    private AddFieldOperations() {
    }

    static EditResult add(de.jare.rewisp.ProjectManager manager, EditManager editManager, RewriteEngine engine,
            EditPipeline pipeline, ProjectEntry entry, AddFieldRequest request) throws IOException {
        String className = request.className();
        String fieldName = request.fieldName();
        String type = request.type();
        String modifiers = request.modifiers();
        String initializer = request.initializer();

        EditPipeline.requireEditable(entry);

        // Eingaben syntaktisch pruefen, bevor irgendetwas geschrieben oder analysiert wird
        if (!JavaNames.isValidIdentifier(fieldName)) {
            throw new RewispException(ErrorType.INVALID_PARAMS, "Not a valid Java field name: '" + fieldName + "'",
                    ctx("className", className, "fieldName", String.valueOf(fieldName)));
        }
        if (!JavaNames.isValidTypeExpression(type)) {
            throw new RewispException(ErrorType.INVALID_PARAMS, "Not a valid Java type: '" + type + "' "
                    + "(expected e.g. int, String, java.util.List<String>, int[])",
                    ctx("className", className, "fieldName", fieldName, "type", String.valueOf(type)));
        }
        if (!JavaNames.isExpressionSnippet(initializer)) {
            throw new RewispException(ErrorType.INVALID_PARAMS, "Invalid initializer: '" + initializer
                    + "' (must be a single expression: balanced brackets, no ';' at top level)",
                    ctx("className", className, "fieldName", fieldName));
        }
        if (!JavaNames.isValidFieldModifiers(modifiers)) {
            throw new RewispException(ErrorType.INVALID_PARAMS, "Invalid modifiers: '" + modifiers + "' "
                    + "(allowed: public, protected, private, static, final, volatile, transient; no repeats)",
                    ctx("className", className, "fieldName", fieldName, "modifiers", String.valueOf(modifiers)));
        }

        // ========== PHASE 1: SPOON PRE-ANALYSIS (read-only) ==========
        CtType<?> targetType = EditSupport.requireType(entry, className);

        // N61: interface fields are implicitly public static final — 'private' would not compile
        if (targetType.isInterface() && modifiers != null
                && java.util.Arrays.asList(modifiers.trim().split("[\\s,]+")).contains("private")) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Interface fields are implicitly public static final; 'private' is not allowed (target '"
                            + className + "')",
                    ctx("className", className, "fieldName", fieldName, "modifiers", modifiers));
        }

        Path targetFile = EditSupport.sourceFile(targetType);
        if (targetFile == null) {
            throw new RewispException(ErrorType.NO_SOURCE_FILE,
                    "Cannot determine source file for class '" + className + "'.",
                    ctx("className", className, "fieldName", fieldName));
        }

        // Feld-Duplikat-Prüfung
        for (var field : targetType.getFields()) {
            if (field.getSimpleName().equals(fieldName)) {
                throw new RewispException(ErrorType.FIELD_EXISTS,
                        "Field '" + fieldName + "' already exists in class " + targetType.getSimpleName(),
                        ctx("className", className, "fieldName", fieldName,
                                "suggestion", "Use a different field name or remove the existing field first."));
            }
        }

        // Auto-Import-Resolution für Typ + Initializer (Spoon-Analyse)
        String checkText = type;
        if (initializer != null && !initializer.isBlank()) {
            checkText += " " + initializer;
        }
        var importResult = new AutoImportResolver().resolve(entry, targetType, checkText, request.imports());
        if (!importResult.unresolvedTypes().isEmpty()) {
            throw new RewispException(ErrorType.UNRESOLVED_TYPES,
                    "Cannot resolve type(s) in field declaration: " + importResult.unresolvedTypes()
                            + ". " + AutoImportResolver.importHint(importResult.unresolvedTypes()),
                    ctx("className", className, "fieldName", fieldName, "type", type,
                            "unresolvedTypes", importResult.unresolvedTypes().toString(),
                            "suggestion", "Use fully qualified names (e.g. java.awt.Color) or load the dependency."));
        }

        // ========== PHASE 2/3: REWRITE-LITE EDIT + APPLY (OpenRewrite in der Edit-Schicht abgelöst) ==========
        String newContent = de.jare.rewisp.lite.LiteEditSupport.addField(EditSupport.readCurrent(editManager, targetFile),
                className, fieldName, type, modifiers, initializer, null, importResult.importsToAdd());
        var rewritten = new de.jare.rewisp.rewrite.RewrittenFile(newContent,
                new de.jare.rewisp.snapshot.ContentHasher().sha256(newContent), "MODIFY");
        var preview = new de.jare.rewisp.rewrite.RewriteResult(Map.of(targetFile, rewritten),
                java.util.Set.of(), java.util.Set.of(), java.util.List.of());
        // N117: per-edit validate=false erlaubt das bewusste Anlegen eines nicht kompilierenden
        // Zwischenzustands (z.B. final-Feld vor der Ctor-Anpassung); final ohne Initializer
        // bekommt zusaetzlich einen Hinweis, welcher Konstruktor das Feld initialisieren muss
        if (request.validate()) {
            try {
                EditSupport.requireCompiles(pipeline, entry, preview, Map.of(), EditSupport.DEFAULT_COMPILE_HINT);
            } catch (RewispException e) {
                boolean finalNoInit = modifiers != null && modifiers.contains("final")
                        && (initializer == null || initializer.isBlank());
                if (finalNoInit) {
                    Map<String, Object> enriched = new java.util.LinkedHashMap<>(e.context());
                    enriched.put("suggestion", "A 'final' field without initializer must be assigned in every "
                            + "constructor of " + className + " — add the assignment with replace_method_body "
                            + "(methodName = class name), or pass validate=false to create the intermediate state.");
                    throw new RewispException(e.code(), e.getMessage(), enriched);
                }
                throw e;
            }
        }
        if (request.dryRun()) {
            return new EditResult(entry.name(), preview, null, true,
                    entry.modulesDetected(), entry.modulesLoaded(), importResult.importsToAdd());
        }
        ProjectEntry updated = editManager.writeFile(entry, targetFile, newContent, null);
        manager.updateEntry(updated);
        editManager.logEdit("add_field (lite): " + className + "." + fieldName);
        return new EditResult(updated.name(), preview, null, false,
                updated.modulesDetected(), updated.modulesLoaded(), importResult.importsToAdd());
    }
}
