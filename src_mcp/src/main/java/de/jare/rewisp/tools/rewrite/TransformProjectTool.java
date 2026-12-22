/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.rewrite;

import java.util.List;
import java.util.Map;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.DefaultRewispDriver;
import de.jare.rewisp.api.RewispDriver;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.rewrite.RewriteEngine;
import de.jare.rewisp.tools.base.BaseEditTool;
import de.jare.rewisp.tools.base.ToolCallGuard;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * The {@code TransformProjectTool} — runs one OpenRewrite recipe over the whole project
 * (or a {@code scopeFiles} subset) instead of a single target element: the "transformer" for
 * bulk mechanical refactorings (e.g. a signature change across ~20 methods in ONE call).
 *
 * <p>Two recipe sources: a registered {@code recipeId} with {@code parameters} (see
 * {@code list_recipes}; unknown parameters are rejected), or an external declarative
 * {@code recipeYaml} / {@code recipeFile} resolved against the server classpath only.
 * {@code dryRun} defaults to {@code true} — bulk edits should be reviewed as a diff first.
 * Edits are applied via OpenRewrite with lossless printing: untouched code keeps its exact
 * formatting (no whole-file reformat).</p>
 *
 * @author Janusch Rentenatus
 */
public class TransformProjectTool extends BaseEditTool {

    public TransformProjectTool(ProjectManager manager, EditManager editManager, RewriteEngine rewriteEngine) {
        super(manager);
        this.driver = new DefaultRewispDriver(manager, editManager, rewriteEngine);
    }

    @Override protected String toolName() { return "transform_project"; }
    @Override protected String toolDescription() {
        return "[jsonCasted Lite Parser] Runs one recipe of the lite catalog project-wide (or limited to scopeFiles) and returns "
                + "the diff — the transformer for bulk mechanical refactorings that would otherwise need "
                + "many single edits. Either recipeId + parameters (see list_recipes; unknown parameters "
                + "are rejected) or an external declarative recipeYaml / recipeFile (resolved against the "
                + "server classpath only; recipeFile only inside the project or ~/.rewisp/recipes). "
                + "Optional 'pattern' parameter (MethodMatcher-like signature syntax, e.g. "
                + "'com.foo.Bar#write(..)') lets one recipe hit N matching methods. "
                + "dryRun defaults to TRUE: nothing is written until you confirm. "
                + "Applied via the jsonCasted Lite Parser (byte-exact splices — files are never re-formatted); "
                + "Spoon is not involved in edits.";
    }
    @Override protected Map<String, Object> toolProperties() {
        return Map.of(
            "name", Map.of("type", "string", "description", "Project name or alias"),
            "recipeId", Map.of("type", "string", "description",
                "Id of a registered recipe (see list_recipes), e.g. 'replace-method-body'. "
                + "Alternative to recipeYaml/recipeFile."),
            "parameters", Map.of("type", "object", "description",
                "Recipe parameters as a string map, e.g. {\"className\": \"p.A\", \"pattern\": \"p.A#write(..)\", "
                + "\"newBody\": \"...\"}. Keys must be in the recipe's allowedParameters."),
            "recipeYaml", Map.of("type", "string", "description",
                "Inline declarative YAML recipe (legacy rewrite.yml format). Not supported by the lite catalog — use recipeId + parameters instead. "
                + "Resolved against the server classpath only. Alternative to recipeId."),
            "recipeFile", Map.of("type", "string", "description",
                "Path to a declarative YAML recipe — only inside the project directory or under "
                + "~/.rewisp/recipes (otherwise SECURITY_ERROR). Alternative to recipeId/recipeYaml."),
            "recipeName", Map.of("type", "string", "description",
                "When the YAML defines several recipes, the name of the one to run."),
            "scopeFiles", Map.of("type", "array", "description",
                "Optional: limit the run to these files (relative to the project root). Default: whole project."),
            "dryRun", Map.of("type", "boolean", "description",
                "If true (DEFAULT), only preview the diff - no files are written")
        );
    }
    @Override protected List<String> toolRequired() { return req("name"); }

    @Override
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) throws Exception {
        String name = arg(request, "name");
        // dryRun defaults to TRUE for bulk transforms (a typo must not write)
        String dryRunArg = arg(request, "dryRun");
        boolean dryRun = (dryRunArg == null || dryRunArg.isBlank()) ? true : toBoolean(dryRunArg);

        var result = driver.transformProject(new RewispDriver.TransformRequest(
                name,
                arg(request, "recipeId"),
                stringMapArg(request, "parameters"),
                arg(request, "recipeYaml"),
                arg(request, "recipeFile"),
                arg(request, "recipeName"),
                dryRun,
                stringListArg(request, "scopeFiles")));
        ToolCallGuard.noteProject(result.project());
        if (result.dryRun()) {
            return dryRunResult(result.preview(), result.dryRunSnapshot());
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Transform applied [lite]: ").append(result.changedFiles()).append(" file(s) changed");
        if (!result.preview().deletedFiles().isEmpty()) {
            sb.append(", ").append(result.preview().deletedFiles().size()).append(" deleted");
        }
        if (!result.preview().createdFiles().isEmpty()) {
            sb.append(", ").append(result.preview().createdFiles().size()).append(" created");
        }
        sb.append("\n");
        sb.append(formatMultiModuleWarning(result.modulesDetected(), result.modulesLoaded()));
        sb.append(formatDiagnostics(result.preview()));
        return ok(sb);
    }
}
