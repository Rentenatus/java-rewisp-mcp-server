/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.rewrite;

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
import de.jare.rewisp.rewrite.RewriteEngine;
import de.jare.rewisp.testsupport.RewriteTestSupport;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * Tests for {@link TransformProjectTool} and {@link ListRecipesTool} (transform_project / list_recipes).
 *
 * @author Janusch Rentenatus
 */
class TransformProjectToolTest {

    @TempDir
    Path tempDir;
    private ProjectManager mgr;
    private TransformProjectTool tool;
    private ListRecipesTool listTool;
    private Path srcDir;

    @BeforeEach
    void setup() throws Exception {
        mgr = new ProjectManager();
        EditManager editMgr = new EditManager(tempDir.resolve("backups"));
        RewriteEngine engine = RewriteTestSupport.newEngine();
        tool = new TransformProjectTool(mgr, editMgr, engine);
        listTool = new ListRecipesTool(mgr, engine);
        srcDir = tempDir.resolve("src");
        Files.createDirectories(srcDir);
    }

    private ProjectEntry loadProject() throws Exception {
        return mgr.load(srcDir.toString(), null, null, true, true);
    }

    private static CallToolRequest req(Map<String, Object> args) {
        return new CallToolRequest("transform_project", args);
    }

    private static String text(CallToolResult r) {
        return r.content().toString();
    }

    @Test
    void listRecipes_listsRegisteredCatalog() {
        CallToolResult result = listTool.handle(null, new CallToolRequest("list_recipes", Map.of()));
        assertFalse(result.isError());
        String out = text(result);
        assertTrue(out.contains("replace-method-body"), out);
        assertTrue(out.contains("rename-symbol"), out);
        assertTrue(out.contains("allowedParameters"), out);
    }

    @Test
    void transformWithRecipeId_dryRunIsDefault_nothingWritten() throws Exception {
        Path file = srcDir.resolve("Calc.java");
        Files.writeString(file, """
            class Calc {
                int compute() {
                    return 1 + 1;
                }
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("className", "Calc", "methodName", "compute", "newBody", "return 42;"));
        // no dryRun argument -> must default to true
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        assertTrue(text(result).contains("DRY RUN"), text(result));
        assertTrue(Files.readString(file).contains("return 1 + 1;"), "dry run must not write");
        mgr.remove(entry.name());
    }

    @Test
    void transformWithRecipeId_appliesProjectWide() throws Exception {
        Path file = srcDir.resolve("Calc.java");
        Files.writeString(file, """
            class Calc {
                int compute() {
                    return 1 + 1;
                }
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("className", "Calc", "methodName", "compute", "newBody", "return 42;"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        assertTrue(Files.readString(file).contains("return 42;"));
        mgr.remove(entry.name());
    }

    @Test
    void transform_unknownParameter_rejectedHard() throws Exception {
        Files.writeString(srcDir.resolve("Calc.java"), """
            class Calc {
                int compute() {
                    return 1 + 1;
                }
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("className", "Calc", "methodName", "compute", "newBody", "return 42;",
                "bogusParam", "x"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError());
        assertTrue(text(result).contains("Unknown parameter"), text(result));
        assertTrue(text(result).contains("INVALID_PARAMS"), text(result));
        mgr.remove(entry.name());
    }

    @Test
    void transform_missingRecipeSource_invalidParams() throws Exception {
        Files.writeString(srcDir.resolve("Calc.java"), "class Calc {}\n");
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError());
        assertTrue(text(result).contains("recipeId"), text(result));
        mgr.remove(entry.name());
    }

    @Test
    void transform_externalYaml_changeType_applies() throws Exception {
        // Hard cutover: external OR YAML is rejected in the edit layer — use recipeId instead
        Files.writeString(srcDir.resolve("Buf.java"), "class Buf {\n    Old render() { return new Old(); }\n}\n");
        Files.writeString(srcDir.resolve("Old.java"), "class Old {}\n");
        ProjectEntry entry = loadProject();
        String yaml = """
            type: specs.openrewrite.org/v1beta/recipe
            name: demo.ChangeType
            displayName: Change Old to New
            recipeList:
              - org.openrewrite.java.ChangeType:
                  oldFullyQualifiedTypeName: Old
                  newFullyQualifiedTypeName: New
            """;
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeYaml", yaml);
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError(), text(result));
        assertTrue(text(result).contains("INVALID_PARAMS"), text(result));
        assertTrue(text(result).contains("no longer supported"), text(result));
        assertTrue(Files.readString(srcDir.resolve("Buf.java")).contains("Old render()"), "nothing written");
        mgr.remove(entry.name());
    }

    @Test
    void transform_externalYaml_dryRunShowsDiff_nothingWritten() throws Exception {
        // Hard cutover: external OR YAML rejected before any dry-run output
        Path file = srcDir.resolve("Buf.java");
        Files.writeString(file, "class Buf {\n    Old render() { return new Old(); }\n}\n");
        Files.writeString(srcDir.resolve("Old.java"), "class Old {}\n");
        ProjectEntry entry = loadProject();
        String yaml = """
            type: specs.openrewrite.org/v1beta/recipe
            name: demo.ChangeType
            displayName: Change Old to New
            recipeList:
              - org.openrewrite.java.ChangeType:
                  oldFullyQualifiedTypeName: Old
                  newFullyQualifiedTypeName: New
            """;
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeYaml", yaml);
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError(), text(result));
        assertTrue(text(result).contains("no longer supported"), text(result));
        assertTrue(Files.readString(file).contains("Old render()"), "nothing written");
        mgr.remove(entry.name());
    }

    @Test
    void transform_recipeFileOutsideAllowedRoots_securityError() throws Exception {
        // Hard cutover: recipeFile is rejected like any external OR YAML (INVALID_PARAMS, nothing read)
        Files.writeString(srcDir.resolve("Calc.java"), "class Calc {}\n");
        Path evil = tempDir.resolve("evil.yml");
        Files.writeString(evil, """
            type: specs.openrewrite.org/v1beta/recipe
            name: demo.Evil
            displayName: Evil
            recipeList:
              - org.openrewrite.java.ChangeType:
                  oldFullyQualifiedTypeName: java.lang.String
                  newFullyQualifiedTypeName: java.lang.String
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeFile", evil.toString());
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError());
        assertTrue(text(result).contains("INVALID_PARAMS"), text(result));
        assertTrue(text(result).contains("no longer supported"), text(result));
        mgr.remove(entry.name());
    }

    @Test
    void transform_scopeFiles_limitsTheRun() throws Exception {
        Path a = srcDir.resolve("A.java");
        Path b = srcDir.resolve("B.java");
        String body = """
            class %s {
                int f() {
                    return 1;
                }
            }
            """;
        Files.writeString(a, body.formatted("A"));
        Files.writeString(b, body.formatted("B"));
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("className", "A", "methodName", "f", "newBody", "return 2;"));
        args.put("scopeFiles", List.of("A.java"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        assertTrue(Files.readString(a).contains("return 2;"), Files.readString(a));
        assertTrue(Files.readString(b).contains("return 1;"), "B.java must stay untouched");
        mgr.remove(entry.name());
    }

    @Test
    void transform_patternHitsMultipleMethodsAcrossClasses() throws Exception {
        Path a = srcDir.resolve("A.java");
        Path b = srcDir.resolve("B.java");
        String body = """
            class %s {
                int f() {
                    return 1;
                }
                int g() {
                    return 9;
                }
            }
            """;
        Files.writeString(a, body.formatted("A"));
        Files.writeString(b, body.formatted("B"));
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("pattern", "*#f()", "newBody", "return 2;"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        assertTrue(Files.readString(a).contains("return 2;"), Files.readString(a));
        assertTrue(Files.readString(b).contains("return 2;"), Files.readString(b));
        // g() must stay untouched
        assertTrue(Files.readString(a).contains("return 9;"), Files.readString(a));
        assertTrue(Files.readString(b).contains("return 9;"), Files.readString(b));
        mgr.remove(entry.name());
    }

    @Test
    void transform_replaceMethodBody_targetsFieldLevelAnonymousClass() throws Exception {
        Path a = srcDir.resolve("A.java");
        Files.writeString(a, """
            class A {
                Runnable r = new Runnable() {
                    public void run() {
                        System.out.println("old");
                    }
                };
                void m() {}
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("className", "A$1", "methodName", "run",
                "newBody", "System.out.println(\"new\");"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        String out = Files.readString(a);
        assertTrue(out.contains("System.out.println(\"new\");"), out);
        assertTrue(!out.contains("old"), out);
        // Rest der Datei bleibt unberührt
        assertTrue(out.contains("void m() {}"), out);
        mgr.remove(entry.name());
    }

    @Test
    void transform_invalidPattern_rejectedAsInvalidParams() throws Exception {
        Files.writeString(srcDir.resolve("A.java"), "class A { int f() { return 1; } }\n");
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("pattern", "##not-a-pattern((", "newBody", "return 2;"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError());
        assertTrue(text(result).contains("INVALID_PARAMS"), text(result));
        assertTrue(text(result).contains("pattern"), text(result));
        mgr.remove(entry.name());
    }

    @Test
    void transform_removeMemberWithPattern_removesMatchingMethods() throws Exception {
        Path a = srcDir.resolve("A.java");
        Files.writeString(a, """
            class A {
                int obsolete() {
                    return 0;
                }
                int keep() {
                    return 1;
                }
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "remove-member");
        args.put("parameters", Map.of("scope", "method", "pattern", "*#obsolete()"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        String written = Files.readString(a);
        assertFalse(written.contains("obsolete"), written);
        assertTrue(written.contains("keep"), written);
        mgr.remove(entry.name());
    }

    @Test
    void transform_externalYaml_stockRecipe_applies() throws Exception {
        // Hard cutover: stock OR recipes via recipeYaml are no longer executed — hard error instead.
        // The lite equivalent is: recipeId=rename-symbol with className/oldName/newName.
        Path file = srcDir.resolve("Calc.java");
        Files.writeString(file, "class Calc {\n    int compute() {\n        return 1 + 1;\n    }\n}\n");
        ProjectEntry entry = loadProject();
        String yaml = """
            type: specs.openrewrite.org/v1beta/recipe
            name: demo.Rename
            displayName: Rename compute
            recipeList:
              - org.openrewrite.java.ChangeMethodName:
                  methodPattern: Calc#compute(..)
                  newMethodName: calculate
            """;
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeYaml", yaml);
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError(), text(result));
        assertTrue(text(result).contains("no longer supported"), text(result));
        assertTrue(Files.readString(file).contains("compute()"), "nothing written");
        mgr.remove(entry.name());
    }

    @Test
    void transform_externalYaml_unknownRecipe_failsHardNotSilent() throws Exception {
        // Hard cutover: any external YAML fails hard with INVALID_PARAMS (no silent drop, no OR load)
        Files.writeString(srcDir.resolve("Calc.java"), "class Calc {}\n");
        ProjectEntry entry = loadProject();
        String yaml = """
            type: specs.openrewrite.org/v1beta/recipe
            name: demo.Broken
            displayName: Broken
            recipeList:
              - org.openrewrite.java.ChangeLiteral:
                  oldLiteral: 1
                  newLiteral: 2
            """;
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeYaml", yaml);
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError(), text(result));
        assertTrue(text(result).contains("INVALID_PARAMS"), text(result));
        assertTrue(text(result).contains("no longer supported"), text(result));
        mgr.remove(entry.name());
    }

    @Test
    void transform_recipeId_missingScope_rejectedNotSilent() throws Exception {
        // Bugfix: scope is a required mode string for remove-member/rename-symbol
        Files.writeString(srcDir.resolve("Calc.java"), "class Calc { int f() { return 1; } }\n");
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "remove-member");
        args.put("parameters", Map.of("className", "Calc", "memberName", "f"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError(), text(result));
        assertTrue(text(result).contains("INVALID_PARAMS"), text(result));
        assertTrue(text(result).contains("scope"), text(result));
        mgr.remove(entry.name());
    }

    @Test
    void listRecipes_documentsScopeAndPatternParams() {
        CallToolResult result = listTool.handle(null, new CallToolRequest("list_recipes", Map.of()));
        assertFalse(result.isError());
        String out = text(result);
        assertTrue(out.contains("scope:** required mode string"), out);
        assertTrue(out.contains("pattern:** optional signature pattern"), out);
        assertTrue(out.contains("jsonCasted Lite Parser"), out);
    }

    @Test
    void transform_replaceMethodBody_preservesCommentIndentation() throws Exception {
        Path file = srcDir.resolve("Calc.java");
        Files.writeString(file, """
            class Calc {
                int compute() {
                    return 1 + 1;
                }
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("className", "Calc", "methodName", "compute",
                "newBody", "// compute the result\nint r = 1 + 1;\nreturn r;"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        String written = Files.readString(file);
        System.out.println("### WRITTEN:\n" + written);
        assertTrue(written.contains("    // compute the result"), written);
        mgr.remove(entry.name());
    }

    @Test
    void transform_addFieldWithIndex_insertsAtPosition() throws Exception {
        Path file = srcDir.resolve("Cfg.java");
        Files.writeString(file, """
            class Cfg {
                int a;
                int b;
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "add-field");
        args.put("parameters", Map.of("className", "Cfg", "fieldName", "first",
                "type", "int", "modifiers", "private", "index", "0"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        String written = Files.readString(file);
        System.out.println("### ADD-INDEX:\n" + written);
        assertTrue(written.indexOf("first") < written.indexOf("int a"), written);
        mgr.remove(entry.name());
    }

    @Test
    void transform_removeMemberField_transfersJavadocToNextMember() throws Exception {
        Path file = srcDir.resolve("Doc.java");
        Files.writeString(file, """
            class Doc {
                /** The old field. */
                int old;
                int next;
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "remove-member");
        args.put("parameters", Map.of("scope", "field", "className", "Doc", "memberName", "old"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        String written = Files.readString(file);
        System.out.println("### REMOVE-JAVADOC:\n" + written);
        assertFalse(written.contains("int old"), written);
        assertTrue(written.contains("/** The old field. */"), written);
        assertTrue(written.indexOf("/** The old field. */") < written.indexOf("int next"), written);
        mgr.remove(entry.name());
    }

    @Test
    void transform_externalYaml_replaceMethodBodyWithBodyParam_failsHard_notSilentEmpty() throws Exception {
        // Hard cutover: external YAML rejected — the lite equivalent is recipeId=replace-method-body
        // with newBody (unknown parameters there still fail hard, see transform_unknownParameter_rejectedHard)
        Path file = srcDir.resolve("Calc.java");
        Files.writeString(file, "class Calc {\n    int compute() {\n        return 1 + 1;\n    }\n}\n");
        ProjectEntry entry = loadProject();
        String yaml = """
            type: specs.openrewrite.org/v1beta/recipe
            name: demo.ReplaceBody
            displayName: Replace body
            recipeList:
              - de.jare.rewisp.rewrite.recipes.ReplaceMethodBodyRecipe:
                  className: Calc
                  methodName: compute
                  body: |
                    return 42;
            """;
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeYaml", yaml);
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError(), text(result));
        assertTrue(text(result).contains("INVALID_PARAMS"), text(result));
        assertTrue(Files.readString(file).contains("return 1 + 1;"), "body must stay unchanged");
        mgr.remove(entry.name());
    }

    @Test
    void transform_replaceMethodBody_patternMatchesAnonymousInnerClass() throws Exception {
        // Bugfix: Methoden in anonymen inneren Klassen (new X() { ... }) matchen jetzt
        Path file = srcDir.resolve("Host.java");
        Files.writeString(file, """
            class Host {
                Runnable r = new Runnable() {
                    public void run() {
                        System.out.println("old");
                    }
                };
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("pattern", "*#run(..)", "newBody", "System.out.println(\"new\");"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        assertTrue(Files.readString(file).contains("\"new\""), Files.readString(file));
        mgr.remove(entry.name());
    }

    @Test
    void transform_replaceMethodBody_classNameDollar1MatchesAnonymousInnerClass() throws Exception {
        Path file = srcDir.resolve("Host2.java");
        Files.writeString(file, """
            class Host2 {
                Runnable r = new Runnable() {
                    public void run() {
                        System.out.println("old");
                    }
                };
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("className", "Host2$1", "methodName", "run",
                "newBody", "System.out.println(\"new\");"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        assertTrue(Files.readString(file).contains("\"new\""), Files.readString(file));
        mgr.remove(entry.name());
    }

    @Test
    void transform_replaceMethodBody_doesNotRemoveMethodsInOtherClasses() throws Exception {
        Path tree = srcDir.resolve("JackEditTree.java");
        Path cont = srcDir.resolve("JackEditTreeContainer.java");
        Files.writeString(tree, """
            class JackEditTree {
                Object getModelCheckBox() { return null; }
            }
            """);
        Files.writeString(cont, """
            class JackEditTreeContainer {
                Object getModelCheckBox() { return "old"; }
                Object getDiffCheckBox() { return "old2"; }
            }
            """);
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("className", "JackEditTreeContainer", "methodName", "getModelCheckBox",
                "newBody", "return \"new\";"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        String c = Files.readString(cont);
        String t = Files.readString(tree);
        System.out.println("### CONTAINER:\n" + c + "\n### TREE:\n" + t);
        assertTrue(c.contains("getModelCheckBox"), c);
        assertTrue(c.contains("getDiffCheckBox"), c);
        assertTrue(c.contains("return \"new\";"), c);
        assertTrue(t.contains("getModelCheckBox"), t);
        mgr.remove(entry.name());
    }

    @Test
    void transform_externalYaml_replaceBody_keepsMethodDeclaration() throws Exception {
        // Hard cutover: external YAML rejected. The lite equivalent (recipeId=replace-method-body
        // with className/methodName/newBody) keeps the declaration and replaces only the body —
        // covered by transformWithRecipeId_appliesProjectWide.
        Files.createDirectories(srcDir.resolve("de/jare/tree/ui"));
        Path cont = srcDir.resolve("de/jare/tree/ui/JackEditTreeContainer.java");
        Files.writeString(cont, "package de.jare.tree.ui;\nclass JackEditTreeContainer {\n    Object modelToggle;\n    Object getModelCheckBox() { return left(); }\n}\n");
        ProjectEntry entry = loadProject();
        String yaml = """
            type: specs.openrewrite.org/v1beta/recipe
            name: demo.Replace
            displayName: Replace
            recipeList:
              - de.jare.rewisp.rewrite.recipes.ReplaceMethodBodyRecipe:
                  className: de.jare.tree.ui.JackEditTreeContainer
                  methodName: getModelCheckBox
                  newBody: |
                    return modelToggle;
            """;
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeYaml", yaml);
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertTrue(result.isError(), text(result));
        assertTrue(text(result).contains("no longer supported"), text(result));
        String c = Files.readString(cont);
        assertTrue(c.contains("getModelCheckBox"), c);
        assertTrue(c.contains("return left();"), "nothing written:\n" + c);
        mgr.remove(entry.name());
    }

    @Test
    void transform_removeMember_patternPlusClassName_hitsOnlyThatClass() throws Exception {
        // Bugfix: className schränkt den Pattern ein — sonst Wrong-Class-Hit auf gleichnamige Member
        Path a = srcDir.resolve("A.java");
        Path b = srcDir.resolve("B.java");
        String body = """
            class %s {
                int obsolete() {
                    return 0;
                }
            }
            """;
        Files.writeString(a, body.formatted("A"));
        Files.writeString(b, body.formatted("B"));
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "remove-member");
        args.put("parameters", Map.of("scope", "method", "className", "A", "pattern", "*#obsolete()"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        assertFalse(Files.readString(a).contains("obsolete"), Files.readString(a));
        assertTrue(Files.readString(b).contains("obsolete"), "B darf nicht angefasst werden:\n" + Files.readString(b));
        mgr.remove(entry.name());
    }

    @Test
    void transform_replaceMethodBody_patternPlusClassName_hitsOnlyThatClass() throws Exception {
        Path a = srcDir.resolve("A.java");
        Path b = srcDir.resolve("B.java");
        String body = """
            class %s {
                int run() {
                    return 1;
                }
            }
            """;
        Files.writeString(a, body.formatted("A"));
        Files.writeString(b, body.formatted("B"));
        ProjectEntry entry = loadProject();
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("recipeId", "replace-method-body");
        args.put("parameters", Map.of("className", "A", "pattern", "*#run(..)", "newBody", "return 42;"));
        args.put("dryRun", false);
        CallToolResult result = tool.handle(null, req(args));
        assertFalse(result.isError(), text(result));
        assertTrue(Files.readString(a).contains("return 42;"), Files.readString(a));
        assertTrue(Files.readString(a).contains("int run()"), Files.readString(a));
        assertTrue(Files.readString(b).contains("return 1;"), "B darf nicht angefasst werden:\n" + Files.readString(b));
        mgr.remove(entry.name());
    }
}
