/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.project;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.DefaultRewispDriver;
import de.jare.rewisp.api.RewispDriver.LoadRequest;
import de.jare.rewisp.api.RewispException;

/**
 * N118: Load mit {@code includeTests=true, lenientTests=true} — schlaegt der Load nur wegen
 * der Test-Quellen fehl (hier: unaufloesbarer TestNG-Import), wird automatisch ohne
 * Test-Quellen geladen und eine Warnung hinterlegt ({@code lenientTestWarning}).
 */
class LoadIncludeTestsLenientTest {

    @TempDir
    Path tempDir;

    private Path mavenProjectWithBrokenTest() throws Exception {
        Path proj = tempDir.resolve("proj");
        Files.createDirectories(proj.resolve("src/main/java/p"));
        Files.createDirectories(proj.resolve("src/test/java/p"));
        Files.writeString(proj.resolve("pom.xml"), "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion><groupId>t</groupId><artifactId>tl</artifactId><version>1</version>"
                + "<properties><maven.compiler.source>21</maven.compiler.source>"
                + "<maven.compiler.target>21</maven.compiler.target></properties></project>");
        Files.writeString(proj.resolve("src/main/java/p/A.java"), "package p;\n\npublic class A {\n}\n");
        // TestNG ist keine Dependency des Projekts -> Import unaufloesbar
        Files.writeString(proj.resolve("src/test/java/p/ATest.java"),
                "package p;\n\nimport org.testng.annotations.Test;\n\npublic class ATest {\n"
                        + "    @Test\n    public void t() {\n    }\n}\n");
        return proj;
    }

    @Test
    void strictIncludeTestsFailsOnUnresolvableTestImport_lenientLoadsMainSourcesWithWarning() throws Exception {
        Path proj = mavenProjectWithBrokenTest();
        ProjectManager mgr = new ProjectManager();
        var driver = new DefaultRewispDriver(mgr);

        // strict: includeTests=true ohne lenient -> PARSE_ERROR
        RewispException strict = assertThrows(RewispException.class,
                () -> driver.loadProject(new LoadRequest(proj.toString(), null, null, true, null, Boolean.TRUE, false)));
        assertTrue(strict.getMessage() != null && strict.getMessage().contains("org.testng"),
                strict.getMessage());

        // lenient: laedt ohne Test-Quellen, Warnung hinterlegt
        var info = driver.loadProject(new LoadRequest(proj.toString(), null, null, true, null, Boolean.TRUE, true));
        assertNotNull(info);
        String warning = mgr.lenientTestWarning(info.name());
        assertNotNull(warning, "lenient-Warnung fehlt");
        assertTrue(warning.contains("test sources skipped"), warning);

        var entry = mgr.find(info.name());
        assertNotNull(entry);
        assertTrue(entry.model().getAllTypes().stream().anyMatch(t -> t.getQualifiedName().equals("p.A")),
                "p.A fehlt im Modell");
        assertTrue(entry.model().getAllTypes().stream().noneMatch(t -> t.getQualifiedName().equals("p.ATest")),
                "p.ATest darf nicht im Modell sein");

        // nach Remove ist die Warnung weg
        mgr.remove(info.name());
        assertNull(mgr.lenientTestWarning(info.name()));
        assertFalse(mgr.find(info.name()) != null);
    }
}
