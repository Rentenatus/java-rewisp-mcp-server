/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.rewrite;

import de.jare.rewisp.build.BuildContext;
import de.jare.rewisp.snapshot.ProjectSnapshot;
import de.jare.rewisp.snapshot.SnapshotId;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Engine for OpenRewrite transformations.
 * Runs recipes in memory and returns transformation results.
 */
public interface RewriteEngine {

    /**
     * Run a preview transformation.
     *
     * @param snapshot the current ProjectSnapshot
     * @param buildContext the build context (for the classpath)
     * @param request the rewrite request
     * @return the RewriteResult with all changes
     * @throws RewriteException on errors
     */
    RewriteResult preview(
            ProjectSnapshot snapshot,
            BuildContext buildContext,
            RewriteRequest request
    ) throws RewriteException;

    /**
     * Run an already-instantiated recipe directly (e.g. a declarative recipe loaded from an
     * external YAML via {@code transform_project}). Empty {@code scope} = whole snapshot.
     *
     * @param snapshot the current ProjectSnapshot
     * @param buildContext the build context (for the classpath), may be {@code null}
     * @param recipe the recipe instance (server classpath only)
     * @param scope files (relative to the project) the recipe is limited to; empty = all
     * @param expectedSnapshot snapshot the caller based its decision on; mismatch is rejected
     * @return the RewriteResult with all changes
     * @throws RewriteException on errors
     */
    default RewriteResult previewDirect(
            ProjectSnapshot snapshot,
            BuildContext buildContext,
            org.openrewrite.Recipe recipe,
            Set<Path> scope,
            SnapshotId expectedSnapshot
    ) throws RewriteException {
        throw new UnsupportedOperationException("previewDirect not supported by this engine");
    }

    /** All enabled recipes of the backing registry (for {@code list_recipes}); empty by default. */
    default List<RecipeDefinition> listRecipes() {
        return List.of();
    }

    /** Find a recipe definition by id (for {@code transform_project} parameter validation). */
    default Optional<RecipeDefinition> findRecipe(String recipeId) {
        return Optional.empty();
    }
}
