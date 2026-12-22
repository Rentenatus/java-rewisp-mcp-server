# Anforderung: jsonCasted-Lite-Parser-Modell (Kommentare und Parse-Fehler als Modellknoten)

- **Status:** Anforderung — Konzept entschieden 2026-12-20, siehe jc `docs/concepts/lite-parse-model.md` (`de.jare.javaparser.lite`, Signatur-Level, ERROR-Recovery-Knoten, COMMENT als Deklarationsfeld). Umsetzung läuft schrittweise in jc. Offener Punkt „Edit-Tools nach Signatur-Schnitt" bleibt beim rewisp-Team.
Siehe jc `docs/concepts/lite-parse-model.md` §10 für Modellstruktur (Baum) + serialisiertes JSON-Beispiel eines geparsten Units.
- **Datum:** 2026-12-10
- **Bezug:** `C:\Users\Administrator\Downloads\rewrite-lite-architektur.md` (Layer 1 Klammerberge, Layer 2 Signaturen, Layer 3 Usages)

## Entscheidung (vorgegeben)

- **Harte Umstellung auf jsonCasted Lite Parser, kein Fallback auf OpenRewrite/Spoon.** Agenten-Navigation und Signatur-Edits laufen künftig auf dem Lite-Modell — auch bei nicht kompilierbarem Code.
- **TOML wird abgeschafft.** Es gibt keinen Format-Wechsel von JSON auf TOML. Stattdessen wird das Parse-Modell so erweitert, dass Kommentare und Parse-Fehler eigene Knoten sind — dann trägt JSON (bzw. das JsonCasted-Modell) Kommentare verlustfrei, ohne ein neues Format einzuführen.

## Anforderung an das Parse-Modell

Das rewisp-lite Parse-Modell braucht gegenüber dem heutigen Stand (`NodeKind`: OBJECT, PROPERTY, ARRAY, VALUE — siehe `de.jare.jsoncasted.diff.NodeKind`) zwei neue Knotenarten:

1. **COMMENT** — Kommentare sind Modellentitäten erster Klasse (Text + Position/Trivia-Zuordnung), nicht Trivia, die beim Drucken verloren gehen. Sie sind im Baum adressierbar (editierbar, verschiebbar, diffbar) und überleben einen Parse→Print-Roundtrip.
2. **ERROR** — Parse-Fehler sind keine terminalen Fehler (`PARSE_ERROR` als einziger Ausgang heute), sondern **Recovery-Knoten im Baum**: Der Parser baut trotz Fehler ein partielles Modell (tree-sitter-/JDT-Recovery-Stil), der Fehlerknoten trägt Position, Meldung und den rohen Text des defekten Abschnitts. Tools sehen "Struktur + Fehlerliste" statt "lädt nicht".

## Konsequenzen daraus (heute sichtbare Lücken)

- `JsonEditErrorType.PARSE_ERROR` bleibt als *gemeldeter* Fehlertyp erhalten, aber das Laden liefert zusätzlich das partielle Modell mit ERROR-Knoten (heute: nur Fehler, kein Modell).
- Kommentare in JSON-artigen Dokumenten (JsonCasted-Modell) werden als COMMENT-Knoten modelliert — Voraussetzung dafür, dass Edit/WRITE komment-erhaltend ist.
- Das Lite-Modell ist format-agnostisch auf Baum-Ebene: Dasselbe Edit-/Diff-/Undo-Modell bedient JSON-Dateien und Java-Signaturkarten; ein TOML-Parser ist nicht nötig.

## Offene Punkte (zur Diskussion)

- Welche Edit-Tools überleben den harten Schnitt auf Signatur-Ebene (rename/move/add/remove Deklaration) vs. Body-Ebene (replace_method_body/add_method — textuell oder wegfallend)?
- Generatormerge: additiv auf Signatur-Positionen oder 3-Way-Textmerge auf Brace-Extents?
- Layer-1-Fallen (Text Blocks, Char-Literale `'}'`, Annotationen mit Klammern) — deterministische Heuristik vs. stochastische Kandidaten (LLM nur als validierte Rückfallebene).

---

## Umsetzungsbericht (jc, `de.jare.javaparser.lite` + `.mvn`, Branch `feature/repo-split-four-levels`, Stand jc-Suite 433/433, committed as jc 723b7c1)

### Anforderung → Umsetzung

| Anforderung | Umsetzung | Abweichung? |
|---|---|---|
| COMMENT als Modellknoten erster Klasse | `leadingComments: List<String>` **als Feld auf dem Deklarationsknoten** (TypeDecl/MethodDecl/FieldDecl) — adressierbar, editierbar, diffbar, und stabil bei rename/move (der Kommentar wandert mit seiner Deklaration). Überlebt Parse→Print-Roundtrip, weil der Printer sie deterministisch über die Deklaration druckt | **Ja, bewusst anders — und besser:** freie Trivia-Knoten zwischen Members wären im keyed/positionalen Edit-Modell instabil. Erfüllt denselben Zweck (verlustfrei, adressierbar) |
| ERROR als Recovery-Knoten im Baum, partielles Modell statt PARSE_ERROR-Abbruch | exakt so: `ErrorNode{offset, message, rawText}` auf Unit- und Type-Ebene; Parser wirft nie bei Syntaxfehlern, liefert Teilmodell + Fehlerliste. Plus `BraceMatcher` (Indent-Heuristik: `}` matched innersten Block mit gleicher Zeilen-Einrückung → vergessene `}` mitten im if wird lokalisiert; Fallback Stack-Top für gewrappte Header) und Endlosschleifen-Guard | nein |
| `NodeKind` um COMMENT/ERROR erweitern (jc `diff.NodeKind`) | **nicht** — eigene `LiteNodeKind`; jc-Kern bleibt unangetastet. Gemeinsame Naht bleibt das Interface (`DifferableNode`/`SstNode`), Diff-Adapter (lossy OBJECT/VALUE-Mapping) ist als Open Item notiert | **Ja, bewusst anders:** Erweiterung der JSON-NodeKind hätte JSON-Parser, Writer und wjj-EditTree mitgeschleppt |
| gleiches Edit-/Diff-/Undo-Modell für JSON und Java-Signaturen | `LiteParseModelDefinition` (unser Code-first→Description-Muster) serialisiert Units zu JSON (`_class`/`_woodObjectId`) → wjj-Edit/Diff/Undo grundsätzlich gratis; `LiteProject` indexiert ganze Projekte | Diff-Adapter noch offen (Open Item) |
| TOML abschaffen, JSON komment-erhaltend | JSON-Kommentare **bewusst Phase 2** (braucht Positionen/Trivia im jc-Kern-`JsonNode`) — eigener Eingriff, nicht mit dem Java-Lite vermischt | **Ja, anders priorisiert** |
| Layer 2: nur Signaturen, Bodies opaque | `MethodDecl.bodyRaw` (verbatim, ohne Klammern) + `bodyStart/bodyEnd` Brace-Extent; `initializerRaw` für Felder; Record-Header `headerParamsRaw`; Init-Blöcke als `<static-init>`/`<init>`-Felder | nein |
| Layer 1: Klammerberge, LLM nur als validierte Rückfallebene | deterministisch zuerst (Tokenizer-Masking für Strings/Chars/Text Blocks/Kommentare + Indent-Brace-Matching); **LLM gar nicht angebunden** — bei wohlformatierten Files reichte die Deterministik (Tests: 484 Units aus jc/jce-JARs roundtrip-stabil) | nein (LLM-Ebene noch unberührt, wie gefordert) |
| JARs/Dekompilation für den Server | kein Decompiler (CFR/Procyon wären Fremdbibliotheken gegen offline/whitebox): `JavaLiteClassFileReader` liest Signaturen **direkt aus dem .class-Constant-Pool** (FQN-Typen, Annotations, Exceptions, ConstantValue; Bodies bleiben opaque) | **Ja, besser:** `.class` enthält exakt Layer-2-Information |
| ganzes Projekt im Speicher | `LiteProject` mit Indexen (byFile/byPackage/byFqn/bySimpleName) + `resolveType` (FQN → same package → Import → unique simple name); Lanes: Source-Tree, JARs, Maven-POM (`loadMavenProject`: pom.xml via JDK-DOM + Sources + m2-JARs + Test-Tree bei test-scope) — jc komplett: 924 Units, 0 warnings | nein |

### Was wir wie gebaut haben (Steps, alle getestet)

1. Modell-POJOs + Meta-Definition (`JavaLiteModelNGTest`) · 2. Tokenizer + Signatur-Parser mit Recovery (`JavaLiteParserNGTest`, 7) · 3. deterministischer Printer, idempotent (`JavaLitePrinterNGTest`, 3) · 4. `BraceMatcher` + Loop-Guard (`JavaLiteBraceRecoveryNGTest`, 5) · 5. `LiteProject` Source-Loading (jc: 288 Dateien ~110 ms) · 6. JAR-Lane (`JavaLiteJarNGTest`, 3) · 7. Roundtrip jc+jce-JARs: 484 Units class→model→print→reparse identisch (`JavaLiteJarRoundtripNGTest`) · 8. jc+jce-Sources gemerged, cross-resolve (387 Units) · 9. mvn-Lane (`JavaLiteMavenNGTest`, 4).

Dabei gefundene/gefixte Bugs: String-ConstantValue-Quoting, Ctor-Namen (inkl. `$` anonyme Klassen), package-info/module-info, `<clinit>`, Enum-Konstanten-Heuristik, sichere `raw()`/Guard.

### Offene Punkte (unser Scope) — Status

- Edit-Tools nach Signatur-Schnitt: **beim rewisp-Team** (Kern: Deklaration strukturell via Modell editierbar, Body textuell via `bodyRaw`).
- Generatormerge: additiv auf Signatur-Positionen — konsistent zur geplanten MERGE-Engine (Sidecar + 3-Way, `generator-as-model.md` §6.2–6.4); Brace-Extents liefern die Textanker.
- Layer-1-Fallen: durch Tokenizer-Masking deterministisch gelöst (Strings, `'}'`, Text Blocks, Annotationen mit Klammern) — Tests belegen.
- Noch offen bei uns: Diff-Adapter (`DifferableNode`), wjj-Serialisierung von `LiteProject`/POM als ein Dokument, JSON-Kommentare (Phase 2), mvn v2 (Reactor/dependencyManagement).

Details: jc `docs/concepts/lite-parse-model.md` (Struktur + JSON-Beispiel §10, Step-Tabelle §8, Open Items §9).

## 2. rewisp-seitige Tool-Auswahl gegen das Lite-Modell (Stand 2026-12-21, jc `723b7c1`)

Lite-API: `JavaLiteParserService.parse(String)`, `JavaLiteProjectService.loadProject / loadJar / loadSourcesAndJars / loadMavenProject(pom, includeTestScope)`, `LiteProject.byFqn/byPackage/bySimpleName/resolveType/totalErrors`, `JavaLitePrinter.print` (deterministisch, normalisiert), `javaparser.lite.merge.LiteThreeWayMerger.merge(base, ours, theirs)` + `MergeEngine` (Sidecar `.gen/*.base`).

### Überlebt nativ (Signaturbaum = Modell)
- **Read:** `list_classes`, `inspect_class/method/field`, `get_type_hierarchy`, `find_implementations`, `search_source`, `project_metadata`, `list_loaded_projects`, `get_usage_stats`
- **Struktur-Edits (POJO mutieren + Printer):** `rename-symbol` (class/method/field), `move-class`, `add-field`, `add-method` (Signatur + `bodyRaw`-Template), `remove-member` (Deklaration; `leadingComments` wandern mit/werden transferiert), `add/remove/edit-annotation`, `rewrite-signature`, `add-package`
- **Lifecycle:** `load/reload/unload_java_project` → `LiteProject`/`loadMavenProject(includeTestScope=true)` (ersetzt unser `includeTests`), `reboot_spoon` → Reboot des Lite-Projekts; Dirty/Fingerprints bleiben textbasiert
- **TX:** `begin/commit/rollback/diff` überleben; der Compile-Check am Commit bleibt Spoon-basiert (D2) — **überholt 2026-12-21:** kein Lite-Reparse-Check, Spoon bleibt vollständig
- **EDIT:** `edit_line` bleibt byte-exact und ist zusätzlich der Body-Edit-Pfad (Offset-Splice auf `bodyStart/bodyEnd`, kein Gesamt-Reprint)
- **JSON (13 Tools):** unberührt, eigener Server

### Degradiert (Heuristik statt Semantik) — **überholt durch Richtungsentscheid 2026-12-21**

Diese Degradierungen treten **nicht** ein, weil Spoon vollständig bleibt (nur die REWRITE/Edit-Schicht läuft auf Lite):
- ~~`find_references` → Layer 3~~: bleibt Spoon-typisiert (Overloads, Typen aufgelöst)
- ~~`rename-symbol` Referenz-Update nur per Layer-3-Regex~~: Caller-Updates sind typisierte Spoon-Referenzen (`ReferenceFinder.find`/`findOverrides`) als byte-exakte Splices; Layer-3-Regex (`maskLiteralsAndComments` + `\b`-Pattern) nur als Fallback für String-Literale/Kommentare oder wenn das Spoon-Modell nicht baubar ist
- `inspect_method` Parametertypen: rohe Strings ohne Generics-/Import-Auflösung — gilt weiterhin nur für die **Lite-Ansicht**; die Spoon-Read-Tools bleiben voll semantisch

### Stirbt bzw. wird extern — **teilweise überholt durch Richtungsentscheid 2026-12-21**
- `typecheck_project`, delombok, `EDIT_BREAKS_COMPILATION`, Spoon-Pre-Analysis: **bleiben alle** (Spoon bleibt vollständig; der D2-Compile-Check ist weiterhin Spoon-basiert, `EditSupport.requireCompiles`)
- `transform_project` mit OR-AST-Rezepten: stirbt tatsächlich — neuer Lite-Rezept-Katalog auf Signatur-Pattern (`LiteRecipeCatalog`), `list_recipes` bleibt als Katalog; externe YAML-Rezepte werden abgelehnt

### Konsequenzen (bewusst akzeptiert)
- **Druck normalisiert Formatierung** (Printer ist deterministisch, Modell ist Wahrheit) — Signatur-Edits liefern reformatierte Dateien; byte-exact nur über Offset-Splice (`edit_line`, Body-Replace). Das ist der harte Schnitt ohne OR-Lossless-Printing.
- **Merge** (Generator + User): `LiteThreeWayMerger` additiv auf Signatur-Keys, Konflikte in Bodys als `MergeConflict` gemeldet, nie still gelöst; Sidecar `.gen/*.base` + atomisches Schreiben.
