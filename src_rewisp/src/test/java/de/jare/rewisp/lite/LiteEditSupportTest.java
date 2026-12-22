/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.lite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.javaparser.lite.LiteCompilationUnit;
import de.jare.rewisp.api.RewispException;

class LiteEditSupportTest {

    @TempDir
    Path tmp;

    private Path javaFile(String name, String content) throws Exception {
        Path f = tmp.resolve(name);
        Files.writeString(f, content);
        return f;
    }

    @Test
    void parse_brokenCode_yieldsErrorNodesNotException() throws Exception {
        Path f = javaFile("Broken.java", "class Broken {\n  void m( {\n    int x = ;\n  }\n}\n");
        LiteCompilationUnit unit = LiteEditSupport.parse(f);
        assertNotNull(unit);
        assertTrue(!unit.getErrors().isEmpty() || unit.getTypes().get(0).getErrors().size() > 0,
                "parse errors must surface as ERROR nodes");
    }

    @Test
    void addField_appendsAndPrints() throws Exception {
        Path f = javaFile("Cfg.java", "package p;\nclass Cfg {\n    int a;\n}\n");
        String out = LiteEditSupport.addField(f, "p.Cfg", "timeout", "int", "private", "5000", null, null);
        assertTrue(out.contains("private int timeout = 5000;"), out);
        assertTrue(out.contains("int a;"), out);
    }

    @Test
    void addField_withIndex_insertsAtPosition() throws Exception {
        Path f = javaFile("Cfg2.java", "class Cfg2 {\n    int a;\n    int b;\n}\n");
        String out = LiteEditSupport.addField(f, "Cfg2", "first", "int", null, null, 0, null);
        assertTrue(out.indexOf("first") < out.indexOf("int a;"), out);
    }

    @Test
    void addField_duplicate_failsHard() throws Exception {
        Path f = javaFile("Cfg3.java", "class Cfg3 {\n    int a;\n}\n");
        RewispException e = assertThrows(RewispException.class,
                () -> LiteEditSupport.addField(f, "Cfg3", "a", "int", null, null, null, null));
        assertEquals("FIELD_EXISTS", e.code());
    }

    @Test
    void findType_nestedByDollarName() throws Exception {
        Path f = javaFile("Outer.java", "class Outer {\n    class Inner {}\n}\n");
        LiteCompilationUnit unit = LiteEditSupport.parse(f);
        assertNotNull(LiteEditSupport.findType(unit, "Outer$Inner"));
        assertNotNull(LiteEditSupport.findType(unit, "Outer.Inner"));
        assertNotNull(LiteEditSupport.findType(unit, "Outer"));
    }

    @Test
    void removeMember_multiDeclaration_removesOnlyThatVariable() throws Exception {
        // jc a4e77c9: Mehrfach-Deklarationen sind separate FieldDecls im Lite-Modell
        Path f = javaFile("E.java", "class E {\n    int x, y;\n    int z;\n}\n");
        String out = LiteEditSupport.removeMember(f, "E", "x", "field", null);
        assertTrue(out.contains("y"), out);
        assertTrue(!out.contains(" x,") && !out.contains("int x"), out);
        assertTrue(out.contains("z"), out);
    }

    @Test
    void removeMember_methodTransfersJavadoc() throws Exception {
        Path f = javaFile("Doc.java", "class Doc {\n    /** The old field. */\n    int old;\n    int next;\n}\n");
        String out = LiteEditSupport.removeMember(f, "Doc", "old", "field", null);
        assertTrue(!out.contains("int old"), out);
        assertTrue(out.contains("The old field."), out);
        assertTrue(out.indexOf("The old field.") < out.indexOf("int next"), out);
    }

    @Test
    void renameMember_method_renamesAllOverloads() throws Exception {
        Path f = javaFile("R.java", "class R {\n    void go() {}\n    void go(int x) {}\n    int go(String s) { return 0; }\n}\n");
        String out = LiteEditSupport.renameMember(f, "R", "go", "run", "method");
        assertTrue(!out.contains("go("), out);
        assertTrue(out.contains("run("), out);
    }

    @Test
    void renameMember_class_renamesTypeAndConstructor() throws Exception {
        Path f = javaFile("Old.java", "class Old {\n    Old() {}\n    void m() { new Old(); }\n}\n");
        String out = LiteEditSupport.renameMember(f, "Old", "Old", "New", "class");
        assertTrue(out.contains("class New"), out);
        assertTrue(out.contains("New()"), out);
        assertTrue(!out.contains("class Old"), out);
    }

    @Test
    void renameAtReferences_splicesOnlyAtGivenSites() {
        String src = "class U {\n    void go(Foo f, Foo g) { f.run(); g.run(); }\n}\n";
        // nur die zweite Referenz (g.run) — line 2, ab Spalte von g.run()
        int col = src.split("\n")[1].indexOf("g.run()") + 1;
        var occ = LiteEditSupport.renameAtReferences(src, "run", "execute",
                java.util.List.of(new LiteEditSupport.RefSite(2, col)));
        assertEquals(1, occ.count());
        assertTrue(occ.content().contains("f.run(); g.execute();"), occ.content());
    }

    @Test
    void renameAtReferences_neverTouchesStringsOrComments() {
        String src = "class U {\n    String s = \"run\"; // run()\n    void m() { run(); }\n}\n";
        int col = src.split("\n")[2].indexOf("run()") + 1;
        var occ = LiteEditSupport.renameAtReferences(src, "run", "go",
                java.util.List.of(new LiteEditSupport.RefSite(3, col)));
        assertEquals(1, occ.count());
        assertTrue(occ.content().contains("\"run\""), occ.content());
        assertTrue(occ.content().contains("// run()"), occ.content());
        assertTrue(occ.content().contains("go();"), occ.content());
    }

    @Test
    void renameAtReferences_renamesStaticImportMember() {
        String src = "package p;\nimport static p.Util.helper;\nclass U { int a() { return helper(); } }\n";
        var occ = LiteEditSupport.renameAtReferences(src, "helper", "assist", java.util.List.of());
        assertEquals(1, occ.count());
        assertTrue(occ.content().contains("import static p.Util.assist;"), occ.content());
        assertTrue(occ.content().contains("return helper();"), occ.content());
    }

    @Test
    void addMethod_constructorAndBodyIndent() throws Exception {
        Path f = javaFile("C.java", "class C {\n    int x;\n}\n");
        String out = LiteEditSupport.addMethod(f, "C", "C", null, "int x", "public",
                "this.x = x;", null);
        assertTrue(out.contains("public C(int x) {"), out);
        assertTrue(out.contains("this.x = x;"), out);
        assertTrue(!out.contains(" void C("), out);
    }

    @Test
    void addMethod_interfaceBodyGetsDefault_andNoBodyGetsSemicolon() throws Exception {
        Path f = javaFile("I.java", "interface I {\n}\n");
        String withBody = LiteEditSupport.addMethod(f, "I", "run", "void", null, null,
                "go();", null);
        assertTrue(withBody.contains("default void run()"), withBody);
        String noBody = LiteEditSupport.addMethod(f, "I", "stop", "void", null, null, null, null);
        assertTrue(noBody.contains("void stop();"), noBody);
        // concrete class without body -> empty braces
        Path g = javaFile("G.java", "class G {\n}\n");
        String empty = LiteEditSupport.addMethod(g, "G", "m", "void", null, "public", null, null);
        assertTrue(empty.contains("public void m() {"), empty);
    }

    @Test
    void editAnnotation_addEditRemoveOnMethodAndClass() throws Exception {
        Path f = javaFile("A.java", "class A {\n    int x;\n    void m() {}\n}\n");
        String added = LiteEditSupport.editAnnotation(f, "A", "method", "m", "add", "Deprecated", null);
        assertTrue(added.contains("@Deprecated"), added);
        assertTrue(added.contains("void m()"), added);
        String edited = LiteEditSupport.editAnnotation(f, "A", "method", "m", "add", "SuppressWarnings",
                "\"unchecked\"");
        // edit on the file that now has @Deprecated via raw source
        String src = "class A {\n    @Deprecated\n    void m() {}\n}\n";
        Path f2 = javaFile("A2.java", src);
        String edited2 = LiteEditSupport.editAnnotation(f2, "A", "method", "m", "edit", "Deprecated",
                "since=\"2\"");
        assertTrue(edited2.contains("@Deprecated(since=\"2\")"), edited2);
        String removed = LiteEditSupport.editAnnotation(f2, "A", "method", "m", "remove", "Deprecated", null);
        assertTrue(!removed.contains("@Deprecated"), removed);
        assertTrue(removed.contains("void m()"), removed);
        // class target
        String cls = LiteEditSupport.editAnnotation(f, "A", "class", null, "add", "a.b.Foo", "x=1");
        assertTrue(cls.contains("@a.b.Foo(x=1)"), cls);
        assertTrue(edited.contains("@SuppressWarnings(\"unchecked\")"), edited);
    }

    @Test
    void moveClassDecl_replacesPackageLineByteExact() {
        String src = "package a.b;\n\nclass C {\n    String s = \"x\";\n}\n";
        String out = LiteEditSupport.moveClassDecl(src, "a.b", "c.d", java.util.List.of());
        assertEquals("package c.d;\n\nclass C {\n    String s = \"x\";\n}\n", out);
        // default package: Zeile entfernen
        String out2 = LiteEditSupport.moveClassDecl("package a.b;\nclass C {}\n", "a.b", "", null);
        assertEquals("class C {}\n", out2);
        // Imports werden ergänzt
        String out3 = LiteEditSupport.moveClassDecl(src, "a.b", "c.d", java.util.List.of("a.b.Helper"));
        assertTrue(out3.contains("import a.b.Helper;"), out3);
        assertTrue(out3.contains("package c.d;"), out3);
    }

    @Test
    void retargetClassRefs_rewritesImportAndQualifiedUsage() {
        String src = "package p;\nimport a.Old;\nclass U {\n    Old o;\n    a.Old q;\n}\n";
        var upd = LiteEditSupport.retargetClassRefs(src, "a.Old", "b.New", "Old",
                java.util.List.of(new LiteEditSupport.RefSite(4, 5), new LiteEditSupport.RefSite(5, 5)));
        assertTrue(upd.content().contains("import b.New;"), upd.content());
        assertTrue(upd.content().contains("b.New q;"), upd.content());
        assertTrue(upd.needsImport(), "unqualified 'Old o' needs the import");
        assertTrue(upd.content().contains("Old o;"), upd.content());
    }

    @Test
    void rewriteSignature_changesReturnTypeAndParams() throws Exception {
        Path f = javaFile("S.java", "class S {\n    Object get(int id) { return null; }\n}\n");
        String out = LiteEditSupport.rewriteSignature(f, "S", "get", "String", "String key, int idx", null);
        assertTrue(out.contains("String get(String key, int idx)"), out);
        assertTrue(!out.contains("Object get("), out);
        // null -> unverändert
        String out2 = LiteEditSupport.rewriteSignature(f, "S", "get", null, null, null);
        assertTrue(out2.contains("Object get(int id)"), out2);
    }

    @Test
    void markCallers_insertsTodoAtSiteLines() {
        String src = "class E {\n  void handle(int x) {}\n  void caller() { handle(42); }\n}\n";
        String out = LiteEditSupport.markCallers(src, "handle",
                java.util.List.of(new LiteEditSupport.RefSite(3, 20)));
        assertTrue(out.contains("// TODO: signature of handle changed - review arguments"), out);
        assertTrue(out.contains("handle(42);"), out);
        // idempotent pro Zeile: zweite Site auf derselben Zeile -> nur ein Marker
        String out2 = LiteEditSupport.markCallers(src, "handle",
                java.util.List.of(new LiteEditSupport.RefSite(3, 20), new LiteEditSupport.RefSite(3, 25)));
        assertEquals(1, out2.split("TODO: signature of handle", -1).length - 1);
    }

    @Test
    void replaceMethodBody_splicesOnlyTheBodyExtent() throws Exception {
        String src = "class B {\n    int calc(int x) {\n        return x * 2; // double\n    }\n\n    void other() {}\n}\n";
        Path f = javaFile("B.java", src);
        String out = LiteEditSupport.replaceMethodBody(f, "B", "calc", "int", "return x + 1;", null);
        assertTrue(out.contains("return x + 1;"), out);
        assertTrue(!out.contains("x * 2"), out);
        // Rest der Datei byte-ident (Kommentar, andere Methode, Leerzeile)
        assertTrue(out.contains("// double") == false, out); // Kommentar war im alten Body
        assertTrue(out.contains("void other() {}"), out);
        assertTrue(out.contains("\n\n    void other()"), out);
        assertTrue(out.startsWith("class B {\n    int calc(int x) {\n"), out);
    }

    @Test
    void findType_anonymousClassAddressableAsOwnerDollarN() {
        String src = "package p;\nclass A {\n"
                + "    Runnable r = new Runnable() {\n"
                + "        public void run() { System.out.println(\"x\"); }\n"
                + "    };\n"
                + "    Runnable s = new Runnable() {\n"
                + "        public void run() { System.out.println(\"y\"); }\n"
                + "    };\n"
                + "}\n";
        LiteCompilationUnit unit = de.jare.javaparser.lite.JavaLiteParserService.parse(src);
        assertNotNull(LiteEditSupport.findType(unit, "A$1"));
        assertNotNull(LiteEditSupport.findType(unit, "A$2"));
        assertNotNull(LiteEditSupport.findType(unit, "p.A$1"));
        assertEquals(de.jare.javaparser.lite.TypeKind.ANONYMOUS,
                LiteEditSupport.findType(unit, "A$1").getKind());
    }

    @Test
    void replaceMethodBody_insideFieldLevelAnonymousClass() {
        String src = "package p;\nclass A {\n"
                + "    Runnable r = new Runnable() {\n"
                + "        public void run() {\n"
                + "            System.out.println(\"old\");\n"
                + "        }\n"
                + "    };\n"
                + "    void m() {}\n"
                + "}\n";
        String out = LiteEditSupport.replaceMethodBody(src, "A$1", "run", "", "System.out.println(\"new\");", null);
        assertTrue(out.contains("System.out.println(\"new\");"), out);
        assertTrue(!out.contains("old"), out);
        // Rest der Datei byte-ident: Feld-Header, andere Methode, Layout
        assertTrue(out.contains("Runnable r = new Runnable() {"), out);
        assertTrue(out.contains("    void m() {}"), out);
    }
}
