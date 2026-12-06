/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.project;

import java.util.List;
import java.util.Map;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.tools.base.BaseProjectTool;
import de.jare.rewisp.tools.base.ToolCallGuard;

/**
 * {@code typecheck_project}: standalone typecheck of the effective Rewrite state against the
 * project classpath (BUGS N47) — distinguishes "parses cleanly" from "compiles cleanly".
 * Read-only: builds a throwaway Spoon model, writes nothing.
 *
 * @author Janusch Rentenatus
 */
public class TypecheckProjectTool extends BaseProjectTool {

    public TypecheckProjectTool(ProjectManager manager) {
        super(manager);
    }

    @Override protected String toolName() { return "typecheck_project"; }

    @Override protected String toolDescription() {
        return "[PROJECT] Typechecks the effective Rewrite state of a project against its build classpath "
                + "(full Spoon build — the same check the edit tools run before writing). Read tools only "
                + "parse the AST; this tool reports real compile errors (file, line, symbol). "
                + "On RAW projects without a classpath only a parse-level check is possible (typechecked=false). Read-only.";
    }

    @Override protected Map<String, Object> toolProperties() {
        return propsWithDescription("name", "string", "Project name or alias");
    }

    @Override protected List<String> toolRequired() { return req("name"); }

    @Override
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) {
        String name = arg(request, "name");
        var r = driver.typecheckProject(name);
        ToolCallGuard.noteProject(r.project());

        StringBuilder sb = new StringBuilder();
        sb.append("# Typecheck: `").append(r.project()).append("`\n\n");
        sb.append("- **Files checked:** ").append(r.filesChecked()).append("\n");
        sb.append("- **Typechecked:** ").append(r.typechecked()
                ? "✅ full (with project classpath)" : "⚠️ parse-only (no classpath)").append("\n");
        if (r.note() != null && !r.note().isBlank()) {
            sb.append("- **Note:** ").append(r.note()).append("\n");
        }
        if (r.problems().isEmpty()) {
            sb.append("\n✅ **No compile problems.**\n");
        } else {
            sb.append("\n❌ **").append(r.problems().size()).append(" problem(s):**\n\n```\n")
                    .append(String.join("\n", r.problems())).append("\n```\n");
        }
        return ok(sb);
    }
}
