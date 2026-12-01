# Design: JSON editing in rewisp via jsonCasted_edit (JSON-MCP)

**Status:** Entwurf (direction approved 2026-12-01); server package step 1+2 implemented in jsonCasted_edit `feature/json-mcp` (commits `62d40df`, `d382c18`, 225 tests green) — MCP tools in rewisp still pending
**Related:** [`D:\git_jsonCasted`](file:///D:/git_jsonCasted) (casting core), [`D:\git_jsonCasted_edit`](file:///D:/git_jsonCasted_edit) (UI-agnostic editor core), this repo's module split `src_rewisp`/`src_mcp`
**Goal:** one MCP server for Java **and** JSON: the JSON edit server lives in `jsonCasted_edit` (frontend-agnostic, MCP-free), the MCP interface stays in rewisp (`src_mcp`).

---

## 1. Architekturprinzip (wie bei rewisp selbst)

> **Backend enthält kein MCP. MCP ist nur eine dünne Adapter-Schicht.**

rewisp lebt das bereits vor: `src_rewisp` (Backend, keine MCP-Imports — per `SourceHygieneTest` erzwungen) und `src_mcp` (Tools parsen Args, rufen `RewispDriver`, rendern Text). Für JSON wird derselbe Schnitt eine Ebene höher gezogen:

```
jsonCasted_edit (separates Repo)                 rewisp (dieses Repo)
┌────────────────────────────────────┐           ┌──────────────────────────┐
│ de.jare.jsoncasted.editor.*        │           │ src_rewisp  (Java-core)  │ MCP-frei
│ de.jare.jsoncasted.server.*  NEU   │           │ src_mcp                  │ MCP erlaubt
│   JSON-Edit-Server:                │           │   tools/json/*  NEU      │ dünne Tools:
│   Sessions, Containment, Commands, │◄── dep ──│   JsonEditDriver-Aufrufe │ Args → Driver → Text
│   Undo/Redo, Diff, Merge,          │  (pom)    │   JavaMcpServer:         │
│   byte-exakter Save (EditTreeWriter)│          │   registriert json_*     │
│   + pom.xml, Hygiene-Test          │           │   pom.xml: + jsoncasted  │
└────────────────────────────────────┘           └──────────────────────────┘
        ▲                                                ▲
   Swing-GUI (bestehend)                        MCP-Clients (Agenten)
   future standalone jsonCasted-MCP ────────────┘ (teilt denselben Edit-Server)
```

**Warum der Edit-Server nach `jsonCasted_edit` und nicht nach rewisp:** jsonCasted_edit hat mehrere Frontends als Designziel (Swing + MCP, siehe dessen README). Liegt der Server dort, nutzen rewisp **und** ein späterer standalone-jsonCasted-MCP denselben Code. Containment und byte-exakter Save gehören in den Server, nicht in die Tools (Lektionen N67/N70).

**Alternative (später konsolidierbar):** Quellen als Modul `src_json` in rewisp vendoren → ein Reactor-Build, `SourceHygieneTest` greift automatisch. Kosten: Doppelpflege. Entscheidung offen.

---

## 2. Neues Package in jsonCasted_edit: `de.jare.jsoncasted.server`

MCP-frei (kein `io.modelcontextprotocol`-Import — per Hygiene-Test erzwungen, analog `SourceHygieneTest`). Vor dem Packaging aufräumen: `.class`-Dateien raus aus `src/`, `pom.xml` ergänzen (Artifact z. B. `de.jare:jsoncasted-edit`), TestNG vorerst als test-scope Dependency.

### 2.1 Klassen

| Klasse | Aufgabe |
|--------|---------|
| `JsonEditServer` | ✅ **implementiert** (`62d40df` + `d382c18`): Session-Store, Root-Containment (SECURITY_ERROR), load (eager via `JsonTreeConverter.fromJsonString`), `loadWithModel` (Descriptor via `loadDescrAndConvertRessourceToEditTree`), tree + **Subtree** (`tree(session, nodeId)`), getNode/findByName, **search** (alle Hits mit id+path), setValue, undo/redo, diff vs Baseline, save, close, **validate** (`EditValidationRunner`, mit/ohne Descriptor) |
| `JsonSession` | ein geladenes JSON-Dokument: `EditTree` + Original-Text (Fingerprint-Basis) + Undo/Redo-Stack (`TreeEditorAbstract`) + Stash/Clipboard |
| `JsonEditDriver` (Interface) + `DefaultJsonEditDriver` | treibt `TreeEditorAbstract.executeCommand(EditCommand)`; wandelt Domain-Fehler in typisierte Exceptions (INVALID_PARAMS, NOT_FOUND, SECURITY_ERROR, WOULD_BREAK_JSON, …) |
| Request/Response-Records | immutable, z. B. `JsonLoadRequest(path)`, `JsonGetRequest(session, nodeId | path)`, `JsonSetValueRequest(session, nodeId, value)`, `JsonAddNodeRequest(session, parentId, jsonText, index?)`, `JsonDeleteRequest`, `JsonMoveRequest`, `JsonRenameRequest`, `JsonCopyRequest/JsonPasteRequest` (Stash), `JsonUndoRequest/JsonRedoRequest`, `JsonDiffRequest` (vs. Disk), `JsonMergeRequest` (EditTreeMerger), `JsonSaveRequest` (byte-exakt via `EditTreeWriter`) |
| `JsonPath` | Pfad-Adressierung zusätzlich zu id+range (`EditPathResolver`): `$.store.book[0].title` |
| `JsonEditException` | Domain-Error mit ErrorType-Enum (MCP- und Swing-Frontend rendern beide daraus) |

### 2.2 Adressierung: id+range (primär) + Pfad (sekundär)

`EditNode` trägt id + Byte-Range (`findNodeByIdAndRange`) — stabil über Edits hinweg, das JSON-Analogon zu rewisp-Fingerprints. MCP-Tools nehmen beides: `nodeId` (stabil) oder `path` (menschenlesbar). Konflikte (id außerhalb des Dokuments) → NOT_FOUND mit Hint auf `json_tree`.

### 2.3 Byte-exakte Ausgabe — KORREKTUR nach erstem Prototyp (2026-12-01)

`EditTreeWriter` schreibt **normalisiertes wood JSON** (feste 4-Space-Einrückung, eigene Key-Quotes) —
kein Range-Splicing gegen den Originaltext. Der erste Prototyp (`JsonEditServer` in jsonCasted_edit,
221 Tests grün) nutzt daher: Baseline = Writer-Output beim Load/Save, `diff` vergleicht dagegen.
**Byte-exaktes Splicing** (Originaltext + nur geänderte Node-Ranges ersetzen, via leftRange/rightRange)
wird als eigener Writer in `de.jare.jsoncasted.server` in **Stufe 2** umgesetzt — erst dann gilt die
Byte-Garantie für string-verglichene JSON-Dateien.

### 2.4 Sicherheit

- **Containment:** Schreib-/Lesezugriffe nur innerhalb der freigegebenen Roots (Server-seitig, N67/N70).
- **Kein Default-Typing:** Casting nur über Whitelists/Model-Descriptor (jsonCasted-Kern) — ein MCP-exponiertes JSON-Tool darf keine beliebigen Klassen instanziieren.
- **Validierung:** Stufe 1 raw JSON (kein Descriptor nötig); Stufe 2 `JsonModelDescriptor`-Validierung vor Save.

---

## 3. MCP-Seite in rewisp: `tools/json/*` in `src_mcp`

Dünne Adapter wie die bestehenden Tools: Args parsen → `JsonEditDriver` (Dependency `de.jare:jsoncasted-edit` in `src_mcp/pom.xml`) → Markdown/JSON rendern. Registrierung in `JavaMcpServer.start()` neben den 40 bestehenden Tools.

### 3.1 Tool-Gruppe `json_*` (Stufe 1, ~12 Tools → 40 + 12 = 52)

| Tool | Mapping auf Server |
|------|--------------------|
| `json_load` | Session anlegen (Pfad innerhalb Roots), Snapshot |
| `json_tree` | Baum/Node-Liste mit ids + ranges (gepaget) |
| `json_get` | Node-Inhalt per `nodeId` oder `path` |
| `json_set_value` / `json_set_attribute` | SetValue/SetAttributeCommand |
| `json_add` / `json_delete` / `json_move` / `json_rename` | Add/Delete/Move/RenameCommand |
| `json_copy` / `json_paste` | Stash (ClipboardManager) |
| `json_undo` / `json_redo` | History |
| `json_diff` | EditTree vs. Disk (Vorschau, schreibt nichts) |
| `json_save` | byte-exakt via EditTreeWriter, Containment-Check |
| `json_merge` | EditTreeMerger (3-Wege) — optional Stufe 1.5 |
| `json_validate` | gegen Model-Descriptor — Stufe 2 |

Alle Schreib-Tools mit `dryRun` (Diff-Vorschau), analog rewisp-Edit-Tools; `transform_project`-Analogon später: ein „JSON-Recipe" über mehrere Nodes (Muster auf id/range/pfad).

### 3.2 Hygiene-Regel

`SourceHygieneTest` in rewisp prüft heute `src_rewisp`. Entweder: (a) jsonCasted_edit bekommt denselben Test fürs `server`-Package, oder (b) beim Vendoren als `src_json` greift der bestehende Test automatisch.

---

## 4. Build-/Dependency-Wiring

1. `jsonCasted_edit`: `pom.xml` anlegen (Java 21, Jackson-Version mit rewisp abgleichen), `.class`-Dateien aus `src/` entfernen, `mvn install` (lokal) — oder später internes Repo.
2. rewisp `src_mcp/pom.xml`: Dependency `de.jare:jsoncasted-edit:${jsoncasted.version}` (Property im Parent-pom).
3. `build.ps1 -Jar` packt beides in die fat JAR; `SourceHygieneTest` bleibt grün (src_rewisp unverändert).

---

## 5. Phasen

1. **Grundgerüst:** pom + Hygiene in jsonCasted_edit, `server`-Package mit `JsonEditServer`/`JsonSession`/Driver + 5 Basis-Operationen (load/tree/get/set/save), Tests (JUnit oder TestNG-scope).
2. **rewisp-Anbindung:** `tools/json/*` (12 Tools), Registrierung, Doku (API-REFERENCE 52 Tools), `transform_project`-Pattern für JSON später.
3. **Stufe 2:** Descriptor-Validierung (`json_validate`), Merge, JSON-Recipes (Bulk über Pattern), optional Vendoring nach `src_json`.

## 6. Risiken

- **Dependency-Drift** zwischen jsonCasted_edit und rewisp (versionsloses lokales install) → mittelfristig internes Repo oder Vendoring.
- **TestNG vs. JUnit** — Entscheidungs needed (Empfehlung: TestNG test-scope behalten, erst bei Vendoring migrieren).
- **Zwei JSON-Parser im fat jar** (Jackson in rewisp-mcp + jsonCasted) — Versionen pinnen, `mvn dependency:tree` prüfen.
- **Tool-Anzahl wächst** (40 → 52): Doku-Pflege (README/API-REFERENCE/TESTING) wie bei 38→40.

---

## 7. Offene Fragen

1. jsonCasted_edit als eigenes Repo mit pom + Dependency, oder direkt als `src_json` vendoren? (Empfehlung: eigenes Repo zuerst — beide Frontends profitieren.)
2. Soll `json_save` das Original atomar überschreiben (wie EditManager: backup + atomic move) oder immer neue Datei? (Empfehlung: analog rewisp — Backup beim ersten Edit, atomic move.)
3. Sollen JSON-Sessions in `list_loaded_projects` erscheinen (als eigene Sektion) oder eigene Liste `json_list_sessions`?
