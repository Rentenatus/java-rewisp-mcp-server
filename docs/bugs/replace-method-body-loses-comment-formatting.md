# Bug: ReplaceMethodBodyRecipe zerstört Kommentar-Formatierung im neuen Body

- **Severity:** MEDIUM — inhaltlich ok, aber Kommentare im ersetzten Body werden de-indentiert / Kopf-Kommentare entfernt
- **Server:** v1.1.3, beobachtet 2026-12-06

## Repro

`transform_project({name:"wjj", dryRun:false, recipeYaml: ...})` mit `de.jare.rewisp.rewrite.recipes.ReplaceMethodBodyRecipe` auf `de.jare.tree.ui.DependenciesLinkOverlay#paintComponent` — `newBody` (YAML block scalar, korrekt eingerückt) enthält u. a.:

```java
// the line follows the active overlay mode: DEPENDENCIES draws stub->target,
// MODEL draws the selected instance node -> its declaration in the model tree
final Rectangle[] ends;
```

## Expected

Kommentare bleiben an ihrer Position mit korrekter Einrückung (lossless printing).

## Actual

Geschriebene Datei enthält die Kommentarzeilen **ohne Einrückung (Spalte 0)**:

```java
        if (!active) {
            return;
        }
// the line follows the active overlay mode: DEPENDENCIES draws stub->target,
// MODEL draws the selected instance node -> its declaration in the model tree
        final Rectangle[] ends;
```

Zusätzlich verschwinden im selben Lauf zwei ältere Kommentare (`// soft bezier ...`, `// anchor dots`), die zwischen Statements standen.

## Workaround

Nach dem REWRITE-Lauf die betroffenen Kommentarzeilen manuell (oder per weiterem Lauf) nach-indentieren; fachlicher Code ist korrekt.

## Betroffener Code (vermutet)

`ReplaceMethodBodyRecipe` — der neue Body wird geparst und wieder eingehängt, ohne die Kommentar-Positionen/Einrückung aus dem Original-`J.MethodDeclaration` zu übernehmen (Comments als `J.Comment` mit falschem Prefix).
