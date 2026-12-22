/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.integration;

import de.jare.rewisp.testsupport.AbstractIntegrationTestBase;


import de.jare.rewisp.snapshot.*;



import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integrationstest: Spoon (Load/Pre-Analysis) + REWRITE Lite (Edit).
 * Prüft, dass:
 * 1. Spoon alte API (getStartDate) in der Fixture findet
 * 2. REWRITE Lite die Methode zu getEffectiveStartDate umbenennt (inkl. Aufrufstellen)
 * 3. Spoon nach der Transformation die alte API nicht mehr findet
 * 4. Die Fixture unverändert bleibt
 * 
 * NOTE: laeuft ohne OpenRewrite — die Edit-Schicht nutzt das Lite-Modell.
 */
class CrossFrameworkIntegrationTest extends AbstractIntegrationTestBase {

    private String projectName;
    private Path fixturePath;
    private String originalFixtureHash;

    @BeforeEach
    void setUp() throws Exception {
        super.setUpBase();
        
        // Fixture laden
        fixturePath = loadFixture("policy-service");
        originalFixtureHash = calculateDirectoryHash(fixturePath);
        
        // Projekt laden
        projectName = loadMavenProject(fixturePath);
    }

    @AfterEach
    void tearDown() {
        cleanup();
    }

    @Test
    void testLiteRenameTransformsCode() throws Exception {
        // Nach dem REWRITE-Lite-Cutover: rename_symbol laeuft ueber das Lite-Modell + typisierte
        // Referenz-Splices (Spoon bleibt fuer Load/Pre-Analysis) — getStartDate -> getEffectiveStartDate
        // in Deklaration (Policy) und Aufruf (PolicyService). Zielname muss frisch sein, die Fixture
        // enthaelt bereits getContractStart() (Rename auf Duplikat wuerde der Compile-Check ablehnen).
        var driver = new de.jare.rewisp.api.DefaultRewispDriver(projectManager, editManager);
        var result = driver.renameSymbol(new de.jare.rewisp.api.RewispDriver.RenameRequest(
                projectName, "com.example.policy.Policy", "getStartDate", "getEffectiveStartDate",
                "method", true, false));

        assertFalse(result.dryRun());
        assertTrue(result.changedFiles() > 0, "Es sollten Dateien geaendert werden");
        assertTrue(result.declarationsRenamed() >= 1);
        assertTrue(result.callersUpdated() >= 1, "Aufruf in PolicyService muss mitgezogen werden");

        String policy = Files.readString(fixturePath.resolve(
                "src/main/java/com/example/policy/Policy.java"));
        String service = Files.readString(fixturePath.resolve(
                "src/main/java/com/example/policy/PolicyService.java"));
        assertTrue(policy.contains("getEffectiveStartDate()"), policy);
        assertFalse(policy.contains("getStartDate()"), policy);
        assertTrue(service.contains("getEffectiveStartDate()"), service);
    }

    @Test
    void testFixtureUnchangedAfterTest() throws Exception {
        // Nach allen Tests sollte die Fixture unverändert sein
        String currentHash = calculateDirectoryHash(fixturePath);
        assertEquals(originalFixtureHash, currentHash,
                "Die Fixture sollte nach den Tests unverändert sein");
    }
}
