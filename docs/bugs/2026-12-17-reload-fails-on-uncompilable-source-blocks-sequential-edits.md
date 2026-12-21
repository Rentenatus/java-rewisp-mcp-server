# Bug: `reload_java_project` bricht bei nicht kompilierbarer Quelle ab und blockiert damit Folge-Edits; `edit_line` wird nach jedem Schreib stale

- **Datum:** 2026-12-17
- **Status:** offen
- **Schwere:** mittel (Workflow-Blocker bei mehrstufigen Struktur-Edits, die Zwischenzustände ohne kompilierbaren Code erzeugen)
- **Reproduziert mit:** Projekt `jc` (git_jsonCasted), Session 2026-12-10, Umbau von `JsonTypeOrigin` auf `JsonEnumTemplate` (Konstanten mit neuem Konstruktor `OWN(0, "OWN", "own")` usw.)
- **Verwandt:** `2026-12-10-edit-line-stale-line-numbers.md`, `2026-12-10-edit-line-snapshot-lookup-absolute-vs-relative-keys.md`

## Ist-Verhalten (BSP. aus der Session)

1. `edit_line` Zeile 31: `public enum JsonTypeOrigin {` → `public enum JsonTypeOrigin implements JsonEnumTemplate {` — ok.
2. `edit_line` Zeile 26: `OWN,` → `OWN(0, "OWN", "own"),` — ok, Datei ist danach **nicht mehr parsebar** (Konstruktor `JsonTypeOrigin(int, String, String)` existiert noch nicht).
3. Nächster Schritt `reload_java_project({name: 'jc'})` schlägt fehl:

   ```
   DOMAIN_ERROR: Reload failed: Failed to parse project: The constructor JsonTypeOrigin(int, String, String)
   is undefined at D:\git_jsonCasted\src\de\jare\jsoncasted\model\JsonTypeOrigin.java:26   (traceId t918ce)
   ```

   → ab diesem Punkt ist **kein weiteres rewisp-Edit möglich** (alle REWRITE-Tools brauchen den Snapshot, `edit_line` meldet stale), bis die Datei extern (write_file) repariert wird.

4. Unabhängig davon: Nach **jedem** erfolgreichen `edit_line` ist der Fingerprint stale, d. h. die nächste `edit_line`-Call in derselben Session schlägt fehl mit:

   ```
   DOMAIN_ERROR: Stale snapshot for 'src/.../X.java': the file changed on disk since the last scan,
   so line N may no longer be the intended one. Call get_file_content (or reload_java_project) to refresh,
   then retry with expectedFingerprint=...   (traceIds t6532f, t75cd5, t8010d)
   ```

   → zwei aufeinanderfolgende `edit_line`-Edits am selben File sind ohne manuelles Reload dazwischen nicht möglich, obwohl das Tool selbst die Datei geschrieben hat.

## Erwartetes Verhalten

- `reload_java_project` (und der Snapshot-Scan allgemein) sollte **tolerant parsen**: bei Syntax-/Kompilierfehlern reload mit partielles Modell erlauben (z. B. `lenient: true` oder automatischer Fallback auf reinen Text-Scan), statt die Session zu blockieren. Die EDIT_BREAKS_COMPILATION-Prüfung einzelner Edits ist ok — aber sie darf nicht verhindern, dass man den kaputten Zwischenzustand weiter editiert.
- `edit_line` sollte nach eigenem Schreib den Snapshot/Fingerprint **automatisch aktualisieren** (self-refresh), sodass aufeinanderfolgende Zeilen-Edits am selben File ohne manuelles Reload funktionieren. Alternativ: `expectedFingerprint` optional machen und bei stale automatisch refreshen + neu matchen (mit Warnung), statt hart abzulehnen.
- Mindestens: klarere Fehlermeldung, die sagt, welches Edit das File kaputt gemacht hat, und ein `reboot_spoon`-freier Weg, den Text-Snapshot zu refreshen.

## Workaround (heute)

Mehrstufige Umbenennungen/Struktur-Edits über externes `write_file` (komplette Datei) ausführen und erst danach einmal `reload_java_project` — siehe Umbau `JsonTypeOrigin`/`JsonTypeVisibility` in jc, Commit `6805982`.
