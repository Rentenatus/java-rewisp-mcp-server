# Bug: Testklassen werden nicht geladen — Edit-Tools nur für Haupt-Quellen

- **Datum:** 2026-12-10
- **Status:** offen
- **Schwere:** mittel (Edit-Features für Tests unbenutzbar)
- **Projekt:** rewisp MCP server
- **Reproduiert mit:** `load_java_project({ source: "/d/git_WoodJsonJack", alias: "wjj" })` → 421 types, alle aus `src`; `get_file_content({ className: "de.jare.tree.ui.ModelViewControllerNGTest", name: "wjj" })` → `TYPE_NOT_FOUND`. Ebenso schlagen `replace_method_body` / `add_method` / `edit_line` für Testklassen fehl.

## Erwartetes Verhalten
Test-Source-Roots (Maven `testSourceDirectory`, z. B. `test/` oder `src/test/java`) werden mitgeladen — optional über Flag (z. B. `includeTests: true`, default false).

## Ist-Verhalten
Nur Main-Quellen im Modell; Testklassen liefern `TYPE_NOT_FOUND`, obwohl die Dateien existieren und Maven sie kennt.

## Vorschlag
Test-Source-Root hinter `includeTests` (default false) laden, damit Fingerprints bestehender Projekte stabil bleiben.
