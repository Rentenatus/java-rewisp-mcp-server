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

package de.jare.rewisp.tools.project;

import de.jare.rewisp.tools.base.McpTool;
import de.jare.rewisp.tools.base.ToolCallGuard;

import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.spec.McpSchema;

import de.jare.rewisp.ProjectManager;

import java.time.Instant;
import java.util.Map;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The {@code LoadJavaProjectTool} class.
 *
 * @author Alejandro Ferreira
 */
public class LoadJavaProjectTool implements McpTool {

    private final de.jare.rewisp.api.RewispDriver driver;
    private final ProjectManager manager;
    private static final Logger LOG = LoggerFactory.getLogger(LoadJavaProjectTool.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

/**
 * Constructs the tool with the given project manager.
 */
    public LoadJavaProjectTool(ProjectManager manager) {
        this.manager = manager;
        this.driver = new de.jare.rewisp.api.DefaultRewispDriver(manager);
    }

/**
 * Extracts a string argument from the request.
 */
    private String arg(McpSchema.CallToolRequest request, String key) {
        return (String) request.arguments().get(key);
    }

/**
 * Extracts a boolean argument from the request.
 */
    private Boolean boolArg(McpSchema.CallToolRequest request, String key) {
        Object v = request.arguments().get(key);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return null;
    }

/**
 * Builds the {@code load_java_project} tool specification.
 */
    @Override
    public McpServerFeatures.SyncToolSpecification build() {
        McpSchema.Tool toolDef = McpSchema.Tool.builder("load_java_project")
                .description("[PROJECT] Loads a Java project for analysis. Accepts a Git URL, local path, file:// URI, or archive (.zip/.tar.gz). "
                        + "For Maven/Gradle projects the compile classpath is resolved automatically (Maven: help:effective-pom + "
                        + "dependency:build-classpath): dependency JARs are taken from the local Maven repository (~/.m2/repository), "
                        + "offline by default (mvn -o) — start the server with -Dbuild.networkAccess=true to allow downloading missing "
                        + "artifacts. The resolved classpath puts dependency types (imports, supertypes, reference targets) into the "
                        + "Spoon model; use project_refresh_build to re-resolve after pom changes, project_metadata / usage_stats to "
                        + "inspect the build state. JAR sources are always read-only (editable=false).")
                .inputSchema(Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "source", Map.of("type", "string",
                                        "description", "Git URL, local path, file:// URI, or archive path"),
                                "alias", Map.of("type", "string",
                                        "description", "Optional alias for referencing the project"),
                                "expiryDate", Map.of("type", "string",
                                        "description", "Optional ISO-8601 expiry date (e.g. 2026-12-31T23:59:59Z)"),
                                "delombok", Map.of("type", "boolean",
                                        "description", "If true (default) and Lombok is detected, "
                                                + "automatically run delombok to expose Lombok-generated "
                                                + "members in the AST. Set false to load the raw source as-is."),
                                "editable", Map.of("type", "boolean",
                                        "description", "If true (default for local/git/archive), edit tools "
                                                + "are available. JAR sources are always false. Set false "
                                                + "to load in paranoia mode (read-only even on writable filesystem)."),
                                "includeTests", Map.of("type", java.util.List.of("boolean", "string"),
                                        "description", "If true, test source roots are loaded too (Maven "
                                                + "testSourceDirectory/add-test-source, Gradle src/test/java, "
                                                + "RAW test dirs), so edit tools also work on test classes. "
                                                + "Default false. Remembered across reloads of this project. "
                                                + "With \"lenient\", a load that fails only because of the test "
                                                + "sources (e.g. unresolvable test imports) is retried without "
                                                + "test sources and reported as a warning (N118)."),
                                "lenient", Map.of("type", "boolean",
                                        "description", "If true and the load fails with PARSE_ERROR because of "
                                                + "broken source files, the load is retried without those files: "
                                                + "they are excluded from the Spoon model but stay in the text "
                                                + "snapshot (repairable via edit tools), and a warning lists them "
                                                + "(N124). Default false.")
                        ),
                        "required", List.of("source")
                ))
                .build();

        return de.jare.rewisp.tools.base.UsageStats.instrument(new McpServerFeatures.SyncToolSpecification(toolDef, (exchange, request) -> {
            ToolCallGuard.CallTrace trace = ToolCallGuard.begin("load_java_project", request.arguments());
            try {
                String source = arg(request, "source");
                String alias = arg(request, "alias");
                String expiryDateStr = arg(request, "expiryDate");
                Boolean delombokArg = boolArg(request, "delombok");
                boolean autoDelombok = delombokArg == null || delombokArg;
                Boolean editableArg = boolArg(request, "editable");
                // N118: includeTests akzeptiert true/false oder "lenient"
                String includeTestsRaw = arg(request, "includeTests");
                boolean lenientTests = includeTestsRaw != null && includeTestsRaw.trim().equalsIgnoreCase("lenient");
                Boolean includeTestsArg = lenientTests ? Boolean.TRUE : boolArg(request, "includeTests");
                boolean lenient = boolArg(request, "lenient") != null && boolArg(request, "lenient");

                Instant expiryDate = null;
                if (expiryDateStr != null && !expiryDateStr.isBlank()) {
                    try {
                        expiryDate = Instant.parse(expiryDateStr);
                    } catch (Exception e) {
                        McpSchema.CallToolResult err = buildError("INVALID_PARAMS",
                                "invalid expiryDate format. Expected ISO-8601 (e.g. 2026-12-31T23:59:59Z).");
                        ToolCallGuard.end(trace, true, "invalid expiryDate format");
                        return err;
                    }
                }

                LOG.info("Loading Java project: {} (alias={}, delombok={}, editable={})",
                        source, alias, autoDelombok, editableArg);
                var entry = driver.loadProject(new de.jare.rewisp.api.RewispDriver.LoadRequest(
                        source, alias, expiryDate, autoDelombok, editableArg, includeTestsArg, lenientTests, lenient));
                ObjectNode json = MAPPER.createObjectNode();
                json.put("error", false);
                json.put("message", "Java project loaded successfully");
                json.put("name", entry.name());
                json.put("alias", entry.alias());
                json.put("types", entry.types());
                json.put("build", entry.build());
                json.put("delomboked", entry.delomboked());
                json.put("editable", entry.editable());
                if (entry.lombokVersion() != null) {
                    json.put("lombokVersion", entry.lombokVersion());
                }
                if (entry.delomboked()) {
                    json.put("note", "Lombok-generated members are now visible in the AST. "
                            + "If you set delombok=false, getters/setters/equals/etc. are absent from the model.");
                }
                String lenientWarning = manager.lenientTestWarning(entry.name());
                if (lenientWarning == null) {
                    lenientWarning = manager.lenientLoadWarning(entry.name());
                }
                if (lenientWarning != null) {
                    json.put("warning", lenientWarning);
                }
                McpSchema.CallToolResult success = McpSchema.CallToolResult.builder()
                        .addTextContent(MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(json))
                        .isError(false)
                        .build();
                ToolCallGuard.end(trace, false, null);
                return success;
            } catch (de.jare.rewisp.api.RewispException e) {
                LOG.error("Error loading project: [{}] {}", e.code(), e.getMessage());
                McpSchema.CallToolResult err = buildError(e.code(), e.getMessage());
                ToolCallGuard.end(trace, true, e.getMessage());
                return err;
            } catch (Exception e) {
                LOG.error("Unexpected error loading project: {}", e.getMessage(), e);
                McpSchema.CallToolResult err = buildError("INTERNAL_ERROR", e.getMessage());
                ToolCallGuard.end(trace, true, e.getMessage());
                return err;
            }
        }));
    }

/**
 * Builds a JSON error result with the given type and message.
 */
    private McpSchema.CallToolResult buildError(String type, String message) {
        try {
            ObjectNode json = MAPPER.createObjectNode();
            json.put("error", true);
            json.put("isDomainError", true);
            json.put("errorType", type != null ? type : "UNKNOWN");
            json.put("message", message != null ? message : "");
            ToolCallGuard.CallTrace trace = ToolCallGuard.current();
            if (trace != null) {
                json.put("traceId", trace.traceId());
                String logFile = ToolCallGuard.logFile();
                if (logFile != null) json.put("logFile", logFile);
                json.put("logHint", ToolCallGuard.hint(trace.traceId()));
            }
            return McpSchema.CallToolResult.builder()
                    .addTextContent(MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(json))
                    .isError(true)
                    .build();
        } catch (Exception e) {
            return McpSchema.CallToolResult.builder()
                    .addTextContent("Domain error [" + type + "]: " + message)
                    .isError(true)
                    .build();
        }
    }
}
