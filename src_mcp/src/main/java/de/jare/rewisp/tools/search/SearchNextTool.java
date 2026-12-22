/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.search;

import java.util.List;
import java.util.Map;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.RewispDriver.SearchHit;
import de.jare.rewisp.api.RewispDriver.Reference;
import de.jare.rewisp.api.RewispDriver.TypeSummary;
import de.jare.rewisp.search.SearchSessions;
import de.jare.rewisp.tools.base.BaseReadTool;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * The {@code SearchNextTool} — continues a paginated search (search_source, find_references,
 * list_classes) at the session's next offset and returns the next page with a fresh
 * {@code next} hint. Stateless replay: the stored parameters are re-executed deterministically;
 * if the project changed since the session was created, the call fails with
 * {@code SEARCH_SESSION_STALE} and the original search must be re-run.
 *
 * @author Janusch Rentenatus
 */
public class SearchNextTool extends BaseReadTool {

    public SearchNextTool(ProjectManager manager) {
        super(manager);
    }

    @Override protected String toolName() { return "search_next"; }
    @Override protected String toolDescription() {
        return "[SEARCH] Returns the next page of a paginated search session (created by search_source, "
                + "find_references or list_classes when results remain). Args: searchId (required), "
                + "limit (optional, default = the session's limit, max 1000). The response contains the "
                + "same envelope (offset/limit/total/hasMore) plus a ready-to-use 'next' hint while "
                + "hasMore=true. Fails with SEARCH_SESSION_STALE when the project changed since the "
                + "search was created — then re-run the original search.";
    }
    @Override protected Map<String, Object> toolProperties() {
        return Map.of(
            "searchId", Map.of("type", "string", "description", "Session id from a previous paged search response"),
            "limit", Map.of("type", "integer", "description", "Optional: page size (default = session limit, max 1000)")
        );
    }
    @Override protected List<String> toolRequired() { return req("searchId"); }

    @Override
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) throws Exception {
        String searchId = arg(request, "searchId");
        Integer limit = null;
        Object rawLimit = request.arguments() == null ? null : request.arguments().get("limit");
        if (rawLimit != null && !String.valueOf(rawLimit).isBlank()) {
            limit = Integer.valueOf(String.valueOf(rawLimit).trim());
        }
        SearchSessions.Page<?> page = driver.searchNext(searchId, limit);

        StringBuilder sb = new StringBuilder();
        sb.append("# Search page (").append(page.kind()).append(") in ").append(page.project())
          .append(" — offset ").append(page.offset()).append(", limit ").append(page.limit())
          .append(", total ").append(page.total()).append(page.hasMore() ? ", hasMore=true" : ", hasMore=false")
          .append("\n\n");
        for (Object item : page.items()) {
            sb.append("- ").append(render(item)).append('\n');
        }
        if (page.items().isEmpty()) {
            sb.append("_No (more) results._");
        }
        if (page.next() != null) {
            sb.append("\n> ").append(page.next());
        }
        return ok(sb);
    }

    private static String render(Object item) {
        if (item instanceof SearchHit h) {
            return "`" + h.file() + ":" + h.line() + "`  " + h.text();
        }
        if (item instanceof Reference r) {
            return "`" + r.file() + "` " + r.location() + " — " + r.owner() + ": " + r.description();
        }
        if (item instanceof TypeSummary t) {
            return t.qualifiedName();
        }
        return String.valueOf(item);
    }
}
