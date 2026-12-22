/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.edit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.model.ProjectEntry;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * After the hard cutover to REWRITE Lite the edit tools no longer call a rewrite engine — a RAW
 * project without a build system must still work end to end (the lite edit path needs no
 * BuildContext). This test keeps that guarantee as a smoke test.
 *
 * @author Janusch Rentenatus
 */
class BuildContextPassThroughTest {

    @TempDir
    Path tempDir;
    private ProjectManager mgr;
    private AddAnnotationTool addAnno;
    private Path srcDir;

    @BeforeEach
    void setup() throws Exception {
        mgr = new ProjectManager();
        // engine is only an unused seam since the lite cutover — null is fine
        addAnno = new AddAnnotationTool(mgr, new EditManager(tempDir.resolve("backups")), null);
        srcDir = tempDir.resolve("src");
        Files.createDirectories(srcDir);
    }

    @Test
    void rawProjectWithoutBuildSystem_worksEndToEnd() throws Exception {
        Path file = srcDir.resolve("Ctx.java");
        Files.writeString(file, "class Ctx {\n  void handle() {}\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        CallToolResult result = addAnno.handle(null, req(entry.name(), "class", "Ctx", "Deprecated"));

        assertFalse(result.isError(), result.content().toString());
        String written = Files.readString(file);
        assertTrue(written.contains("@Deprecated"), written);
        mgr.remove(entry.name());
    }

    private static CallToolRequest req(String name, String targetType, String className, String annotation) {
        Map<String, Object> args = new HashMap<>();
        args.put("name", name);
        args.put("targetType", targetType);
        args.put("className", className);
        args.put("annotation", annotation);
        return new CallToolRequest("add_annotation", args);
    }
}
