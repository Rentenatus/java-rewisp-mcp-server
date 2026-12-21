# Nachbestellungen an das jc-Team (REWRITE Lite, `de.jare.javaparser.lite`)

Sammlung aus der rewisp-Umstellung (feature/rewisp-lite). Nur Anforderungen —
keine Commits in jc/jsonCasted_edit von uns.

1. **Mehrfach-Felddeklarationen** (`int x, y;`): werden aktuell als ERROR-Knoten
   geparst (Felder gehen beim Druck verloren). Wunsch: ein FieldDecl pro Variable
   (geteilter Typ/modifiers), damit remove/add darauf sauber arbeiten.
   rewisp-seitig bis dahin: Text-Splice-Fallback im Adapter.
2. **SstNode/Undo-Adapter** für Lite-Bäume (jce-seitig, Konzept §9) — braucht rewisp für TX-Undo auf Lite-Edits.
3. **Layer-3-Usages als Query-Service** über `LiteProject` (Regex über maskierten Rohtext + Signatur-Negativliste) — für `find_references`/Rename-Referenz-Update in rewisp.
4. **Anonyme Klassen als eigene `TypeDecl`** (statt opaker Initializer-Blob): `new X() { ... }` als eigener Typ im Lite-Baum würde den Raw-Text-Fallback in rewisp (`LiteTransformRunner.replaceInAnonymousBlocks`) überflüssig machen und Signatur-Edits in anonymen Klassen strukturiert ermöglichen.
