# Bug: Kein `status`-Tool — Version nur via initialize serverInfo (N129)

- **Datum:** 2026-12-22
- **Status:** behoben 2026-12-22 — Fix siehe CHANGELOG
- **Schwere:** niedrig (UX)
- **Quelle:** Sandbox-Test 2026-12-22 — `tools/call status` → `Unknown tool: status`

## Ist-Verhalten
`status` existiert nicht; Version (1.1.3) steht nur in der initialize serverInfo und evtl.
get_usage_stats.

## Erwartetes Verhalten
`status`-Tool: Version, geladene Projekte, aktive Search-Sessions, Edit-Statistik kompakt.
