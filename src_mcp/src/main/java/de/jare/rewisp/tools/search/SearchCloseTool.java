/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.search;

import java.util.List;
import java.util.Map;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.tools.base.BaseReadTool;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * The {@code SearchCloseTool} — discards a paginated search session.
 *
 * @author Janusch Rentenatus
 */
public class SearchCloseTool extends BaseReadTool {

    public SearchCloseTool(ProjectManager manager) {
        super(manager);
    }

    @Override protected String toolName() { return "search_close"; }
    @Override protected String toolDescription() {
        return "[SEARCH] Discards a paginated search session (searchId from a previous search response). "
                + "Returns true when a session was removed.";
    }
    @Override protected Map<String, Object> toolProperties() {
        return Map.of("searchId", Map.of("type", "string", "description", "Session id to discard"));
    }
    @Override protected List<String> toolRequired() { return req("searchId"); }

    @Override
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) throws Exception {
        String searchId = arg(request, "searchId");
        boolean removed = driver.searchClose(searchId);
        return ok(removed
                ? "Search session closed: " + searchId
                : "No such search session (already closed or expired): " + searchId);
    }
}
