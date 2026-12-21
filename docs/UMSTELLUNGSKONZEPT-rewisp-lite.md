# Umstellungskonzept: rewisp auf REWRITE Lite (harter Schnitt, kein OR/Spoon-Fallback)

- **Status:** Konzept — noch keine Umsetzung
- **Datum:** 2026-12-21
- **Bezug:** `docs/ANFORDERUNG-rewisp-lite-parse-model.md` (Anforderung + Tool-Auswahl), jc `docs/concepts/lite-parse-model.md` (Implementierung, jc-Commit `723b7c1`, Suite 433/433), `Downloads/rewrite-lite-architektur.md` (Layer 1–3)
- **Grundsatz:** Das Konzept lebt in *diesem* Repo (rewisp). In die anderen Team-Repos (jsonCasted, jsonCasted_edit, wjj) wird nicht committet — dort liegt nur deren eigenes Material.

## 1. Zielbild

rewisp arbeitet nach der Umstellung auf dem Lite-Parse-Modell `de.jare.javaparser.lite` (aus dem jc-Artefakt, rewisp hängt schon an jc):

- **Layer 1/2:** `JavaLiteParserService.parse` + `JavaLiteProjectService.loadProject/loadMavenProject(pom, includeTestScope)/loadJar/loadSourcesAndJars`; Bodys sind opake `bodyRaw`-Blobs mit Brace-Extents; Parse-Fehler sind `ErrorNode`-Recovery-Knoten (Projekt lädt auch bei Syntaxfehlern: Struktur + Fehlerliste)
- **Kommentare:** `leadingComments` an den Deklarationen — adressierbar, diffbar, print-stabil
- **Schreiben:** Signatur-Edits = POJO-Mutation + `JavaLitePrinter` (deterministisch, normalisiert); byte-exact nur über Offset-Splice (`edit_line`, Body-Replace auf `bodyStart/bodyEnd`)
- **Merge (Generator + User):** `javaparser.lite.merge.LiteThreeWayMerger` (additiv auf Signatur-Keys, Body-Konflikte als `MergeConflict`), `gen.engine.MergeEngine` mit Sidecar `.gen/*.base` + atomischem Write

## 2. Tool-Mapping (ausführlich in ANFORDERUNG §2)

| rewisp heute | nach Umstellung |
|---|---|
| SPOON-Read (11 Tools) | nativ auf Lite-Baum (`byFqn/byPackage/resolveType/totalErrors`) |
| `find_references`, Rename-Referenzen | Layer 3: Regex über maskierten Rohtext + Signatur-Negativliste (heuristisch) |
| REWRITE-Signatur-Edits (rename, move-class, add/remove-member, add-field, add-method, annotations, rewrite-signature) | POJO-Mutation + Printer; `remove-member` transferiert `leadingComments` |
| `replace_method_body` | Offset-Splice auf `bodyRaw`-Extent (kein Gesamt-Reprint) |
| `transform_project` + OR-Rezepte | neuer Lite-Rezept-Katalog auf Signatur-Pattern; `list_recipes` bleibt Katalog-Tool |
| `edit_line` | unverändert byte-exact |
| Lifecycle (load/reload/unload/reboot) | `LiteProject`-APIs; `includeTests` von heute wird `loadMavenProject(pom, includeTestScope=true)` |
| TX (begin/commit/rollback/diff) | bleibt; Commit-Check = Lite-Reparse (keine ERROR-Knoten) statt Spoon-Compile |
| `typecheck_project`, delombok | extern (javac) bzw. entfällt |
| `json_*` (13) | unberührt |

## 3. Phasen

1. **Vorbereitung (dieses Repo):** jc-Abhängigkeit auf den Branch-Stand mit `javaparser.lite` heben; Lite-Adapter-Schicht in rewisp einziehen (`src_rewisp/.../lite/`): Load → `LiteProject`, Snapshot/Dirty auf Textbasis bleibt, Fingerprints bleiben.
2. **Read-Pfad zuerst:** SPOON-Tools auf Lite umstellen (parallel testbar, da Read-only); `check_project_dirty`, `project_metadata` auf LiteIndizes.
3. **Signatur-Edits:** REWRITE-Tools auf POJO+Printer; TX-Commit-Check auf Reparse umstellen; `EDIT_BREAKS_COMPILATION` → `LITE_PARSE_ERROR`-Check (ERROR-Knoten nach Reparse).
4. **Body-Edits:** `replace_method_body` als Offset-Splice; `edit_line` bleibt.
5. **Harter Schnitt:** Spoon/OpenRewrite-Abhängigkeiten und -Pfade aus `src_rewisp`/`src_mcp` entfernen; `transform_project`-OR-Rezepte durch Lite-Katalog ersetzen; `typecheck_project`/delombok auf extern javac bzw. entfernen.
6. **Merge-Integration:** Generator-Merges über `LiteThreeWayMerger`/`MergeEngine` an die TX-Schicht anbinden (Sidecar `.gen/*.base`).

## 4. Risiken & Gegenmaßnahmen

- **Formatierungsverlust bei Signatur-Edits** (Printer normalisiert): akzeptiert laut Anforderung; byte-exact nur via Offset-Splice. Merge-Tests mit Diff auf Modellebene statt Text.
- **Layer-1-Fallen** (Text Blocks, `'}'`, Annotationen mit Klammern): tokenizer masking ist im jc-Code getestet (BraceRecoveryNGTest); Restfehler landen als ERROR-Knoten — nie silent.
- **Referenz-Suche wird heuristisch:** Layer-3-Usages mit Masking; `find_references` meldet "heuristisch" im Ergebnis.
- **Compile-Invariante nur heuristisch:** TX-Commit prüft Reparse; `typecheck_project` optional als externer javac-Lauf.
- **Zwei Modellwelten während der Migration:** Phasen 2–4 erlauben parallelen Betrieb (Read zuerst), harter Schnitt erst in Phase 5 — nach außen kein Fallback auf OR, intern phasenweise möglich.

## 5. Offene Punkte (aus jc §9, rewisp-seitig)

- SstNode/Undo-Adapter für Lite-Bäume (jce-seitig offen) —ffects TX-undo auf Lite-Modellen
- Layer-3-Usages als Query-Service über `LiteProject`
- Eigene Tool-Auswahl final festziehen (ANFORDERUNG §2) und pro Tool Test-Mapping
