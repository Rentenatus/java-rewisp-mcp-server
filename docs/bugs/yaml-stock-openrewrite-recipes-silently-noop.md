# Bug: Stock-OpenRewrite-Rezepte aus recipeYaml greifen nicht (silent no-op)

- **Severity:** HIGH — `transform_project` mit `recipeYaml` produziert „0 file(s) changed“, ohne Fehler
- **Server:** v1.1.3, beobachtet 2026-12-06

## Repro

Projekt `wjj` (D:\git_WoodJsonJack) geladen. `transform_project({name:"wjj", dryRun:true, recipeYaml: ...})` mit jeweils einem Stock-Rezept, `scopeFiles: ["src/de/jare/tree/ui/ModelViewController.java"]` — Datei enthält eindeutig matchende Stellen:

1. `org.openrewrite.java.ChangeLiteral` mit `oldLiteral: "2000"`, `newLiteral: "400"` (Vorkommen: `DEFAULT_SYNC_DELAY_MS = 2000;`) → **0 changes**
2. `org.openrewrite.text.ChangeText` mit `oldText: "= 2000;"` (auch ohne `fileMatcher`, projektweit) → **0 changes**
3. `org.openrewrite.java.rename.RenameMethod` mit `methodPattern: "de.jare.tree.ui.ModelViewController#boundsOf(..)"`, `newName: "labelBoundsOf"` → **0 changes**

Derselbe Datei wird von rewisp-Rezeptklassen im selben YAML sofort geändert, z. B. `de.jare.rewisp.rewrite.recipes.ReplaceMethodBodyRecipe` mit `className`/`methodName` → **1 file changed**.

## Expected

Stock-Rezepte aus dem Server-Classpath (rewrite-core/rewrite-java) laufen und matchen, oder es gibt eine klare Fehlermeldung („recipe not found“ / „no OpenRewrite LST built“).

## Actual

`DRY RUN - transform_project: no files written. Would change 0 file(s):` — kein Fehler, kein Hinweis, dass das Rezept nicht gefunden wurde oder keine OpenRewrite-LST existiert. Verdacht: Für reine OpenRewrite-Rezepte wird keine OpenRewrite-LST (JavaParser) über das Projekt gebaut, oder YAML-Rezepte werden nur gegen die registrierten rewisp-Klassen aufgelöst.

## Workaround

Nur die registrierten rewisp-Rezeptklassen (`de.jare.rewisp.rewrite.recipes.*`, siehe `list_recipes`) in `recipeYaml` verwenden — die funktionieren zuverlässig.
