/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.edit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.DefaultRewispDriver;
import de.jare.rewisp.api.RewispDriver;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.tools.gen.MergeGeneratedTool;
import de.jare.rewisp.tools.read.SearchSourceTool;
import de.jare.rewisp.tools.search.SearchNextTool;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Neue Tests an der Grenze rewisp <-> jc (javaparser/lite) nach den jc-Fixes 2026-12-22
 * (Multi-Field-Deklarationen, anonyme Klassen als TypeDecl, LiteUsageQuery/LiteUndoHistory):
 * byte-exact-Erhalt von jc-geparsten Konstrukten durch rewisp-Edits, Guard-Verhalten,
 * Merge-Idempotenz und Session-Staleness.
 */
class LiteJcBoundaryTest {

    @TempDir
    Path tempDir;
    private ProjectManager mgr;
    private EditManager editMgr;
    private DefaultRewispDriver driver;
    private Path srcDir;

    @BeforeEach
    void setup() throws Exception {
        mgr = new ProjectManager();
        editMgr = new EditManager(tempDir.resolve("backups"));
        mgr.setEditManager(editMgr);
        driver = new DefaultRewispDriver(mgr, editMgr);
        srcDir = tempDir.resolve("src");
        Files.createDirectories(srcDir);
    }

    private ProjectEntry projectWith(String file, String content) throws Exception {
        Path f = srcDir.resolve(file);
        Files.createDirectories(f.getParent());
        Files.writeString(f, content);
        return mgr.load(srcDir.toString(), null, null, true, true);
    }

    private static CallToolRequest req(String tool, Map<String, Object> args) {
        return new CallToolRequest(tool, args);
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    /**
     * jc-Fix a4e77c9 (Mehrfach-Deklaration): {@code int x, y = 2;} darf durch einen Struktur-Edit
     * (rename_symbol mit Caller-Update) byte-exact erhalten bleiben — kein Datenverlust im
     * Signaturbaum.
     */
    @Test
    void multiFieldDeclarationSurvivesRenameByteExact() throws Exception {
        projectWith("p/A.java",
                "package p;\n\npublic class A {\n    int x, y = 2;\n\n    public int get() {\n        return x;\n    }\n}\n");
        projectWith("p/B.java",
                "package p;\n\npublic class B {\n    public int twice(A a) {\n        return a.get() + a.get();\n    }\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        RenameSymbolTool tool = new RenameSymbolTool(mgr, editMgr, null);
        CallToolResult r = tool.handle(null, req("rename_symbol",
                args("name", entry.name(), "className", "p.A", "oldName", "get", "newName", "fetch", "updateCallers", true)));
        assertFalse(r.isError(), r.content().toString());

        String after = Files.readString(srcDir.resolve("p/A.java"));
        assertTrue(after.contains("int x, y = 2;"), "Mehrfach-Deklaration zerstoert: " + after);
        assertTrue(after.contains("public int fetch()"), after);
        String bAfter = Files.readString(srcDir.resolve("p/B.java"));
        assertTrue(bAfter.contains("a.fetch()"), "Caller nicht aktualisiert: " + bAfter);
    }

    /**
     * jc-Feature 08aa7ca (anonyme Klassen als TypeDecl): edit_line innerhalb einer anonymen
     * Klasse muss vom validate-Guard als parsebar durchlassen werden und byte-exact landen.
     */
    @Test
    void editLineInsideAnonymousClassPassesValidateGuard() throws Exception {
        ProjectEntry entry = projectWith("p/A.java",
                "package p;\n\npublic class A {\n    Runnable r = new Runnable() {\n        public void run() {\n            System.out.println(\"old\");\n        }\n    };\n}\n");

        EditLineTool tool = new EditLineTool(mgr, editMgr);
        CallToolResult r = tool.handle(null, req("edit_line",
                args("name", entry.name(), "file", srcDir.resolve("p/A.java").toString(), "lineNumber", 6,
                        "newContent", "            System.out.println(\"new\");")));
        assertFalse(r.isError(), r.content().toString());
        assertTrue(Files.readString(srcDir.resolve("p/A.java")).contains("\"new\""));
    }

    /** N128: validate-Guard greift nur bei .java — Nicht-Java-Dateien werden unvalidiert geschrieben. */
    @Test
    void editLineValidateSkipsNonJavaFiles() throws Exception {
        ProjectEntry entry = projectWith("p/A.java", "package p;\n\npublic class A {\n}\n");
        Path txt = srcDir.resolve("notes.txt");
        Files.writeString(txt, "line1\nline2\n");

        EditLineTool tool = new EditLineTool(mgr, editMgr);
        CallToolResult r = tool.handle(null, req("edit_line",
                args("name", entry.name(), "file", txt.toString(), "lineNumber", 2, "newContent", "{ broken json")));
        assertFalse(r.isError(), r.content().toString());
        assertTrue(Files.readString(txt).contains("{ broken json"));
    }

    /** merge_generated zweimal mit identischem Artefakt: idempotent, kein Konflikt, Sidecar da. */
    @Test
    void mergeGeneratedTwiceIsIdempotent() throws Exception {
        ProjectEntry entry = projectWith("p/A.java", "package p;\n\npublic class A {\n}\n");

        MergeGeneratedTool tool = new MergeGeneratedTool(mgr, editMgr);
        String content = "package p;\n\npublic class Gen {\n    public int answer() {\n        return 42;\n    }\n}\n";
        Map<String, Object> artifact = args("relativePath", "p/Gen.java", "content", content);
        CallToolResult r1 = tool.handle(null, req("merge_generated",
                args("name", entry.name(), "artifacts", List.of(artifact))));
        assertFalse(r1.isError(), r1.content().toString());
        assertTrue(r1.content().toString().contains("CREATED"), r1.content().toString());

        CallToolResult r2 = tool.handle(null, req("merge_generated",
                args("name", entry.name(), "artifacts", List.of(artifact))));
        assertFalse(r2.isError(), r2.content().toString());
        assertFalse(r2.content().toString().contains("conflict"), r2.content().toString());
        String merged = Files.readString(srcDir.resolve("p/Gen.java"));
        assertTrue(merged.contains("class Gen") && merged.contains("return 42;"), merged);
        assertTrue(Files.exists(srcDir.resolve(".gen/p/Gen.java.base")), "Sidecar fehlt");
    }

    /** transform_project mit unbekannter recipeId muss INVALID_PARAMS liefern (kein NPE). */
    @Test
    void transformProjectUnknownRecipeRejected() throws Exception {
        ProjectEntry entry = projectWith("p/A.java",
                "package p;\n\npublic class A {\n    public int get() {\n        return 1;\n    }\n}\n");

        var ex = assertThrows(de.jare.rewisp.api.RewispException.class, () -> driver.transformProject(
                new RewispDriver.TransformRequest(entry.name(), "does-not-exist", Map.of(), null, null, null, false, null)));
        assertTrue(ex.getMessage().contains("does-not-exist"), ex.getMessage());
    }

    /**
     * Search-Session wird nach reload stale: search_source mit limit -> searchId, dann
     * reload, dann search_next -> sauberer STALE/NOT_FOUND-Fehler (kein Absturz).
     */
    @Test
    void searchSessionGoesStaleAfterReload() throws Exception {
        ProjectEntry entry = projectWith("p/A.java",
                "package p;\n\npublic class A {\n    public int get() {\n        return 1;\n    }\n    public int get2() {\n        return 2;\n    }\n}\n");

        SearchSourceTool search = new SearchSourceTool(mgr);
        CallToolResult page1 = search.handle(null, req("search_source",
                args("name", entry.name(), "query", "return", "limit", 1)));
        assertFalse(page1.isError(), page1.content().toString());
        String text = page1.content().toString();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("search_next\\(\"([a-f0-9-]+)\"").matcher(text);
        assertTrue(m.find(), "kein next-Hinweis: " + text);
        String searchId = m.group(1);

        Files.writeString(srcDir.resolve("p/A.java"), Files.readString(srcDir.resolve("p/A.java")) + "\n// external change\n");
        mgr.reload(entry.name(), true);

        SearchNextTool nextTool = new SearchNextTool(mgr);
        CallToolResult page2 = nextTool.handle(null, req("search_next",
                args("name", entry.name(), "searchId", searchId, "limit", 5)));
        assertTrue(page2.isError(), "stale session muss Fehler liefern");
        String err = page2.content().toString();
        assertTrue(err.contains("STALE") || err.contains("NOT_FOUND"), err);
    }
}
