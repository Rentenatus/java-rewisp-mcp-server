# Bug: `edit_line` zeilennummernbasiert ohne Stale-Schutz nach externen Änderungen

- **Datum:** 2026-12-10
- **Status:** offen
- **Schwere:** mittel (Edit landet an falscher Zeile, Quelle wird korrupt)
- **Reproduiert mit:** wjj, `src/de/jare/tree/ui/ModelViewController.java`. Nach externen Änderungen meldet das Tool nur `Stale structure model ... get_file_content ... to refresh`, akzeptiert aber trotzdem die alte Zeilennummer — beobachtet: `if (childExists(val, "fields") ...)`-Zeile wurde statt eines Kommentars überschrieben, Syntaxfehler.

## Erwartetes Verhalten
Fail-closed: bei Fingerprint-Mismatch ablehnen und aktuellen Fingerprint mitgeben; optional `autoRefresh: true` für automatischen Re-Scan. Mindestens ohne gültigen `expectedFingerprint` bei stale model rejecten.
