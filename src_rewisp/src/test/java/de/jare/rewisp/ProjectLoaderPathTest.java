/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.model.ProjectLoadException;

/**
 * N46: {@code resolveSource} must accept MSYS/POSIX drive paths ({@code /c/...}) natively on
 * Windows (previously resolved to {@code <currentDrive>:\c\...}), alongside Windows paths and
 * {@code file:} URIs.
 *
 * @author Janusch Rentenatus
 */
class ProjectLoaderPathTest {

    @TempDir
    Path tempDir;

    private static boolean isWindows() {
        return FileSystems.getDefault().getSeparator().equals("\\");
    }

    @Test
    void msysDrivePathIsAcceptedOnWindows() throws Exception {
        assumeTrue(isWindows(), "MSYS path mapping is Windows-only");
        Path dir = Files.createDirectories(tempDir.resolve("proj"));
        Files.writeString(dir.resolve("A.java"), "class A {}\n");

        String win = dir.toAbsolutePath().normalize().toString(); // C:\...
        String posix = "/" + win.substring(0, 1).toLowerCase() + "/" + win.substring(3).replace('\\', '/');

        ProjectLoader loader = new ProjectLoader(1_000_000, 100);
        Path resolved = loader.resolveSource(posix);

        assertEquals(dir.toAbsolutePath().normalize(), resolved,
                "MSYS path " + posix + " must resolve to " + win);
    }

    @Test
    void windowsPathAndFileUriStillWork() throws Exception {
        assumeTrue(isWindows(), "Windows paths");
        Path dir = Files.createDirectories(tempDir.resolve("proj2"));
        Files.writeString(dir.resolve("A.java"), "class A {}\n");

        ProjectLoader loader = new ProjectLoader(1_000_000, 100);
        assertEquals(dir.toAbsolutePath().normalize(), loader.resolveSource(dir.toString()));
        assertEquals(dir.toAbsolutePath().normalize(),
                loader.resolveSource(dir.toUri().toString()));
    }

    @Test
    void unknownPosixPathStillFailsWithFileNotFound() {
        assumeTrue(isWindows(), "Windows-only");
        ProjectLoader loader = new ProjectLoader(1_000_000, 100);
        ProjectLoadException e = assertThrows(ProjectLoadException.class,
                () -> loader.resolveSource("/z/does/not/exist-" + System.nanoTime()));
        assertEquals("FILE_NOT_FOUND", e.getType());
    }
}
