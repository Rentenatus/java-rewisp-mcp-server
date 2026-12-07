/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.openrewrite.Recipe;
import org.openrewrite.config.YamlResourceLoader;
import org.openrewrite.java.MethodMatcher;

import de.jare.rewisp.api.RewispDriver.EditResult;
import de.jare.rewisp.api.RewispDriver.TransformRequest;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.rewrite.RecipeDefinition;
import de.jare.rewisp.rewrite.RewriteEngine;
import de.jare.rewisp.util.PathUtils;

import static de.jare.rewisp.api.EditSupport.ctx;

/**
 * {@code transform_project}: runs one recipe over the whole project (or a {@code scopeFiles}
 * subset) instead of a single target element. Two recipe sources:
 *
 * <ul>
 *   <li>{@code recipeId} + {@code parameters} — a recipe registered in application.yaml
 *       (unknown parameter names are rejected hard, unlike the silent ignore in
 *       {@code OpenRewriteEngineImpl#instantiateRecipe}, DR:L-19/N96);</li>
 *   <li>{@code recipeYaml} (inline) or {@code recipeFile} — a declarative OpenRewrite YAML,
 *       resolved against the <em>server classpath only</em> (pinned ClassLoader), so project-supplied
 *       YAML can never load project classes. {@code recipeFile} is restricted to the project
 *       directory or {@code ~/.rewisp/recipes} (SECURITY_ERROR otherwise, N70 mindset).</li>
 * </ul>
 *
 * <p>The run goes through the standard {@link EditPipeline}: snapshot refresh, D2 compile check,
 * containment-checked writes, dry run by default at the tool level.</p>
 *
 * @author Janusch Rentenatus
 */
final class TransformProjectOperations {

    /** Directory for user-supplied recipe YAML below the rewisp home. */
    private static final String RECIPES_DIR = ".rewisp" + java.io.File.separator + "recipes";

    /**
     * Built-in recipes of the server classpath (all OpenRewrite recipes + rewisp recipes), cached once.
     * Declarative YAML recipes resolve their {@code recipeList} children against this map — so
     * external YAML can only reference server-side classes, never project code.
     */
    private static volatile Map<String, Recipe> builtinRecipes;

    private TransformProjectOperations() {
    }

    static EditResult transform(EditManager editManager, RewriteEngine engine, EditPipeline pipeline,
            ProjectEntry entry, TransformRequest request) throws IOException {
        EditPipeline.requireEditable(entry);
        EditSupport.requireEngine(engine, "transform_project", ctx("tool", "transform_project"));

        Map<String, String> params = request.parameters() != null ? request.parameters() : Map.of();
        Set<Path> scope = resolveScope(entry, request.scopeFiles());
        Map<String, Object> errorContext = ctx("tool", "transform_project", "recipeId", request.recipeId());

        RewriteEdit edit;
        if (request.recipeYaml() != null && !request.recipeYaml().isBlank()
                || request.recipeFile() != null && !request.recipeFile().isBlank()) {
            Recipe recipe = loadExternalRecipe(entry, request);
            String recipeLabel = request.recipeName() != null ? request.recipeName() : recipe.getName();
            int childCount = recipe.getRecipeList() != null ? recipe.getRecipeList().size() : 0;
            edit = new RewriteEdit("external-yaml", Map.of(), scope, true, true, errorContext,
                    "The external recipe '" + recipeLabel + "' produced no changes"
                            + (scope.isEmpty() ? " (whole project)" : " on " + scope.size() + " scoped file(s)")
                            + ".",
                    "Recipe resolved with " + childCount + " recipeList entr"
                            + (childCount == 1 ? "y" : "ies")
                            + "; check the recipe body (preconditions, matchers), the scopeFiles, and the target file types.",
                    "transform_project [external recipe: " + recipeLabel + "]")
                    .withExternalRecipe(recipe);
        } else {
            String recipeId = request.recipeId();
            if (recipeId == null || recipeId.isBlank()) {
                throw new RewispException(ErrorType.INVALID_PARAMS,
                        "Either recipeId or recipeYaml/recipeFile is required.", errorContext);
            }
            RecipeDefinition def = engine.findRecipe(recipeId)
                    .filter(RecipeDefinition::enabled)
                    .orElseThrow(() -> new RewispException(ErrorType.INVALID_PARAMS,
                            "Recipe not found or not enabled: " + recipeId
                                    + " (see list_recipes for the available ids).", errorContext));
            // N96 lesson: unknown parameters must fail hard here, not be silently ignored
            Set<String> unknown = new LinkedHashSet<>(params.keySet());
            unknown.removeAll(def.allowedParameters());
            if (!unknown.isEmpty()) {
                throw new RewispException(ErrorType.INVALID_PARAMS,
                        "Unknown parameter(s) for recipe '" + recipeId + "': " + unknown
                                + ". Allowed: " + def.allowedParameters(), errorContext);
            }
            validatePatternParam(params.get("pattern"), errorContext);
            // scope is an undocumented mode string for member recipes — without it they match
            // nothing silently, so require it explicitly when the recipe allows it
            if (def.allowedParameters().contains("scope") && !params.containsKey("scope")) {
                throw new RewispException(ErrorType.INVALID_PARAMS,
                        "Recipe '" + recipeId + "' requires the parameter 'scope' "
                                + "(mode string: class|method|field, e.g. scope=method). "
                                + "Without it the recipe silently matches nothing.", errorContext);
            }
            edit = new RewriteEdit(recipeId, params, scope, true, true, errorContext,
                    "The recipe '" + recipeId + "' produced no changes"
                            + (scope.isEmpty() ? " (whole project)" : " on " + scope.size() + " scoped file(s)")
                            + (params.isEmpty() ? " with no parameters." : " with parameters " + params + "."),
                    "Check the parameters (see list_recipes for allowedParameters), the 'pattern' "
                            + "(MethodMatcher syntax), and the scopeFiles.",
                    "transform_project: " + recipeId + " [OpenRewrite]");
        }

        return EditSupport.apply(pipeline, editManager, engine, entry, edit, request.dryRun(),
                EditSupport.DEFAULT_COMPILE_HINT, List.of());
    }

    /**
     * Validates the optional {@code pattern} parameter (OpenRewrite MethodMatcher syntax) early,
     * so a typo fails with INVALID_PARAMS instead of a silent no-match run.
     */
    static void validatePatternParam(String pattern, Map<String, Object> errorContext) {
        if (pattern == null || pattern.isBlank()) {
            return;
        }
        try {
            new MethodMatcher(pattern);
        } catch (RuntimeException e) {
            Map<String, Object> ctx = new LinkedHashMap<>(errorContext);
            ctx.put("pattern", pattern);
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Invalid method pattern '" + pattern + "': " + e.getMessage(), ctx);
        }
    }

    /**
     * Scope as relative paths; each entry must resolve inside the project (containment, N67).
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

    /**
     * Loads a declarative OpenRewrite YAML recipe. The {@link ClassLoader} is pinned to the server
     * classpath: a project-supplied YAML can only instantiate recipe classes that ship with the
     * server (built-in OpenRewrite recipes + rewisp recipes), never project code.
     */
    private static Recipe loadExternalRecipe(ProjectEntry entry, TransformRequest request) {
        String yaml = request.recipeYaml();
        if (yaml == null || yaml.isBlank()) {
            Path file = Path.of(request.recipeFile());
            if (!isAllowedRecipeFile(entry, file)) {
                throw new RewispException(ErrorType.SECURITY_ERROR,
                        "recipeFile is only allowed inside the project directory or under "
                                + Path.of(System.getProperty("user.home"), RECIPES_DIR) + ": " + file,
                        Map.of());
            }
            try {
                yaml = Files.readString(file, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new RewispException(ErrorType.INVALID_PARAMS,
                        "Could not read recipeFile: " + e.getMessage(), Map.of("recipeFile", file.toString()));
            }
        }
        // Hard-fail on recipeList/preconditions names that resolve to nothing: OpenRewrite drops
        // them silently during load/initialize, which turns a typo (or a recipe class removed in
        // the current OR version, e.g. org.openrewrite.java.ChangeLiteral since 8.90.x) into a
        // silent zero-change run.
        List<String> unresolved = unresolvedRecipeNames(yaml);
        if (!unresolved.isEmpty()) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Unknown recipe(s) in recipeList/preconditions: " + unresolved
                            + ". Not resolvable on the server classpath (OpenRewrite + rewisp recipes). "
                            + "Note: some recipe classes were removed in newer OpenRewrite versions "
                            + "(e.g. org.openrewrite.java.ChangeLiteral is only a visitor since 8.90.x — "
                            + "use org.openrewrite.java.ReplaceStringLiteralValue instead). "
                            + "See list_recipes / the OpenRewrite docs for available names.",
                    Map.of("unresolved", unresolved));
        }
        try (InputStream in = new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8))) {
            YamlResourceLoader loader = new YamlResourceLoader(in, URI.create("mem:///rewisp-external.yml"),
                    new Properties(), TransformProjectOperations.class.getClassLoader());
            Recipe recipe;
            String recipeName = request.recipeName();
            if (recipeName != null && !recipeName.isBlank()) {
                recipe = loader.loadRecipe(recipeName);
            } else {
                Collection<Recipe> recipes = new ArrayList<>(loader.listRecipes());
                if (recipes.size() == 1) {
                    recipe = recipes.iterator().next();
                } else if (recipes.isEmpty()) {
                    throw new RewispException(ErrorType.INVALID_PARAMS,
                            "The recipe YAML defines no recipe (expected a 'recipeList').", Map.of());
                } else {
                    List<String> names = recipes.stream().map(Recipe::getName).sorted().toList();
                    throw new RewispException(ErrorType.INVALID_PARAMS,
                            "The recipe YAML defines " + recipes.size() + " recipes; specify recipeName. Available: "
                                    + names, Map.of());
                }
            }
            initializeDeclarative(recipe);
            // Recipe-Validierung (z.B. fehlendes newBody bei ReplaceMethodBodyRecipe — 'body' ist
            // kein Alias) hart als INVALID_PARAMS, statt silent mit geleertem Body zu laufen
            List<String> failures = recipe.validateAll().stream()
                    .filter(org.openrewrite.Validated::isInvalid)
                    .flatMap(v -> v.failures().stream())
                    .map(f -> (f.getProperty() != null ? f.getProperty() + ": " : "") + f.getMessage())
                    .toList();
            if (!failures.isEmpty()) {
                throw new RewispException(ErrorType.INVALID_PARAMS,
                        "Recipe validation failed for '" + recipe.getName() + "': " + failures,
                        Map.of("recipe", recipe.getName()));
            }
            return recipe;
        } catch (RewispException e) {
            throw e;
        } catch (Exception e) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Could not load the recipe YAML: " + e.getMessage(), Map.of());
        }
    }

    /**
     * Declarative recipes from YAML hold their recipeList as uninitialized names; resolve them
     * against the server classpath (cached). Without this step the recipe would run as a no-op.
     * Unresolvable recipeList names are a hard INVALID_PARAMS error: OpenRewrite silently drops
     * them during initialize(), which would turn a typo (or a recipe class removed in the current
     * OpenRewrite version, e.g. org.openrewrite.java.ChangeLiteral since 8.90.x) into a silent
     * zero-change run.
     */
    private static void initializeDeclarative(Recipe recipe) {
        if (recipe instanceof org.openrewrite.config.DeclarativeRecipe declarative) {
            Map<String, Recipe> builtin = builtinRecipes();
            List<String> unresolved = new ArrayList<>();
            declarative.initialize(name -> {
                Recipe r = builtin.get(name);
                if (r == null) {
                    r = loadRecipeClass(name);
                }
                if (r == null) {
                    unresolved.add(name);
                }
                return r;
            });
            if (!unresolved.isEmpty()) {
                throw new RewispException(ErrorType.INVALID_PARAMS,
                        "Unknown recipe(s) in recipeList: " + unresolved
                                + ". Not resolvable on the server classpath (OpenRewrite + rewisp recipes). "
                                + "Note: some recipe classes were removed in newer OpenRewrite versions "
                                + "(e.g. org.openrewrite.java.ChangeLiteral is only a visitor since 8.90.x — "
                                + "use org.openrewrite.java.ReplaceStringLiteralValue instead). "
                                + "See list_recipes / the OpenRewrite docs for available names.",
                        Map.of("unresolved", unresolved));
            }
        }
    }

    /**
     * All recipe names referenced in {@code recipeList} / {@code preconditions} of a declarative
     * YAML (including nested declarative recipes) that resolve to no server-side Recipe.
     */
    private static List<String> unresolvedRecipeNames(String yaml) {
        Object root;
        try {
            root = new org.yaml.snakeyaml.Yaml().load(yaml);
        } catch (RuntimeException e) {
            return List.of(); // parse error is reported by the YamlResourceLoader below
        }
        Map<String, Recipe> builtin = builtinRecipes();
        List<String> unresolved = new ArrayList<>();
        collectUnresolved(root, builtin, unresolved);
        return unresolved;
    }

    private static void collectUnresolved(Object node, Map<String, Recipe> builtin, List<String> unresolved) {
        if (node instanceof Map<?, ?> map) {
            for (String key : List.of("recipeList", "preconditions")) {
                if (map.get(key) instanceof List<?> list) {
                    for (Object e : list) {
                        if (e instanceof String name) {
                            checkRecipeName(name, builtin, unresolved);
                        } else if (e instanceof Map<?, ?> m) {
                            for (Object k : m.keySet()) {
                                if (k instanceof String name) {
                                    checkRecipeName(name, builtin, unresolved);
                                }
                            }
                        }
                    }
                }
            }
            for (Object v : map.values()) {
                if (v instanceof Map || v instanceof List) {
                    collectUnresolved(v, builtin, unresolved);
                }
            }
        } else if (node instanceof List<?> list) {
            for (Object e : list) {
                collectUnresolved(e, builtin, unresolved);
            }
        }
    }

    private static void checkRecipeName(String name, Map<String, Recipe> builtin, List<String> unresolved) {
        if (builtin.containsKey(name) || loadRecipeClass(name) != null) {
            return;
        }
        if (!unresolved.contains(name)) {
            unresolved.add(name);
        }
    }

    /** Fallback for Recipe classes the classpath scan missed; null when not a no-arg Recipe class. */
    private static Recipe loadRecipeClass(String className) {
        try {
            Class<?> c = Class.forName(className, false, TransformProjectOperations.class.getClassLoader());
            if (Recipe.class.isAssignableFrom(c)) {
                return (Recipe) c.getDeclaredConstructor().newInstance();
            }
        } catch (Throwable ignored) {
            // not a loadable no-arg Recipe class
        }
        return null;
    }

    private static Map<String, Recipe> builtinRecipes() {
        Map<String, Recipe> m = builtinRecipes;
        if (m == null) {
            synchronized (TransformProjectOperations.class) {
                if (builtinRecipes == null) {
                    Map<String, Recipe> map = new java.util.HashMap<>();
                    for (Recipe r : org.openrewrite.config.Environment.builder()
                            .scanRuntimeClasspath().build().listRecipes()) {
                        map.put(r.getName(), r);
                    }
                    builtinRecipes = map;
                }
                m = builtinRecipes;
            }
        }
        return m;
    }

    private static boolean isAllowedRecipeFile(ProjectEntry entry, Path file) {
        Path canonical = PathUtils.canonical(file);
        Path recipesHome = PathUtils.canonical(
                Path.of(System.getProperty("user.home"), RECIPES_DIR));
        if (canonical.startsWith(recipesHome)) {
            return true;
        }
        return EditSupport.isInsideProject(entry, canonical);
    }
}
