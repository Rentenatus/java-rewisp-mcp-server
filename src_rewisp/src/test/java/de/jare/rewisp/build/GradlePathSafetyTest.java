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

package de.jare.rewisp.build;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * N62 (DR:M-07): a marker line that is not a valid path must not blow up the classpath parse
 * with an unchecked {@code InvalidPathException}.
 */
class GradlePathSafetyTest {

    @TempDir
    Path dir;

    @Test
    void isRegularFileQuietNeverThrows() throws Exception {
        Path f = Files.writeString(dir.resolve("a.jar"), "x");
        assertTrue(GradleBuildResolver.isRegularFileQuiet(f.toString()));
        assertFalse(GradleBuildResolver.isRegularFileQuiet(dir.resolve("missing.jar").toString()));
        assertFalse(GradleBuildResolver.isRegularFileQuiet("bad\0path")); // InvalidPathException
        assertFalse(GradleBuildResolver.isRegularFileQuiet(""));
    }
}
