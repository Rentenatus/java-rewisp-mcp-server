/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.txn;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.RewispDriver;
import de.jare.rewisp.api.RewispException;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.tools.edit.AddFieldTool;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/** jc-Integration LiteUndoHistory: undo_last_edit stellt den Stand vor dem letzten Lite-Edit wieder her. */
class UndoLastEditToolTest {

    @TempDir
    Path tempDir;
    private ProjectManager mgr;
    private EditManager editMgr;
    private Path srcDir;

    @BeforeEach
    void setup() throws Exception {
        mgr = new ProjectManager();
        editMgr = new EditManager(tempDir.resolve("backups"));
        mgr.setEditManager(editMgr);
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

    @Test
    void undoLastEditRestoresFieldRemoval() throws Exception {
        ProjectEntry entry = projectWith("p/A.java",
                "package p;\n\npublic class A {\n    private int value = 1;\n}\n");

        AddFieldTool add = new AddFieldTool(mgr, editMgr, null);
        Map<String, Object> addArgs = new HashMap<>();
        addArgs.put("name", entry.name());
        addArgs.put("className", "p.A");
        addArgs.put("fieldName", "count");
        addArgs.put("type", "int");
        CallToolResult r1 = add.handle(null, req("add_field", addArgs));
        assertFalse(r1.isError(), r1.content().toString());
        assertTrue(Files.readString(srcDir.resolve("p/A.java")).contains("count"));

        UndoLastEditTool undo = new UndoLastEditTool(mgr, editMgr);
        CallToolResult r2 = undo.handle(null, req("undo_last_edit", Map.of("name", entry.name())));
        assertFalse(r2.isError(), r2.content().toString());

        String after = Files.readString(srcDir.resolve("p/A.java"));
        assertFalse(after.contains("count"), "Feld muss nach undo wieder weg sein: " + after);
        assertTrue(after.contains("value"), after);
    }

    @Test
    void undoWithoutHistoryFailsCleanly() throws Exception {
        ProjectEntry entry = projectWith("p/A.java", "package p;\n\npublic class A {\n}\n");
        var driver = new de.jare.rewisp.api.DefaultRewispDriver(mgr, editMgr);
        RewispException ex = assertThrows(RewispException.class, () -> driver.undoLastEdit(entry.name()));
        assertTrue(ex.getMessage().contains("Nothing to undo"), ex.getMessage());
    }
}
