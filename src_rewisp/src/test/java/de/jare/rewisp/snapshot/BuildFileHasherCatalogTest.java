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

package de.jare.rewisp.snapshot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.util.ProjectLayout;

/**
 * N60 (DR:M-05): the Gradle version catalog {@code gradle/libs.versions.toml} is build-relevant
 * and must be part of the build-file hash (otherwise the BuildContext cache goes stale).
 */
class BuildFileHasherCatalogTest {

    @TempDir
    Path root;

    @Test
    void versionCatalogIsHashedAndInvalidatesTheBuildFileHash() throws Exception {
        Files.createDirectories(root.resolve("gradle"));
        Path toml = Files.writeString(root.resolve("gradle/libs.versions.toml"), "[versions]\nlombok = \"1.18.46\"\n");

        Map<String, String> before = BuildFileHasher.hash(root);
        assertTrue(before.containsKey("gradle/libs.versions.toml"),
                "catalog must be in the build-file hash, got keys: " + before.keySet());
        assertTrue(ProjectLayout.isBuildConfigFile("libs.versions.toml"));

        Files.writeString(toml, "[versions]\nlombok = \"1.18.47\"\n");
        Map<String, String> after = BuildFileHasher.hash(root);
        assertNotEquals(before.get("gradle/libs.versions.toml"), after.get("gradle/libs.versions.toml"),
                "catalog change must change the hash");
        assertFalse(ProjectLayout.isBuildConfigFile("unrelated.toml"));
    }
}
