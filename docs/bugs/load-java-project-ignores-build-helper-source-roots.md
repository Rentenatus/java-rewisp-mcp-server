# Bug: load_java_project ignoriert build-helper-Zusatz-Source-Roots (PARSE_ERROR)

- **Severity:** HIGH — Projekt mit zusätzlichen Source-Roots lädt überhaupt nicht
- **Server:** v1.1.3, beobachtet 2026-12-06
- **TraceIds:** `t3513`, `t443e` (Log: `~/.rewisp/logs/mcp-server.log`)

## Repro

1. Projekt `D:\git_WoodJsonJack` laden: `load_java_project({source: "/d/git_WoodJsonJack", alias: "wjj", editable: true})`.
2. Dessen `pom.xml` deklariert `<sourceDirectory>src</sourceDirectory>` plus `build-helper-maven-plugin` `add-source` für `${project.basedir}/src_jh` und `${project.basedir}/../git_ndimcol/src`.

## Expected

Spoon parst alle Compile-Source-Roots (inkl. build-helper), Projekt lädt mit allen Typen.

## Actual

Load schlägt fehl mit PARSE_ERROR:

- `de.jare.harness cannot be resolved to a type at ...\src\de\jare\tree\ui\harness\HarnessViewPanel.java:36` (traceId t3513)
- nach Workaround-Hinweis dann: `The import de.jare.ndimcol cannot be resolved at ...\SelectionStackManager.java:16` (traceId t443e)

Log zeigt `MavenLauncher - Running in FULLCLASSPATH mode ... Source folders and dependencies are inferred from the pom.xml` — `src_jh`/`git_ndimcol` tauchen im Log kein einziges Mal auf: Der Launcher liest offenbar nur `<sourceDirectory>` aus dem rohen Maven-Model, nicht die durch build-helper zur Build-Zeit hinzugefügten Roots (effective model ohne Plugin-Execution).

## Workaround

Zusatz-Roots manuell nach `src/` kopieren (z. B. `src_jh/de/jare/harness` → `src/de/jare/harness`, `../git_ndimcol/src/de/jare/ndimcol` → `src/de/jare/ndimcol`), dann laden; Kopien vor dem eigenen Build/Test wieder entfernen (sonst doppelte Klassen).

## Betroffener Code (vermutet)

`ProjectBuildHelpers` / `MavenLauncher`-Aufruf in `src_rewisp` — Source-Roots werden aus dem statischen pom-Model statt aus `mvn help:evaluate`/`effective-pom` inkl. build-helper oder aus `mvn -q exec:... compileSourceRoots` bestimmt.
