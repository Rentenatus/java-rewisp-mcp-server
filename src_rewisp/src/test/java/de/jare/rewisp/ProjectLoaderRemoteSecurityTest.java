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

package de.jare.rewisp;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import de.jare.rewisp.model.ProjectLoadException;

/**
 * N69/N70 (DR:M-14/M-15): remote sources must not reach private/loopback/link-local hosts
 * (SSRF) and downloads are capped in size. {@code -Drewisp.remoteAllowPrivate=true} opts out.
 */
class ProjectLoaderRemoteSecurityTest {

    @AfterEach
    void clearFlag() {
        System.clearProperty("rewisp.remoteAllowPrivate");
    }

    @Test
    void checkRemoteAllowedBlocksPrivateAndLoopbackTargets() {
        String[] blocked = {
                "http://127.0.0.1/x.zip", "https://localhost/x", "http://10.1.2.3/repo.git",
                "http://169.254.169.254/latest/meta-data", "https://192.168.1.1/x",
                "http://[::1]/x", "git://172.16.0.9/x", "git@10.0.0.9:org/repo.git",
                "http://myhost.local/x"
        };
        for (String url : blocked) {
            assertThrows(ProjectLoadException.class, () -> ProjectLoader.checkRemoteAllowed(url),
                    "must block: " + url);
        }
    }

    @Test
    void checkRemoteAllowedFailsClosedOnUnresolvableHost() {
        assertThrows(ProjectLoadException.class,
                () -> ProjectLoader.checkRemoteAllowed("http://nonexistent.invalid./x"));
    }

    @Test
    void checkRemoteAllowedPermitsPublicLiteralAndOptOutFlag() {
        assertDoesNotThrow(() -> ProjectLoader.checkRemoteAllowed("https://8.8.8.8/x.zip"));
        System.setProperty("rewisp.remoteAllowPrivate", "true");
        assertDoesNotThrow(() -> ProjectLoader.checkRemoteAllowed("http://127.0.0.1/x.zip"));
        assertDoesNotThrow(() -> ProjectLoader.checkRemoteAllowed("http://localhost/x"));
    }

    @Test
    void localSourcesAreNotChecked() {
        assertNull(ProjectLoader.remoteHost("/c/some/dir"));
        assertNull(ProjectLoader.remoteHost("file:///tmp/x"));
        assertNull(ProjectLoader.remoteHost("C:\\work\\x"));
        assertDoesNotThrow(() -> ProjectLoader.checkRemoteAllowed("file:///tmp/x"));
        assertEquals("github.com", ProjectLoader.remoteHost("https://github.com/a/b.git"));
        assertEquals("git.example.com", ProjectLoader.remoteHost("git@git.example.com:a/b.git"));
    }

    @Test
    void copyCappedAbortsBeyondTheLimit() throws Exception {
        Path tmp = Files.createTempFile("cap", ".bin");
        try {
            byte[] data = new byte[10];
            for (int i = 0; i < data.length; i++) data[i] = (byte) i;
            assertThrows(IOException.class,
                    () -> ProjectLoader.copyCapped(new ByteArrayInputStream(data), tmp, 5));
            ProjectLoader.copyCapped(new ByteArrayInputStream(data), tmp, 10);
            assertEquals(10, Files.size(tmp));
            ProjectLoader.copyCapped(new ByteArrayInputStream(data), tmp, 100);
            assertEquals(10, Files.size(tmp));
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
