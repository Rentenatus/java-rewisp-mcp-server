/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.lite;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import de.jare.rewisp.rewrite.ChangeRisk;
import de.jare.rewisp.rewrite.RecipeDefinition;

/**
 * The REWRITE-Lite recipe catalog used by {@code list_recipes} and {@code transform_project}.
 * Replaces the OpenRewrite recipe registry in the edit layer (hard cutover): same recipe ids and
 * parameters as before, but every recipe is executed on the lite parse model
 * ({@code de.jare.javaparser.lite}) via {@code LiteEditSupport} — no OpenRewrite involved.
 *
 * <p>External declarative OR YAML ({@code recipeYaml}/{@code recipeFile}) is no longer supported
 * in the edit layer; use one of these ids.</p>
 *
 * @author Janusch Rentenatus
 */
public final class LiteRecipeCatalog {

    /** A catalog entry (metadata only; execution happens in the transform runner). */
    public record LiteRecipeDef(String id, String displayName, String description, String risk,
                                Set<String> allowedParameters, boolean enabled) { }

    private LiteRecipeCatalog() { }

    /** All catalog entries (the ids formerly registered in application.yaml). */
    public static List<LiteRecipeDef> all() {
        return List.of(
                new LiteRecipeDef("add-annotation", "Add Annotation",
                        "Adds an annotation to a class, method, or field", "LOW",
                        Set.of("targetType", "className", "targetName", "annotation", "attributes"), true),
                new LiteRecipeDef("add-field", "Add Field",
                        "Adds a new field to an existing class", "LOW",
                        Set.of("className", "fieldName", "type", "modifiers", "initializer", "imports", "index"),
                        true),
                new LiteRecipeDef("add-method", "Add Method",
                        "Adds a new method to an existing class or interface", "LOW",
                        Set.of("className", "methodName", "returnType", "parameters", "modifiers", "body",
                                "imports"), true),
                new LiteRecipeDef("remove-member", "Remove Member",
                        "Removes a method or field from a class", "MEDIUM",
                        Set.of("className", "memberName", "scope", "signature", "hard", "pattern"), true),
                new LiteRecipeDef("rename-symbol", "Rename Symbol",
                        "Renames a class, method, or field including call sites", "MEDIUM",
                        Set.of("className", "oldName", "newName", "scope", "updateCallers", "pattern"), true),
                new LiteRecipeDef("move-class", "Move Class",
                        "Moves a class to a different package, updating imports", "MEDIUM",
                        Set.of("fullyQualifiedClassName", "targetPackage", "keepTypeName", "samePackageImports"),
                        true),
                new LiteRecipeDef("remove-annotation", "Remove Annotation",
                        "Removes an annotation from a class, method, or field", "LOW",
                        Set.of("className", "targetType", "targetName", "annotation"), true),
                new LiteRecipeDef("edit-annotation", "Edit Annotation",
                        "Edits the attributes of an existing annotation", "LOW",
                        Set.of("className", "targetType", "targetName", "annotation", "newAttributes"), true),
                new LiteRecipeDef("rewrite-signature", "Rewrite Signature",
                        "Changes a method signature (return type and/or parameters)", "MEDIUM",
                        Set.of("className", "methodName", "newReturnType", "newParameters", "mode", "imports",
                                "pattern"), true),
                new LiteRecipeDef("replace-method-body", "Replace Method Body",
                        "Replaces the entire body of an existing method", "MEDIUM",
                        Set.of("className", "methodName", "signature", "newBody", "imports", "pattern"), true));
    }

    /** Finds a catalog entry by id. */
    public static Optional<LiteRecipeDef> find(String id) {
        return all().stream().filter(d -> d.id().equals(id)).findFirst();
    }

    /** The catalog as {@link RecipeDefinition}s (for the existing list_recipes output). */
    public static List<RecipeDefinition> asRecipeDefinitions() {
        return all().stream()
                .map(d -> new RecipeDefinition(d.id(), d.displayName(), d.description(),
                        "lite:" + d.id(), d.allowedParameters(),
                        ChangeRisk.valueOf(d.risk()), false, false, d.enabled()))
                .toList();
    }
}
