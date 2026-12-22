# Bug: `edit_line` ohne Guard — syntaktisch kaputte Datei wird kommentarlos geschrieben (N128)

- **Datum:** 2026-12-22
- **Status:** behoben 2026-12-22 — Fix siehe CHANGELOG
- **Schwere:** niedrig/mittel (Stale-Hinweis kommt erst danach)
- **Quelle:** Sandbox-Test 2026-12-22 — edit_line mit falscher lineNumber auf B.java

## Ist-Verhalten
`edit_line` ersetzt die Zeile 1:1 ohne irgendeine Prüfung; danach ist die Datei syntaktisch
kaputt. Der „Stale structure model"-Hinweis erscheint erst bei den Folge-Tools.

## Erwartetes Verhalten
Optionaler Guard (z. B. `validate=true` default): nach dem Splice kurzes Re-Parse des Lite-Modells;
bei Syntaxfehler Reject mit Diff-Hinweis — oder zumindest expliziter Warnhinweis in der Antwort.
