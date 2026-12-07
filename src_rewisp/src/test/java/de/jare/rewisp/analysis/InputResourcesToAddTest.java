/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.analysis;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Pre-write validation launcher: external source roots (e.g. build-helper add-source outside the
 * project root) that no snapshot file covers must be added as real input resources — otherwise
 * every edit on such a project fails with EDIT_BREAKS_COMPILATION. Dirs already covered by
 * snapshot files must NOT be added again (Spoon: "already defined").
 */
class InputResourcesToAddTest {

    @Test
    void externalRootWithoutSnapshotCoverageIsAdded(@TempDir Path tmp) throws Exception {
        Path root = tmp.resolve("proj");
        Path src = Files.createDirectories(root.resolve("src/main/java"));
        Path external = Files.createDirectories(tmp.resolve("git_ndimcol/src"));
        Path snapshotFile = Path.of("src/main/java/p/A.java");

        List<Path> out = SpoonModelService.inputResourcesToAdd(root, List.of(src, external), Set.of(snapshotFile));

        assertTrue(out.contains(external), out.toString());
        assertFalse(out.contains(src), out.toString()); // covered by the snapshot file
    }

    @Test
    void externalRootCoveredBySnapshotIsNotAddedAgain(@TempDir Path tmp) throws Exception {
        Path root = tmp.resolve("proj");
        Files.createDirectories(root.resolve("src/main/java"));
        Path external = Files.createDirectories(tmp.resolve("git_ndimcol/src"));
        Path snapshotFile = Path.of("../git_ndimcol/src/p/N.java");

        List<Path> out = SpoonModelService.inputResourcesToAdd(root, List.of(external), Set.of(snapshotFile));

        assertTrue(out.isEmpty(), out.toString()); // covered -> VirtualFile, kein Doppel-Input
    }
}
