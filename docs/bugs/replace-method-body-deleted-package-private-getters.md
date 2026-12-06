# Bug: ReplaceMethodBodyRecipe entfernte package-private Getter-Methoden statt deren Body zu ersetzen

- **Severity:** HIGH — Methoden waren danach komplett weg (Compile-Fehler in Tests), nicht nur Body leer
- **Server:** v1.1.3, beobachtet 2026-12-06 (wjj `JackEditTreeContainer`)

## Repro

`transform_project` (recipeYaml) mit:

```yaml
- de.jare.rewisp.rewrite.recipes.ReplaceMethodBodyRecipe:
    className: de.jare.tree.ui.JackEditTreeContainer
    methodName: getModelCheckBox
    newBody: |
          return modelToggle;
```

`JackEditTreeContainer` hatte `JCheckBox getModelCheckBox() { return leftTree.getModelCheckBox(); }` (package-private, analog `getDiffCheckBox`).

## Expected

Nur der Body wird ersetzt, die Methodendeklaration bleibt stehen.

## Actual

Nach dem Lauf waren **beide Getter-Methoden komplett entfernt** (`grep getModelCheckBox` fand nur noch Aufrufe) — Compile-Fehler „Symbol nicht gefunden“ in den Tests; per Hand wieder angelegt. Auffällig: beide betroffenen Methoden waren package-private Getter; unklar, warum der Match den Body nicht ersetzen, sondern das Member entfernen konnte (evtl. Interaktion mit dem `remove-member`-Rezept im selben Lauf oder Class-Match auf dem falschen Typ — `JackEditTree` hat gleichnamige Getter).

## Workaround

Nach jedem Lauf `git diff` prüfen und fehlende Methoden per Hand ergänzen; Compile der Tests fängt es ab.
