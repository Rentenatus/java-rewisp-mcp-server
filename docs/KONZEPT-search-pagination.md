# Konzept: Limits + Search-Sessions (Weitersuchen per `search_next`)

- **Status:** Konzept (2026-12-22) — noch nicht umgesetzt
- **Motivation:** Bei großen Projekten sind Suchergebnisse (search_source, find_references, list_classes) schnell zu groß für eine Antwort. Agenten brauchen ein verlässliches „next page“ (`next limit=n`), ohne die Suche neu tippen zu müssen.

## 1. Ist-Zustand

| Tool | Limit heute | Problem |
|---|---|---|
| `search_source` | `maxResults` kürzt nur die *angezeigte* Hit-Liste; Zähler (occurrences/matchingLines/files) bleiben exakt | kein Offset, keine Session — „die nächsten 100“ nicht möglich |
| `find_references` | keins (`ReferenceResult{references, fileCount}`) | potentiell tausende References in einer Antwort |
| `list_classes` | keins (packageFilter/recursive) | große Projekte → riesige Liste |
| `json_search` u.a. | jc-Edit-Server hat eigene Sessions | eigene Welt, nur angleichen, nicht neu erfinden |

## 2. Zielbild

**Jede Suche** (egal welche Art) gibt zurück: `searchId` (nullable), `offset`, `limit`, `total`, `hasMore` — plus die fachlichen Ergebnisse als Slice. Weitersuchen über ein eigenes Tool:

```
search_source(name, query="getValue", limit=100)
  → { searchId: "s-…", offset: 0, limit: 100, total: 537, hasMore: true, hits: […] }
search_next(searchId="s-…", limit=100)
  → { offset: 100, limit: 100, total: 537, hasMore: true, hits: […] }
search_next(searchId="s-…")            // limit aus der Session uebernommen
  → { offset: 200, …, hasMore: false, hits: […537 total] }
```

- `total` bleibt immer exakt (Volltreffer-Zahl), nur die Liste wird geslict.
- Ist `total <= limit`, wird **keine Session** angelegt (`searchId=null`, `hasMore=false`) — Normalfall bleibt schlank.

## 3. Design-Entscheidungen

### 3.1 Stateless Replay mit Snapshot-Id (empfohlen)
Die Session speichert **nur die normalisierten Parameter** (kind + args + project + `snapshotId` bei Erstellung), nicht die Ergebnisse. `search_next` rechnet die Suche deterministisch neu und slict `[offset, offset+limit)`.

- Deterministische Reihenfolge ist Pflicht: Sortierung nach (file, line) bzw. (qualifiedName) — heute bereits so.
- **Konsistenz:** Stimmt die `snapshotId` der Session nicht mehr mit dem effektiven Snapshot überein (Edit, reload, externe Änderung), ist die Session **stale** → `SEARCH_SESSION_STALE` mit Hinweis „Suche erneut ausführen“. Nie heimlich weitersuchen auf verändertem Stand.
- Kosten: Replay = eine erneute Suche. Bei teuren Suchen (find_references auf Großprojekten) optional **Result-Cache** in der Session, nur wenn `snapshotId` passt, gedeckelt (s. 3.4).

Alternative (vollständiges Caching der Ergebnisliste) wird **nicht** empfohlen: Speicherverbrauch, Invalidierungsfallen.

### 3.2 Session-Store
`SearchSessionRegistry` in rewisp-core, pro Projekt:

```
session = { id: UUID, project, kind, params (normalized), snapshotId, offset (next), createdAt, ttlMinutes }
```

- `id`: Random UUID, pro Projekt scoped, nicht erratbar.
- TTL default 10 Minuten (konfigurierbar), Aufräumen bei Projekt-Remove/Expiry und per Housekeeping.
- Ein Session-Eintrag ist klein (Parameter only), hunderte Sessions sind unkritisch.

### 3.3 Einheitliches Result-Envelope
Alle betroffenen Tools liefern zusätzlich:

```
searchId (string|null), offset (int), limit (int), total (int), hasMore (boolean)
```

- `limit` default **100**, hard max **1000** (`SEARCH_LIMIT_EXCEEDED` darüber), `limit<=0` → default.
- `offset` optional beim initialen Aufruf (default 0) — damit kann ein Agent auch ohne Session slicen.

### 3.4 Limits überall (Cap-Regeln)
- Default-Limit 100, Max 1000 pro Antwort.
- Optionaler Result-Cache pro Session: max 50.000 Einträge; darüber wird die Session auf reines Replay zurückgestuft (kein Cache).
- `search_source` behält die exakten Gesamtzähler (occurrences/matchingLines/files) unabhängig vom Slice.

### 3.5 Neue Tools
| Tool | Args | Wirkung |
|---|---|---|
| `search_next` | `searchId` (required), `limit` (optional, default = Session-Limit) | nächster Slice; `offset` wird in der Session fortgeschrieben |
| `search_list` | `name` (project) | alle aktiven Sessions des Projekts (id, kind, query-Kurzform, offset/total, stale?) |
| `search_close` | `searchId` | Session verwerfen |

### 3.6 Fehlerfälle
- unbekannt/abgelaufen: `SEARCH_SESSION_NOT_FOUND`
- Projekt geändert seit Erstellung: `SEARCH_SESSION_STALE` (mit aktuellem snapshotId-Hinweis)
- `limit > 1000`: `SEARCH_LIMIT_EXCEEDED`
- Session eines anderen Projekts: `SEARCH_SESSION_NOT_FOUND` (kein Leak über Projektgrenzen)

## 4. Betroffene Tools (Scope)

1. `search_source` — Slice über die Hit-Liste (Reihenfolge file,line), Zähler bleiben global exakt
2. `find_references` — Slice über References (Reihenfolge file,line); `fileCount` bleibt global
3. `list_classes` — Slice über TypeSummary (Reihenfolge qualifiedName)
4. `json_search` — jc-Edit-Server hat bereits Sessions; nur das Envelope angleichen (searchId/hasMore), keine Doppel-Implementierung

## 5. Umsetzungs-Schritte (Vorschlag)

1. `SearchSessionRegistry` + Envelope-Record (`SearchPage`) in src_rewisp; Unit-Tests (TTL, stale, limits)
2. `search_source`: limit/offset + Session; `search_next`/`search_list`/`search_close` als Tools registrieren
3. `find_references`, `list_classes` um Slice erweitern
4. json-Seite: Envelope angleichen (jce/jc-seitig, nur Doku hier)
5. Doku: API-REFERENCE + Tool-Beschreibungen; Agent-Workflow in UMSTELLUNGSKONZEPT ergänzen („bei hasMore=true → search_next rufen, bis hasMore=false")

## 6. Tests (pro Schritt)
- Slice-Grenzen: total=limit, total=limit+1, offset=total, leere Ergebnismenge
- `search_next` ohne explizites limit übernimmt Session-limit; offset wird fortgeschrieben
- Edit nach Session-Erstellung → `SEARCH_SESSION_STALE`; reload → stale; close → not found
- limit=0/negativ → default; limit>1000 → Fehler
- search_list zeigt Sessions; search_close räumt auf; TTL-Ablauf
- Regression: bestehende search_source-Tests (maxResults-Verhalten wird zu limit/offset migriert, maxResults bleibt als Alias)
