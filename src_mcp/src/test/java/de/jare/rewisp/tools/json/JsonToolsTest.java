/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.json;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.jsoncasted.server.JsonEditServer;
import de.jare.rewisp.ProjectManager;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Tests for the json_* MCP tools (JsonTools) against a real JsonEditServer.
 */
class JsonToolsTest {

    @TempDir
    Path tempDir;
    private ProjectManager mgr;
    private JsonEditServer json;
    private Path jsonFile;

    @BeforeEach
    void setup() throws Exception {
        mgr = new ProjectManager();
        json = new JsonEditServer(List.of(tempDir));
        jsonFile = tempDir.resolve("sample.json");
        Files.writeString(jsonFile, "{\n  \"name\": \"alpha\",\n  \"count\": 1\n}\n");
    }

    private static CallToolRequest req(String tool, Map<String, Object> args) {
        return new CallToolRequest(tool, args);
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private static String text(CallToolResult r) {
        return r.content().toString();
    }

    @Test
    void loadSessionsTreeFindGet() {
        var load = new JsonTools.Load(mgr, json);
        CallToolResult r = load.handle(null, req("json_load", args("path", jsonFile.toString())));
        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("sample.json"), text(r));

        var sessions = new JsonTools.Sessions(mgr, json);
        r = sessions.handle(null, req("json_sessions", Map.of()));
        assertFalse(r.isError());
        assertTrue(text(r).contains("sample.json"), text(r));

        var tree = new JsonTools.Tree(mgr, json);
        r = tree.handle(null, req("json_tree", args("session", "sample.json")));
        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("name"), text(r));

        var find = new JsonTools.Find(mgr, json);
        r = find.handle(null, req("json_find", args("session", "sample.json", "name", "name")));
        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("alpha"), text(r));
        String idLine = text(r).lines().filter(l -> l.contains("**id:**")).findFirst().orElseThrow();
        long id = Long.parseLong(idLine.replaceAll(".*\\*\\*id:\\*\\*\\s*(\\d+).*", "$1"));

        var get = new JsonTools.Get(mgr, json);
        r = get.handle(null, req("json_get", args("session", "sample.json", "nodeId", id)));
        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("name"), text(r));
    }

    @Test
    void setValueDiffSaveUndoRedo() throws Exception {
        json.load(jsonFile.toString());
        long id = json.findByName("sample.json", "name").id();

        var set = new JsonTools.SetValue(mgr, json);
        CallToolResult r = set.handle(null, req("json_set_value",
                args("session", "sample.json", "nodeId", id, "value", "beta")));
        assertFalse(r.isError(), text(r));
        assertTrue(Files.readString(jsonFile).contains("alpha"), "in-memory only until save");

        var diff = new JsonTools.Diff(mgr, json);
        r = diff.handle(null, req("json_diff", args("session", "sample.json")));
        assertFalse(r.isError());
        assertTrue(text(r).contains("beta"), text(r));

        var save = new JsonTools.Save(mgr, json);
        r = save.handle(null, req("json_save", args("session", "sample.json")));
        assertFalse(r.isError(), text(r));
        String saved = Files.readString(jsonFile);
        assertTrue(saved.contains("beta"), saved);
        assertFalse(saved.contains("alpha"), saved);

        var undo = new JsonTools.Undo(mgr, json);
        assertFalse(undo.handle(null, req("json_undo", args("session", "sample.json"))).isError());
        var redo = new JsonTools.Redo(mgr, json);
        assertFalse(redo.handle(null, req("json_redo", args("session", "sample.json"))).isError());
    }

    @Test
    void searchReturnsHits() {
        json.load(jsonFile.toString());
        var search = new JsonTools.Search(mgr, json);
        CallToolResult r = search.handle(null, req("json_search", args("session", "sample.json", "query", "alpha")));
        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("Matches:** 1"), text(r));
        assertTrue(text(r).contains("id="), text(r));
    }

    @Test
    void parseErrorIsStructuredAnalysis() throws Exception {
        Path broken = tempDir.resolve("broken.json");
        Files.writeString(broken, "{\n  \"a\": 1\n");
        var load = new JsonTools.Load(mgr, json);
        CallToolResult r = load.handle(null, req("json_load", args("path", broken.toString())));
        assertTrue(r.isError());
        assertTrue(text(r).contains("JSON_PARSE_ERROR"), text(r));
        assertTrue(text(r).contains("broken.json"), text(r));
    }

    @Test
    void containmentRejectsOutsideRoots() throws Exception {
        Path outside = Files.createTempDirectory("outside").resolve("x.json");
        Files.writeString(outside, "{}");
        var load = new JsonTools.Load(mgr, json);
        CallToolResult r = load.handle(null, req("json_load", args("path", outside.toString())));
        assertTrue(r.isError());
        assertTrue(text(r).contains("JSON_SECURITY_ERROR"), text(r));
    }

    @Test
    void validateAndClose() {
        json.load(jsonFile.toString());
        var validate = new JsonTools.Validate(mgr, json);
        CallToolResult r = validate.handle(null, req("json_validate", args("session", "sample.json")));
        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("core validators only"), text(r));

        var close = new JsonTools.Close(mgr, json);
        r = close.handle(null, req("json_close", args("session", "sample.json")));
        assertFalse(r.isError(), text(r));
        assertTrue(json.listSessions().isEmpty());
    }
}
