# Umstellungskonzept: rewisp REWRITE-Schicht (OpenRewrite) → REWRITE Lite

- **Status:** Konzept — noch keine Umsetzung (Stand: 2026-12-21, ergänzt um Richtungsentscheid)
- **Richtung:** **Spoon bleibt vollständig erhalten** (Load, Read-Tools, Pre-Analysis, `typecheck_project`, delombok, `EDIT_BREAKS_COMPILATION`-Validator). **Nur die REWRITE-Schicht (OpenRewrite) wird komplett durch REWRITE Lite abgelöst** — kein Fallback auf OR in der Edit-Schicht.
- **Bezug:** `docs/ANFORDERUNG-rewisp-lite-parse-model.md` (Anforderung + Tool-Auswahl), jc `docs/concepts/lite-parse-model.md` (Implementierung, jc-Commit `723b7c1`, Suite 433/433), `Downloads/rewrite-lite-architektur.md` (Layer 1–3)
- **Grundsatz:** Das Konzept lebt in *diesem* Repo (rewisp). In die anderen Team-Repos (jsonCasted, jsonCasted_edit, wjj) wird nicht committet.

## 1. Zielbild

- **Spoon bleibt:** `load_java_project`, alle 11 SPOON-Read-Tools, Pre-Analysis der Edit-Tools, `typecheck_project`, delombok, Snapshot/SpoonModelService, `EDIT_BREAKS_COMPILATION` — alles unverändert.
- **REWRITE-Schicht (15 Tools) auf Lite:** `de.jare.javaparser.lite` (aus dem jc-Artefakt, rewisp hängt schon an jc):
  - `JavaLiteParserService.parse` / `JavaLiteProjectService.loadProject/loadMavenProject/loadJar` — Bodys opake `bodyRaw`-Blobs mit Brace-Extents, Parse-Fehler als `ErrorNode` (auch broken code strukturierbar)
  - Kommentare als `leadingComments` an Deklarationen (print-stabil)
  - Schreiben: Signatur-Edits = POJO-Mutation + `JavaLitePrinter`; byte-exact nur über Offset-Splice (`edit_line`, Body-Replace auf `bodyStart/bodyEnd`)
  - Merge (Generator + User): `LiteThreeWayMerger` (additiv auf Signatur-Keys, Body-Konflikte als `MergeConflict`) + `gen.engine.MergeEngine` (Sidecar `.gen/*.base`, atomisch)

## 2. Tool-Mapping (nur REWRITE-Schicht betroffen; SPOON/EDIT/PROJECT/TX/JSON bleiben)

| REWRITE-Tool heute (OR) | nach Umstellung (Lite) |
|---|---|
| `rename-symbol`, `move-class`, `add-field`, `add-method`, `remove-member`, `add/remove/edit-annotation`, `rewrite-signature`, `add-package` | POJO-Mutation auf Lite-Baum + `JavaLitePrinter`; `remove-member` transferiert `leadingComments`; Pre-Analysis bleibt Spoon |
| `replace_method_body` | Offset-Splice auf `bodyRaw`-Extent (`bodyStart/bodyEnd`) — kein Gesamt-Reprint, Rest der Datei byte-ident |
| `transform_project` + OR-Rezepte | neuer Lite-Rezept-Katalog auf Signatur-Pattern (MethodMatcher-ähnlich auf Signaturen); `list_recipes` bleibt Katalog-Tool |
| Referenzen bei rename/remove | Layer 3: Regex über maskierten Rohtext + Signatur-Negativliste (heuristisch, im Ergebnis als „heuristisch" markiert); Spoon-`find_references` bleibt für typgesicherte Suche |
| TX-Commit-Check (`EDIT_BREAKS_COMPILATION`) | bleibt Spoon-basiert (Spoon ist ja geblieben); zusätzlich Lite-Reparse des Edit-Ergebnisses als schneller Signatur-Check |

**Unberührt:** 11 SPOON-Tools, `edit_line`, 10 PROJECT-Tools, 6 TX-Tools, 13 `json_*`-Tools, `typecheck_project`, delombok.

## 3. Phasen

1. **Vorbereitung (dieses Repo):** jc-Abhängigkeit auf den Stand mit `javaparser.lite` heben; Lite-Adapter-Schicht `src_rewisp/.../lite/`: Lite-Projekt parallel zum Spoon-Modell laden (nur für die Edit-Schicht).
2. **Signatur-Edits umstellen:** REWRITE-Tools auf Lite-POJO+Printer; Spoon bleibt für Pre-Analysis (Member-Existenz, Imports) und Commit-Validierung.
3. **Body-Edits:** `replace_method_body` als Offset-Splice auf `bodyRaw`; `edit_line` bleibt byte-exact.
4. **Rezept-Katalog:** `transform_project` von OR-Rezepten auf Lite-Signatur-Rezepte umstellen; `list_recipes` mit Lite-Katalog.
5. **Harter Schnitt in der Edit-Schicht:** OpenRewrite-Abhängigkeit und OR-Pfade aus dem Edit-Layer entfernen. Spoon bleibt vollständig. Nach außen kein OR-Fallback in Edit-Tools.
6. **Merge-Integration:** Generator-Merges über `LiteThreeWayMerger`/`MergeEngine` an die TX-Schicht anbinden (Sidecar `.gen/*.base`).

## 4. Risiken & Gegenmaßnahmen

- **Formatierungsverlust bei Signatur-Edits** (Lite-Printer normalisiert das betroffene File): akzeptiert; byte-exact nur via Offset-Splice (`edit_line`, Body-Replace). Spoon-Validierung bleibt als Compile-Check.
- **Layer-1-Fallen** (Text Blocks, `'}'`, Annotationen mit Klammern): Tokenizer-Masking ist im jc getestet; Restfehler landen als ERROR-Knoten — nie silent.
- **Referenz-Updates werden heuristisch:** Layer-3-Usages mit Masking; Spoon-`find_references` bleibt als typgesicherte Variante.
- **Zwei Strukturansichten (Spoon + Lite) während und nach der Umstellung:** Spoon bleibt authoritative für Read/Validate; Lite nur für Edits. Drift-Risiko dokumentieren; Tests vergleichen beide Sichten.

## 5. Offene Punkte

- SstNode/Undo-Adapter für Lite-Bäume (jce-seitig offen) — betrifft TX-Undo auf Lite-Edits
- Layer-3-Usages als Query-Service über `LiteProject`
- Finaler Lite-Rezept-Katalog (welche Signatur-Rezepte zuerst)
