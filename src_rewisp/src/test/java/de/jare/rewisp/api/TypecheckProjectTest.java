/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.edit.EditManager;

/**
 * Tests for {@link RewispDriver#typecheckProject} (BUGS N47): "parses cleanly" must be
 * distinguishable from "compiles cleanly" — a standalone typecheck against the project
 * classpath, reusing the edit compile validation (Spoon full build).
 *
 * @author Janusch Rentenatus
 */
class TypecheckProjectTest {

    @TempDir
    Path tempDir;

    private ProjectManager manager;
    private RewispDriver driver;
    private EditManager em;

    @BeforeEach
    void setUp() throws Exception {
        manager = new ProjectManager();
        em = new EditManager(Files.createTempDirectory("rewisp-bk"));
        driver = new DefaultRewispDriver(manager, em, de.jare.rewisp.testsupport.RewriteTestSupport.newEngine());
        Path pkg = Files.createDirectories(tempDir.resolve("src/main/java/p"));
        Files.writeString(tempDir.resolve("pom.xml"), "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion><groupId>t</groupId><artifactId>tc</artifactId>"
                + "<version>1</version><properties><maven.compiler.source>21</maven.compiler.source>"
                + "<maven.compiler.target>21</maven.compiler.target></properties></project>");
        Files.writeString(pkg.resolve("Shape.java"), "package p;\n\npublic interface Shape {\n    double area();\n}\n");
        Files.writeString(pkg.resolve("Square.java"), "package p;\n\npublic class Square implements Shape {\n"
                + "    public double area() { return 4.0; }\n}\n");
        driver.loadProject(new RewispDriver.LoadRequest(tempDir.toString(), "demo", null, false, null));
    }

    @AfterEach
    void tearDown() {
        manager.remove("demo");
    }

    @Test
    void compilingMavenProjectTypechecksClean() {
        var r = driver.typecheckProject("demo");

        assertTrue(r.typechecked(), "Maven project with classpath must be fully typechecked, note: " + r.note());
        assertTrue(r.problems().isEmpty(), "compiling project must have no problems, got: " + r.problems());
        assertEquals(2, r.filesChecked());
    }

    @Test
    void typeErrorIsReportedWithSymbol() throws Exception {
        // Break Square through the edit manager (bypasses the pre-write validation):
        // area() calls a method that does not exist on String.
        Path square = tempDir.resolve("src/main/java/p/Square.java");
        driver.beginTransaction();
        em.writeFile(manager.find("demo"), square,
                "package p;\n\npublic class Square implements Shape {\n"
                        + "    public double area() { return \"x\".noSuchMethod(); }\n}\n", null);
        driver.commitTransaction();

        var r = driver.typecheckProject("demo");

        assertTrue(r.typechecked());
        assertFalse(r.problems().isEmpty(), "type error must be reported");
        String all = String.join("\n", r.problems());
        assertTrue(all.contains("noSuchMethod"), "problems should name the missing symbol, got: " + all);
        assertTrue(all.contains("Square"), "problems should name the file/type, got: " + all);
    }

    @Test
    void rawProjectWithoutClasspathIsParseOnly() throws Exception {
        Path raw = Files.createDirectories(tempDir.resolve("raw-src"));
        Files.writeString(raw.resolve("A.java"), "public class A { String s; }\n");
        driver.loadProject(new RewispDriver.LoadRequest(raw.toString(), "raw", null, false, null));
        try {
            var r = driver.typecheckProject("raw");

            assertNotNull(r);
            assertFalse(r.typechecked(), "RAW project without classpath cannot be typechecked");
            assertNotNull(r.note(), "a note must explain parse-only mode");
            assertTrue(r.problems().isEmpty(), "parseable RAW project has no problems, got: " + r.problems());
        } finally {
            manager.remove("raw");
        }
    }
}
