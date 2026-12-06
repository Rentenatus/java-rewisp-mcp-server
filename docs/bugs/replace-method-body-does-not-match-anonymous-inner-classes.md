# Bug/Unhandlichkeit: ReplaceMethodBodyRecipe matcht keine Methoden in anonymen inneren Klassen

- **Severity:** MEDIUM — Edit in `new ComponentAdapter() { ... }` nicht per Rezept möglich
- **Server:** v1.1.3, beobachtet 2026-12-06 (wjj `JackEditTreeContainer`)

## Repro

Ziel: Body von `componentResized(ComponentEvent e)` in der anonymen `ComponentAdapter` in `JackEditTreeContainer` ersetzen. Versucht:

1. `className: "de.jare.tree.ui.JackEditTreeContainer$1"`, `methodName: "componentResized"` → 0 changes
2. `pattern: "#componentResized(..)"` → INVALID_RESULT „Invalid method pattern - empty type pattern“
3. `pattern: "*#componentResized(..)"` → 0 changes (Wildcard matcht die anonyme Klasse nicht)

## Expected

`pattern: "*#componentResized(..)"` (oder className mit `$1`) matcht die Methode in der anonymen inneren Klasse.

## Actual

Kein Match; der Edit muss von Hand nachgezogen werden.

## Workaround

Methode in eine benannte (innere) Klasse auslagern oder den Body manuell editieren.
