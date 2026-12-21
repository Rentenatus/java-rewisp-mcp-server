# Bug: `add_method` setzt `@Override` nicht automatisch (Inkonsistenz zu manuell geschriebenem Code)

- **Datum:** 2026-12-17
- **Status:** offen
- **Schwere:** niedrig (Kosmetik/Konsistenz)
- **Reproduziert mit:** Projekt `jc`, `de.jare.jsoncasted.model.item.JsonInterface.getOrigin()` — nach `add_method` fehlte `@Override`, Nachtrag per `add_annotation` nötig (Commit `00e52aa`).

## Ist-Verhalten

`add_method` erzeugt die Methode ohne Annotationen. Ob ein Methode ein Override ist, ließe sich per Spoon-Analyse (Supertype-Methode mit gleicher Signatur) automatisch erkennen.

## Erwartetes Verhalten

`@Override` automatisch setzen, wenn die Signatur eine Supertyp-Methode überschreibt (Spoon-Check), optional abschaltbar.
