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

package de.jare.rewisp.lombok;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * N54 (DR:H-01): project-controlled Lombok version strings (from pom.xml / build.gradle)
 * must never reach file paths or download URLs — path traversal / arbitrary file write.
 */
class LombokVersionSecurityTest {

    @Test
    void normalizeVersionRejectsPathTraversalAndSpecialChars() {
        assertNull(LombokDetector.normalizeVersion("1.18.46/../../evil"));
        assertNull(LombokDetector.normalizeVersion("1.0\\..\\..\\evil"));
        assertNull(LombokDetector.normalizeVersion("../../etc/passwd"));
        assertNull(LombokDetector.normalizeVersion("1.0;evil"));
        assertNull(LombokDetector.normalizeVersion("1.0%2f..%2f"));
        assertNull(LombokDetector.normalizeVersion("1.0/.."));
        assertNull(LombokDetector.normalizeVersion("1.0|evil"));
        assertNull(LombokDetector.normalizeVersion("1.0\"evil"));
    }

    @Test
    void normalizeVersionKeepsLegitVersions() {
        assertEquals("1.18.46", LombokDetector.normalizeVersion("v1.18.46"));
        assertEquals("1.18.30", LombokDetector.normalizeVersion("1.18.30"));
        assertEquals("1.18.30-RC1", LombokDetector.normalizeVersion("1.18.30-RC1"));
        assertEquals("1.18.33.EDGE", LombokDetector.normalizeVersion("1.18.33.EDGE"));
        assertEquals("1.18.46", LombokDetector.normalizeVersion("  1.18.46  "));
    }

    @Test
    void effectiveLombokVersionFallsBackToDefaultOnMaliciousInput() {
        assertEquals("1.18.46", LombokDelomboker.effectiveLombokVersion("1.18.46/../../evil"));
        assertEquals("1.18.46", LombokDelomboker.effectiveLombokVersion("../../x"));
    }

    @Test
    void safeCachePathStaysInsideCacheDir() {
        java.nio.file.Path cache = java.nio.file.Path.of("cache");
        java.nio.file.Path ok = LombokDelomboker.safeCachePath(cache, "lombok-1.18.46.jar");
        assertEquals(cache.resolve("lombok-1.18.46.jar"), ok);
        assertNull(LombokDelomboker.safeCachePath(cache, "lombok-1.0/../../evil.jar"));
        assertNull(LombokDelomboker.safeCachePath(cache, "../outside.jar"));
        assertNull(LombokDelomboker.safeCachePath(cache, "/abs/evil.jar"));
    }

    @Test
    void parseSha256AcceptsMavenCentralFormat() {
        String hash = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
        assertEquals(hash, LombokDelomboker.parseSha256(hash + "  lombok-1.18.46.jar"));
        assertEquals(hash, LombokDelomboker.parseSha256(hash));
        assertEquals(hash, LombokDelomboker.parseSha256(hash.toUpperCase(java.util.Locale.ROOT) + "\n"));
        assertNull(LombokDelomboker.parseSha256("not-a-hash"));
        assertNull(LombokDelomboker.parseSha256(""));
        assertNull(LombokDelomboker.parseSha256(null));
    }

    @Test
    void n63_networkPolicyFollowsBuildNetworkAccessProperty() {
        try {
            System.clearProperty("build.networkAccess");
            assertFalse(LombokDelomboker.networkAllowed(), "default is offline (like the build resolvers)");
            System.setProperty("build.networkAccess", "true");
            assertTrue(LombokDelomboker.networkAllowed());
        } finally {
            System.clearProperty("build.networkAccess");
        }
    }

    @Test
    void sha256HexMatchesKnownVector() throws Exception {
        java.nio.file.Path tmp = java.nio.file.Files.createTempFile("sha256", ".txt");
        try {
            java.nio.file.Files.writeString(tmp, "abc");
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                    LombokDelomboker.sha256Hex(tmp));
        } finally {
            java.nio.file.Files.deleteIfExists(tmp);
        }
    }
}
