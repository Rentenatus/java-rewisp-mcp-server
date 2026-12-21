# Bug: `edit_line` Snapshot-Lookup verfehlt bei absoluten vs. relativen Datei-Keys

- **Datum:** 2026-12-10
- **Status:** offen (bereits in `docs/BUGS.md` als N97, DR:L-20…L-24 — hier als Einzelfile)
- **Schwere:** niedrig/mittel
- **Quelle:** Deep Review 2026-11-30: "`edit_line` snapshot lookup always misses (absolute vs relative keys)".

## Ist-Verhalten
Snapshot-Store keyed Dateien teils absolut, teils relativ zum Source-Root; `edit_line` mit absolutem Pfad matcht den Snapshot nicht (und umgekehrt). Session 2026-12-10 (wjj): relativer `file`-Pfad funktionierte, das Fingerprint-/Snapshot-Verhalten war inkonsistent (siehe auch `2026-12-10-edit-line-stale-line-numbers.md`).

## Erwartetes Verhalten
Einheitliche Key-Normalisierung (kanonisch/relativ zum Projekt) für Snapshot-Lookup und Fingerprint-Vergleich.
