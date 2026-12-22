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
 * N124: Load mit {@code lenient=true} — schlaegt der Load wegen einer kaputten Haupt-Quelle mit
 * PARSE_ERROR fehl, wird ohne diese Datei neu geladen; die Datei fehlt im Spoon-Modell, bleibt
 * aber im Text-Snapshot, und eine Warnung wird hinterlegt ({@code lenientLoadWarning}).
 */
class LoadLenientBrokenSourceTest {

    @TempDir
    Path tempDir;

    private Path mavenProjectWithBrokenMain() throws Exception {
        Path proj = tempDir.resolve("proj");
        Files.createDirectories(proj.resolve("src/main/java/p"));
        Files.writeString(proj.resolve("pom.xml"), "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion><groupId>t</groupId><artifactId>lb</artifactId><version>1</version>"
                + "<properties><maven.compiler.source>21</maven.compiler.source>"
                + "<maven.compiler.target>21</maven.compiler.target></properties></project>");
        Files.writeString(proj.resolve("src/main/java/p/A.java"), "package p;\n\npublic class A {\n}\n");
        // Syntaxfehler: return auf Klassen-Ebene
        Files.writeString(proj.resolve("src/main/java/p/B.java"),
                "package p;\n\npublic class B {\n    return 1;\n}\n");
        return proj;
    }

    @Test
    void strictLoadFailsOnBrokenMainSource_lenientLoadsWithoutItAndWarns() throws Exception {
        Path proj = mavenProjectWithBrokenMain();
        ProjectManager mgr = new ProjectManager();
        var driver = new DefaultRewispDriver(mgr);

        // strict: PARSE_ERROR
        RewispException strict = assertThrows(RewispException.class,
                () -> driver.loadProject(new LoadRequest(proj.toString(), null, null, true, null, null, false, false)));
        assertTrue(strict.getMessage() != null && strict.getMessage().contains("B.java"), strict.getMessage());

        // lenient: laedt ohne B.java, Warnung hinterlegt
        var info = driver.loadProject(new LoadRequest(proj.toString(), null, null, true, null, null, false, true));
        assertNotNull(info);

        String warning = mgr.lenientLoadWarning(info.name());
        assertNotNull(warning, "lenient-Warnung fehlt");
        assertTrue(warning.contains("B.java"), warning);

        var entry = mgr.find(info.name());
        assertNotNull(entry);
        assertTrue(entry.model().getAllTypes().stream().anyMatch(t -> t.getQualifiedName().equals("p.A")),
                "p.A fehlt im Modell");
        assertTrue(entry.model().getAllTypes().stream().noneMatch(t -> t.getQualifiedName().equals("p.B")),
                "p.B darf nicht im Modell sein");

        // Text-Snapshot enthaelt die kaputte Datei weiterhin (reparierbar via edit_line)
        assertTrue(entry.sourceFingerprints() != null && !entry.sourceFingerprints().isEmpty(),
                "Fingerprints/Snapshot fehlen");

        // nach Remove ist die Warnung weg
        mgr.remove(info.name());
        assertNull(mgr.lenientLoadWarning(info.name()));
        assertFalse(mgr.find(info.name()) != null);
    }
}
