# Bug: POSIX-Pfad wird auf Windows unter das aktuelle Drive gemappt (N127)

- **Datum:** 2026-12-22
- **Status:** offen (bekannt aus früherer Session, heute erneut bestätigt)
- **Schwere:** mittel
- **Quelle:** Sandbox-Test 2026-12-22 — `source:"/tmp/rewisp-sandbox"` → `Path not found: C:\tmp\rewisp-sandbox`

## Ist-Verhalten
Ein POSIX-Pfad wie `/tmp/...` wird von Java/Windows als `C:\tmp\...` interpretiert und gefunden.
`file:///C:/...`- oder Windows-Pfade mit Slashes gehen.

## Erwartetes Verhalten
POSIX-Pfade (`/x/y`) und Windows-Pfade (`C:\x\y`, `C:/x/y`) sowie `file://`-URIs nativ
akzeptiert und kanonisch aufgelöst.
