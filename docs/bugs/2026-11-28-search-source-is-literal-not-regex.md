# Ticket: `search_source` ist literal, nicht Regex — Alternationen liefern lautlos „No results"

- **Datum:** 2026-11-28
- **Komponente:** Read-Layer (`search_source`)
- **Schwere:** niedrig (falsche Negativ-Ergebnisse täuschen Reviews vor)
- **Status:** offen (Doku- oder Verhaltensbug)
- **Beobachtet bei:** Live-Session, Projekte `harness-src` / `woodjsonjack`

## Kurzbeschreibung

`search_source` wertet den Query-String **literal** aus, nicht als regulären Ausdruck. Eine Suche wie `"TODO|FIXME|XXX"` oder `"javax.swing|java.awt|de.jare.tree"` matcht die literal pipe-Zeichenkette und meldet „_No results found._“ — obwohl einzelne Terme Treffer haben. Das ist in Reviews gefährlich, weil „keine TODOs gefunden“ falsch ist.

## Reproduktion

1. Projekt `woodjsonjack` (git_WoodJsonJack) geladen.
2. `search_source({ name: "woodjsonjack", query: "javax.swing|java.awt" })` → **No results found.**
3. Einzelqueries: `search_source({ query: "javax.swing" })` → 418 Treffer in 83 Dateien; `search_source({ query: "java.awt" })` → 224 Treffer in 55 Dateien.

## Erwartet vs. Ist

- **Erwartet (laut Doku-Ästhetik):** Regex/Alternation wie bei grep (`TODO|FIXME`).
- **Ist:** literal match; `|` wird als Zeichenfolge gesucht. Doku sagt dazu nichts — entweder Regex dokumentieren oder literal explizit in die Tool-Beschreibung aufnehmen.

## Workaround

Einzelbegriffe separat suchen und Ergebnisse selbst mergen.

## Konsequenz für Reviews

Layering-Checks („kein `java.awt` in src_jh“) dürfen nicht per Alternation geprüft werden — einzeln suchen: `java.awt`, `javax.swing`, `de.jare.tree`, `jsoncasted.editor` (liefert in `src_jh` nur `de.jare.tree.control.Orator` — **kein** WJJ-src-Import, Orator liegt in git_jsonCasted).
