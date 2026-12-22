# Bug: `load_java_project` schlägt hart fehl, sobald eine Haupt-Quelle Syntaxfehler hat (N124)

- **Datum:** 2026-12-22
- **Status:** behoben 2026-12-22 (uncommitted) — Fix siehe CHANGELOG Unreleased 2026-12-22
- **Schwere:** hoch — ein Agent kann ein kaputtes Projekt nicht laden, um es zu reparieren
- **Quelle:** Sandbox-Test 2026-12-22 (MCP-Stdio-Session gegen rewisp-standalone.jar, Projekt /tmp/rewisp-sandbox)

## Ist-Verhalten
`load_java_project` auf ein Projekt, in dem eine Main-Quelle einen Syntaxfehler hat, endet mit:
`PARSE_ERROR — Failed to parse project: Syntax error on token "{" ... B.java:3`.
Das Projekt wird **gar nicht** registriert; alle Folge-Tools liefern `no Java project found`.
`lenient` existiert am Load nur für Testquellen (`includeTests:"lenient"`, N118) — für kaputte
Haupt-Quellen gibt es keine Fallback-Option (anders als `reload_java_project(lenient=true)`, N115).

## Erwartetes Verhalten
`load_java_project(..., lenient=true)` lädt das Projekt trotzdem: Text-Snapshot + Fingerprints +
Lite-Modell für die parsebaren Dateien, Spoon-Modell als „stale/broken" markiert (analog reload
lenient). Antwort enthält Warnung mit Liste der fehlerhaften Dateien. Damit kann ein Agent ein
kaputtes Projekt laden und per edit_line/replace_method_body reparieren.
