# Bug: User-facing Strings nennen noch „REWRITE Lite" statt „jsonCasted Lite Parser" (N126)

- **Datum:** 2026-12-22
- **Status:** behoben 2026-12-22 (uncommitted) — Fix siehe CHANGELOG Unreleased 2026-12-22
- **Schwere:** mittel (Verwechslungsgefahr mit dem großen OpenRewrite — genau das, was die md-Renum avoids)
- **Quelle:** Sandbox-Test 2026-12-22 — initialize-Response und list_recipes-Ausgabe

## Ist-Verhalten
- `initialize` instructions: "rewisp edits Java code exclusively via REWRITE Lite ..."
- `list_recipes` Header: "# Recipes (REWRITE-Lite catalog)"
- Nur die md-Dateien wurden auf „jsonCasted Lite Parser" umbenannt; die Strings im Code
  (`JavaMcpServer.java`, `ListRecipesTool.java`, weitere Tool-Beschreibungen) nicht.

## Erwartetes Verhalten
Alle user-facing Strings (instructions, Tool-Descriptions, list_recipes-Header) sagen
„jsonCasted Lite Parser" (de.jare.javaparser.lite). Interne Kommentare dürfen kurz bleiben.
