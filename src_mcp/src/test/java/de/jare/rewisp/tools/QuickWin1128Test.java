/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.tools.base.BaseTool;
import de.jare.rewisp.tools.project.CheckProjectDirtyTool;
import de.jare.rewisp.tools.read.SearchSourceTool;

/**
 * N52/N53 (live session 2026-11-28): {@code check_project_dirty} without {@code name} defaults
 * to the single loaded project; {@code search_source} accepts a {@code queries} array
 * (several literal terms, merged results).
 *
 * @author Janusch Rentenatus
 */
class QuickWin1128Test {

    @TempDir
    Path tempDir;

    private ProjectManager mgr;
    private String project;

    @BeforeEach
    void setUp() throws Exception {
        mgr = new ProjectManager();
        Path src = Files.createDirectories(tempDir.resolve("src"));
        Files.writeString(src.resolve("A.java"),
                "public class A {\n    // TODO fix\n    // FIXME later\n    String s = \"alpha\";\n}\n");
        project = mgr.load(src.toString(), null, null, true, true).name();
    }

    @AfterEach
    void tearDown() {
        mgr.remove(project);
    }

    private static CallToolResult call(BaseTool tool, String toolName, Map<String, Object> args) throws Exception {
        return tool.handle(null, new CallToolRequest(toolName, args));
    }

    @Test
    void n52_checkDirtyWithoutNameDefaultsToSingleProject() throws Exception {
        CallToolResult r = call(new CheckProjectDirtyTool(mgr), "check_project_dirty", Map.of());

        assertFalse(r.isError(), r.content().toString());
        assertTrue(r.content().toString().contains("Dirty Check"), r.content().toString());
    }

    @Test
    void n52_checkDirtyWithoutNameFailsWhenMultipleProjectsLoaded() throws Exception {
        Path src2 = Files.createDirectories(tempDir.resolve("src2"));
        Files.writeString(src2.resolve("B.java"), "public class B {}\n");
        String second = mgr.load(src2.toString(), null, null, true, true).name();
        try {
            var e = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                    () -> call(new CheckProjectDirtyTool(mgr), "check_project_dirty", Map.of()));
            assertTrue(e.getMessage().contains("name is required"), e.getMessage());
        } finally {
            mgr.remove(second);
        }
    }

    @Test
    void n53_searchSourceQueriesArrayMergesLiteralTerms() throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("name", project);
        args.put("queries", List.of("TODO", "FIXME"));
        CallToolResult r = call(new SearchSourceTool(mgr), "search_source", args);

        assertFalse(r.isError(), r.content().toString());
        String out = r.content().toString();
        assertTrue(out.contains("TODO | FIXME"), out);
        assertTrue(out.contains("matches:** 2"), out);
    }

    @Test
    void n53_searchSourceStillRequiresQueryOrQueries() {
        Map<String, Object> args = new HashMap<>();
        args.put("name", project);
        var e = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> call(new SearchSourceTool(mgr), "search_source", args));
        assertTrue(e.getMessage().contains("query"), e.getMessage());
    }

    @Test
    void n53_searchSourceSingleQueryUnchanged() throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("name", project);
        args.put("query", "alpha");
        CallToolResult r = call(new SearchSourceTool(mgr), "search_source", args);

        assertFalse(r.isError(), r.content().toString());
        assertTrue(r.content().toString().contains("matches:** 1"), r.content().toString());
    }
}
