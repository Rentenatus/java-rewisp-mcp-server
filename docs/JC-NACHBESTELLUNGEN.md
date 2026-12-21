# Nachbestellungen an das jc-Team (REWRITE Lite, `de.jare.javaparser.lite`)

Sammlung aus der rewisp-Umstellung (feature/rewisp-lite). Nur Anforderungen —
keine Commits in jc/jsonCasted_edit von uns.

1. **Mehrfach-Felddeklarationen** (`int x, y;`): **erledigt in jc** (Commit `a4e77c9`, jc-Suite 435/435) — ein FieldDecl pro Variable, geteilter Typ/modifiers; Initializer stoppt an `,`/`;` auf Depth 0. Der rewisp-seitige Text-Splice-Fallback kann entfallen. Bug-Ablage: `docs/bugs/2026-12-21-lite-parser-multi-field-declarations-become-error-node.md`.
2. **SstNode/Undo-Adapter** für Lite-Bäume (jce-seitig, Konzept §9) — braucht rewisp für TX-Undo auf Lite-Edits.
3. **Layer-3-Usages als Query-Service** über `LiteProject` (Regex über maskierten Rohtext + Signatur-Negativliste) — für `find_references`/Rename-Referenz-Update in rewisp.
4. **Anonyme Klassen als eigene `TypeDecl`** (statt opaker Initializer-Blob): `new X() { ... }` als eigener Typ im Lite-Baum würde den Raw-Text-Fallback in rewisp (`LiteTransformRunner.replaceInAnonymousBlocks`) überflüssig machen und Signatur-Edits in anonymen Klassen strukturiert ermöglichen.
