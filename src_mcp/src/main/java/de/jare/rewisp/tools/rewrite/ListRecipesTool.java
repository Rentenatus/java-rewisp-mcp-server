/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.rewrite;

import java.util.List;
import java.util.Map;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.lite.LiteRecipeCatalog;
import de.jare.rewisp.rewrite.RecipeDefinition;
import de.jare.rewisp.tools.base.BaseReadTool;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * The {@code ListRecipesTool} — lists the REWRITE-Lite recipe catalog.
 * Read-only, no project needed; the result is the catalog for {@code transform_project}.
 *
 * @author Janusch Rentenatus
 */
public class ListRecipesTool extends BaseReadTool {

    public ListRecipesTool(ProjectManager manager, de.jare.rewisp.rewrite.RewriteEngine engine) {
        super(manager); // engine wird nicht mehr benoetigt — der Katalog liegt in LiteRecipeCatalog
    }

    @Override protected String toolName() { return "list_recipes"; }
    @Override protected String toolDescription() {
        return "[jsonCasted Lite Parser] Lists the lite recipe catalog (id, display name, description, risk, "
                + "allowedParameters). Use transform_project with one of these ids (plus parameters) "
                + "to run a recipe project-wide; external declarative YAML recipes are no longer supported. "
                + "Read-only.";
    }
    @Override protected Map<String, Object> toolProperties() { return Map.of(); }
    @Override protected List<String> toolRequired() { return List.of(); }

    @Override
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) {
        List<RecipeDefinition> recipes = LiteRecipeCatalog.asRecipeDefinitions();
        StringBuilder sb = new StringBuilder("# Recipes (jsonCasted Lite Parser catalog)\n\n");
        sb.append("**Total:** ").append(recipes.size()).append(" recipe(s). ");
        sb.append("Run one project-wide with `transform_project` (dryRun defaults to true).\n\n");
        for (RecipeDefinition def : recipes) {
            sb.append("## `").append(def.id()).append("` — ").append(def.displayName()).append('\n');
            sb.append("- **Description:** ").append(def.description()).append('\n');
            sb.append("- **Risk:** ").append(def.risk())
              .append(def.mayChangeBuildFiles() ? " · may change build files" : "")
              .append(def.requiresFullProject() ? " · requires full project" : "").append('\n');
            sb.append("- **allowedParameters:** ")
              .append(def.allowedParameters().isEmpty() ? "—" : String.join(", ", def.allowedParameters()))
              .append('\n');
            if (def.allowedParameters().contains("scope")) {
                sb.append("- **scope:** required mode string — `class` | `method` | `field`. "
                        + "Without it the recipe silently matches nothing.\n");
            }
            if (def.allowedParameters().contains("pattern")) {
                sb.append("- **pattern:** optional signature pattern (MethodMatcher-like, e.g. "
                        + "`com.foo.Bar#baz(..)` or `com.foo.*.*(int, ..)`); "
                        + "limits the recipe to matching declarations.\n");
            }
            sb.append("- **Impl:** `").append(def.recipeClass()).append("` (lite)\n\n");
        }
        return ok(sb);
    }
}
