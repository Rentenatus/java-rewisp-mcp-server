# Umstellungskonzept: rewisp REWRITE-Schicht (OpenRewrite) → jsonCasted Lite Parser

- **Status:** Phasen 1–6 umgesetzt auf `feature/rewisp-lite` (Stand 2026-12-21; Phase 5 = harter Schnitt, Commit `bdd1289`; Phase 6 = `merge_generated` mit jc-`LiteThreeWayMerger` + TX-Anbindung). Suite grün: core 476, mcp 418 Tests, 0 Failures.
- **Richtung:** **Spoon bleibt vollständig erhalten** (Load, Read-Tools, Pre-Analysis, `typecheck_project`, delombok, `EDIT_BREAKS_COMPILATION`-Validator). **Nur die REWRITE-Schicht (OpenRewrite) wird komplett durch jsonCasted Lite Parser abgelöst** — kein Fallback auf OR in der Edit-Schicht.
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
| Referenzen bei rename/remove | **Spoon-typisiert** (Richtungsentscheid 2026-12-21: Spoon bleibt vollständig): `ReferenceFinder.find`/`findOverrides` liefern file:line:column, die Edits sind byte-exakte Splices an diesen Stellen (`LiteEditSupport.renameAtReferences`, maskierter Rohtext + `\b`-Pattern). Layer-3-Regex ist nur **Fallback** (kaputtes Modell, String-Literale via `StringLiteralScanner`, Kommentare). Klassen-Rename/move aktualisiert Importe pro referenzierender Datei (`retargetClassRefs`); `rewrite_signature` setzt TODO-Marker an typisierten Call-Sites |
| Agent-Workflow bei Struktur-Edits | Nach rename/rewrite_signature/move_class zusätzlich `search_source` (grep-artige Textsuche, file:line, optional `pathGlob`/`wholeWord`) fahren, um String-Literale/Kommentare zu finden, die typisierte Suche nicht sieht; TODO-Marker aus `rewrite_signature` abarbeiten. Fallback wenn das Spoon-Modell nicht baubar ist (lenient reload): jc-Lite-Usage-Query mit optionalem Import-Filter (JC-NACHBESTELLUNGEN Nr. 5) |
| TX-Commit-Check (`EDIT_BREAKS_COMPILATION`) | bleibt Spoon-basiert (D2, `EditSupport.requireCompiles` vor jedem Write); kein Lite-Reparse-Check nötig |

**Unberührt:** 11 SPOON-Tools, `edit_line`, 10 PROJECT-Tools, 6 TX-Tools, 13 `json_*`-Tools, `typecheck_project`, delombok.

## 3. Phasen

1. **Vorbereitung (dieses Repo):** ✅ jc-Abhängigkeit auf `de.jare.jsoncasted:jsoncasted:1.1.2` gehoben; Lite-Adapter `src_rewisp/.../lite/LiteEditSupport`.
2. **Signatur-Edits umstellen:** ✅ alle Edit-Tools arbeiten auf Lite-POJO/Splices; Spoon bleibt für Pre-Analysis und D2-Compile-Check (`requireCompiles`).
3. **Body-Edits:** ✅ `replace_method_body` als Offset-Splice auf `bodyStart/bodyEnd` (byte-exact); `edit_line` unverändert.
4. **Rezept-Katalog:** ✅ `LiteRecipeCatalog` (10 Recipes inkl. `pattern:`-Signatur-Matcher via `LiteSignatureMatcher`), `transform_project`/`list_recipes` darauf umgestellt; externe YAML-Rezepte werden mit INVALID_PARAMS abgelehnt.
5. **Harter Schnitt in der Edit-Schicht:** ✅ Commit `bdd1289` — OR-Artefakte, `rewrite/recipes/*`, `RewriteEdit`, Engine-Implementierung entfernt; kein OR-Fallback. Spoon vollständig erhalten.
6. **Merge-Integration:** ✅ Tool `merge_generated` (`GenMergeOperations` + `MergeGeneratedTool`): drei-Wege-Merge über jc `LiteThreeWayMerger` (jc 1.1.2) mit Sidecar `.gen/<rel>.base` im Projekt-Root. TX-anbindung: „theirs" ist der effektive Stand (Disk + Pending-Overlay via `EditSupport.readCurrent`), Schreiben über `EditPipeline.writeAll` (Fingerprint-Precheck, transaktionsgepuffert), D2-Compile-Check auf den gemergten Java-Dateien. Modi: `MERGE` (default, additiv, Body-Konflikte als KEEP_USER + Meldung), `WHOLESALE` (direktes Überschreiben, trotzdem compile-geprüft). Pro Datei Abbruch-Politik wie jc `MergeEngine` (unparseable → ERROR, alt kept). Tests: `MergeGeneratedToolTest` (9 Tests: additiv, Konflikt, wholesale, dryRun, CREATED+Sidecar, Pfad-Escape, unparseable, TX-Rollback, TX-Commit).

## 4. Risiken & Gegenmaßnahmen

- **Formatierungsverlust bei Signatur-Edits** (Lite-Printer normalisiert das betroffene File): akzeptiert; byte-exact nur via Offset-Splice (`edit_line`, Body-Replace). Spoon-Validierung bleibt als Compile-Check.
- **Layer-1-Fallen** (Text Blocks, `'}'`, Annotationen mit Klammern): Tokenizer-Masking ist im jc getestet; Restfehler landen als ERROR-Knoten — nie silent.
- **Referenz-Updates sind typisiert, nicht heuristisch:** Spoon liefert die Usages (`ReferenceFinder.find`/`findOverrides`), Lite splicet byte-exakt an diesen Positionen. Masking+Regex (`maskLiteralsAndComments`) nur als Fallback für String-Literale/Kommentare — siehe §2 Agent-Workflow.
- **Zwei Strukturansichten (Spoon + Lite) während und nach der Umstellung:** Spoon bleibt authoritative für Read/Validate; Lite nur für Edits. Drift-Risiko dokumentieren; Tests vergleichen beide Sichten.

## 5. Offene Punkte

- SstNode/Undo-Adapter für Lite-Bäume (jce-seitig offen) — betrifft TX-Undo auf Lite-Edits
- Layer-3-Usages als Query-Service über `LiteProject`
- Finaler Lite-Rezept-Katalog (welche Signatur-Rezepte zuerst)
