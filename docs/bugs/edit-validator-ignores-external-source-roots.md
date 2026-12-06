# Bug: pre-write Validierung (EDIT_BREAKS_COMPILATION) kennt externe build-helper-Source-Roots nicht

- **Severity:** HIGH — `transform_project` ist für Projekte mit externen Source-Roots (z. B. `../git_ndimcol/src`) dauerhaft geblockt
- **Server:** v1.1.3 (nach Fix von `load-java-project-ignores-build-helper-source-roots.md`), beobachtet 2026-12-06

## Repro

Projekt `D:\git_WoodJsonJack` laden (Spoon parst inzwischen src + src_jh + `../git_ndimcol/src`, 417 types). Jeder `transform_project`-Aufruf — egal welcher Edit — endet mit:

```
EDIT_BREAKS_COMPILATION: The edit would make the project stop compiling:
The import de.jare.ndimcol cannot be resolved at ...\src\de\jare\tree\control\SelectionStackManager.java:16.
Nothing was written. (Disable this check with -Dedit.validate=false.)
```

(traceIds t59d2, t9459, t10274)

## Expected

Der Validator (SpoonModelService.validateEdit, „new launcher with the same settings (classpath, compliance, comments) as old“) löst Typen aus ALLEN Source-Roots des Projekts auf — wie der Load es inzwischen tut.

## Actual

Der Validator kennt nur `src` (bzw. den Maven-classpath); Klassen aus `../git_ndimcol/src` sind für ihn unsichtbar → jede Edit-Validierung schlägt fehl. `-Dedit.validate=false` wäre die Notlösung, ist aber eine Server-Systemproperty (Neustart nötig).

## Workaround

Vor dem Transform: externe Root-Zeile temporär aus der `pom.xml` entfernen, Paket nach `src/` kopieren, `reload_java_project`, transform ausführen, danach Kopie löschen + `git checkout -- pom.xml` + reload. (Mit Kopie allein ohne pom-Änderung schlägt der Spoon-Parse mit „already defined“ fehl, weil der externe Root jetzt doppelt geparst wird.)

## Betroffener Code (vermutet)

`SpoonModelService.validateEdit` — Classpath/Source-Roots des Validierungs-Launchers werden aus dem Maven-Model (ohne build-helper-Execution) statt aus den beim Load ermittelten Source-Roots (`sourceRootsOf(CtModel)`) gebildet.
