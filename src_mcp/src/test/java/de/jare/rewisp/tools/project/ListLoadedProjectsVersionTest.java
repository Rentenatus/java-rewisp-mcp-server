/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */

package de.jare.rewisp.tools.project;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.VersionLoader;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Tests for {@link ListLoadedProjectsTool}: the status output includes the MCP server version.
 *
 * @author Janusch Rentenatus
 */
class ListLoadedProjectsVersionTest {

    @TempDir
    Path tempDir;

    private static CallToolResult list(ListLoadedProjectsTool tool) throws Exception {
        return tool.handle(null, CallToolRequest.builder()
                .name("list_loaded_projects").arguments(Map.of()).build());
    }

    @Test
    void emptyStatus_containsServerVersion() throws Exception {
        ProjectManager mgr = new ProjectManager();
        CallToolResult r = list(new ListLoadedProjectsTool(mgr));

        assertFalse(r.isError());
        String text = r.content().toString();
        assertTrue(text.contains("**MCP Server Version:** " + VersionLoader.getVersion()), text);
        assertTrue(text.contains("_No projects loaded._"), text);
    }

    @Test
    void withProject_containsServerVersionAndProject() throws Exception {
        Path src = Files.createDirectories(tempDir.resolve("src"));
        Files.writeString(src.resolve("A.java"), "public class A {}\n");
        ProjectManager mgr = new ProjectManager();
        String name = mgr.load(src.toString(), null, null, true, true).name();
        try {
            CallToolResult r = list(new ListLoadedProjectsTool(mgr));

            assertFalse(r.isError());
            String text = r.content().toString();
            assertTrue(text.contains("**MCP Server Version:** " + VersionLoader.getVersion()), text);
            assertTrue(text.contains("**" + name + "**"), text);
        } finally {
            mgr.remove(name);
        }
    }
}
