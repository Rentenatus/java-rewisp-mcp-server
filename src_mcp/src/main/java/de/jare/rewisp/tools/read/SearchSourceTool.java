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
 * Text search over the effective Rewrite state (snapshot, dirty files, transaction overlay): the
 * original source text of every file - methods, constructors, fields, annotations, comments, nested
 * types - with {@code file:line}. Counts every occurrence, not just one per method.
 *
 * @author Alejandro Ferreira
 */
public class SearchSourceTool extends BaseReadTool {

    private static final int DEFAULT_MAX_RESULTS = 200;

/**
 * Constructs the {@code SearchSourceTool} with the given project manager.
 */
    public SearchSourceTool(ProjectManager manager) {
        super(manager);
    }

/**
 * Returns the name of this tool.
 */
    @Override protected String toolName() { return "search_source"; }
/**
 * Returns the description of this tool.
 */
    @Override protected String toolDescription() { return "[SPOON] Searches the source text of all files of a loaded Java project (code, comments, annotations, fields, constructors, nested types) and reports file:line for each matching line plus the total number of occurrences. Plain text only (never regex); optional pathGlob (e.g. 'src/main/**', '**/*Test.java') limits the files, wholeWord=true counts only identifier-boundary matches."; }
/**
 * Returns the input schema properties for this tool.
 */
    @Override protected Map<String, Object> toolProperties() {
        return Map.of(
            "name", Map.of("type", "string", "description", "Project name or alias"),
            "query", Map.of("type", "string", "description", "Text to search for (plain text, not a regex); required unless 'queries' is given"),
            "queries", Map.of("type", "array", "items", Map.of("type", "string"),
                    "description", "Optional: several plain-text terms at once (merged results; literal, not regex — e.g. [\"TODO\", \"FIXME\"])"),
            "caseSensitive", Map.of("type", "boolean", "description", "Optional: case-sensitive search (default false)"),
            "maxResults", Map.of("type", "integer", "description", "Optional: maximum number of matching lines to list (default " + DEFAULT_MAX_RESULTS + "); counts stay exact"),
            "pathGlob", Map.of("type", "string", "description",
                "Optional: glob filter on the project-relative path, e.g. 'src/main/**' or '**/*Test.java'. "
                + "A pattern without '/' matches the file name only ('*.java'). Default: all files."),
            "wholeWord", Map.of("type", "boolean", "description",
                "Optional: only count occurrences at identifier boundaries (default false) — 'getValue' then "
                + "does not match 'getValueOrDefault'."),
            "limit", Map.of("type", "integer", "description",
                "Optional: page size (default 100, max 1000). Overrides maxResults. When results remain, "
                + "the response contains a searchId and a ready-to-use 'next' hint for search_next."),
            "offset", Map.of("type", "integer", "description",
                "Optional: start offset into the matching lines (default 0).")
        );
    }
/**
 * Returns the list of required argument keys for this tool.
 */
    @Override protected List<String> toolRequired() { return req("name"); }

/**
 * Handles the {@code search_source} tool invocation and returns the result.
 */
    private static Integer readIntArg(CallToolRequest request, String key) {
        Object raw = request.arguments() == null ? null : request.arguments().get(key);
        if (raw == null || String.valueOf(raw).isBlank()) return null;
        try {
            return Integer.valueOf(String.valueOf(raw).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
    }

    @Override
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) {
        String name = arg(request, "name");
        String query = arg(request, "query");
        // N53: queries-Array (mehrere literal Terms, gemerged) — ersetzt 'query', wenn gesetzt
        java.util.List<String> queries = null;
        Object rawQueries = request.arguments() == null ? null : request.arguments().get("queries");
        if (rawQueries instanceof java.util.List<?> l) {
            queries = l.stream().map(String::valueOf).toList();
        }
        if ((queries == null || queries.isEmpty()) && (query == null || query.isBlank())) {
            throw new IllegalArgumentException("query (or queries) is required");
        }
        String displayQuery = (queries == null || queries.isEmpty()) ? query : String.join(" | ", queries);
        boolean caseSensitive = boolArg(request, "caseSensitive");
        int maxResults = DEFAULT_MAX_RESULTS;
        Object rawMax = request.arguments() == null ? null : request.arguments().get("maxResults");
        if (rawMax != null && !String.valueOf(rawMax).isBlank()) {
            try {
                maxResults = Math.max(1, Integer.parseInt(String.valueOf(rawMax).trim()));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("maxResults must be an integer");
            }
        }
        String pathGlob = arg(request, "pathGlob");
        boolean wholeWord = boolArg(request, "wholeWord");
        Integer limit = readIntArg(request, "limit");
        Integer offset = readIntArg(request, "offset");
        // limit hat Vorrang vor maxResults (Alias); Default siehe SearchSessions.DEFAULT_LIMIT
        Integer effLimit = limit != null ? limit : (maxResults != DEFAULT_MAX_RESULTS ? maxResults : null);
        var queriesList = (queries == null || queries.isEmpty()) ? java.util.List.of(query) : queries;
        var page = driver.searchSourcePaged(name, queriesList, caseSensitive, effLimit, offset, pathGlob, wholeWord);
        ToolCallGuard.noteProject(page.project());

        StringBuilder sb = new StringBuilder();
        sb.append("# Search Results for `").append(displayQuery).append("` in ").append(page.project()).append("\n\n");
        for (var hit : page.items()) {
            sb.append("- `").append(hit.file()).append(":").append(hit.line()).append("`  ").append(hit.text()).append("\n");
        }

        if (page.total() == 0) {
            sb.append("_No results found._");
        } else {
            if (page.hasMore()) {
                sb.append("\n_Output limited to ").append(page.items().size()).append(" of ").append(page.total())
                  .append(" matching lines (limit=").append(page.limit()).append(")._\n");
            }
            Object occ = page.stats().get("occurrences");
            Object files = page.stats().get("files");
            sb.append("\n**Total matches:** ").append(occ != null ? occ : page.total())
              .append(" in ").append(page.total()).append(" line(s)");
            if (files != null) sb.append(" of ").append(files).append(" file(s)");
            if (page.hasMore()) {
                sb.append("  (offset ").append(page.offset()).append(", limit ").append(page.limit()).append(")");
            }
            if (page.next() != null) {
                sb.append("\n\n> ").append(page.next());
            }
        }

        // N48: Staleness-Hinweis, wenn der Snapshot bei diesem Aufruf von der Platte refresht wurde
        var refresh = manager.lastSnapshotRefresh(name);
        if (refresh != null) {
            if (refresh.refreshed()) {
                sb.append("\n\n> ℹ️ Snapshot refreshed from disk: ").append(refresh.changedFiles())
                  .append(" file(s) changed externally since load.");
            } else if (refresh.error() != null) {
                sb.append("\n\n> ⚠️ External changes detected but the refresh failed (").append(refresh.error())
                  .append(") — showing the last synchronized state.");
            }
            manager.clearLastSnapshotRefresh(name);
        }

        return ok(sb);
    }}