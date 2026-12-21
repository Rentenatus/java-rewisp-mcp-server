# Bug: `load_java_project` mit `includeTests: true` bricht hart ab (PARSE_ERROR), wenn Test-Dependencies nicht auflösbar sind

- **Datum:** 2026-12-17
- **Status:** offen
- **Schwere:** mittel (Test-Quellen sind so gar nicht ladbar, nicht nur "nicht editierbar")
- **Reproduziert mit:** Projekt `jc` (git_jsonCasted, Maven + TestNG): `load_java_project({ source: "D:/git_jsonCasted", alias: "jc", includeTests: true })`.
- **Verwandt:** `2026-12-10-test-classes-not-loaded.md` (Testklassen fehlen im Modell)

## Ist-Verhalten

```
PARSE_ERROR: Failed to parse project: The import org.testng cannot be resolved at
D:\git_jsonCasted\test\de\jare\jsoncasted\model\descriptor\AnnotationValueAdoptionNGTest.java:11   (traceId t4818)
```

Mit `includeTests: false` lädt das Projekt sauber (202 Typen). Sobald Test-Sourcen dazukommen und einzelne Test-Imports (hier: `org.testng`, aus der Maven-Dependency) nicht im Parser-Classpath landen, schlägt der **gesamte** Load fehl — statt partiell zu laden oder die betroffenen Dateien zu skippen.

## Erwartetes Verhalten

Lenient Load: unlösbare Imports in Test-Sourcen als Warnung, betroffene Dateien aus dem Modell nehmen (oder Stub), Projekt trotzdem laden. Optional `includeTests: "lenient"` vs. `true` (strict).
