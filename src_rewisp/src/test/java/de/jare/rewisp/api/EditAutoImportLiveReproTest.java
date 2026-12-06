/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;

/**
 * Driver-level repro tests for the 2026-11-28 live-session tickets N43/N44
 * (BUGS.md): RAW project with two packages, edits via {@link RewispDriver}.
 *
 * @author Janusch Rentenatus
 */
class EditAutoImportLiveReproTest {

    @TempDir
    Path tempDir;

    private ProjectManager manager;
    private RewispDriver editing;
    private String projectName;
    private Path runnerFile;

    @BeforeEach
    void setUp() throws Exception {
        Path app = Files.createDirectories(tempDir.resolve("src/app"));
        Path model = Files.createDirectories(tempDir.resolve("src/model"));
        runnerFile = app.resolve("Runner.java");
        Files.writeString(runnerFile, """
            package app;

            public class Runner {
                public record CandidateResult(String name) {}

                public String run() { return "run"; }
            }
            """);
        Files.writeString(model.resolve("Loop.java"), """
            package model;

            public class Loop {
                public String name() { return "loop"; }
            }
            """);

        manager = new ProjectManager();
        var em = new de.jare.rewisp.edit.EditManager(Files.createTempDirectory("rewisp-bk"));
        editing = new DefaultRewispDriver(manager, em, de.jare.rewisp.testsupport.RewriteTestSupport.newEngine());
        var info = editing.loadProject(new RewispDriver.LoadRequest(
                tempDir.resolve("src").toString(), "raw", null, false, null));
        projectName = info.name();
    }

    @AfterEach
    void tearDown() {
        manager.remove(projectName);
    }

    @Test
    void n43_addMethodInsertsImportForCrossPackageType() throws Exception {
        // Ticket N43: body uses model.Loop — the import must land in the file,
        // otherwise the written code does not compile.
        var done = editing.addMethod(new RewispDriver.AddMethodRequest("raw", "app.Runner", "firstLoop",
                "String", null, "public", "Loop l = new Loop(); return l.name();", null, false));

        assertFalse(done.dryRun());
        String written = Files.readString(runnerFile);
        assertTrue(written.contains("firstLoop()"), "method missing: " + written);
        assertTrue(written.contains("import model.Loop;"),
                "import for cross-package project type must be inserted, file:\n" + written);
    }

    @Test
    void n44_replaceMethodBodyAcceptsNestedTypeOfTargetClass() throws Exception {
        // Ticket N44: CandidateResult is a nested type of the target class and in
        // scope — the edit must not fail with UNRESOLVED_TYPES.
        var done = editing.replaceMethodBody(new RewispDriver.ReplaceBodyRequest("raw", "app.Runner", "run",
                null, "CandidateResult r = new CandidateResult(\"x\"); return r.name();", null, false));

        assertFalse(done.dryRun());
        String written = Files.readString(runnerFile);
        assertTrue(written.contains("new CandidateResult(\"x\")"), "body missing: " + written);
    }

    @Test
    void n44_replaceMethodBodyManualNestedFqnAccepted() throws Exception {
        // Ticket N44 variant: imports=["app.Runner.CandidateResult"] must be accepted
        // as a valid project type, not rejected with "not a project type".
        var done = editing.replaceMethodBody(new RewispDriver.ReplaceBodyRequest("raw", "app.Runner", "run",
                null, "CandidateResult r = new CandidateResult(\"y\"); return r.name();",
                java.util.List.of("app.Runner.CandidateResult"), false));

        assertFalse(done.dryRun());
    }

    @Test
    void n44_unknownTypeStillBlocksTheEdit() {
        // Guard: the resolver must still report genuinely unknown types.
        var ex = assertThrows(RewispException.class, () -> editing.replaceMethodBody(
                new RewispDriver.ReplaceBodyRequest("raw", "app.Runner", "run", null,
                        "NoSuchType x = new NoSuchType(); return \"x\";", null, true)));
        assertEquals("UNRESOLVED_TYPES", String.valueOf(ex.code()));
    }
}
