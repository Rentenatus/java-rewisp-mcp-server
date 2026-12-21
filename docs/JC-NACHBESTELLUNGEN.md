# Nachbestellungen an das jc-Team (REWRITE Lite, `de.jare.javaparser.lite`)

Sammlung aus der rewisp-Umstellung (feature/rewisp-lite). Nur Anforderungen —
keine Commits in jc/jsonCasted_edit von uns.

1. **Mehrfach-Felddeklarationen** (`int x, y;`): **erledigt in jc** (Commit `a4e77c9`, jc-Suite 435/435) — ein FieldDecl pro Variable, geteilter Typ/modifiers; Initializer stoppt an `,`/`;` auf Depth 0. Der rewisp-seitige Text-Splice-Fallback kann entfallen. Bug-Ablage: `docs/bugs/2026-12-21-lite-parser-multi-field-declarations-become-error-node.md`.
2. **SstNode/Undo-Adapter** für Lite-Bäume (jce-seitig, Konzept §9) — braucht rewisp für TX-Undo auf Lite-Edits.
3. ~~**Layer-3-Usages als Query-Service** über `LiteProject`~~ — **zurückgezogen 2026-12-21:** nicht wünschenswert. Spoon bleibt in rewisp vollständig und liefert typisierte Usages (`find_references`, Rename-Caller-Updates via `ReferenceFinder`); Regex/Masking ist nur Fallback für String-Literale/Kommentare bzw. kaputte Modelle (rewisp-seitig in `LiteEditSupport.maskLiteralsAndComments` umgesetzt). `LiteProject.resolveType(simpleName, unit)` (Import-Auswertung) bleibt als nützliche Ergänzung für die Lite-Ansicht.
4. **Anonyme Klassen als eigene `TypeDecl`** (statt opaker Initializer-Blob): `new X() { ... }` als eigener Typ im Lite-Baum würde den Raw-Text-Fallback in rewisp (`LiteTransformRunner.replaceInAnonymousBlocks`) überflüssig machen und Signatur-Edits in anonymen Klassen strukturiert ermöglichen.
