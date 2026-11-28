# Ticket: `add_method` — automatische Import-Auflösung fügt Imports nicht ein (Code kompiliert nicht)

- **Datum:** 2026-11-28
- **Komponente:** Rewrite/Edit-Layer (`add_method`, Auto-Import nach Docs: „types … are searched in the project and imports are inserted“)
- **Schwere:** hoch (geschriebener Code kompiliert nicht; erst beim externen Compile sichtbar)
- **Status:** offen
- **Beobachtet bei:** Live-Session gegen `D:/git_WoodJsonJack/src_jh` (Projekt `harness-src`, RAW, editable)

## Kurzbeschreibung

`add_method` hat eine Methode geliefert, deren Body Typen aus einem **anderen Paket** des Projekts verwendet (`de.jare.harness.model.Loop`, `de.jare.harness.model.LoopItem` in Klasse `de.jare.harness.EvolutionRunner`). Die Imports wurden **nicht** eingefügt — obwohl die Doku automatisches Import-Resolving verspricht. Das File ließ sich anschließend nicht kompilieren (`Symbol nicht gefunden`, EvolutionRunner.java:160–161).

## Reproduktion

1. `load_java_project({ source: "D:/git_WoodJsonJack/src_jh", alias: "harness-src", editable: true })`
2. Aufruf:

```json
{
  "name": "harness-src",
  "className": "de.jare.harness.EvolutionRunner",
  "methodName": "evolutionCandidates",
  "modifiers": "private",
  "returnType": "List<Slot>",
  "parameters": "Quest quest",
  "body": "for (Loop loop : model.getLoops().values()) { for (LoopItem item : loop.getItems()) { ... } } ..."
}
```

3. Antwort: `"Method added: de.jare.harness.EvolutionRunner.evolutionCandidates [OpenRewrite]"` — kein Hinweis auf fehlende Imports.
4. `git diff` zeigt **keinen** Import-Hunk; `javac` auf dem Projekt: `EvolutionRunner.java:160: Fehler: Symbol nicht gefunden` (Loop), `:161` (LoopItem).

## Erwartet vs. Ist

- **Erwartet (laut Tool-Doku):** „Automatic import resolution applies to types in the signature and body. … imports are inserted. Unresolved types block the edit."
- **Ist:** Methode wird geschrieben, Imports fehlen, Edit wird nicht blockiert, Kompilierfehler bleibt unbemerkt bis zum externen Build. (Im selben Lauf funktionierte das Resolving für `java.util.*`-Typen im Body — vermutlich werden nur JDK-/bereits-importierte Typen nachgezogen, nicht Projekttypen anderer Pakete.)

## Workaround

Imports manuell nachtragen (hier: `import de.jare.harness.model.Loop; import de.jare.harness.model.LoopItem;`) und danach selbst kompilieren. Empfehlung: nach jedem rewisp-Edit direkt `javac` laufen lassen, da das Tool keinen Compile-Check meldet.

## Zusatzbeobachtung

Lokalisierte javac-Ausgabe: Fehlermeldungen heißen im deutschen Locale „Fehler: …“, nicht „error:“ — beim Log-Screening beides grep-en.
