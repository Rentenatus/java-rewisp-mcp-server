# Bug: transform_project meldet „0 file(s) changed“ ohne Diagnose-Grund

- **Severity:** LOW (Debugging-Friction), beobachtet 2026-12-06, Server v1.1.3

## Repro

Dry-Run/Run mit beliebigem Rezept, das nicht matcht (falscher Parameter, unbekannte Stock-Rezeptklasse, leere scopeFiles): Antwort ist immer gleich:

```
DRY RUN - transform_project: no files written. Would change 0 file(s):
```

## Expected

Unterscheidbare Rückmeldung, z. B. „recipe loaded, matched 0 sources“, „recipe class not found on classpath“, „parameter X ignored“, „scopeFiles matched 0 files in project“ — sonst ist Debugging (siehe die anderen Bugs in diesem Ordner) trial-and-error.

## Actual

Keine Differenzierung; insbesondere unbekannte Rezeptklassen in `recipeYaml` und still ignorierte Parameter fallen nicht auf (vgl. BUGS.md N85–N96: „engine silently ignores unknown recipe parameters“).

## Workaround

Rezepte einzeln per dryRun testen und Parameter gegen `list_recipes` prüfen.
