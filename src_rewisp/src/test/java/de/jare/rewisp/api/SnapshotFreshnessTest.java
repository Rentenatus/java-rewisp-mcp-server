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
    void ap85_cleanReportIsMetadataVerified() throws Exception {
        // N56 racy window: files modified within the last 2 s are always hash-checked, so a
        // "metadata-verified" clean report needs a baseline older than the window
        manager.remove("demo");
        Path a = tempDir.resolve("src/A.java");
        Files.setLastModifiedTime(a, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 60_000));
        driver.loadProject(new RewispDriver.LoadRequest(tempDir.resolve("src").toString(), "demo", null, false, null));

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

    /** N57: a project loaded WITHOUT sources (empty baseline) must still adopt externally added files. */
    @Test
    void n57_emptyBaselineAdoptsExternallyAddedFile() throws Exception {
        manager.remove("demo");
        Path emptySrc = Files.createDirectories(tempDir.resolve("empty"));
        driver.loadProject(new RewispDriver.LoadRequest(emptySrc.toString(), "empty-proj", null, false, null));
        try {
            Files.writeString(emptySrc.resolve("New.java"), "public class New { String token = \"n57token\"; }\n");

            var r = driver.searchSource("empty-proj", "n57token", false, 10);

            assertTrue(r.occurrences() >= 1,
                    "file added after loading an empty project must be visible without reload, got " + r.occurrences());
        } finally {
            manager.remove("empty-proj");
        }
    }

    /** N58: a metadata-only change (touch) must update the stored snapshot, not re-probe forever. */
    @Test
    void n58_metadataOnlyChangeIsAdoptedIntoTheStoredSnapshot() throws Exception {
        Path a = tempDir.resolve("src/A.java");
        java.nio.file.attribute.FileTime newTime = java.nio.file.attribute.FileTime.fromMillis(
                Files.getLastModifiedTime(a).toMillis() + 60_000);
        Files.setLastModifiedTime(a, newTime); // touch: same size, same content, new mtime

        driver.searchSource("demo", "alpha", false, 10); // triggers the disk-refresh probe

        var state = manager.getProjectState("demo");
        var stored = state.snapshot().files().get(java.nio.file.Path.of("A.java"));
        assertTrue(stored != null, "A.java must be in the snapshot");
        assertEquals(newTime.toMillis(), stored.lastModifiedMillis(),
                "stored snapshot must carry the new mtime (otherwise the probe fires again on every read)");
    }

    /**
     * N56: same-size, same-mtime content change within the racy window must be flagged by the
     * probe. Deterministic: a hand-built snapshot whose mtime lies inside the window, then the
     * file is rewritten with same length and the mtime restored — metadata identical, content not.
     */
    @Test
    void n56_racyWindowCatchesSameSizeSameMtimeChange() throws Exception {
        Path a = tempDir.resolve("src/A.java");
        var entry = manager.find("demo");
        String original = Files.readString(a);
        long mtime = System.currentTimeMillis() - 500; // inside RACY_WINDOW_MILLIS
        Files.setLastModifiedTime(a, java.nio.file.attribute.FileTime.fromMillis(mtime));
        Path rel = Path.of("A.java");
        var fs = new de.jare.rewisp.snapshot.FileSnapshot(rel, original, "hash-of-original",
                original.getBytes(java.nio.charset.StandardCharsets.UTF_8).length, mtime, false, false);
        var snap = new de.jare.rewisp.snapshot.ProjectSnapshot(
                new de.jare.rewisp.snapshot.SnapshotId("demo", 1, "h"), "demo",
                java.util.Map.of(rel, fs), java.time.Instant.now());

        Files.writeString(a, original.replace("alpha", "omega")); // same length, different content
        Files.setLastModifiedTime(a, java.nio.file.attribute.FileTime.fromMillis(mtime)); // identical metadata

        assertTrue(manager.probeDiskChanged(entry, snap),
                "probe must flag a file inside the racy window even with identical size+mtime");
    }
}
