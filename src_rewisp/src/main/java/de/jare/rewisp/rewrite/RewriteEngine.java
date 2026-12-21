/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.rewrite;

import java.util.List;
import java.util.Optional;

/**
 * Seam for the former OpenRewrite engine. After the hard cutover to REWRITE Lite
 * ({@code de.jare.javaparser.lite}) the edit layer no longer executes OpenRewrite recipes —
 * edits run on the lite parse model via {@code de.jare.rewisp.lite.LiteEditSupport}, and
 * {@code transform_project} uses the {@code LiteRecipeCatalog}. This interface remains only as
 * an (unused) constructor parameter of the tools; implementations may return empty defaults.
 *
 * @author Janusch Rentenatus
 */
public interface RewriteEngine {

    /** All enabled recipes of the backing registry (for {@code list_recipes}); empty by default. */
    default List<RecipeDefinition> listRecipes() {
        return List.of();
    }

    /** Find a recipe definition by id (for {@code transform_project} parameter validation). */
    default Optional<RecipeDefinition> findRecipe(String recipeId) {
        return Optional.empty();
    }
}
