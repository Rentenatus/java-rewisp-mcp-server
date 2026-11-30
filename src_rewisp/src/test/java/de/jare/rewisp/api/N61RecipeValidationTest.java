/*
 * MIT License
 *
 * Copyright (c) 2026 Alejandro Ferreira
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

package de.jare.rewisp.api;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.RewispDriver.AddFieldRequest;
import de.jare.rewisp.api.RewispDriver.AddMethodRequest;
import de.jare.rewisp.api.RewispDriver.LoadRequest;
import de.jare.rewisp.api.RewispDriver.ProjectInfo;
import de.jare.rewisp.api.RewispDriver.ReplaceBodyRequest;
import de.jare.rewisp.model.ErrorType;

/**
 * N61 (DR:M-06): recipes must not be able to emit non-compiling code when the D2 pre-write
 * check is bypassed — validate against the target kind up front.
 */
class N61RecipeValidationTest {

    @TempDir
    Path tempDir;

    private ProjectManager manager;
    private DefaultRewispDriver editing;
    private ProjectInfo project;

    @BeforeEach
    void setUp() throws Exception {
        manager = new ProjectManager();
        var em = new de.jare.rewisp.edit.EditManager(Files.createTempDirectory("rewisp-bk"));
        manager.setEditManager(em);
        editing = new DefaultRewispDriver(manager, em, de.jare.rewisp.testsupport.RewriteTestSupport.newEngine());
        Path pkg = Files.createDirectories(tempDir.resolve("src/main/java/p"));
        Files.writeString(tempDir.resolve("pom.xml"), "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion><groupId>t</groupId><artifactId>n61-demo</artifactId>"
                + "<version>1</version><properties><maven.compiler.source>21</maven.compiler.source>"
                + "<maven.compiler.target>21</maven.compiler.target></properties></project>");
        Files.writeString(pkg.resolve("Shape.java"), "package p;\n\npublic interface Shape {\n    double area();\n}\n");
        Files.writeString(pkg.resolve("Square.java"), "package p;\n\npublic class Square implements Shape {\n"
                + "    @Override public double area() { return 1; }\n    public void reset() { }\n}\n");
        Files.writeString(pkg.resolve("Marker.java"), "package p;\n\npublic interface Marker {\n}\n");
        project = editing.loadProject(new LoadRequest(tempDir.toString(), "demo", null, false, null));
    }

    @AfterEach
    void tearDown() {
        manager.remove(project.name());
    }

    @Test
    void n61_abstractMethodInConcreteClassIsRejected() {
        var e = assertThrows(RewispException.class, () -> editing.addMethod(new AddMethodRequest(
                "demo", "p.Square", "foo", "void", "", "abstract", "", null, false)));
        assertTrue(e.code().equals(ErrorType.INVALID_PARAMS.name()), "expected INVALID_PARAMS, got " + e.code());
    }

    @Test
    void n61_abstractMethodInInterfaceIsAllowed() {
        editing.addMethod(new AddMethodRequest(
                "demo", "p.Marker", "tag", "String", "", "abstract", "", null, false));
        // no exception — the recipe writes an abstract method without body
    }

    @Test
    void n61_privateFieldInInterfaceIsRejected() {
        var e = assertThrows(RewispException.class, () -> editing.addField(new AddFieldRequest(
                "demo", "p.Shape", "secret", "int", "private", null, null, false)));
        assertTrue(e.code().equals(ErrorType.INVALID_PARAMS.name()), "expected INVALID_PARAMS, got " + e.code());
    }

    @Test
    void n61_emptyMethodBodyBecomesABlock() throws Exception {
        editing.replaceMethodBody(new ReplaceBodyRequest("demo", "p.Square", "reset", "", "", null, false));
        String content = Files.readString(tempDir.resolve("src/main/java/p/Square.java"));
        assertTrue(content.contains("reset()"), "method still present: " + content);
        org.junit.jupiter.api.Assertions.assertFalse(content.contains("reset();"),
                "empty body must not become a bare ';' (would not compile), got: " + content);
    }
}
