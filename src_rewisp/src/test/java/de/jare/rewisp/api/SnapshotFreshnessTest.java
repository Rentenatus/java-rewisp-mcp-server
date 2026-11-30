/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;

/**
 * N48/N49 (live session 2026-11-28): external edits (other tools writing into the project
 * directory) must be visible in read tools without a manual reload, and
 * {@code check_project_dirty} must report new files against a clearly labeled load baseline.
 *
 * @author Janusch Rentenatus
 */
class SnapshotFreshnessTest {

    @TempDir
    Path tempDir;

    private ProjectManager manager;
    private RewispDriver driver;

    @BeforeEach
    void setUp() throws Exception {
        manager = new ProjectManager();
        driver = new DefaultRewispDriver(manager);
        Path src = Files.createDirectories(tempDir.resolve("src"));
        Files.writeString(src.resolve("A.java"), "public class A { String alpha = \"alpha\"; }\n");
        driver.loadProject(new RewispDriver.LoadRequest(src.toString(), "demo", null, false, null));
    }

    @AfterEach
    void tearDown() {
        manager.remove("demo");
    }

    @Test
    void n48_externalEditIsVisibleInSearchSourceWithoutReload() throws Exception {
        // External tool appends a new token to A.java on disk.
        Path a = tempDir.resolve("src/A.java");
        Files.writeString(a, "public class A { String alpha = \"alpha\"; String beta = \"beta\"; }\n");

        var r = driver.searchSource("demo", "beta", false, 10);

        assertTrue(r.occurrences() >= 1,
                "external edit must be visible in search_source without manual reload, got " + r.occurrences());
    }

    @Test
    void n48_externalNewFileIsVisibleInSearchSourceWithoutReload() throws Exception {
        Files.writeString(tempDir.resolve("src/B.java"), "public class B { String gamma = \"gamma\"; }\n");

        var r = driver.searchSource("demo", "gamma", false, 10);

        assertTrue(r.occurrences() >= 1,
                "externally added file must be visible in search_source without manual reload, got " + r.occurrences());
    }

    @Test
    void n49_newExternalFileIsReportedAsAddedAgainstLoadBaseline() throws Exception {
        Files.writeString(tempDir.resolve("src/B.java"), "public class B { }\n");

        var report = driver.checkDirty("demo");

        assertTrue(report.external(), "a new external file is an external change");
        assertTrue(report.added().stream().anyMatch(f -> f.endsWith("B.java")),
                "added must list B.java, got: " + report.added());
        assertEquals(2, report.filesChecked(), "current snapshot has 2 files");
        assertEquals(1, report.baselineFiles(), "baseline is the load snapshot with 1 file");
    }

    /** AP-8.5: a clean dirty check is metadata-verified (size/mtime probe, no content hashing). */
    @Test
    void ap85_cleanReportIsMetadataVerified() {
        var report = driver.checkDirty("demo");

        assertFalse(report.external(), "no disk change since load");
        assertTrue(report.metadataVerified(),
                "clean report must be labeled metadata-verified (fast path), got filesChecked=" + report.filesChecked());
    }

    /** AP-8.5: a real external change leaves the fast path and is detected via content hash. */
    @Test
    void ap85_externalChangeIsDetectedAndNotMetadataVerified() throws Exception {
        Files.writeString(tempDir.resolve("src/A.java"), "public class A { String beta = \"beta\"; }\n");

        var report = driver.checkDirty("demo");

        assertTrue(report.external(), "external edit must be reported");
        assertFalse(report.metadataVerified(), "with metadata candidates the full hash comparison must run");
        assertTrue(report.changed().stream().anyMatch(f -> f.endsWith("A.java")),
                "changed must list A.java, got: " + report.changed());
    }
}
