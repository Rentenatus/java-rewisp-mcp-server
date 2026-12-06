/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.json;

import java.util.List;
import java.util.Map;

import de.jare.jsoncasted.server.JsonEditException;
import de.jare.jsoncasted.server.JsonEditServer;
import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.tools.base.BaseTool;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * JSON editing tools ({@code json_*}), backed by the MCP-free edit server
 * {@link JsonEditServer} from jsonCasted_edit (see docs/JSON-MCP-DESIGN.md).
 *
 * <p>Edits are in-memory commands until {@code json_save}; {@code json_diff} shows the pending
 * changes. Parse errors are reported as analysis (PARSE_ERROR with line/column). The server
 * enforces containment (allowed roots) and resource limits.</p>
 */
public final class JsonTools {

    private JsonTools() {
    }

    /** Base of the json_* tools: shared server, uniform JsonEditException mapping. */
    abstract static class JsonToolBase extends BaseTool {
        protected final JsonEditServer json;

        JsonToolBase(ProjectManager manager, JsonEditServer json) {
            super(manager);
            this.json = json;
        }

        @Override
        protected boolean requiresProjectLock() {
            return true; // sessions mutate; serialize like the Java edit tools
        }

        /** Maps a JsonEditException to a domain error; PARSE_ERROR carries line/column. */
        protected CallToolResult jsonError(JsonEditException e) {
            String type = "JSON_" + e.type().name();
            String msg = e.getMessage();
            if (e.parseError() != null && e.parseError().line() >= 0) {
                msg += " [line " + e.parseError().line()
                        + (e.parseError().column() >= 0 ? ":" + e.parseError().column() : "") + "]";
            }
            return domainError(type, msg, Map.of());
        }
    }

    /** [JSON] Load a JSON file as a session (optionally with a model descriptor file). */
    public static class Load extends JsonToolBase {
        public Load(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_load"; }
        @Override protected String toolDescription() {
            return "[JSON] Loads a JSON file as an editable session (path within the allowed roots). "
                    + "Optional descriptorFile loads a model descriptor for typed validation/save. "
                    + "Invalid JSON is reported as PARSE_ERROR with line/column. Returns the session name.";
        }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of(
                    "path", Map.of("type", "string", "description", "Absolute path of the JSON file"),
                    "descriptorFile", Map.of("type", "string", "description", "Optional: model descriptor (description) file"));
        }
        @Override protected List<String> toolRequired() { return req("path"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try {
                String path = arg(request, "path");
                String desc = arg(request, "descriptorFile");
                String name = desc == null || desc.isBlank()
                        ? json.load(path)
                        : json.loadWithModel(path, desc);
                return ok("JSON session loaded: `" + name + "`");
            } catch (JsonEditException e) { return jsonError(e); }
        }
    }

    /** [JSON] List open JSON sessions. */
    public static class Sessions extends JsonToolBase {
        public Sessions(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_sessions"; }
        @Override protected String toolDescription() { return "[JSON] Lists all open JSON sessions (name, path, node count, model loaded)."; }
        @Override protected Map<String, Object> toolProperties() { return Map.of(); }
        @Override protected List<String> toolRequired() { return List.of(); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            StringBuilder sb = new StringBuilder("# JSON sessions\n\n");
            var list = json.listSessions();
            sb.append("**Total:** ").append(list.size()).append('\n');
            for (var s : list) {
                sb.append("- `").append(s.name()).append("` — ").append(s.path())
                  .append(" (").append(s.nodes()).append(" nodes")
                  .append(s.modelLoaded() ? ", model loaded" : "").append(")\n");
            }
            return ok(sb);
        }
    }

    /** [JSON] Tree rendering of a session; optional nodeId prints only that subtree (depth/line limited). */
    public static class Tree extends JsonToolBase {
        public Tree(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_tree"; }
        @Override protected String toolDescription() {
            return "[JSON] Renders the node tree of a JSON session (ids + names). With nodeId, only that "
                    + "subtree is printed. Output is limited (max lines/depth, truncation is marked).";
        }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of(
                    "session", Map.of("type", "string", "description", "Session name (see json_sessions)"),
                    "nodeId", Map.of("type", "integer", "description", "Optional: print only the subtree at this node id"));
        }
        @Override protected List<String> toolRequired() { return req("session"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try {
                String session = arg(request, "session");
                String nodeId = arg(request, "nodeId");
                String out = nodeId == null || nodeId.isBlank()
                        ? json.tree(session)
                        : json.tree(session, Long.parseLong(nodeId.trim()));
                return ok("```\n" + out + "```");
            } catch (JsonEditException e) { return jsonError(e); }
            catch (NumberFormatException e) { return domainError("INVALID_PARAMS", "nodeId must be a number"); }
        }
    }

    /** [JSON] Node detail by edit id. */
    public static class Get extends JsonToolBase {
        public Get(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_get"; }
        @Override protected String toolDescription() { return "[JSON] Returns one node by its edit id (name, value)."; }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of(
                    "session", Map.of("type", "string", "description", "Session name"),
                    "nodeId", Map.of("type", "integer", "description", "Node edit id (from json_tree)"));
        }
        @Override protected List<String> toolRequired() { return req("session", "nodeId"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try {
                var n = json.getNode(arg(request, "session"), Long.parseLong(arg(request, "nodeId").trim()));
                return ok("- **id:** " + n.id() + "\n- **name:** " + n.name() + "\n- **value:** " + n.value() + "\n");
            } catch (JsonEditException e) { return jsonError(e); }
            catch (NumberFormatException e) { return domainError("INVALID_PARAMS", "nodeId must be a number"); }
        }
    }

    /** [JSON] Find the first node with the given member name. */
    public static class Find extends JsonToolBase {
        public Find(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_find"; }
        @Override protected String toolDescription() { return "[JSON] Finds the first node (depth-first) with the given member name; returns id, name, value."; }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of(
                    "session", Map.of("type", "string", "description", "Session name"),
                    "name", Map.of("type", "string", "description", "Member name to find"));
        }
        @Override protected List<String> toolRequired() { return req("session", "name"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try {
                var n = json.findByName(arg(request, "session"), arg(request, "name"));
                return ok("- **id:** " + n.id() + "\n- **name:** " + n.name() + "\n- **value:** " + n.value() + "\n");
            } catch (JsonEditException e) { return jsonError(e); }
        }
    }

    /** [JSON] Content search over all nodes (name or value contains the query); capped hits. */
    public static class Search extends JsonToolBase {
        public Search(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_search"; }
        @Override protected String toolDescription() {
            return "[JSON] Searches all nodes of a session (plain contains on member name or value). "
                    + "Returns hits with id + path; capped at the server's maxSearchHits (truncated flag).";
        }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of(
                    "session", Map.of("type", "string", "description", "Session name"),
                    "query", Map.of("type", "string", "description", "Text to search for"));
        }
        @Override protected List<String> toolRequired() { return req("session", "query"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try {
                var r = json.search(arg(request, "session"), arg(request, "query"));
                StringBuilder sb = new StringBuilder("# JSON search results\n\n");
                sb.append("**Matches:** ").append(r.hits().size())
                  .append(" (scanned ").append(r.scanned()).append(" nodes")
                  .append(r.truncated() ? ", **truncated at hit limit**" : "").append(")\n\n");
                for (var h : r.hits()) {
                    sb.append("- `id=").append(h.id()).append("` `").append(h.path()).append("` — ")
                      .append(h.name()).append(" = ").append(h.value()).append('\n');
                }
                return ok(sb);
            } catch (JsonEditException e) { return jsonError(e); }
        }
    }

    /** [JSON] Set the scalar value of a node (in-memory until json_save). */
    public static class SetValue extends JsonToolBase {
        public SetValue(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_set_value"; }
        @Override protected String toolDescription() {
            return "[JSON] Sets the scalar value of a node (edit command; in-memory until json_save). "
                    + "Use json_diff to preview the change.";
        }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of(
                    "session", Map.of("type", "string", "description", "Session name"),
                    "nodeId", Map.of("type", "integer", "description", "Node edit id"),
                    "value", Map.of("type", "string", "description", "New scalar value (without JSON quotes for strings)"));
        }
        @Override protected List<String> toolRequired() { return req("session", "nodeId", "value"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try {
                json.setValue(arg(request, "session"), Long.parseLong(arg(request, "nodeId").trim()), arg(request, "value"));
                return ok("Value set (in-memory). Use json_diff to preview, json_save to write.");
            } catch (JsonEditException e) { return jsonError(e); }
            catch (NumberFormatException e) { return domainError("INVALID_PARAMS", "nodeId must be a number"); }
        }
    }

    /** [JSON] Undo the last edit command of a session. */
    public static class Undo extends JsonToolBase {
        public Undo(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_undo"; }
        @Override protected String toolDescription() { return "[JSON] Undoes the last edit command of a JSON session."; }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of("session", Map.of("type", "string", "description", "Session name"));
        }
        @Override protected List<String> toolRequired() { return req("session"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try { json.undo(arg(request, "session")); return ok("Undone."); }
            catch (JsonEditException e) { return jsonError(e); }
        }
    }

    /** [JSON] Redo the last undone edit command of a session. */
    public static class Redo extends JsonToolBase {
        public Redo(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_redo"; }
        @Override protected String toolDescription() { return "[JSON] Redoes the last undone edit command of a JSON session."; }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of("session", Map.of("type", "string", "description", "Session name"));
        }
        @Override protected List<String> toolRequired() { return req("session"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try { json.redo(arg(request, "session")); return ok("Redone."); }
            catch (JsonEditException e) { return jsonError(e); }
        }
    }

    /** [JSON] Diff of the session against its load/save baseline (writes nothing). */
    public static class Diff extends JsonToolBase {
        public Diff(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_diff"; }
        @Override protected String toolDescription() { return "[JSON] Diff of the in-memory tree against the load/save baseline. Writes nothing."; }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of("session", Map.of("type", "string", "description", "Session name"));
        }
        @Override protected List<String> toolRequired() { return req("session"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try { return ok("```diff\n" + json.diff(arg(request, "session")) + "```"); }
            catch (JsonEditException e) { return jsonError(e); }
        }
    }

    /** [JSON] Save the session to its file (containment-checked). */
    public static class Save extends JsonToolBase {
        public Save(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_save"; }
        @Override protected String toolDescription() {
            return "[JSON] Saves the session to its file (containment-checked). The writer output is written "
                    + "verbatim; byte-exact range splicing against the original formatting is stage 2.";
        }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of("session", Map.of("type", "string", "description", "Session name"));
        }
        @Override protected List<String> toolRequired() { return req("session"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try { json.save(arg(request, "session")); return ok("Saved."); }
            catch (JsonEditException e) { return jsonError(e); }
        }
    }

    /** [JSON] Validate the session against its model descriptor (core validators when none loaded). */
    public static class Validate extends JsonToolBase {
        public Validate(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_validate"; }
        @Override protected String toolDescription() {
            return "[JSON] Validates the session tree (model descriptor when loaded via json_load descriptorFile, "
                    + "otherwise core validators). Writes nothing.";
        }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of("session", Map.of("type", "string", "description", "Session name"));
        }
        @Override protected List<String> toolRequired() { return req("session"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try { return ok("```\n" + json.validate(arg(request, "session")) + "```"); }
            catch (JsonEditException e) { return jsonError(e); }
        }
    }

    /** [JSON] Close a session (unsaved changes are lost). */
    public static class Close extends JsonToolBase {
        public Close(ProjectManager m, JsonEditServer j) { super(m, j); }
        @Override protected String toolName() { return "json_close"; }
        @Override protected String toolDescription() { return "[JSON] Closes a JSON session; unsaved in-memory changes are discarded."; }
        @Override protected Map<String, Object> toolProperties() {
            return Map.of("session", Map.of("type", "string", "description", "Session name"));
        }
        @Override protected List<String> toolRequired() { return req("session"); }
        @Override public CallToolResult doHandle(McpSyncServerExchange ex, CallToolRequest request) {
            try { json.close(arg(request, "session")); return ok("Session closed."); }
            catch (JsonEditException e) { return jsonError(e); }
        }
    }
}
