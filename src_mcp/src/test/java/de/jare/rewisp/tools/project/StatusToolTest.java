/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.project;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.VersionLoader;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** N129: status-Tool liefert Version, Projektliste, Sessions und Usage-Stats. */
class StatusToolTest {

    @Test
    void statusReportsVersionProjectsAndSessions() {
        ProjectManager mgr = new ProjectManager();
        StatusTool tool = new StatusTool(mgr);

        CallToolResult r = tool.handle(null, new CallToolRequest("status", Map.of()));

        assertFalse(r.isError(), r.content().toString());
        String text = r.content().toString();
        assertTrue(text.contains("# rewisp status"), text);
        assertTrue(text.contains(VersionLoader.getVersion()), text);
        assertTrue(text.contains("Loaded projects:** 0"), text);
        assertTrue(text.contains("Active search sessions:** 0"), text);
        assertTrue(text.contains("**Tool calls:**"), text);
    }

    @Test
    void statusIsRegisteredWithEmptyProperties() {
        StatusTool tool = new StatusTool(new ProjectManager());
        assertTrue(tool.toolProperties().isEmpty());
        assertTrue(tool.toolRequired().isEmpty());
        assertTrue(tool.toolName().equals("status"));
    }
}
