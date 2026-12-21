# Unannehmlichkeit: `remove_member` defaultet `scope` auf "method"

- **Datum:** 2026-12-10
- **Status:** offen
- **Schwere:** niedrig (UX)
- **Reproduiert mit:** wjj, `remove_member({ className: "de.jare.tree.ui.ModelViewController", name: "wjj", memberName: "fieldTypeNodeIndex" })` ohne `scope` → `MEMBER_NOT_FOUND: Method 'fieldTypeNodeIndex' not found`, obwohl das Feld existiert. Erst mit `scope: "field"` kam die erwartete `REFERENCES_EXIST`-Meldung.

## Erwartetes Verhalten
`scope` auto-erkennt (Feld vs. Methode) oder default `any`; Fehlermeldung soll sagen, dass ein Feld gleichen Namens existiert.
