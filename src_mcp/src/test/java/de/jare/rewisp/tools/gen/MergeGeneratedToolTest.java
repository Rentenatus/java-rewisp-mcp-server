/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.gen;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.tools.txn.TransactionTools;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Phase 6 (REWRITE-Lite): {@code merge_generated} — drei-Wege-Merge (Sidecar {@code .gen/*.base})
 * an die TX-Schicht angebunden: additive Merges, Konflikte (KEEP_USER + Meldung), WHOLESALE,
 * Dry-Run schreibt nichts, Pfad-Escape wird abgelehnt, Rollback verwirft den Merge.
 */
class MergeGeneratedToolTest {

    @TempDir
    Path tempDir;
    private ProjectManager mgr;
    private EditManager editMgr;
    private MergeGeneratedTool tool;
    private TransactionTools.Begin begin;
    private TransactionTools.Rollback rollback;
    private TransactionTools.Commit commit;
    private Path srcDir;

    @BeforeEach
    void setup() throws Exception {
        mgr = new ProjectManager();
        editMgr = new EditManager(tempDir.resolve("backups"));
        mgr.setEditManager(editMgr);
        tool = new MergeGeneratedTool(mgr, editMgr);
        begin = new TransactionTools.Begin(mgr, editMgr);
        rollback = new TransactionTools.Rollback(mgr, editMgr);
        commit = new TransactionTools.Commit(mgr, editMgr);
        srcDir = tempDir.resolve("src");
        Files.createDirectories(srcDir);
    }

    private ProjectEntry projectWith(String file, String content) throws Exception {
        Path f = srcDir.resolve(file);
        Files.createDirectories(f.getParent());
        Files.writeString(f, content);
        return mgr.load(srcDir.toString(), null, null, true, true);
    }

    private static Map<String, Object> args(String name, boolean dryRun, Object... artifacts) {
        Map<String, Object> m = new HashMap<>();
        m.put("name", name);
        m.put("dryRun", dryRun);
        m.put("artifacts", List.of(artifacts));
        return m;
    }

    private static Map<String, Object> artifact(String rel, String content, String mode) {
        Map<String, Object> a = new HashMap<>();
        a.put("relativePath", rel);
        a.put("content", content);
        if (mode != null) a.put("mode", mode);
        return a;
    }

    private static String text(CallToolResult r) {
        return r.content().toString();
    }

    @Test
    void additiveMergeKeepsUserMethodAndAddsGeneratedOne() throws Exception {
        Path f = srcDir.resolve("Gen.java");
        String original = "class Gen {\n    int userMethod() {\n        return 42;\n    }\n}\n";
        ProjectEntry entry = projectWith("Gen.java", original);
        String generated = "class Gen {\n    int userMethod() {\n        return 42;\n    }\n"
                + "    int genMethod() {\n        return 1;\n    }\n}\n";

        CallToolResult r = tool.handle(null, new CallToolRequest("merge_generated",
                args(entry.name(), false, artifact("Gen.java", generated, null))));

        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("OK_ADDITIVE"), text(r)); // no sidecar yet
        String merged = Files.readString(f);
        assertTrue(merged.contains("userMethod()"), merged);
        assertTrue(merged.contains("genMethod()"), merged);
        // Sidecar wurde auf die Generator-Emission gesetzt
        Path sidecar = srcDir.resolve(".gen/Gen.java.base");
        assertTrue(Files.isRegularFile(sidecar), "sidecar missing");
        assertEquals(generated, Files.readString(sidecar));
        mgr.remove(entry.name());
    }

    @Test
    void conflictOnSameBodyKeepsUserVersionAndReportsIt() throws Exception {
        Path f = srcDir.resolve("Gen.java");
        String base = "class Gen {\n    int m() {\n        return 0;\n    }\n}\n";
        String user = "class Gen {\n    int m() {\n        return 42;\n    }\n}\n";
        String gen = "class Gen {\n    int m() {\n        return 1;\n    }\n}\n";
        ProjectEntry entry = projectWith("Gen.java", user);
        Files.createDirectories(srcDir.resolve(".gen"));
        Files.writeString(srcDir.resolve(".gen/Gen.java.base"), base);

        CallToolResult r = tool.handle(null, new CallToolRequest("merge_generated",
                args(entry.name(), false, artifact("Gen.java", gen, "MERGE"))));

        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("conflicts:"), text(r));
        String merged = Files.readString(f);
        assertTrue(merged.contains("return 42;"), "user body must win: " + merged);
        assertFalse(merged.contains("return 1;"), merged);
        mgr.remove(entry.name());
    }

    @Test
    void wholesaleModeOverwritesTarget() throws Exception {
        Path f = srcDir.resolve("Gen.java");
        ProjectEntry entry = projectWith("Gen.java", "class Gen {\n    int old() {\n        return 0;\n    }\n}\n");
        String gen = "class Gen {\n    int fresh() {\n        return 1;\n    }\n}\n";

        CallToolResult r = tool.handle(null, new CallToolRequest("merge_generated",
                args(entry.name(), false, artifact("Gen.java", gen, "WHOLESALE"))));

        assertFalse(r.isError(), text(r));
        String merged = Files.readString(f);
        assertTrue(merged.contains("fresh()"), merged);
        assertFalse(merged.contains("old()"), merged);
        mgr.remove(entry.name());
    }

    @Test
    void dryRunWritesNothingButShowsDiff() throws Exception {
        Path f = srcDir.resolve("Gen.java");
        String original = "class Gen {\n}\n";
        ProjectEntry entry = projectWith("Gen.java", original);
        String gen = "class Gen {\n    int genMethod() {\n        return 1;\n    }\n}\n";

        CallToolResult r = tool.handle(null, new CallToolRequest("merge_generated",
                args(entry.name(), true, artifact("Gen.java", gen, null))));

        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("DRY RUN"), text(r));
        assertTrue(text(r).contains("+ "), text(r));
        assertEquals(original, Files.readString(f), "dry run must not write");
        assertFalse(Files.exists(srcDir.resolve(".gen/Gen.java.base")), "dry run must not write sidecar");
        mgr.remove(entry.name());
    }

    @Test
    void newFileIsCreatedWithSidecar() throws Exception {
        ProjectEntry entry = projectWith("Other.java", "class Other {\n}\n");
        String gen = "package p;\n\nclass NewGen {\n}\n";

        CallToolResult r = tool.handle(null, new CallToolRequest("merge_generated",
                args(entry.name(), false, artifact("p/NewGen.java", gen, null))));

        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("CREATED"), text(r));
        assertEquals(gen, Files.readString(srcDir.resolve("p/NewGen.java")));
        assertEquals(gen, Files.readString(srcDir.resolve(".gen/p/NewGen.java.base")));
        mgr.remove(entry.name());
    }

    @Test
    void pathEscapeIsRejected() throws Exception {
        ProjectEntry entry = projectWith("Gen.java", "class Gen {\n}\n");

        CallToolResult r = tool.handle(null, new CallToolRequest("merge_generated",
                args(entry.name(), false, artifact("../evil.java", "class Evil {\n}\n", null))));

        assertTrue(r.isError(), text(r));
        assertTrue(text(r).contains("SECURITY_ERROR"), text(r));
        assertFalse(Files.exists(tempDir.resolve("evil.java")));
        mgr.remove(entry.name());
    }

    @Test
    void unparseableGeneratedContentIsSkippedAndOldKept() throws Exception {
        Path f = srcDir.resolve("Gen.java");
        String original = "class Gen {\n    int m() {\n        return 0;\n    }\n}\n";
        ProjectEntry entry = projectWith("Gen.java", original);

        CallToolResult r = tool.handle(null, new CallToolRequest("merge_generated",
                args(entry.name(), false, artifact("Gen.java", "class Gen {\n  int broken( {\n", null))));

        assertFalse(r.isError(), text(r));
        assertTrue(text(r).contains("ERROR"), text(r));
        assertEquals(original, Files.readString(f), "old content must be kept");
        mgr.remove(entry.name());
    }

    @Test
    void mergeInsideTransaction_seesPendingChanges_andRollbackDiscards() throws Exception {
        Path f = srcDir.resolve("Gen.java");
        String original = "class Gen {\n    int m() {\n        return 0;\n    }\n}\n";
        ProjectEntry entry = projectWith("Gen.java", original);

        begin.handle(null, new CallToolRequest("begin_transaction", Map.of()));
        // gepufferte Aenderung: user edit liegt nur im TX-Overlay
        editMgr.writeFile(entry, f, "class Gen {\n    int m() {\n        return 42;\n    }\n}\n", null);
        String gen = "class Gen {\n    int m() {\n        return 0;\n    }\n"
                + "    int added() {\n        return 1;\n    }\n}\n";
        CallToolResult r = tool.handle(null, new CallToolRequest("merge_generated",
                args(entry.name(), false, artifact("Gen.java", gen, null))));
        assertFalse(r.isError(), text(r));

        rollback.handle(null, new CallToolRequest("rollback_transaction", Map.of()));
        assertEquals(original, Files.readString(f), "rollback must discard the merge");
        assertFalse(Files.exists(srcDir.resolve(".gen/Gen.java.base")));
        mgr.remove(entry.name());
    }

    @Test
    void mergeInsideTransaction_commitWritesMergedFile() throws Exception {
        Path f = srcDir.resolve("Gen.java");
        ProjectEntry entry = projectWith("Gen.java", "class Gen {\n    int m() {\n        return 0;\n    }\n}\n");
        String gen = "class Gen {\n    int m() {\n        return 0;\n    }\n"
                + "    int added() {\n        return 1;\n    }\n}\n";

        begin.handle(null, new CallToolRequest("begin_transaction", Map.of()));
        CallToolResult r = tool.handle(null, new CallToolRequest("merge_generated",
                args(entry.name(), false, artifact("Gen.java", gen, null))));
        assertFalse(r.isError(), text(r));
        // noch nichts auf der Platte
        assertFalse(Files.readString(f).contains("added()"), "must be buffered until commit");
        CallToolResult c = commit.handle(null, new CallToolRequest("commit_transaction", Map.of()));
        assertFalse(c.isError(), text(c));
        String merged = Files.readString(f);
        assertTrue(merged.contains("added()"), merged);
        assertTrue(Files.isRegularFile(srcDir.resolve(".gen/Gen.java.base")));
        mgr.remove(entry.name());
    }
}
