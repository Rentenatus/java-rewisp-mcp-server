/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.search;

import java.util.List;
import java.util.Map;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.search.SearchSessions;
import de.jare.rewisp.tools.base.BaseReadTool;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * The {@code SearchListTool} — lists the active paginated search sessions of a project
 * (for {@code search_next} / {@code search_close}).
 *
 * @author Janusch Rentenatus
 */
public class SearchListTool extends BaseReadTool {

    public SearchListTool(ProjectManager manager) {
        super(manager);
    }

    @Override protected String toolName() { return "search_list"; }
    @Override protected String toolDescription() {
        return "[SEARCH] Lists the active search sessions of a project: id, kind, params, progress "
                + "(offset/limit), and whether the session is stale (project changed since creation).";
    }
    @Override protected Map<String, Object> toolProperties() {
        return Map.of("name", Map.of("type", "string", "description", "Project name or alias"));
    }
    @Override protected List<String> toolRequired() { return req("name"); }

    @Override
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) throws Exception {
        String name = arg(request, "name");
        List<SearchSessions.SessionInfo> sessions = driver.searchList(name);

        StringBuilder sb = new StringBuilder();
        sb.append("# Search sessions of ").append(name).append("\n\n");
        if (sessions.isEmpty()) {
            sb.append("_No active search sessions._");
        }
        for (var s : sessions) {
            sb.append("- `").append(s.id()).append("` — ").append(s.kind())
              .append(", offset ").append(s.offset()).append(", limit ").append(s.limit())
              .append(s.stale() ? "  ⚠️ STALE (project changed — re-run the search)" : "")
              .append("\n  params: ").append(s.paramsSummary()).append('\n');
        }
        return ok(sb);
    }
}
