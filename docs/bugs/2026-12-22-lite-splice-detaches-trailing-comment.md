# Bug: Lite-Splice (add_field/add_method) loest trailing comment von seiner Zeile (N131)

- **Datum:** 2026-12-22
- **Status:** behoben 2026-12-22 — jc `cef316e` (trailing comments stay on their member's line); Sandbox-verifiziert mit Jar 22:15
- **Schwere:** niedrig (kosmetisch — Kommentar bleibt erhalten, wandert aber eine Zeile nach unten)
- **Quelle:** Sandbox-Roundtrip 2026-12-22, Run A (akribischer Byte-exact-Check mit diff)

## Ist-Verhalten
Datei mit `private String label = "a";   // trailing comment` — nach `add_field` (count) erscheint:
```
private String label = "a";
private int count = 0;
// trailing comment
```
Der Kommentar war an der `label`-Zeile, landet aber hinter der eingefuegten Zeile auf eigener Zeile.
Kommentare an anderen Positionen (Datei/Block oben) bleiben byte-exact.

## Erwartetes Verhalten
Beim Einfuegen eines Members hinter einer Zeile mit trailing comment sollte der Kommentar an
seiner Zeile bleiben (Insert vor dem Zeilenende bzw. Kommentar ans Zeilenende der neuen Zeile).
