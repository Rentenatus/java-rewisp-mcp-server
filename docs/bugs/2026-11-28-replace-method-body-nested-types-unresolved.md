# Ticket: `replace_method_body` — nested types reported as UNRESOLVED_TYPES

- **Datum:** 2026-11-28
- **Komponente:** Rewrite/Edit-Layer (`replace_method_body`, `AutoImportResolver`)
- **Schwere:** mittel (Edit bricht ab, kein Schreibvorgang — fail-safe, aber Workaround nötig)
- **Status:** offen
- **Beobachtet bei:** Live-Session gegen `D:/git_WoodJsonJack/src_jh` (Projekt `harness-src`, RAW-Build, editable)

## Kurzbeschreibung

Enthält der neue Method-Body eines **nested types** (z. B. `record CandidateResult(...)` innerhalb der Zielklasse), meldet `replace_method_body` `UNRESOLVED_TYPES` und bricht ab — auch dann, wenn der Typ korrekt als `Outer.Inner` qualifiziert wird. Der dokumentierte Ausweg über den Parameter `imports` mit der FQN `de.jare.harness.EvolutionRunner.CandidateResult` schlägt ebenfalls fehl („not a project type or loadable JDK class“): Das Spoon-Modell indexiert verschachtelte Typen offenbar nicht als importierbare Projekttypen.

## Reproduktion

1. Projekt laden: `load_java_project({ source: "D:/git_WoodJsonJack/src_jh", alias: "harness-src", editable: true })`
2. Klasse `de.jare.harness.EvolutionRunner` hat nested records `CandidateResult` und `Selection`.
3. Aufruf (dryRun genügt):

```json
{
  "name": "harness-src",
  "className": "de.jare.harness.EvolutionRunner",
  "methodName": "run",
  "dryRun": true,
  "newBody": "List<CandidateResult> results = new ArrayList<>(); ... return new Selection(...);"
}
```

4. Antwort: `UNRESOLVED_TYPES: [CandidateResult, Selection]` (traceId z. B. `t47114`).
5. Mit `imports: ["de.jare.harness.EvolutionRunner.CandidateResult", "de.jare.harness.EvolutionRunner.Selection"]`:
   `UNRESOLVED_TYPES: [CandidateResult (manual import ... is not a project type or loadable JDK class), ...]` (traceId z. B. `t48f46`).

## Codebeispiel (auslösende Klasse)

```java
public class EvolutionRunner {
    public record CandidateResult(Slot slot, double avgScore, ...) {}
    public record Selection(CandidateResult winner, List<CandidateResult> losers, boolean swapped) {}

    public Selection run(Kind kind, List<String[]> sampleTasks) {
        // neuer Body referenziert CandidateResult/Selection -> UNRESOLVED_TYPES
    }
}
```

## Erwartet vs. Ist

- **Erwartet:** Nested types der eigenen Klasse sind im Scope des Bodys auflösbar (Java-Semantik: innerhalb von `EvolutionRunner` sind `CandidateResult`/`Selection` simple names). Alternativ akzeptiert `imports` die FQN des nested type.
- **Ist:** Weder simple name noch `imports`-FQN werden aufgelöst; der Edit wird verweigert.

## Workaround

Im Body den Outer-Namen qualifizieren: `EvolutionRunner.CandidateResult`, `new EvolutionRunner.Selection(...)`. Damit lief der Edit fehlerfrei (dryRun + real).

## Verwandt

- BUGS.md **N40** (ähnlich: `AutoImportResolver` verwechselt uppercase Feldnamen mit Typen) — gleiche Komponente, gleiche Fehlerklasse `UNRESOLVED_TYPES`.
- BUGS.md-Hinweis zu N14/N16: nested types generell als „unresolved“ (ED:E-19: „type parameters like T and nested types are reported as unresolved“).
