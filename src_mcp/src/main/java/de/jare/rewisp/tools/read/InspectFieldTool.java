/*
 * MIT License
 *
 * Copyright (c) 2026 Alejandro Ferreira
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package de.jare.rewisp.tools.read;

import de.jare.rewisp.tools.base.BaseReadTool;
import de.jare.rewisp.tools.base.ToolCallGuard;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import de.jare.rewisp.ProjectManager;

import java.util.List;
import java.util.Map;


/**
 * The {@code InspectFieldTool} class.
 *
 * @author Alejandro Ferreira
 * @author Janusch Rentenatus
 */
/**
 * SPOON-based tool: Read-only analysis tool.
 * Extends BaseReadTool to ensure no filesystem access (3-layer architecture compliance).
 */
public class InspectFieldTool extends BaseReadTool {

/**
 * Constructs the {@code InspectFieldTool} with the given project manager.
 */
    public InspectFieldTool(ProjectManager manager) {
        super(manager);
    }

/**
 * Returns the name of this tool.
 */
    @Override protected String toolName() { return "inspect_field"; }
/**
 * Returns the description of this tool.
 */
    @Override protected String toolDescription() { return "[SPOON] Deep-dives into a specific field's declaration including type, modifiers, annotations, and initializer."; }
/**
 * Returns the input schema properties for this tool.
 */
    @Override protected Map<String, Object> toolProperties() {
        return Map.of(
            "name", Map.of("type", "string", "description", "Project name or alias"),
            "className", Map.of("type", "string", "description", "Fully qualified class name"),
            "fieldName", Map.of("type", "string", "description", "Field name"),
            "withJavadoc", Map.of("type", "boolean", "description", "If true (default), includes the Javadoc comment in the output")
        );
    }
/**
 * Returns the list of required argument keys for this tool.
 */
    @Override protected List<String> toolRequired() { return req("name", "className", "fieldName"); }

/**
 * Handles the {@code inspect_field} tool invocation and returns the result.
 */
    @Override
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) {
        String name = arg(request, "name");
        String className = arg(request, "className");
        String fieldName = arg(request, "fieldName");
        Boolean wj = request.arguments().get("withJavadoc") == null ? null : toBoolean(request.arguments().get("withJavadoc"));
        boolean withJavadoc = (wj == null) || wj;
        var field = driver.inspectField(name, className, fieldName, withJavadoc);
        ToolCallGuard.noteProject(field.project());

        StringBuilder sb = new StringBuilder();
        sb.append("# Field: `").append(fieldName).append("` in `").append(className).append("`\n\n");
        sb.append("> ℹ️ **Checks:** parsed (Spoon AST) — not typechecked. Run `typecheck_project` for compile errors against the project classpath.\n\n");

        if (withJavadoc && field.javadoc() != null) {
            sb.append("## Javadoc\n\n");
            sb.append("```\n");
            sb.append(field.javadoc());
            sb.append("\n```\n\n");
        }
        sb.append("| Property | Value |\n");
        sb.append("|----------|-------|\n");
        sb.append("| **Type** | `").append(field.type()).append("` |\n");
        sb.append("| **Visibility** | `").append(field.visibility()).append("` |\n");
        if (field.isStatic()) sb.append("| **Static** | ✅ |\n");
        if (field.isFinal()) sb.append("| **Final** | ✅ |\n");
        if (field.isTransient()) sb.append("| **Transient** | ✅ |\n");
        if (field.isVolatile()) sb.append("| **Volatile** | ✅ |\n");

        if (field.initializer() != null) {
            sb.append("| **Initializer** | `").append(field.initializer()).append("` |\n");
        }

        if (!field.annotations().isEmpty()) {
            sb.append("\n## Annotations\n\n");
            for (var ann : field.annotations()) {
                sb.append("- `").append(ann).append("`\n");
            }
        }

        return ok(sb);
    }}
