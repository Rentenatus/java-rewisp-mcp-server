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

import de.jare.rewisp.testsupport.RewriteTestSupport;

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
 * Tests for {@link RemoveMemberTool}.
 * 
 * @author Janusch Rentenatus
 */
class RemoveMemberToolTest {

    @TempDir
    Path tempDir;
    private ProjectManager mgr;
    private EditManager editMgr;
    private RemoveMemberTool tool;
    private Path srcDir;

    @BeforeEach
    void setup() throws Exception {
        mgr = new ProjectManager();
        editMgr = new EditManager(tempDir.resolve("backups"));
        tool = new RemoveMemberTool(mgr, editMgr, RewriteTestSupport.newEngine());
        srcDir = tempDir.resolve("src");
        Files.createDirectories(srcDir);
    }

    @Test
    void safeModeRemovesUnreferencedMethod() throws Exception {
        Path file = srcDir.resolve("X.java");
        Files.writeString(file, "class X {\n  void unused() {}\n  int getValue() { return 0; }\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        CallToolResult result = tool.handle(null, req(entry.name(), "X", "unused", "method", "safe"));

        assertFalse(result.isError());
        assertFalse(Files.readString(file).contains("unused"));
        mgr.remove(entry.name());
    }

    @Test
    void safeModeRefusesReferencedMethod() throws Exception {
        Path file = srcDir.resolve("Y.java");
        Files.writeString(file, "class Y {\n  int getVal() { return 42; }\n  int caller() { return getVal(); }\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        CallToolResult result = tool.handle(null, req(entry.name(), "Y", "getVal", "method", "safe"));

        assertTrue(result.isError());
        assertTrue(result.content().toString().contains("isDomainError"));
        assertTrue(result.content().toString().contains("reference"));
        mgr.remove(entry.name());
    }

    @Test
    void hardModeRemovesAndWarnsDangling() throws Exception {
        Path file = srcDir.resolve("Z.java");
        Files.writeString(file, "class Z {\n  int getVal() { return 42; }\n  int caller() { return getVal(); }\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        CallToolResult result = tool.handle(null, req(entry.name(), "Z", "getVal", "method", "hard"));

        assertFalse(result.isError());
        assertTrue(result.content().toString().contains("Dangling"));
        mgr.remove(entry.name());
    }

    @Test
    void safeModeRemovesUnreferencedField() throws Exception {
        Path file = srcDir.resolve("Cfg.java");
        Files.writeString(file, "class Cfg {\n  int timeout = 5000;\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        CallToolResult result = tool.handle(null, req(entry.name(), "Cfg", "timeout", "field", "safe"));

        assertFalse(result.isError());
        assertFalse(Files.readString(file).contains("timeout"));
        mgr.remove(entry.name());
    }

    @Test
    void hardModeRemovesOneOfMultiFieldDeclaration() throws Exception {
        // "int x, y;" — removing x must not delete y.
        Path file = srcDir.resolve("E.java");
        Files.writeString(file, "class E {\n    int x, y;\n    int z;\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        CallToolResult result = tool.handle(null, req(entry.name(), "E", "x", "field", "hard"));

        assertFalse(result.isError());
        String written = Files.readString(file);
        assertFalse(written.contains("int x"));
        assertTrue(written.contains("int y"));
        assertTrue(written.contains("int z"));
        mgr.remove(entry.name());
    }

    @Test
    void hardModeRemovesInitializedFieldFromMultiDeclaration() throws Exception {
        Path file = srcDir.resolve("F.java");
        Files.writeString(file, "class F {\n    int a = 1, b = 2;\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        CallToolResult result = tool.handle(null, req(entry.name(), "F", "b", "field", "hard"));

        assertFalse(result.isError());
        String written = Files.readString(file);
        assertTrue(written.contains("int a = 1"));
        assertFalse(written.contains("b = 2"));
        mgr.remove(entry.name());
    }

    @Test
    void overloadedMethodErrorsWithoutSignature() throws Exception {
        Path file = srcDir.resolve("Over.java");
        Files.writeString(file, "class Over {\n  int process(int x) { return x; }\n  String process(String s) { return s; }\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        CallToolResult result = tool.handle(null, req(entry.name(), "Over", "process", "method", "hard"));

        assertTrue(result.isError());
        assertTrue(result.content().toString().contains("isDomainError"));
        assertTrue(result.content().toString().contains("Multiple methods"));
        mgr.remove(entry.name());
    }

    @Test
    void overloadedMethodRemovedWithSignature() throws Exception {
        Path file = srcDir.resolve("Over2.java");
        Files.writeString(file, "class Over2 {\n  int process(int x) { return x; }\n  String process(String s) { return s; }\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        CallToolResult result = tool.handle(null, reqWithSig(entry.name(), "Over2", "process", "method", "hard", "int"));

        assertFalse(result.isError());
        String written = Files.readString(file);
        assertFalse(written.contains("process(int"));
        assertTrue(written.contains("process(String"));
        mgr.remove(entry.name());
    }

    @Test
    void hardModeRemovesSingleLineMethodWithoutDeletingSibling() throws Exception {
        // All methods on one line: removing one must not delete the others or the
        // class. The line-based removal used to drop the entire shared line.
        Path file = srcDir.resolve("SL.java");
        Files.writeString(file, "class SL { int getX() { return 0; } int getY() { return 1; } }");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);

        CallToolResult result = tool.handle(null, req(entry.name(), "SL", "getX", "method", "hard"));

        assertFalse(result.isError(), () -> result.content().toString());
        String written = Files.readString(file);
        assertFalse(written.contains("getX"), "getX must be removed:\n" + written);
        assertTrue(written.contains("int getY() { return 1; }"), "getY must survive:\n" + written);
        assertTrue(written.contains("class SL"), "class header must survive:\n" + written);
        mgr.remove(entry.name());
    }

    private static CallToolRequest req(String name, String className, String memberName,
            String scope, String mode) {
        Map<String, Object> args = new HashMap<>();
        args.put("name", name);
        args.put("className", className);
        args.put("memberName", memberName);
        args.put("scope", scope);
        args.put("mode", mode);
        return new CallToolRequest("remove_member", args);
    }

    private static CallToolRequest reqWithSig(String name, String className, String memberName,
            String scope, String mode, String signature) {
        Map<String, Object> args = new HashMap<>();
        args.put("name", name);
        args.put("className", className);
        args.put("memberName", memberName);
        args.put("scope", scope);
        args.put("mode", mode);
        args.put("signature", signature);
        return new CallToolRequest("remove_member", args);
    }

    // ========== New Tests for OpenRewrite Migration ==========

    @Test
    void testToolName() {
        var projectManager = new de.jare.rewisp.ProjectManager();
        var editManager = new de.jare.rewisp.edit.EditManager();
        
        RemoveMemberTool tool = new RemoveMemberTool(projectManager, editManager, RewriteTestSupport.newEngine());
        
        assertTrue(tool.toolName().equals("remove_member"));
    }

    @Test
    void testToolDescriptionContainsRewrite() {
        var projectManager = new de.jare.rewisp.ProjectManager();
        var editManager = new de.jare.rewisp.edit.EditManager();
        
        RemoveMemberTool tool = new RemoveMemberTool(projectManager, editManager, RewriteTestSupport.newEngine());
        
        String description = tool.toolDescription();
        assertTrue(description.contains("REWRITE"));
        assertTrue(description.contains("Remove a method"));
        assertTrue(description.contains("OpenRewrite"));
    }

    @Test
    void testToolProperties() {
        var projectManager = new de.jare.rewisp.ProjectManager();
        var editManager = new de.jare.rewisp.edit.EditManager();
        
        RemoveMemberTool tool = new RemoveMemberTool(projectManager, editManager, RewriteTestSupport.newEngine());
        
        var props = tool.toolProperties();
        
        assertFalse(props == null);
        assertTrue(props.size() >= 5);
        assertTrue(props.containsKey("name"));
        assertTrue(props.containsKey("className"));
        assertTrue(props.containsKey("memberName"));
        assertTrue(props.containsKey("scope"));
        assertTrue(props.containsKey("mode"));
        assertTrue(props.containsKey("signature"));
    }

    @Test
    void testToolRequired() {
        var projectManager = new de.jare.rewisp.ProjectManager();
        var editManager = new de.jare.rewisp.edit.EditManager();
        
        RemoveMemberTool tool = new RemoveMemberTool(projectManager, editManager, RewriteTestSupport.newEngine());
        
        var required = tool.toolRequired();
        
        assertFalse(required == null);
        assertTrue(required.size() >= 3);
        assertTrue(required.contains("name"));
        assertTrue(required.contains("className"));
        assertTrue(required.contains("memberName"));
    }

    @Test
    void testNewConstructorWithAllParameters() {
        var projectManager = new de.jare.rewisp.ProjectManager();
        var editManager = new de.jare.rewisp.edit.EditManager();
        var rewriteEngine = new de.jare.rewisp.rewrite.OpenRewriteEngineImpl(
                new de.jare.rewisp.rewrite.YamlRecipeRegistry());

        // This should not throw
        RemoveMemberTool tool = new RemoveMemberTool(
            projectManager, editManager, rewriteEngine
        );

        assertFalse(tool == null);
        assertTrue(tool.toolName().equals("remove_member"));
    }

    @Test
    void scopeOmitted_autoDetectsField() throws Exception {
        // F3: ohne scope wird ein Feld als solches erkannt (nicht MEMBER_NOT_FOUND "Method ...")
        Path file = srcDir.resolve("Cfg2.java");
        Files.writeString(file, "class Cfg2 {\n  int fieldTypeNodeIndex = 3;\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("className", "Cfg2");
        args.put("memberName", "fieldTypeNodeIndex");
        args.put("mode", "safe");
        CallToolResult result = tool.handle(null, new CallToolRequest("remove_member", args));
        assertFalse(result.isError(), result.content().toString());
        assertFalse(Files.readString(file).contains("fieldTypeNodeIndex"), Files.readString(file));
        mgr.remove(entry.name());
    }

    @Test
    void scopeOmitted_stillFindsMethod() throws Exception {
        Path file = srcDir.resolve("X2.java");
        Files.writeString(file, "class X2 {\n  void unused() {}\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("className", "X2");
        args.put("memberName", "unused");
        args.put("mode", "safe");
        CallToolResult result = tool.handle(null, new CallToolRequest("remove_member", args));
        assertFalse(result.isError(), result.content().toString());
        assertFalse(Files.readString(file).contains("unused"), Files.readString(file));
        mgr.remove(entry.name());
    }

    @Test
    void memberNotFound_hintsAtOtherKind() throws Exception {
        // explizites scope=method, aber nur ein Feld existiert -> Hinweis auf scope="field"
        Path file = srcDir.resolve("Cfg3.java");
        Files.writeString(file, "class Cfg3 {\n  int onlyField = 1;\n}\n");
        ProjectEntry entry = mgr.load(srcDir.toString(), null, null, true, true);
        CallToolResult result = tool.handle(null, req(entry.name(), "Cfg3", "onlyField", "method", "safe"));
        assertTrue(result.isError(), result.content().toString());
        assertTrue(result.content().toString().contains("MEMBER_NOT_FOUND"), result.content().toString());
        assertTrue(result.content().toString().contains("use scope="), result.content().toString());
        mgr.remove(entry.name());
    }
}
