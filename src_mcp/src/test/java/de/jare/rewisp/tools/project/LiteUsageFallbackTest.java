/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.project;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.DefaultRewispDriver;
import de.jare.rewisp.api.RewispDriver;
import de.jare.rewisp.api.RewispDriver.ReferenceResult;

/**
 * jc-Integration LiteUsageQuery: find_references faellt auf die untypisierte Lite-Regex-Suche zurueck,
 * wenn der Typ im Spoon-Modell fehlt (z.B. lenient load mit kaputter Datei).
 */
class LiteUsageFallbackTest {

    @TempDir
    Path tempDir;

    @Test
    void findReferencesFallsBackToLiteUsageQueryWhenTypeMissingFromSpoonModel() throws Exception {
        Path proj = tempDir.resolve("proj");
        Files.createDirectories(proj.resolve("src/main/java/p"));
        Files.writeString(proj.resolve("pom.xml"), "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion><groupId>t</groupId><artifactId>fb</artifactId><version>1</version>"
                + "<properties><maven.compiler.source>21</maven.compiler.source>"
                + "<maven.compiler.target>21</maven.compiler.target></properties></project>");
        Files.writeString(proj.resolve("src/main/java/p/A.java"),
                "package p;\n\npublic class A {\n    public int call(B b) {\n        return b.work();\n    }\n}\n");
        // kaputt -> fliegt beim lenient load aus dem Spoon-Modell, bleibt aber im Text
        Files.writeString(proj.resolve("src/main/java/p/B.java"),
                "package p;\n\npublic class B {\n        return b.work();\n}\n");

        ProjectManager mgr = new ProjectManager();
        var driver = new DefaultRewispDriver(mgr);
        driver.loadProject(new RewispDriver.LoadRequest(proj.toString(), null, null, true, null, null, false, true));

        // p.B fehlt im Spoon-Modell -> Fallback ueber LiteUsageQuery
        ReferenceResult res = driver.findReferences("proj", "p.B", "work", "method", null);
        assertFalse(res.references().isEmpty(), "Fallback sollte Treffer in A.java finden");
        assertTrue(res.references().stream().anyMatch(r -> r.file().contains("A.java") && r.description().contains("work(")),
                res.references().toString());
        assertTrue(res.references().get(0).owner().contains("lite fallback"), res.references().toString());
    }
}
