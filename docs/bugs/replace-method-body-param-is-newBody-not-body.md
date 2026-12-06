# Bug: ReplaceMethodBodyRecipe erwartet `newBody` — mit `body` wird der Methoden-Body silent geleert

- **Severity:** HIGH (Datenverlust im Edit, ohne Fehlermeldung)
- **Server:** v1.1.3, beobachtet 2026-12-06

## Repro

`transform_project({name:"wjj", dryRun:false, recipeYaml: ...})` mit:

```yaml
- de.jare.rewisp.rewrite.recipes.ReplaceMethodBodyRecipe:
    className: de.jare.tree.ui.DependenciesLinkOverlay
    methodName: paintComponent
    body: |
          if (!active) { return; }
          ...
```

`list_recipes` listet für `replace-method-body` die allowedParameters `imports, className, methodName, signature, pattern, newBody` — im YAML-Rezept wird aber `body` akzeptiert (kein INVALID_PARAMS), und das Rezept leert den Body (Diff: kompletter Methoden-Body entfernt, `+ { }`).

## Expected

Unbekannter Parameter (`body` statt `newBody`) → INVALID_PARAMS wie bei recipeId-Aufruf, oder der Body bleibt unverändert; nie silent leer.

## Actual

Dry-Run und Apply schreiben einen **leeren Body**; erst im git diff fällt es auf. (AddMethodRecipe nutzt korrekt `body` — inkonsistente Param-Namen zwischen den Rezeptklassen, plus „unknown parameters silently ignored“, siehe `transform-project-zero-changes-without-diagnosis.md`.)

## Workaround

Immer `newBody:` verwenden; Ergebnis per dryRun/git diff prüfen.
