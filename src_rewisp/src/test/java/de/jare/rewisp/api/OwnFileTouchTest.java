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

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.RewispDriver.LoadRequest;
import de.jare.rewisp.api.RewispDriver.ProjectInfo;
import de.jare.rewisp.api.RewispDriver.RenameRequest;

/**
 * N59 (DR:M-04): a pure metadata change (touch) of a file edited via rewisp must not be
 * reported as CONTENT_CHANGED — the fingerprint mismatch needs a content-hash confirm.
 */
class OwnFileTouchTest {

    @TempDir
    Path tempDir;

    private ProjectManager manager;
    private RewispDriver driver;
    private ProjectInfo project;

    @BeforeEach
    void setUp() throws Exception {
        manager = new ProjectManager();
        driver = new DefaultRewispDriver(manager);
        Path pkg = Files.createDirectories(tempDir.resolve("src/main/java/p"));
        Files.writeString(tempDir.resolve("pom.xml"), "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion><groupId>t</groupId><artifactId>touch-demo</artifactId>"
                + "<version>1</version><properties><maven.compiler.source>21</maven.compiler.source>"
                + "<maven.compiler.target>21</maven.compiler.target></properties></project>");
        Files.writeString(pkg.resolve("Shape.java"), "package p;\n\npublic interface Shape {\n    double area();\n}\n");
        project = driver.loadProject(new LoadRequest(tempDir.toString(), "demo", null, false, null));
    }

    @AfterEach
    void tearDown() {
        manager.remove(project.name());
    }

    @Test
    void n59_touchOfOwnEditedFileIsNotReportedAsContentChange() throws Exception {
        var em = new de.jare.rewisp.edit.EditManager(Files.createTempDirectory("rewisp-bk"));
        manager.setEditManager(em); // production wiring happens in JavaMcpServer
        var editing = new DefaultRewispDriver(manager, em, de.jare.rewisp.testsupport.RewriteTestSupport.newEngine());
        editing.renameSymbol(new RenameRequest("demo", "p.Shape", "area", "surface", "method", true, false));

        Path shape = tempDir.resolve("src/main/java/p/Shape.java");
        Files.setLastModifiedTime(shape,
                FileTime.fromMillis(Files.getLastModifiedTime(shape).toMillis() + 60_000)); // touch only

        var report = driver.checkDirty("demo");

        assertFalse(report.changed().stream().anyMatch(f -> f.endsWith("Shape.java")),
                "touch of an own-edited file is metadata-only, not a content change; changed=" + report.changed());
    }
}
