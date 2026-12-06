# Bug: `scope`-Parameter der Rezepte ist Modus-String ("method"/"field"/"class") — undokumentiert, ohne ihn silent no-match

- **Severity:** MEDIUM — falsche/fehlende Parameter erzeugen „0 file(s) changed“ ohne Fehlermeldung
- **Server:** v1.1.3, beobachtet 2026-12-06

## Repro

`transform_project({name:"wjj", dryRun:true, recipeId:"rename-symbol", parameters:{className:"de.jare.tree.ui.ModelViewController", oldName:"boundsOf", newName:"labelBoundsOf", updateCallers:"true"}})` → **0 changes**, kein Fehler.

Erst mit `scope: "method"` (nicht: Klassenname oder Method-Pattern!) greift das Rezept und renamed inkl. Call-Sites. Quelle: `RenameSymbolRecipe.java` — `"method".equals(scope)` / `"field".equals(scope)` / `"class".equals(scope)` als Schalter, siehe auch `RemoveMemberRecipe` (`scope: "field"` nötig, sonst ignoriert es Felder; `pattern` ist nur für Methoden und muss `(` enthalten, sonst INVALID_PARAMS).

## Expected

`list_recipes` bzw. die Parameterliste dokumentiert, dass `scope` ein Modus-String ist und für method/field-Pfade **required**; fehlendes `scope` → INVALID_PARAMS oder zumindest Warnung in der Antwort.

## Actual

`allowedParameters` listet nur Namen (`scope, className, oldName, updateCallers, newName`), nicht Semantik/Pflicht. Ohne `scope` läuft das Rezept, matcht nichts, meldet „Would change 0 file(s)“ — nicht unterscheidbar von „Rezept gefunden, aber kein Vorkommen“.

## Workaround

Immer `scope: "method"` bzw. `"field"` setzen; bei 0 changes zuerst Parameter-Semantik prüfen.
