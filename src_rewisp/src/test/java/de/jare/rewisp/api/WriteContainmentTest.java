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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.RewispDriver.LoadRequest;
import de.jare.rewisp.api.RewispDriver.ProjectInfo;
import de.jare.rewisp.model.ErrorType;

/**
 * N67 (DR:M-12): recipe-driven write targets must never resolve outside the project root
 * (defense-in-depth on top of the per-tool checks for user input).
 */
class WriteContainmentTest {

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
        Files.writeString(pkg.resolve("A.java"), "package p;\n\npublic class A {\n    int x;\n}\n");
        project = driver.loadProject(new LoadRequest(tempDir.toString(), "demo", null, false, null));
    }

    @AfterEach
    void tearDown() {
        manager.remove(project.name());
    }

    @Test
    void relativeInProjectKeysAreAccepted() {
        var entry = manager.find("demo");
        Path resolved = EditPipeline.checkedWriteTarget(entry, Path.of("src", "main", "java", "p", "A.java"));
        assertTrue(EditSupport.isInsideProject(entry, resolved),
                "in-project key must resolve inside the project: " + resolved);
        assertEquals("A.java", resolved.getFileName().toString());
    }

    @Test
    void dotdotAndAbsoluteKeysAreRejected() {
        var entry = manager.find("demo");
        var escaping = assertThrows(RewispException.class,
                () -> EditPipeline.checkedWriteTarget(entry, Path.of("..", "evil.java")));
        assertEquals(ErrorType.SECURITY_ERROR.name(), escaping.code());

        Path outside = tempDir.getParent().resolve("evil-" + System.nanoTime() + ".java");
        var absolute = assertThrows(RewispException.class,
                () -> EditPipeline.checkedWriteTarget(entry, outside));
        assertEquals(ErrorType.SECURITY_ERROR.name(), absolute.code());
    }
}
