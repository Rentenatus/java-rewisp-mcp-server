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
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.tools.edit.EditLineTool;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * N115: {@code reload_java_project} mit {@code lenient=true} — bei nicht parsebarer Quelle
 * (kaputter Zwischenzustand nach Struktur-Edits) darf der Reload nicht fehlschlagen: das
 * alte Modell bleibt, Text-Snapshot + Fingerprints werden von der Platte refresht, und
 * {@code edit_line} kann die Datei anschliessend ohne manuelles Reload reparieren.
 * (Maven-Layout noetig, damit der Modellbau bei kaputtem Source wirklich fehlschlaegt.)
 */
class ReloadLenientTest {

    @TempDir
    Path tempDir;

    private static CallToolRequest req(String tool, Map<String, Object> args) {
        return CallToolRequest.builder().name(tool).arguments(args).build();
    }

    @Test
    void strictReloadFailsOnBrokenSource_lenientKeepsModelAndAllowsRepair() throws Exception {
        Path proj = tempDir.resolve("proj");
        Path srcMain = proj.resolve("src/main/java");
        Files.createDirectories(srcMain);
        Files.writeString(proj.resolve("pom.xml"), "<project xmlns=\"http://maven.apache.org/POM/4.0.0\">"
                + "<modelVersion>4.0.0</modelVersion><groupId>t</groupId><artifactId>t</artifactId><version>1</version>"
                + "<properties><maven.compiler.source>21</maven.compiler.source>"
                + "<maven.compiler.target>21</maven.compiler.target></properties></project>");
        Path file = srcMain.resolve("A.java");
        Files.writeString(file, "class A {\n    int x = 1;\n}\n");
        ProjectManager mgr = new ProjectManager();
        EditManager em = new EditManager(tempDir.resolve("backups"));
        mgr.setEditManager(em);
        ProjectEntry entry = mgr.load(proj.toString(), null, null, true, true);

        // kaputter Zwischenzustand: unaufloesbares Symbol -> Modellbau schlaegt fehl
        Files.writeString(file, "class A {\n    int x = missingSymbol;\n}\n");

        // strict: schlaegt fehl
        CallToolResult strict = new ReloadJavaProjectTool(mgr).handle(null,
                req("reload_java_project", Map.of("name", entry.name())));
        assertTrue(strict.isError(), "strict reload muss bei unparsebarer Quelle fehlschlagen: "
                + strict.content());

        // lenient: klappt, mit Warnung
        Map<String, Object> args = new HashMap<>();
        args.put("name", entry.name());
        args.put("lenient", true);
        CallToolResult lenient = new ReloadJavaProjectTool(mgr).handle(null, req("reload_java_project", args));
        assertFalse(lenient.isError(), lenient.content().toString());
        assertTrue(lenient.content().toString().contains("lenient"), lenient.content().toString());

        // edit_line kann die kaputte Zeile ohne manuelles Reload reparieren
        Map<String, Object> edit = new HashMap<>();
        edit.put("name", entry.name());
        edit.put("file", file.toString());
        edit.put("lineNumber", 2);
        edit.put("newContent", "int x = 2; // repaired");
        CallToolResult fix = new EditLineTool(mgr, em).handle(null, req("edit_line", edit));
        assertFalse(fix.isError(), fix.content().toString());
        assertTrue(Files.readString(file).contains("int x = 2;"), Files.readString(file));

        // danach klappt der strict reload wieder
        CallToolResult strict2 = new ReloadJavaProjectTool(mgr).handle(null,
                req("reload_java_project", Map.of("name", entry.name())));
        assertFalse(strict2.isError(), strict2.content().toString());
        mgr.remove(entry.name());
    }
}
