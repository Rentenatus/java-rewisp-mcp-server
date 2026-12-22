# Bug: Paralleles Dispatching + verworfene Antworten beim stdin-Close (N125)

- **Datum:** 2026-12-22
- **Status:** behoben 2026-12-22 (uncommitted) — Fix siehe CHANGELOG Unreleased 2026-12-22
- **Schwere:** hoch bei Fire-and-Forget-Clients; Antworten und Schreibzugriffe laufen auseinander
- **Quelle:** Sandbox-Test 2026-12-22 — Batch von 22 JSON-RPC-Zeilen auf einmal in die Pipe

## Ist-Verhalten
1. Requests werden parallel auf boundedElastic-Threads dispatcht. Feuert ein Client
   `load_java_project` + Edits in einem Batch, laufen die Edits **vor** dem Load durch →
   `no Java project found with name or alias ...`.
2. Beim stdin-Close beendet der Server sofort (`stdin closed - exiting`) und **verwirft pendende
   Antworten** — die zugehörigen Datei-Writes sind aber bereits passiert (Run D schrieb Gen2.java,
   die Antwort ging verloren; nächster Run sah die Datei als „MODIFY" statt „CREATE").
   Client und Disk liegen auseinander.

## Erwartetes Verhalten
- Entweder Requests strikt sequentiell beantworten (Reihenfolge = Eingabereihenfolge), oder
  zumindest sicherstellen, dass ein Load vor nachfolgenden Tool-Calls abgeschlossen ist.
- Beim stdin-Close: Grace-Shutdown — in-flight Requests zu Ende führen, alle Responses flushen,
  dann sauber herunterfahren.
