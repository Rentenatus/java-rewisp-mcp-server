/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.search;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.tools.edit.EditLineTool;
import de.jare.rewisp.tools.read.FindReferencesTool;
import de.jare.rewisp.tools.read.ListClassesTool;
import de.jare.rewisp.tools.read.SearchSourceTool;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Search-Pagination (docs/KONZEPT-search-pagination.md): limit/offset + searchId + next-Hinweis,
 * search_next (stateless replay), SEARCH_SESSION_STALE nach Projekt-Aenderung, search_list/close.
 */
class SearchPaginationTest {

    @TempDir
    Path tempDir;
    private ProjectManager mgr;
    private EditManager editMgr;
    private ProjectEntry entry;
    private SearchSourceTool searchSource;
    private SearchNextTool searchNext;
    private SearchListTool searchList;
    private SearchCloseTool searchClose;

    @BeforeEach
    void setup() throws Exception {
        mgr = new ProjectManager();
        editMgr = new EditManager(tempDir.resolve("backups"));
        mgr.setEditManager(editMgr);
        Path src = tempDir.resolve("src");
        Files.createDirectories(src);
        StringBuilder sb = new StringBuilder("public class Many {\n");
        for (int i = 1; i <= 10; i++) {
            sb.append("    int field").append(i).append(" = ").append(i).append("; // needle\n");
        }
        sb.append("}\n");
        Files.writeString(src.resolve("Many.java"), sb.toString());
        Files.writeString(src.resolve("Other.java"), "class Other { void m() { /* needle */ } }\n");
        entry = mgr.load(src.toString(), null, null, true, true);
        searchSource = new SearchSourceTool(mgr);
        searchNext = new SearchNextTool(mgr);
        searchList = new SearchListTool(mgr);
        searchClose = new SearchCloseTool(mgr);
    }

    private CallToolResult call(Object tool, String name, Map<String, Object> args) throws Exception {
        return ((de.jare.rewisp.tools.base.BaseTool) tool).handle(null, new CallToolRequest(name, args));
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private static String searchIdOf(String text) {
        Matcher m = Pattern.compile("search_next\\(\"([^\"]+)\"").matcher(text);
        return m.find() ? m.group(1) : null;
    }

    @Test
    void pagedSearchSource_yieldsSessionNextHint_andSearchNextContinues() throws Exception {
        // 11 Trefferzeilen (10 Felder + 1 Kommentar in Other), limit 4 -> 3 Seiten
        CallToolResult p1 = call(searchSource, "search_source",
                args("name", entry.name(), "query", "needle", "limit", 4));
        String t1 = p1.content().toString();
        assertFalse(p1.isError(), t1);
        assertTrue(t1.contains("of 11 matching lines"), t1);
        String id = searchIdOf(t1);
        assertNotNull(id, "next-Hinweis mit searchId fehlt: " + t1);
        assertTrue(t1.contains("search_next(\"" + id + "\", 4)"), t1);

        CallToolResult p2 = call(searchNext, "search_next", args("searchId", id));
        String t2 = p2.content().toString();
        assertFalse(p2.isError(), t2);
        assertTrue(t2.contains("offset 4"), t2);
        assertTrue(t2.contains("total 11"), t2);

        CallToolResult p3 = call(searchNext, "search_next", args("searchId", id, "limit", 4));
        String t3 = p3.content().toString();
        assertTrue(t3.contains("offset 8"), t3);

        CallToolResult p4 = call(searchNext, "search_next", args("searchId", id));
        String t4 = p4.content().toString();
        assertTrue(t4.contains("offset 12") || t4.contains("offset 11"), t4); // letzter Slice leer/kurz
        assertFalse(t4.contains("search_next("), "hasMore=false -> kein next-Hinweis: " + t4);
    }

    @Test
    void searchNext_unknownId_failsNotFound() throws Exception {
        CallToolResult r = call(searchNext, "search_next", args("searchId", "does-not-exist"));
        assertTrue(r.isError());
        assertTrue(r.content().toString().contains("SEARCH_SESSION_NOT_FOUND"), r.content().toString());
    }

    @Test
    void limitAboveMax_fails() throws Exception {
        CallToolResult r = call(searchSource, "search_source",
                args("name", entry.name(), "query", "needle", "limit", 1001));
        assertTrue(r.isError(), r.content().toString());
        assertTrue(r.content().toString().contains("SEARCH_LIMIT_EXCEEDED"), r.content().toString());
    }

    @Test
    void searchNext_afterProjectEdit_isStale() throws Exception {
        CallToolResult p1 = call(searchSource, "search_source",
                args("name", entry.name(), "query", "needle", "limit", 2));
        String id = searchIdOf(p1.content().toString());
        assertNotNull(id);

        // Projekt aendern (edit_line schreibt -> Snapshot aendert sich)
        CallToolResult edit = new EditLineTool(mgr, editMgr).handle(null, new CallToolRequest("edit_line",
                args("name", entry.name(), "file", tempDir.resolve("src/Many.java").toString(),
                        "lineNumber", 2, "newContent", "int field1 = 1; // needle changed")));
        assertFalse(edit.isError(), edit.content().toString());

        CallToolResult stale = call(searchNext, "search_next", args("searchId", id));
        assertTrue(stale.isError(), "erwarte SEARCH_SESSION_STALE: " + stale.content());
        assertTrue(stale.content().toString().contains("SEARCH_SESSION_STALE"), stale.content().toString());
    }

    @Test
    void searchListAndClose_work() throws Exception {
        CallToolResult p1 = call(searchSource, "search_source",
                args("name", entry.name(), "query", "needle", "limit", 3));
        String id = searchIdOf(p1.content().toString());
        assertNotNull(id);

        CallToolResult list = call(searchList, "search_list", args("name", entry.name()));
        assertTrue(list.content().toString().contains(id), list.content().toString());
        assertTrue(list.content().toString().contains("SEARCH_SOURCE"), list.content().toString());

        CallToolResult close = call(searchClose, "search_close", args("searchId", id));
        assertFalse(close.isError());
        assertTrue(close.content().toString().contains("closed"), close.content().toString());

        CallToolResult after = call(searchNext, "search_next", args("searchId", id));
        assertTrue(after.isError());
        assertTrue(after.content().toString().contains("SEARCH_SESSION_NOT_FOUND"), after.content().toString());
    }

    @Test
    void findReferencesAndListClasses_arePagedToo() throws Exception {
        CallToolResult refs = call(new FindReferencesTool(mgr), "find_references",
                args("name", entry.name(), "className", "Many", "limit", 2));
        String rt = refs.content().toString();
        assertFalse(refs.isError(), rt);
        assertTrue(rt.contains("total "), rt);

        CallToolResult classes = call(new ListClassesTool(mgr), "list_classes",
                args("name", entry.name(), "limit", 1));
        String ct = classes.content().toString();
        assertFalse(classes.isError(), ct);
        assertTrue(ct.contains("total 2"), ct); // Many + Other
        String cid = searchIdOf(ct);
        assertNotNull(cid, "list_classes soll bei hasMore searchId liefern: " + ct);
        CallToolResult next = call(searchNext, "search_next", args("searchId", cid));
        assertFalse(next.isError(), next.content().toString());
        assertTrue(next.content().toString().contains("LIST_CLASSES"), next.content().toString());
    }

    @Test
    void noSessionWhenEverythingFits() throws Exception {
        CallToolResult r = call(searchSource, "search_source",
                args("name", entry.name(), "query", "needle", "limit", 1000));
        String t = r.content().toString();
        assertFalse(t.contains("search_next("), "kein next-Hinweis wenn alles passt: " + t);
        assertNull(searchIdOf(t));
    }
}
