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

package de.jare.rewisp.edit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * N66 (DR:M-11): {@code removedFiles} markers are per-project — clearing them under the
 * project root on unload/reload must not skip fingerprint validation after a reload, and
 * must not touch other projects' paths.
 */
class RemovedFilesLifecycleTest {

    @TempDir
    Path projectRoot;

    @TempDir
    Path otherRoot;

    @Test
    void clearRemovedFilesUnderDropsOnlyThatProjectsPaths() throws Exception {
        Path inProject = Files.writeString(projectRoot.resolve("A.java"), "class A {}");
        Path inOther = Files.writeString(otherRoot.resolve("B.java"), "class B {}");

        EditManager em = new EditManager();
        em.deleteFile(inProject);
        em.deleteFile(inOther);
        assertTrue(em.isRemovedByEdit(inProject));
        assertTrue(em.isRemovedByEdit(inOther));

        em.clearRemovedFilesUnder(projectRoot);
        assertFalse(em.isRemovedByEdit(inProject), "marker below the cleared root must be gone");
        assertTrue(em.isRemovedByEdit(inOther), "other projects' markers must survive");

        em.clearRemovedFilesUnder(null); // must not throw
        assertTrue(em.isRemovedByEdit(inOther));
    }
}
