/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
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

package de.jare.rewisp.tools.edit;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.model.ProjectEntry;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Tests for {@link EditLineTool}.
 *
 * @author Janusch Rentenatus
 */
class EditLineToolTest {

    @TempDir
    Path tempDir;
    private ProjectManager mgr;
    private EditManager editMgr;
    private EditLineTool tool;
    private Path srcDir;

    @BeforeEach
    void setup() throws Exception {
        mgr = new ProjectManager();
        editMgr = new EditManager(tempDir.resolve("backups"));
        tool = new EditLineTool(mgr, editMgr);
        srcDir = tempDir.resolve("src");
        Files.createDirectories(srcDir);
    }

    @Test
    void replaceSingleLine() throws Exception {
        Path file = srcDir.resolve("A.java");
        Files.writeString(file, "class A {\nint x;\nint y;\n}\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult result = tool.handle(
                null, mockRequest(entry.name(), file.toString(), 2, "int z = 42;"));

        assertFalse(result.isError());
        String[] lines = Files.readString(file).split("\n");
        assertEquals("int z = 42;", lines[1].trim());
    }

    /** AP-1.1 / ED:E-01: zweiter edit_line in einer Transaktion muss den ersten sehen. */
    @Test
    void twoLineEditsInTransaction_bothSurviveCommit() throws Exception {
        Path file = srcDir.resolve("T.java");
        Files.writeString(file, "class T {\nint a;\nint b;\n}\n");
        ProjectEntry entry = loadProject(file);

        editMgr.beginTransaction();
        assertFalse(tool.handle(null, mockRequest(entry.name(), file.toString(), 2, "int a1;")).isError());
        assertFalse(tool.handle(null, mockRequest(entry.name(), file.toString(), 3, "int b1;")).isError());
        assertTrue(editMgr.commitTransaction());

        String written = Files.readString(file);
        assertTrue(written.contains("int a1;"), "erste Aenderung darf nicht verloren gehen: " + written);
        assertTrue(written.contains("int b1;"), written);
    }

    /** N115: zwei edit_line-Aufrufe hintereinander (ohne externes Reload dazwischen) muessen gehen —
     *  der Snapshot wird nach dem eigenen Write frisch von der Platte geholt (self-refresh). */
    @Test
    void twoSequentialEditsWithoutReload_work() throws Exception {
        Path file = srcDir.resolve("S.java");
        Files.writeString(file, "class S {\nint a;\nint b;\n}\n");
        ProjectEntry entry = loadProject(file);

        assertFalse(tool.handle(null, mockRequest(entry.name(), file.toString(), 2, "int a1;")).isError());
        CallToolResult second = tool.handle(null, mockRequest(entry.name(), file.toString(), 3, "int b1;"));
        assertFalse(second.isError(), second.content().toString());

        String written = Files.readString(file);
        assertTrue(written.contains("int a1;"), written);
        assertTrue(written.contains("int b1;"), written);
    }

    /** AP-1.9 / ED:E-48: nach eigenem Edit bleibt eine spaetere externe Aenderung erkennbar. */
    @Test
    void externalChangeAfterOwnEdit_isStillDetected() throws Exception {
        Path file = srcDir.resolve("X.java");
        Files.writeString(file, "class X {\nint a;\nint b;\n}\n");
        ProjectEntry entry = loadProject(file);

        assertFalse(tool.handle(null, mockRequest(entry.name(), file.toString(), 2, "int a1;")).isError());
        Files.writeString(file, "class X {\nint a1;\nint b;\n// extern\n}\n");

        var second = tool.handle(null, mockRequest(entry.name(), file.toString(), 3, "int b1;"));
        assertTrue(second.isError(), "fail-closed bei stale Snapshot");
        assertTrue(second.content().toString().contains("Stale snapshot"), second.content().toString());
        assertTrue(Files.readString(file).contains("// extern"));
    }

    @Test
    void replaceLineInCRLFFile() throws Exception {
        Path file = srcDir.resolve("B.java");
        Files.writeString(file, "class B {\r\nint x;\r\n}\r\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult result = tool.handle(
                null, mockRequest(entry.name(), file.toString(), 2, "int y;"));

        assertFalse(result.isError());
        String written = Files.readString(file);
        assertTrue(written.contains("\r\n"), "CRLF should be preserved");
        assertTrue(written.contains("int y;"));
    }

    @Test
    void lineNumberOutOfRange() throws Exception {
        Path file = srcDir.resolve("C.java");
        Files.writeString(file, "class C {}\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult result = tool.handle(
                null, mockRequest(entry.name(), file.toString(), 99, "int x;"));

        assertTrue(result.isError());
        assertTrue(result.content().toString().contains("isDomainError"));
    }

    @Test
    void phantomTrailingLineNotAddressable() throws Exception {
        // File "class C {}\n" has 1 content line + a trailing newline. The
        // trailing newline must not create a replaceable phantom "line 2".
        Path file = srcDir.resolve("C2.java");
        Files.writeString(file, "class C {}\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult result = tool.handle(
                null, mockRequest(entry.name(), file.toString(), 2, "int x;"));

        assertTrue(result.isError());
        assertTrue(result.content().toString().contains("isDomainError"));
        // Trailing newline must be preserved (not dropped by a phantom edit).
        String written = Files.readString(file);
        assertTrue(written.endsWith("\n"), "trailing newline must be preserved");
        assertFalse(written.contains("int x;"));
    }

    @Test
    void replaceLastContentLinePreservesTrailingNewline() throws Exception {
        Path file = srcDir.resolve("C3.java");
        Files.writeString(file, "class C {\nint x;\n}\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult result = tool.handle(
                null, mockRequest(entry.name(), file.toString(), 3, "} // closed"));

        assertFalse(result.isError());
        String written = Files.readString(file);
        assertTrue(written.endsWith("\n"), "trailing newline must be preserved");
        assertTrue(written.contains("} // closed"));
    }

    @Test
    void lineNumberZero() throws Exception {
        Path file = srcDir.resolve("D.java");
        Files.writeString(file, "class D {}\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult result = tool.handle(
                null, mockRequest(entry.name(), file.toString(), 0, "int x;"));

        assertTrue(result.isError());
        assertTrue(result.content().toString().contains("isDomainError"));
    }

    @Test
    void crInNewContentStripped() throws Exception {
        Path file = srcDir.resolve("E.java");
        Files.writeString(file, "class E {\nint x;\n}\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult result = tool.handle(
                null, mockRequest(entry.name(), file.toString(), 2, "int y;\r\n"));

        assertFalse(result.isError());
        String written = Files.readString(file);
        assertFalse(written.contains("int y;\r"));
        assertTrue(written.contains("int y;"));
        // A trailing \n in newContent must not create a spurious blank line.
        assertFalse(written.contains("int y;\n\n"), "trailing newline must not create a blank line");
    }

    @Test
    void trailingNewlineInNewContentStripped() throws Exception {
        // newContent with a trailing \n (LF only, no CR) must also not create
        // a blank line — the line ending is added by the join, not by the caller.
        Path file = srcDir.resolve("E2.java");
        Files.writeString(file, "class E {\nint x;\n}\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult result = tool.handle(
                null, mockRequest(entry.name(), file.toString(), 2, "int y;\n"));

        assertFalse(result.isError());
        String written = Files.readString(file);
        assertFalse(written.contains("int y;\n\n"), "trailing LF must not create a blank line");
        assertTrue(written.contains("int y;\n}\n"));
    }

    @Test
    void nonEditableProjectRejected() throws Exception {
        Path file = srcDir.resolve("F.java");
        Files.writeString(file, "class F {}\n");
        ProjectEntry entry = mgr.load(tempDir.toString(), "readOnly", null, true, false);

        assertThrows(IllegalArgumentException.class, () ->
            tool.handle(null, mockRequest("readOnly", file.toString(), 1, "class F { int x; }")));

        mgr.remove(entry.name());
    }

    @Test
    void relativePathResolvedAgainstSourceRoot() throws Exception {
        // Maven-style layout: project root contains src/main/java/com/example/Foo.java.
        // A relative path like "com/example/Foo.java" must resolve against the
        // source root (src/main/java), not the project root.
        Path projRoot = tempDir.resolve("mavenproj");
        Path srcRoot = projRoot.resolve("src/main/java/com/example");
        Files.createDirectories(srcRoot);
        Path file = srcRoot.resolve("Foo.java");
        Files.writeString(file, "package com.example;\n\nclass Foo {\n    int x;\n}\n");
        // Minimal pom.xml so the loader detects MAVEN
        Files.writeString(projRoot.resolve("pom.xml"),
                "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion>"
                + "<groupId>test</groupId><artifactId>test</artifactId><version>1</version>"
                + "</project>");
        ProjectEntry entry = mgr.load(projRoot.toString(), "mavenproj", null, true, true);

        CallToolResult result = tool.handle(
                null, mockRequest("mavenproj", "com/example/Foo.java", 4, "    int z = 99;"));

        assertFalse(result.isError(), () -> result.content().toString());
        String written = Files.readString(file);
        assertTrue(written.contains("int z = 99;"), "relative path edit must reach the file:\n" + written);
        mgr.remove("mavenproj");
    }

    private ProjectEntry loadProject(Path file) throws Exception {
        Path projDir = file.getParent().getParent();
        ProjectEntry entry = mgr.load(projDir.toString(), null, null, true, true);
        mgr.remove(entry.name());
        entry = mgr.load(file.getParent().toString(), null, null, true, true);
        return entry;
    }

    private static CallToolRequest mockRequest(String name, String file,
            int lineNumber, String newContent) {
        return mockRequest(name, file, lineNumber, newContent, null);
    }

    private static CallToolRequest mockRequest(String name, String file,
            int lineNumber, String newContent, Boolean validate) {
        Map<String, Object> args = new HashMap<>();
        args.put("name", name);
        args.put("file", file);
        args.put("lineNumber", lineNumber);
        args.put("newContent", newContent);
        if (validate != null) args.put("validate", validate);
        return new CallToolRequest("edit_line", args);
    }

    /** N128: edit_line, der die Datei syntaktisch kaputt macht, wird abgelehnt (Default validate=true). */
    @Test
    void validateGuardRejectsLineThatBreaksJavaSyntax() throws Exception {
        Path file = srcDir.resolve("V.java");
        Files.writeString(file, "class V {\nint x;\n}\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult r = tool.handle(null, mockRequest(entry.name(), file.toString(), 2, "return 1;"));

        assertTrue(r.isError(), "kaputt machender Edit muss abgelehnt werden");
        assertTrue(r.content().toString().contains("unparseable"), r.content().toString());
        assertEquals("class V {\nint x;\n}\n", Files.readString(file), "Datei darf nicht geschrieben worden sein");
    }

    /** N128: mit validate=false wird trotzdem geschrieben. */
    @Test
    void validateFalseWritesAnyway() throws Exception {
        Path file = srcDir.resolve("W.java");
        Files.writeString(file, "class W {\nint x;\n}\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult r = tool.handle(null, mockRequest(entry.name(), file.toString(), 2, "return 1;", false));

        assertFalse(r.isError(), r.content().toString());
        assertTrue(Files.readString(file).contains("return 1;"));
    }

    /** N128: syntaktisch sauberer Edit geht weiterhin durch (Default). */
    @Test
    void validateGuardAllowsValidEdit() throws Exception {
        Path file = srcDir.resolve("U.java");
        Files.writeString(file, "class U {\nint x;\n}\n");
        ProjectEntry entry = loadProject(file);

        CallToolResult r = tool.handle(null, mockRequest(entry.name(), file.toString(), 2, "int y = 1;"));

        assertFalse(r.isError(), r.content().toString());
        assertTrue(Files.readString(file).contains("int y = 1;"));
    }

    @Test
    void absoluteFilePath_matchesSnapshot() throws Exception {
        // F1: Snapshot-Lookup darf nicht an absoluten vs. relativen Keys scheitern
        Path file = srcDir.resolve("Calc.java");
        Files.writeString(file, "class Calc {\n    int f() { return 1; }\n}\n");
        ProjectEntry entry = loadProject(file);
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("file", file.toAbsolutePath().toString()); // absoluter Pfad
        args.put("lineNumber", 2);
        args.put("newContent", "    int f() { return 2; }");
        CallToolResult result = tool.handle(null, new CallToolRequest("edit_line", args));
        assertFalse(result.isError(), result.content().toString());
        assertTrue(Files.readString(file).contains("return 2;"), Files.readString(file));
        mgr.remove(entry.name());
    }

    @Test
    void staleSnapshot_externalChange_rejectsUnlessFingerprintMatches() throws Exception {
        // F2: fail-closed — nach externer Änderung wird edit_line ohne passenden expectedFingerprint abgelehnt
        Path file = srcDir.resolve("Calc.java");
        Files.writeString(file, "class Calc {\n    int f() { return 1; }\n}\n");
        ProjectEntry entry = loadProject(file);
        // externe Änderung an der Platte (Snapshot ist jetzt stale)
        Files.writeString(file, "class Calc {\n    // comment\n    int f() { return 1; }\n}\n");
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("file", "Calc.java");
        args.put("lineNumber", 2);
        args.put("newContent", "    int f() { return 9; }");
        CallToolResult result = tool.handle(null, new CallToolRequest("edit_line", args));
        assertTrue(result.isError(), result.content().toString());
        assertTrue(result.content().toString().contains("Stale snapshot"), result.content().toString());
        assertTrue(result.content().toString().contains("currentFingerprint"), result.content().toString());
        // Datei unverändert
        assertTrue(Files.readString(file).contains("// comment"), Files.readString(file));
        assertTrue(Files.readString(file).contains("return 1;"), Files.readString(file));
        mgr.remove(entry.name());
    }
}
