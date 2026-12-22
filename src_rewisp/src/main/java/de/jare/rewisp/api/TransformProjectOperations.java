/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.RewispDriver.EditResult;
import de.jare.rewisp.api.RewispDriver.TransformRequest;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.lite.LiteRecipeCatalog;
import de.jare.rewisp.lite.LiteSignatureMatcher;
import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.rewrite.RewriteEngine;
import de.jare.rewisp.rewrite.RewrittenFile;
import de.jare.rewisp.rewrite.RewriteResult;
import de.jare.rewisp.snapshot.ContentHasher;
import de.jare.rewisp.util.PathUtils;

import static de.jare.rewisp.api.EditSupport.ctx;

/**
 * {@code transform_project}: runs one recipe of the REWRITE-Lite catalog
 * ({@link LiteRecipeCatalog}) over the whole project (or a {@code scopeFiles} subset).
 *
 * <p>Hard cutover: external declarative OpenRewrite YAML ({@code recipeYaml}/{@code recipeFile})
 * is no longer supported in the edit layer — recipes run on the lite parse model via
 * {@link LiteTransformRunner}. Use {@code recipeId} + {@code parameters} (see
 * {@code list_recipes}); an optional {@code pattern} (MethodMatcher-like signature pattern,
 * see {@link LiteSignatureMatcher}) lets member recipes hit multiple targets.</p>
 *
 * @author Janusch Rentenatus
 */
final class TransformProjectOperations {

    private TransformProjectOperations() {
    }

    static EditResult transform(ProjectManager manager, EditManager editManager, RewriteEngine engine,
            EditPipeline pipeline, ProjectEntry entry, TransformRequest request) throws IOException {
        EditPipeline.requireEditable(entry);

        Map<String, String> params = request.parameters() != null ? request.parameters() : Map.of();
        Set<Path> scope = resolveScope(entry, request.scopeFiles());
        Map<String, Object> errorContext = ctx("tool", "transform_project", "recipeId", request.recipeId());

        if ((request.recipeYaml() != null && !request.recipeYaml().isBlank())
                || (request.recipeFile() != null && !request.recipeFile().isBlank())) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "External declarative OpenRewrite YAML (recipeYaml/recipeFile) is no longer supported: "
                            + "the edit layer runs on the jsonCasted Lite Parser (hard cutover, no OpenRewrite fallback). "
                            + "Use a recipeId from list_recipes plus parameters instead.",
                    errorContext);
        }
        String recipeId = request.recipeId();
        if (recipeId == null || recipeId.isBlank()) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "recipeId is required (recipeYaml/recipeFile are no longer supported — see list_recipes).",
                    errorContext);
        }
        LiteRecipeCatalog.LiteRecipeDef def = LiteRecipeCatalog.find(recipeId)
                .orElseThrow(() -> new RewispException(ErrorType.INVALID_PARAMS,
                        "Recipe not found in the lite catalog: " + recipeId + " (see list_recipes for the ids).",
                        errorContext));
        // unknown parameters fail hard (not silently ignored)
        Set<String> unknown = new LinkedHashSet<>(params.keySet());
        unknown.removeAll(def.allowedParameters());
        if (!unknown.isEmpty()) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Unknown parameter(s) for recipe '" + recipeId + "': " + unknown
                            + ". Allowed: " + def.allowedParameters(), errorContext);
        }
        LiteSignatureMatcher.validate(params.get("pattern"), errorContext);
        // member recipes need an explicit scope mode — without it they would silently match nothing
        if (def.allowedParameters().contains("scope") && !params.containsKey("scope")) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Recipe '" + recipeId + "' requires the parameter 'scope' "
                            + "(mode string: class|method|field, e.g. scope=method). "
                            + "Without it the recipe silently matches nothing.", errorContext);
        }

        LiteTransformRunner.RunOutcome outcome =
                LiteTransformRunner.run(manager, entry, editManager, recipeId, params, scope);
        if (outcome.writes().isEmpty()) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "The recipe '" + recipeId + "' produced no changes"
                            + (scope.isEmpty() ? " (whole project)" : " on " + scope.size() + " scoped file(s)")
                            + (params.isEmpty() ? " with no parameters." : " with parameters " + params + "."),
                    errorContext);
        }

        Map<Path, RewrittenFile> changed = new LinkedHashMap<>();
        ContentHasher hasher = new ContentHasher();
        for (Map.Entry<Path, String> e : outcome.writes().entrySet()) {
            changed.put(e.getKey(), new RewrittenFile(e.getValue(), hasher.sha256(e.getValue()), "MODIFY"));
        }
        RewriteResult previewResult = new RewriteResult(changed, outcome.deletes(), Set.of(), List.of());
        EditSupport.requireCompiles(pipeline, entry, previewResult, Map.of(), EditSupport.DEFAULT_COMPILE_HINT);

        if (request.dryRun()) {
            return new EditResult(entry.name(), previewResult, null, true,
                    entry.modulesDetected(), entry.modulesLoaded(), List.of());
        }
        entry = pipeline.writeAll(entry, editManager, outcome.writes());
        for (Path del : outcome.deletes()) {
            editManager.deleteFile(del);
        }
        editManager.logEdit("transform_project (lite): " + recipeId + " [" + outcome.writes().size() + " file(s)]");
        manager.markDirty(entry.name());
        return new EditResult(entry.name(), previewResult, null, false,
                entry.modulesDetected(), entry.modulesLoaded(), List.of());
    }

    /**
     * Scope as relative paths; each entry must resolve inside the project (containment).
     * Empty list = whole project.
     */
    private static Set<Path> resolveScope(ProjectEntry entry, List<String> scopeFiles) {
        if (scopeFiles == null || scopeFiles.isEmpty()) {
            return Set.of();
        }
        Set<Path> scope = new LinkedHashSet<>();
        for (String s : scopeFiles) {
            if (s == null || s.isBlank()) {
                continue;
            }
            Path p = Path.of(s);
            if (p.isAbsolute()) {
                throw new RewispException(ErrorType.SECURITY_ERROR,
                        "scopeFiles entries must be relative to the project root: " + s, Map.of());
            }
            Path resolved = PathUtils.resolveReal(entry.originalProjectDir(), p);
            if (!EditSupport.isInsideProject(entry, resolved)) {
                throw new RewispException(ErrorType.SECURITY_ERROR,
                        "scopeFiles entry outside the project rejected: " + s, Map.of());
            }
            scope.add(PathUtils.relativizeFromRoot(entry.originalProjectDir(), resolved));
        }
        return scope;
    }
}
