# Bug: `add_field` mit `final` wird abgelehnt, bis ein Konstruktor das Feld initialisiert (EDIT_BREAKS_COMPILATION am Zwischenzustand)

- **Datum:** 2026-12-17
- **Status:** offen
- **Schwere:** mittel (mehrstufige Refactors über REWRITE-Tools unmöglich, solange Zwischenzustand nicht kompiliert)
- **Reproduziert mit:** Projekt `jc` (git_jsonCasted), `JsonModelCloner`: `add_field({ fieldName: "mode", type: "ImportMode", modifiers: "private final" })`.

## Ist-Verhalten

```
EDIT_BREAKS_COMPILATION: The blank final field mode may not have been initialized
at .../JsonModelCloner.java:26. Nothing was written.   (traceId t9811)
```

Das Tool validiert gegen den Endzustand des **einen** Edits — da der Konstruktor noch nicht angepasst ist, ist der Zwischenzustand nicht kompilierbar und der Edit wird komplett abgelehnt. Es gibt keinen Weg, Feld + Ctor atomar oder in zwei rewisp-Schritten anzulegen (der zweite Schritt scheitert am Reload, siehe `2026-12-17-reload-fails-on-uncompilable-source-blocks-sequential-edits.md`).

## Erwartetes Verhalten

Option `validate: false` pro Edit (analog `-Dedit.validate=false` im CLI-Hinweis) oder automatische Ktor-Synchronisation bei `final`-Feldern (neue Zuweisung im bestehenden Ctor ergänzen). Mindestens: klarer Hinweis, welcher Ctor das Feld initialisieren muss.
