# CHANGELOG.md — completed work (archive)

Single place for everything shipped: bugfixes, change requests, refactors, review phases, version bumps.
The live docs stay lean: [docs/BUGS.md](docs/BUGS.md) tracks only open bugs, [docs/ROADMAP.md](docs/ROADMAP.md)
only the current state, [docs/REVIEW-PLAN.md](docs/REVIEW-PLAN.md) the plan (DONE rows get a one-line note;
the narrative is archived here).

Conventions:
- New entries go on top under `## Unreleased`, or under the version heading once released (newest first).
- Every entry: date, what changed, why (BUGS N-id / REVIEW-PLAN AP-id / ADR), regression tests.
- Resolved BUGS.md rows and resolved bug write-ups are archived in the "Archive" sections at the bottom.

## Unreleased

### 2026-12-22 — jc feature/repo-split-four-levels (b319e2b..1a4da65) eingebunden: N131 gefixt, jc-Suite 467/467, rewisp-Suite gruen

- jc `cef316e` fix(N131): trailing comments bleiben an ihrer Member-Zeile (JavaLitePrinter) —
  Sandbox-verifiziert mit Jar 22:15: `private String label = "a";   // trailing comment` bleibt
  nach `add_field` unverrueckt stehen.
- jc `1a4da65`: Parser-Refactor + @interface-Source-Parsing gefixt (inspect_class -> ANNOTATION,
  Compile-Guard lehnt ungueltige Annotation-Elemente korrekt ab).
- jc `b319e2b`: Mirror-Fixtures statt externer Repo-Corpus-Guards.
- jc-Suite 467/467 grün; rewisp-Suite grün (478 core / 443 mcp); Jar 22:15 gegen neue jc-Jar gebaut.

### 2026-12-22 — N127–N130 behoben (jeweils eigener Commit auf feature/rewisp-lite)

- **N127 POSIX-Pfade:** `ProjectLoader.resolveSource` löst auf Windows jetzt `/tmp/...` → `%TEMP%`/`%TMP%`
  und `~/...` → `user.home` auf, wenn der as-is-Pfad nicht existiert (Fehlermeldung nennt Quelle + aufgelösten Pfad).
  Tests: `ProjectLoaderPathTest` (5/5). Commit `62e2e58`.
- **N128 edit_line-Guard:** neues `validate` (default true) — ein edit_line, der die .java-Datei syntaktisch
  kaputt macht, wird abgelehnt (Lite-Parse des Ergebnisses, erste Fehlermeldung in der Antwort, nichts
  geschrieben); `validate=false` schreibt trotzdem. 3 neue Tests in `EditLineToolTest` (18/18 grün). Commit `207cdcf`.
- **N129 status-Tool:** neu — Version, Uptime, geladene Projekte, aktive Search-Sessions
  (`SearchSessions.listAll()`), aggregierte Usage-Stats. `StatusToolTest` 2/2. Commit `6c85bb4`.
- **N130 malformed JSON auf stdin:** `JsonLineGuardInputStream` validiert zeilenweise; kaputte Frames werden
  mit JSON-RPC `-32700` beantwortet und übersprungen (Reader-Loop überlebt), gültige byte-exact durchgereicht.
  Backstop: DefaultUncaughtExceptionHandler löst das EOF-Latch aus → Grace-Shutdown statt Hänger.
  `JsonLineGuardInputStreamTest` 2/2; SourceHygieneTest-Allowlist für die eine bewusste stdout-Klasse.
  Live verifiziert: init + malformed line + status + tools/list → `-32700` + alle Antworten + exit 0. Commit folgt.
- Alle 7 Bug-Files in docs/bugs/ (N124–N130) auf „behoben“ gesetzt.

### 2026-12-22 — Sandbox-Test des MCP (alle 15 Edit-Tools live gegen rewisp-standalone.jar): N124–N126 behoben (Commit 0616085)

- **N124 load_java_project lenient (kaputte Haupt-Quellen):** neues `lenient=true` am Load — bei PARSE_ERROR wird der Load mit den fehlerhaften Dateien wiederholt; diese fliegen aus dem Spoon-Modell (per Datei als Input, noclasspath), bleiben aber im Text-Snapshot (reparierbar via edit_line & Co.). Warning im JSON-Output listet die ausgeschlossenen Dateien (`ProjectManager.lenientLoadWarning`), Pfadvergleich root-unempfindlich (Short-/Long-Path, C:/D:). Test: `LoadLenientBrokenSourceTest` (strict → PARSE_ERROR, lenient → p.A im Modell, p.B nicht, Warning gesetzt, nach remove weg). Verifiziert live über MCP: strict load → PARSE_ERROR, `lenient:true` → ok mit warning, search_source sieht kaputte Datei, inspect_class p.B → TYPE_NOT_FOUND.
- **N125 paralleles Dispatching + verlorene Antworten bei stdin-Close:** Tool-Calls laufen jetzt strikt seriell auf einem eigenen Thread (`rewisp-tool-serial`) in Eingabereihenfolge — load_java_project ist garantiert vor nachfolgenden Edits fertig (Fire-and-Forget-Batch aus 22 Requests liefert jetzt alle 21 Antworten, vorher "no project found"-Race). Shutdown: stdin-EOF → Drain des Tool-Executors (max 60s) → closeGracefully mit Timeout → `halt(0)` (Shutdown-Hook blockiert nicht mehr). Verifiziert live: kompletter Batch feuert auf einmal → alle Antworten da, sauberer Exit.
- **N126 user-facing Strings:** initialize-Instructions, alle Tool-Descriptions (`[REWRITE]`/`[REWRITE-Lite]`-Prefixes, "via OpenRewrite"-Texte) und der list_recipes-Header sagen jetzt „jsonCasted Lite Parser“ statt „REWRITE Lite“/„OpenRewrite“ (md-Rename war previously nur in den Doku-Dateien). Test-Assertions angepasst (`contains("jsonCasted Lite Parser")`).
- **Neu gemeldet (offen):** N127 POSIX-Pfad → `C:\tmp\...` (bekannt), N128 edit_line ohne Guard kann Quelle korruptieren, N129 kein `status`-Tool, N130 eine malformed JSON-Zeile auf stdin killt den SDK-Reader-Thread (Server hängt danach, EOF wird nicht signalisiert) — siehe docs/bugs/.
- **Re-Verifikation 2026-12-22 (laufende Jar 14:59, Sandbox /tmp/rewisp-sandbox):** N124 komplett durchgespielt (strict PARSE_ERROR → lenient ok+warning → search_source sieht kaputte Datei → edit_line-Reparatur → reload ok → inspect_class p.B ok); N125 fire-and-forget mit 28 Requests → alle 28 Antworten, korrekte Reihenfolge, exit 0; N126-Strings in instructions + list_recipes bestätigt; alle 15 Edit-Tools + TX (begin/diff/commit/rollback) + merge_generated (CREATE + WHOLESALE) gegen Disk verifiziert, Ergebnis kompiliert mit javac; get_transaction_diff = 2-Wege-Unified-Diff; search-Pagination inkl. next-Hinweis; safe-mode remove_member verweigert bei Referenzen (REFERENCES_EXIST), hard mode warnt (Dangling reference); edit_line mit ungültiger Zeilennummer → sauberer DOMAIN_ERROR; search_next mit bogus id → SEARCH_SESSION_NOT_FOUND. Keine weiteren offenen Findings außer N127–N130.

### 2026-12-21 — 9 Bugs aus docs/bugs/ behoben (N115–N119 + 4 Archiv-Nachzügler), docs/bugs/ geleert

- **N115 edit_line self-refresh (`098f183`):** Stale-Check vergleicht konservativ den Fingerprint gegen die Platte (eigene Writes aktualisieren ihn in `EditManager.writeFile`) — sequentielle `edit_line`-Edits am selben File brauchen kein manuelles Reload mehr; externe Änderungen bleiben fail-closed. Neuer `FingerprintValidator.matchesDisk`; Content-Read über `effectiveSnapshot`. Test: `EditLineToolTest.twoSequentialEditsWithoutReload_work` (15/15 grün).
- **N115 reload lenient (`1ffa6a7`):** `reload_java_project(lenient=true)` — bei PARSE_ERROR bleibt das alte Spoon-Modell, Text-Snapshot + Fingerprints werden von der Platte refresht, Warnung in der Ausgabe; danach kann `edit_line` den kaputten Zwischenzustand reparieren. `ProjectEntry.withFingerprints`, `ProjectOperations.ReloadOutcome`, `ReloadResult.warnings`. Test: `ReloadLenientTest`.
- **N116 replace_method_body für Konstruktoren (`fa3cfda`):** methodName = Klassenname oder `<init>`; Spoon-Kandidaten via `TypeFilter(CtConstructor)`, `paramsMatch`/`listAvailableSignatures` auf `CtExecutable`; Lite-Seite matcht `isConstructor()`. Tests: `replaceBodyOfConstructorByClassName/ByInitName` (17/17 grün).
- **N117 add_field final (`1f895b4`):** neues `validate=false` pro Edit (überspringt den D2-Compile-Check für diesen einen Edit); Ablehnung bei `final` ohne Initializer enthält jetzt einen Ctor-Hinweis (`replace_method_body` mit methodName = Klassenname). Test: `finalFieldWithoutInitializer_rejectedWithCtorHint_unlessValidateFalse` (10/10 grün).
- **N118 includeTests lenient (`1a11f94`):** `load_java_project(includeTests:"lenient")` — Load mit Test-Quellen schlägt fehl (z.B. unaufloesbarer Test-Import) → automatischer Retry ohne Test-Quellen + `warning` im JSON-Output (`ProjectManager.lenientTestWarning`). Test: `LoadIncludeTestsLenientTest`.
- **N119 add_method @Override (`6664c76`):** Spoon-Supertyp-Walk (Name + Erasure) → `@Override` automatisch, abschaltbar via `autoOverride=false`. Tests: `addMethodOverridingSupertypeGetsOverrideAnnotation`, `addMethodWithoutSupertypeMatchGetsNoOverride` (13/13 grün).
- **Archiv:** die 4 Findings vom 2026-12-10 (Fixes `14b7ccd`, `dd2c49d`, `e060e43`, `8cbd6d6`) waren bereits gefixt, ihre Write-ups in `docs/bugs/` wurden jetzt entfernt; alle 9 Write-ups sind damit aus `docs/bugs/` verschwunden (Regel: Ordner bleibt leer, Archiv hier).

### 2026-12-10 — 4 Findings aus docs/bugs/ behoben

- **edit_line Snapshot-Lookup bei absoluten Pfaden (DR:L-20…L-24):** Snapshot-Keys sind projekt-root-relativ; `EditManager.snapshotKey()` kanonisiert jetzt beide Seiten (inkl. 8.3-Kurzpfaden) und `snapshotEntry()`/`fileExistsInSnapshot()`/`getFileContentFromSnapshot()` haben root-bewusste Overloads — absolute und relative Pfade matchen gleichermaßen. Fix `14b7ccd`.
- **edit_line ohne Stale-Schutz (fail-closed):** Platte != Snapshot → `DOMAIN_ERROR` mit `currentFingerprint` + Refresh-Hinweis; mit passendem `expectedFingerprint` wird frisch von Platte gelesen. Encoding-sicher via `LineEndings.readNormalized` (`dd2c49d`). Fix `14b7ccd`.
- **remove_member scope defaultete auf "method":** `scope=null` wird jetzt aus dem Spoon-Modell auto-erkannt (Feld ohne gleichnamige Methode → `field`); `MEMBER_NOT_FOUND` nennt die vorhandene andere Member-Art (`use scope=...`). Fix `e060e43`.
- **Testklassen nicht geladen:** `load_java_project(includeTests: true)` (default false, reload-stabil) lädt Test-Source-Roots: Maven `<testSourceDirectory>`/add-test-source, wjj-Sibling `test/`, Gradle `src/test/java`, RAW `test`/`src_test`. Fix `8cbd6d6`.

Tests: EditLineToolTest 13/13, Latin1EditTest 3/3, RemoveMemberToolTest 17/17, MavenSourceDirsTest 7/7, DefaultRewispDriverTest 31/31; Full-Build 410 grün.


### 2026-12-06 — ReplaceMethodBodyRecipe: Wildcard-Pattern traf falsche Klassen (HIGH)

- **className schränkt `pattern` ein:** Im Pattern-Modus wurde `className` komplett ignoriert — ein Wildcard-Pattern wie `*#getModelCheckBox(..)` traf gleichnamige Member in ALLEN Klassen (u. a. package-private Getter in `JackEditTreeContainer` statt nur in `JackEditTree`). `ReplaceMethodBodyRecipe` und `RemoveMemberRecipe` verlangen jetzt bei gesetztem `className` zusätzlich den Klassen-Match (inkl. anonymer Klassen via `Outer$N`). Fix `537df60`.
- **Hardening:** Nach dem JavaTemplate-Substitute wird geprüft, dass die Methodendeklaration noch existiert — `replace-method-body` kann eine Methode nie entfernen, höchstens unverändert lassen.
- Tests: `TransformProjectToolTest` 26/26, `RemoveMemberToolTest` 24/24, Full-Build 405 grün.


### 2026-12-06 — 2 weichere Meldungen aus docs/bugs/ behoben

- **replace-method-body matcht keine anonymen inneren Klassen (MEDIUM):** `enclosingClass()` liefert für `new X() { ... }` null — solche Methoden konnten nie matchen. `RecipeSupport` kennt jetzt `enclosingAnonymousClass()`, `matchesPattern(m, J.NewClass, pattern)` (mit Wildcard-Fallback) und `matchesAnonymousClassName()` (`Outer$N` via Ordinalzahl). Fix `3cfe716`, Tests `TransformProjectToolTest` 22/22.
- **offene Transaktion überlebt reload_java_project (LOW):** `reloadProjects()` rollt eine aktive TX jetzt vor dem Reload zurück und meldet das als `ReloadResult(transactionRolledBack, discardedTxChanges)`; das Tool gibt einen Hinweis aus, das nächste `begin_transaction` klappt. Fix `544de31`, Test `DefaultRewispDriverTest` 30/30.


### 2026-12-06 — 2 weitere Live-Bugs aus docs/bugs/ behoben

- **EDIT_BREAKS_COMPILATION-Validator kannte externe Source-Roots nicht (HIGH):** Der pre-write Validierungs-Launcher in `SpoonModelService.build()` bekam nur ignorierte Input-Dirs als echte Ressourcen; externe build-helper-Roots (z. B. `../git_ndimcol/src`) fehlten → jede Edit-Validierung auf wjj schlug fehl. `inputResourcesToAdd()` fügt jetzt alle nicht durch Snapshot-Dateien abgedeckten Input-Dirs hinzu (abgedeckte bleiben VirtualFiles, kein "already defined"). Fix `34af0e1`, Test `InputResourcesToAddTest` (2).
- **ReplaceMethodBodyRecipe: `body` statt `newBody` leerte den Body silent (HIGH):** `ReplaceMethodBodyRecipe.validate()` verlangt jetzt `newBody` (null → invalid, `body` ist kein Alias), und externe YAML-Rezepte werden nach dem Laden per `validateAll()` geprüft → `INVALID_PARAMS` statt geleertem Body. Fix `0aac504`, Test `TransformProjectToolTest` (20).


### 2026-12-06 — 6 Live-Bugs aus docs/bugs/ behoben (alle mit Regression-Tests)

- **load-java-project ignoriert build-helper-Source-Roots (HIGH):** `ProjectBuildHelpers` parst jetzt pro Modul-pom ein custom `<sourceDirectory>` (ohne `<testSourceDirectory>`) und `build-helper-maven-plugin` `add-source`-Einträge (pro Execution, `${project.basedir}`/`${basedir}` aufgelöst) und hängt sie sowohl an `mavenSourceDirs` als auch als zusätzliche Input-Ressourcen an den `MavenLauncher`. wjj-Layout (`src` + `src_jh` + `../git_ndimcol/src`) lädt damit ohne PARSE_ERROR. Test: `MavenSourceDirsTest` (5).
- **Stock-OpenRewrite-Rezepte aus recipeYaml waren silent no-op (HIGH):** OpenRewrite droppt unaufgelöste `recipeList`-Namen beim Laden/initialize stillschweigend (z. B. `org.openrewrite.java.ChangeLiteral` — seit OR 8.90.x nur noch Visitor). `TransformProjectOperations` extrahiert jetzt alle `recipeList`/`preconditions`-Namen aus dem YAML und prüft sie gegen den Server-Classpath (+ `Class.forName`-Fallback); unaufgelöst = harter `INVALID_PARAMS` mit Namensliste und Hinweis auf Ersatz-Rezepte.
- **transform_project meldet 0 changes ohne Diagnose (LOW):** NO_CHANGES enthält jetzt Rezept-Name, recipeList-Größe, Parameter und Scope-Umfang („whole project“ vs. „N scoped file(s)“).
- **scope-Param war undokumentierter Modus-String mit silent no-match (MEDIUM):** `scope` (class|method|field) ist bei `remove-member`/`rename-symbol` jetzt Pflicht — fehlt er, `INVALID_PARAMS` statt silent no-match; `list_recipes` dokumentiert `scope`/`pattern` in der Ausgabe.
- **replace-method-body zerstört Kommentar-Einrückung (MEDIUM):** JavaTemplate strippt die Template-Einrückung, Kommentare landeten in Spalte 0. Nach dem Substitute werden die Kommentar-Präfixes jetzt auf die Body-Einrückung gesetzt (`ReplaceMethodBodyRecipe.fixBodyCommentIndentation`).
- **remove+add-field verschiebt Deklaration ohne Javadoc (MEDIUM):** `RemoveMemberRecipe` transferiert führende Kommentare (Javadoc) des entfernten Members auf das nächste Statement; `AddFieldRecipe` hat neuen optionalen `index`-Parameter (0-basierte Member-Position) statt immer ans Klassenende anzuhängen.

Tests: `MavenSourceDirsTest` 5/5, `TransformProjectToolTest` 19/19. Bug-Reports aus `docs/bugs/` sind im Archive-Abschnitt unten archiviert; der Ordner bleibt leer für neue Meldungen.


### 2026-12-01 — JSON editing in rewisp (json_* tools, 40 → 53) via jsonCasted_edit edit server

- Backend (separate repo jsonCasted_edit, branch feature/json-mcp): new MCP-free package
  `de.jare.jsoncasted.server` — `JsonEditDriver`/`JsonEditServer` with load (eager parse),
  `loadWithModel` (descriptor), tree + subtree, get/findByName, content search (capped),
  setValue, undo/redo, diff vs baseline, containment-checked save, validate; parse errors as
  structured `PARSE_ERROR` (line/col); `Limits` (maxFileBytes/maxSessions/maxTreeLines/maxDepth/
  maxSearchHits/maxDiagnostics, `jsoncasted.*` sysprops). Hygiene test: no MCP imports in server pkg.
  231 tests green there; poms created for jsonCasted + jsonCasted_edit.
- rewisp src_mcp: dependency `de.jare.jsoncasted:jsoncasted-edit`, 13 new `json_*` tools
  (`tools/json/JsonTools`, registered in JavaMcpServer with the workspace allowedRoots as
  containment roots). Tests: `JsonToolsTest` (6). Design: docs/JSON-MCP-DESIGN.md.
- Note: EditTreeWriter normalizes formatting; byte-exact range splicing is stage 2.

### 2026-11-30 — transformer + recipe catalog + tooling clarity (discussion outcome: bulk refactors, external recipes, OpenRewrite-vs-Spoon signal)

- **New tools (38 → 40):**
  - `list_recipes` — catalog of all enabled OpenRewrite recipes (id, display name, description, risk, allowedParameters); read-only.
  - `transform_project` — runs ONE recipe project-wide (or limited via `scopeFiles`) instead of many single-target edits. Either a registered `recipeId` + `parameters` (unknown parameters are rejected hard — N96 lesson), or an external declarative OpenRewrite YAML via `recipeYaml` (inline) / `recipeFile` (only inside the project or under `~/.rewisp/recipes`, else SECURITY_ERROR). External YAML is resolved against the server classpath only (pinned ClassLoader + cached built-in recipe map; declarative recipes are initialized against it), so project-supplied YAML can never load project classes. `dryRun` defaults to **true**; writes go through the standard EditPipeline (snapshot refresh, D2 compile check, containment N67, fingerprints). Tests: `TransformProjectToolTest` (12).
- **Pattern/matcher parameter (b):** `replace-method-body` and `remove-member` accept an optional `pattern` (OpenRewrite MethodMatcher syntax, e.g. `*#f()`) — one recipe then hits N matching methods project-wide; invalid patterns fail early with INVALID_PARAMS (`RecipeSupport.matchesPattern`, validated in `TransformProjectOperations`). `pattern` added to `allowedParameters` in `application.yaml`.
- **Tooling clarity (c):** server `instructions` at initialize now state that edits are applied exclusively via OpenRewrite with lossless printing (no wholesale reformatting) and Spoon is read-only; tool tags disentangled — `[SPOON]` only the 10 read tools, `[EDIT]` for `edit_line` (byte-exact line edit), `[REWRITE]` for the 14 structure/transform tools, `[PROJECT]` for the 10 lifecycle tools, `[TX]` for transactions. API-REFERENCE design philosophy extended accordingly.
- Engine: `RewriteEngine.previewDirect(...)` runs an already-instantiated recipe; `listRecipes()`/`findRecipe(...)` expose the registry; `RewriteEdit` carries an optional `externalRecipe`; `EditPipeline` routes to `previewDirect` for external recipes. Driver API: `RewispDriver.transformProject(TransformRequest)`.

### 2026-11-30 — deep code review follow-up (BUGS N54–N114, report `docs/review/DR-deep-review-2026-11-30.md`)

Fixed (each red-first with regression tests unless noted):
- **N54 (HIGH):** Lombok version strings from pom/gradle are now validated (`SAFE_VERSION` in `LombokDetector.normalizeVersion`); cache paths guarded (`LombokDelomboker.safeCachePath`); Lombok download verified against Maven Central SHA-256 into a temp file + atomic move; delombok output dir guarded. Tests: `LombokVersionSecurityTest` (7).
- **N55 (HIGH):** delomboked projects are now read-only (`ProjectManager.computeEditable` — like JAR sources), so edit tools can no longer write into the throwaway `~/.rewisp/delombok` temp copy and lose changes. Test: `ProjectManagerEditableTest` (3).
- **N69/N70:** remote sources (http/https/git/ssh-like) are checked against private/loopback/link-local targets (SSRF guard, `-Drewisp.remoteAllowPrivate=true` opt-out, fail closed on DNS errors); downloads have connect/read timeouts + a 512 MB cap (`rewisp.download.*`); git clone has a timeout (120 s) and no submodules by default (`-Drewisp.cloneSubmodules=true`). Tests: `ProjectLoaderRemoteSecurityTest` (5).
- **N56:** `probeDiskChanged` treats files inside the 2 s racy window as candidates (full hash decides) — same-size+same-mtime changes are no longer metadata-verified clean. **N57/N58:** on a probe hit the fresh snapshot is always adopted (empty baseline adopts new files; a touch no longer re-triggers full scans). Tests: `SnapshotFreshnessTest` n56/n57/n58.
- **N59:** fingerprint mismatch on own-edited files is confirmed by content hash (`EditManager.writtenContentHashes`) before being reported as CONTENT_CHANGED. Test: `OwnFileTouchTest`.
- **N60:** `gradle/libs.versions.toml` is now part of the build-file hash (BuildFileHasher + delombok copy). Test: `BuildFileHasherCatalogTest`.
- **N61:** empty `replace_method_body` body becomes `{}` (not `;`); `abstract` method in a concrete class and `private` field in an interface are rejected with INVALID_PARAMS. Test: `N61RecipeValidationTest` (4).
- **N62:** `GradleBuildResolver` skips invalid marker paths (`isRegularFileQuiet`). Test: `GradlePathSafetyTest`.
- **N63:** the Lombok path honors `-Dbuild.networkAccess` (no online fallback / no download when offline). Test: `LombokVersionSecurityTest.n63_*`.
- **N64:** `RecipeSupport.matchesClass` is strict when the type is resolved (no simple-name fallback). Test: `RecipeSupportTest.matchesClassWithResolvedTypeIsStrict`.
- **N65:** verified already covered (commit marks dirtyFiles; AP-10.2 probe detects the key-set change) — regression test `RenameClassDirtyTest`, no code change.
- **N66:** `removedFiles`/written-hash markers are cleared per project on unload/reload (`EditManager.clearRemovedFilesUnder`). Test: `RemovedFilesLifecycleTest`.
- **N67:** recipe-driven write targets are containment-checked (`EditPipeline.checkedWriteTarget` + guard in `writeAll`) → SECURITY_ERROR outside the project. Test: `WriteContainmentTest` (2).
- **N68:** non-precheck commit adopts the entry in a `finally` (dirty/fingerprint tracking stays correct on partial failure).
- **N71:** stdout contract test now drives a full tool call and validates every stdout line as JSON-RPC (`ServerStdoutContractTest.everyStdoutLineDuringToolCall_isValidJsonRpc`).
- **N72:** `RewriteEdit` construction deduplicated via `EditSupport.singleTargetEdit` (7 call sites).
- **N73–N75 (docs):** README tool counts corrected (38 = 10+10+13+5), API-REFERENCE statistics 37→38, TESTING.md counts updated (889 `@Test`, 166 files with tests, 0 `@Disabled`).
- **N76:** the 4 tests in `OpenRewriteEngineImplTest` referenced a non-existent recipe class and swallowed the error — now use `RenameSymbolRecipe` and assert the code is not RECIPE_INSTANTIATION_FAILED.
- **N77:** log injection closed — control chars stripped in `ToolCallGuard.summarize`/`end` and `BaseTool.domainError` (`sanitizeForLog`). Test: `ToolCallGuardTest.sanitizeForLogStripsCrLfAndControlChars`.
- **N78–N80:** watcher OVERFLOW marks build dirty (`FileChangeListener.onOverflow`), the watch loop survives RuntimeException from `take()`/`poll`, unused scheduler thread removed. Test: `ChangeTrackerTest.overflow_marksBuildConfigurationDirty`.
- **N102/N104/N105/N107:** `BaseTool` argument helpers are null-safe (`args()`), `java.lang.Error` ends the trace (`catch (Throwable)`), non-boolean text and unknown enum values are rejected (INVALID_PARAMS), stale temp-base entries (>24 h) are cleaned at server start. Tests: `ToolArgumentParsingTest` (boolArg_rejectsNonBooleanText, arg_withNullArgumentsMap_returnsNullInsteadOfNpe).
- **N108:** dead code removed: 9 dead private members + the `SnapshotListener` mechanism.
- Still open (LOW, documented in BUGS.md): N81–N84, N85–N96, N97–N101, N103, N106, N109–N114.
- Doc organization: this file is now the single archive for completed work; `docs/ROADMAP.md` keeps current state only, `docs/BUGS.md` only open bugs.

## 1.1.3 (2026-11-28 – 2026-11-30)

### 2026-11-30
- AP-9.8 (REVIEW-PLAN row 9.8, BT:T-10) dead-code test cleanup completed/verified: the dead classes (`SpoonEngineImpl`, `SpoonAnalysisCache`, `EffectiveSourceOverlay`, `MetricsCollector`, `EditEventBus`/event package) and their tests were already deleted together with the code in phases 6.5/6.11–6.13/8.3; grep-verified that no references remain. Last dangling reference fixed: `{@link DirtyChecker#checkDirtyFullScan}` in `DirtyCheckTest` Javadoc → `checkDirtyAgainstSnapshot`.
- AP-5.28 (REVIEW-PLAN row 5.28, BT:D-02/D-03/D-06/C-02/C-04) finished: removed the never-read `ResolveOptions.includeTestClasspath` (incl. 11 test call sites); uniform source-root classification — new `ProjectBuildHelpers.mavenSourceDirs` (root + all modules with `pom.xml`, depth 3, shared walker with `gradleSourceDirs`) and `findSourceDirs` now returns all module roots for Maven **and** Gradle; 4 new `MavenSourceDirsTest` cases, `GradleSourceDirsTest`/`MultiSourceRootTest` green.
- Docs reconciliation: all N-rows in `BUGS.md` marked ✅ via their AP rows in REVIEW-PLAN (none unmarked left); REVIEW-PLAN rows 5.28 and 9.8 closed.
- AP-8.2 (REVIEW-PLAN row 8.2, RW:I-03) done: no copied helpers left in the recipes — `simpleName`/`eraseType`/`simpleTypeName` copies removed from Add/Edit/RemoveAnnotationRecipe, RemoveMember/ReplaceMethodBodyRecipe, AddMethodRecipe and a dead `simpleName` from RenameSymbolRecipe; everything routes through `RecipeSupport` (`simpleName` now null-safe); regression test `RecipeSupportTest.simpleNameNullReturnsEmpty`.
- AP-8.5 (REVIEW-PLAN row 8.5, SN:S-55) closed as a **decision, not a merge**, plus refinement: ADR-004 in ARCHITEKTUR documents the fixed roles — fingerprint (mtime+size) = write-safety lock at buffer/commit (load-bearing since AP-1.8/1.9), content hash = dirty baseline/reporting (`check_project_dirty`, disk-refresh probe); Javadoc of `Fingerprint`, `ContentHasher`, `DirtyChecker` cross-references the roles. Refinement 2026-11-30: fingerprints are now a pure candidate filter — write lock does confirm-on-mismatch (hash only the mismatching file vs baseline `contentHash`, `FingerprintValidator` 4-arg overload, lookup wired in `ProjectManager.setEditManager`), and `check_project_dirty` has a metadata fast path (`probeDiskChanged`, result labeled `metadataVerified`, `-Drewisp.dirty.metadataFastPath=false` forces full hashing). Blind spot documented: content changes preserving size+mtime are metadata-invisible. Tests: `FingerprintValidationTest`/`SnapshotFreshnessTest` ap85_* (4 new). Also fixed the stale "bug #15" note in the state table (reads refresh from disk since AP-10.2).
- Doc state reconciled (AP-9.5): ROADMAP header date, group-10 "open" note, phase table (0–10 with status), code-quality table (8.1/8.2/2.1/5.18 done), success metrics (38 tools, 889 `@Test`, 0 open bugs, 0 dead-code findings, 17 watcher/change-tracker tests); ARCHITEKTUR header date after ADR-004.

### 2026-11-29
- Version set to **1.1.3** (root `pom.xml` + parent references in `src_rewisp`/`src_mcp`; `version.properties` follows via `${project.version}`; current-version headers updated in README, API-REFERENCE, ARCHITEKTUR, REVIEW-PLAN, ROADMAP and `docs/review/RT-root-build-config.md`).
- `list_loaded_projects` (status) now also prints the MCP server version (`**MCP Server Version:** …`), same line as `check_project_dirty`/`project_refresh_build` already do; regression test `ListLoadedProjectsVersionTest` (2 tests).
- **BUG #11 fixed (AP-10.9, REVIEW-PLAN row 10.9):** `UNRESOLVED_TYPES` false positives gone — `AutoImportResolver` now skips self-references (new `selfSimpleName` parameter, used by `add_class`), fields/constants of the target class, and names declared in the body text itself; 4 new `AutoImportResolverTest` cases, live-verified against the 1.1.3 server. BUGS #14/#15/#16 reconciled as fixed after live verification (failed reload keeps the project; reads refresh from disk via AP-10.2; pre-edit analysis uses the rebuilt model via N32).

### 2026-11-28
- AP-4.19 — fixes from the 2026-11-28 live session (BUGS N43–N45, registered and closed in `BUGS.md`, plan row 4.19 in REVIEW-PLAN):
  - **N43:** `add_method`/`add_field`/`replace_method_body` wrote the method but not the import when the simple name was unattributed (RAW project, no classpath) — `maybeAddImport(fqn)` (= onlyIfReferenced) silently dropped it. Now `maybeAddImport(fqn, false)` in `AddMethodRecipe`/`AddFieldRecipe`/`ReplaceMethodBodyRecipe`, matching `AddAnnotationRecipe`/`RewriteSignatureRecipe`. Regression test: `EditAutoImportLiveReproTest` (driver-level, RAW project).
  - **N44:** nested types were reported as `UNRESOLVED_TYPES` although in scope; `TypeLookup.allNamesBySimpleName` now indexes nested types (dot-separated `a.Outer.Inner`), `AutoImportResolver` uses it for lookup and import validation (`TypeLookup.find`), and nested types of the target class count as in scope (no import needed).
  - **N45 (doc-only):** `search_source` stays literal by design (tool schema already said "plain text, not a regex"); API-REFERENCE now states it as well.
  - Verified live against the rebuilt standalone JAR in a sandbox project: import inserted, nested-type body accepted, unknown types still blocked, external `javac` green. Full `build.ps1 test` green (0 failures).
- Phase 10 (improvement suggestions from the same live session, BUGS N46–N53, plan rows 10.1–10.8):
  - **10.1 (N47):** new tool `typecheck_project` (now 38 tools) — full typecheck of the effective state against the build classpath, read-only; `inspect_class`/`inspect_method`/`inspect_field` print a "Checks: parsed (Spoon AST) — not typechecked" hint.
  - **10.2/10.3 (N48/N49):** reads now pick up external file changes without a manual reload (cheap metadata probe, full capture only on change, safe fallback that never ejects the project — bug #14); `search_source`/`get_file_content` show a one-time refresh hint; `check_project_dirty` labels the baseline explicitly (`baselineFiles` vs disk count).
  - **10.4 (N46):** `load_java_project` accepts MSYS/POSIX paths (`/c/...`) natively on Windows.
  - **10.5 (N50):** multi-source-root auto-detection — all `.iml` source folders / `src*` siblings load into one model.
  - **10.6–10.8 (N51–N53):** N51 not applicable (`list_releases` is not a rewisp tool); `check_project_dirty` without `name` defaults to the single loaded project; `search_source` accepts a `queries` array (multiple literal terms, merged).
  - Full `build.ps1 test` green after phase 10: rewisp-core 509, rewisp-mcp 365 tests, 0 failures.


## 1.1.2 (2026-11-18 – 2026-11-23)

### 2026-11-23
- Version set to **1.1.2** (root `pom.xml` + parent references in `src_rewisp`/`src_mcp`; `version.properties` follows via `${project.version}`).
- All Markdown docs translated to English (README + `docs/*`); Javadoc of both modules reviewed, set to English and AI-agent references generalized to "AI agent".
- `build.ps1` created: `.\build.ps1 test` (reactor test run over both modules), `.\build.ps1 -Jar` (fat JAR `src_mcp\target\rewisp-standalone.jar`); checks JDK 21, sets `MAVEN_ARGS` with `settings-central.xml` (Maven Central instead of a corporate mirror, also for resolver child processes). Doc references (README, ARCHITEKTUR, TESTING) switched back to `build.ps1`.
- Doc alignment after the module split: ARCHITEKTUR package overview split across `src_rewisp`/`src_mcp` (`api`/`observability` added, `event` and deleted classes removed), tool count 37, test counts 478/358; `docs/review/*` marked as historical status 2026-10-25; outdated root `target/` deleted.
- Maven build output moved out of the modules: `<directory>` in both module POMs points to `build/<artifactId>` in the repo root — `src_rewisp`/`src_mcp` stay clean without `target/`; fat JAR under `build/rewisp-mcp/rewisp-standalone.jar` (`build.ps1` and docs adjusted).

### 2026-11-18
- Two Maven modules under a parent POM: `src_rewisp` (rewisp-core, backend without MCP SDK) and `src_mcp` (rewisp-mcp, MCP binding). Backend directly usable from Java via `de.jare.rewisp.api.RewispDriver` (see ARCHITEKTUR, section "Module boundary").


## Older history (2026-10-25 and earlier)

### 2026-10-25
- Review of all packages; docs (ARCHITEKTUR, ROADMAP, API-REFERENCE, TESTING, BUGS, README) updated against the code; `CODE-CLEANUP-ANALYSIS.md` marked historical.

- ROADMAP: group 10 booked as implemented; group 11 re-evaluated.

### Version 2.0.0 (mistral_lab)
- ADR-002: one write path, 14 redundant read tools removed, 35 tools.

### Version 1.1.1-REWRITE
- Group 9: 3-layer migration, `BaseJavaTool` removed.

### Version 1.1.0
- Groups 7 and 8 completed.

## Archive — resolved deep-review bugs N54–N108 (fixed 2026-11-30)

Registered from [`docs/review/DR-deep-review-2026-11-30.md`](docs/review/DR-deep-review-2026-11-30.md).
Fix details + regression tests: section "Unreleased" above (2026-11-30). Live-verified against the
running 1.1.3 server in sandbox projects: N54/N55/N56/N57/N59/N60/N61/N67/N70/N77/N102/N105.
Still open (LOW, tracked in [docs/BUGS.md](docs/BUGS.md)): N81–N84, N85–N96, N97–N101, N103, N106, N109–N114.

#### High — security / data loss

| No. | Finding | Reference | Plan |
|-----|---------|-----------|------|
| N54 ✅ | **HIGH** Lombok version string from pom/gradle is unvalidated (`[^<\s]+`): path traversal out of `~/.rewisp/lombok` via `LOMBOK_CACHE_DIR.resolve("lombok-"+v+".jar")` + `Files.copy(REPLACE_EXISTING)` (arbitrary overwrite with downloaded bytes), download-URL path manipulation, delombok dest dir traversable with unguarded `deleteRecursively`, jar then placed on `java -cp` → code execution. Triggered by loading a crafted Lombok project (auto-delombok default ON); no checksum on download | DR:H-01 | — |
| N55 ✅ | **HIGH** delomboked projects: edit write targets resolve into the throwaway temp dir (`entry.projectDir()` = `~/.rewisp/delombok/...`, explicitly allowed by `isInsideProject`) while commit writes `originalProjectDir` — edit tools report success, the change is lost at cleanup (silent data loss; also affects `add_class`/`add_package`/`move_class`/class rename) | DR:H-02 | — |

#### Medium — behavior (correctness / robustness / operability)

| No. | Finding | Reference | Plan |
|-----|---------|-----------|------|
| N56 ✅ | metadata fast-path blind spot also in the AP-10.2 read refresh: a content change preserving size+mtime stays stale forever without hint (`probeDiskChanged` hashes nothing; the `-D` escape hatch exists only for `check_project_dirty`) | DR:M-01 | — |
| N57 ✅ | empty baseline snapshot is discarded on disk refresh → externally added `.java` files after loading a source-less project stay invisible (inconsistent with `baselineMissing` handling in `checkDirty`) | DR:M-02 | — |
| N58 ✅ | mtime-only change (touch) triggers a full capture+hash on every read, result discarded before `setSnapshot` → permanent full scans per read on large projects | DR:M-03 | — |
| N59 ✅ | `check_project_dirty` reports a mere fingerprint mismatch (touch) on own edit files as `CONTENT_CHANGED` — no hash confirm on this reporting path | DR:M-04 | — |
| N60 ✅ | `gradle/libs.versions.toml` missing from `ProjectLayout.GRADLE_CONFIG_FILES` → BuildContext cache not invalidated → stale classpath | DR:M-05 | — |
| N61 ✅ | D2 pre-write compile check bypassable (delomboked projects, broken baseline, >3000 sources, `-Dedit.validate=false`); recipes can emit non-compiling code (empty body → `;`, `abstract` in concrete class, `private` field in interface) | DR:M-06 | — |
| N62 ✅ | `GradleBuildResolver.parseClasspathJars:272` — uncaught `InvalidPathException` escapes to the tool layer | DR:M-07 | — |
| N63 ✅ | network policy not enforced on the Lombok path (offline always falls back to online); Lombok download without SHA-256/signature check | DR:M-08 | — |
| N64 ✅ | `RecipeSupport.matchesClass` simple-name fallback also on resolved, non-matching types → a nested class with the same simple name matches too | DR:M-09 | — |
| N65 ✅ | `rename_symbol scope=class` (non-transaction): `moveFile` without markDirty/updateEntry → the class disappears from snapshot/model until the next full recapture (verified already covered — regression test `RenameClassDirtyTest` only, no code change) | DR:M-10 | — |
| N66 ✅ | `EditManager.removedFiles` is global and cleared only on `hardReset()` → after delete → unload/reload the fingerprint check for that path is skipped (lost update) | DR:M-11 | — |
| N67 ✅ | recipe-driven write path (`EditPipeline.commit`/`writeAll`) without containment check — absolute/`..` keys from a classpath YAML recipe would write outside the project (defense-in-depth) | DR:M-12 | — |
| N68 ✅ | `EditPipeline.commit` without precheck (6 operations): multi-file writes sequential, no up-front validation, no finally-updateEntry → partial write + stale fingerprints | DR:M-13 | — |
| N69 ✅ | URL download / git clone in `load_java_project` without timeout or size limit under the global ProjectLock → a hanging URL freezes all mutating tools | DR:M-14 | — |
| N70 ✅ | `workspace.allowedRoots` allowlist deliberately not applied to http(s) sources → SSRF / execution of the remote project's build scripts (submodules cloned) — RCE by design, only partially documented | DR:M-15 | — |
| N71 ✅ | stdout contract test covers only server start; a third-party `System.out` during tool execution would corrupt the JSON-RPC stream (own code is clean, libs untested) | DR:M-16 | — |

#### Medium — docs / tests / duplication

| No. | Finding | Reference | Plan |
|-----|---------|-----------|------|
| N72 ✅ | `RewriteEdit` construction block duplicated 12× across 9 Operations classes | DR:M-17 | — |
| N73 ✅ | README says "19 tools (9 lifecycle + 10 analysis)" — the code registers 38 (10+10+13+5) | DR:M-18 | — |
| N74 ✅ | API-REFERENCE statistics table sums to 37 (header and lifecycle table correctly say 38 / 10) | DR:M-19 | — |
| N75 ✅ | TESTING.md stale: actual 889 `@Test` in 166 files, 0 `@Disabled`; "11 @Disabled" / "7× assertTrue(true)" no longer true | DR:M-20 | — |
| N76 ✅ | 3 vacuous tests in `OpenRewriteEngineImplTest` (reference non-existent `RenameMethodRecipe`; exception swallowed inside `assertDoesNotThrow`) | DR:M-21 | — |
| N77 ✅ | log injection: client/project-controlled strings with `\n` logged unsanitized (`ToolCallGuard.summarize`/`detail`, `BaseTool.domainError`) → forged DONE lines in mcp-server.log | DR:M-22 | — |

#### Low — hygiene / hardening

| No. | Finding | Reference | Plan |
|-----|---------|-----------|------|
| N78–N80 ✅ | snapshot/watcher: OVERFLOW silently dropped; RuntimeException from `take()` ends the watch loop; unused scheduler | DR:L-01…L-03 | — |
| N102, N104, N105, N107 ✅ | MCP: `arg()` NPE on missing `arguments`; `java.lang.Error` not caught; enum/bool typos swallowed; temp base not cleaned | DR:L-25, L-27, L-28, L-30 | — |
| N108 ✅ | 9 dead private members + the `SnapshotListener` mechanism | DR:L-31 | — |

## Archive — resolved review bugs N1–N53 (all fixed by 2026-11-30)

| No. | Finding | Reference | Plan |
|-----|---------|-----------|------|
| N1 ✅ | `edit_line` never reads buffered transaction contents (snapshot keys relative, query absolute): a second `edit_line` or `edit_line` after `add_method` overwrites the first change | ED:E-01 | AP-1.1 |
| N2 ✅ | Rollback, `begin_transaction`, `reboot_spoon` do not reset the snapshot overlay; the next edit writes rolled-back changes to disk | ED:E-02 | AP-1.2 |
| N3 ✅ | Multi-file edits (`rename_symbol`, `move_class`, `rewrite_signature`) without rollback; a fingerprint error in file n leaves a half-renamed project without a dirty marker | ED:E-03 | AP-1.7 |
| N4 ✅ | `move_class` and class rename overwrite an existing target file without checking; `moveFile` is not transaction-aware (commit re-creates the old file) | ED:E-04, E-05 | AP-1.5, 1.6 |
| N5 ✅ | Deleting and re-creating the same path within one transaction: the deletion wins, the new content is lost | ED:E-08 | AP-1.4 |
| N6 ✅ | Commit does not re-check fingerprints; an external change between buffering and commit gets overwritten. After the first own write, the file is excluded from the fingerprint lock | ED:E-09, E-48 | AP-1.8, 1.9 |
| N7 ✅ | Edit tools run in parallel with `load`/`reload`/`unload`; an edit can overwrite a freshly loaded entry with a stale model or resurrect an unloaded project | ED:E-26, RT:P-13 | AP-1.16 |
| N8 ✅ | `rewrite_signature` without `newParameters` deletes **all** parameters (the tool sends an empty string; the test masks this) | RW:W-01 | AP-4.1 |
| N9 ✅ | Field rename leaves unqualified accesses (`return x;`) untouched → the class no longer compiles | RW:W-02 | AP-4.2 |
| N10 ✅ | `add_annotation` (FQN) and `rewrite_signature` (new types) do not add an import | RW:W-06, W-07 | AP-4.5 |
| N11 ✅ | `isSourceFile` checks substrings on the absolute path: projects under `…\\build…`/`…\\target…` and packages named `build` are missing from the snapshot (affects this project itself: `de/jare/rewisp/build/`). Consequence: empty snapshot, `NO_CHANGES`, „Project is clean“ | SN:S-01, ED:E-06, RD:R-19a | AP-2.1 |
| N12 ✅ | `find_references` only scans method bodies of top-level types (no constructors, initializers, fields, nested); `remove_member` safe mode and `rename_symbol` rely on this | RD:R-11, ED:E-14 | AP-3.7, 3.8 |
| N13 ✅ | `inspect_class/method/field`, `get_type_hierarchy`: `findEntry` before `reloadIfSpoonStale` → the triggering call still answers with the old model | RD:R-01 | AP-3.2 |
| N14 ✅ | `check_project_dirty` never detects `pom.xml` changes (snapshot contains only `.java`); reports „clean“ when the baseline is missing | RD:R-03, SN:S-14 | AP-2.9, 2.10 |
| N15 ✅ | Recipe/parse errors become `NO_CHANGES`: no-op `onError`, `ParseError` not recognized, `diagnostics` read by no tool | RW:W-10, W-11 | AP-4.8 |
| N16 ✅ | The stale set is global instead of per project: reloading A marks B as in sync | RD:R-09, RW:W-15 | AP-3.1 |
| N17 ✅ | `WorkspaceWatcher`: event paths checked against the project root instead of the watched directory; `OVERFLOW` → NPE silently ends the loop; a deleted directory ends the whole watcher; busy-spin in the “debounce”; no tests | SN:S-02–S-08, S-39 | AP-2.2–2.7 |
| N18 ✅ | **FIXED** — log line goes to `System.err`; smoke test `ServerStdoutContractTest.firstStdoutLine_isJsonRpcInitializeResponse` (green 2026-11-23) starts the real server and asserts the first stdout line is valid JSON-RPC | RT:P-01 | AP-0.5 |
| N19 ✅ | `-D` properties are overwritten by YAML (sandbox `workspace.allowedRoots` via command line ineffective; default empty = everything allowed) | RT:P-03, C-04 | AP-5.3, 5.2 |
| N20 ✅ | **FIXED 2026-10-26** — `EofSignalingInputStream`; test `ServerStdoutContractTest.serverExits_whenStdinIsClosed` | RT:P-02 | AP-5.4 |
| N21 ✅ | Delombok: output is read until EOF before `waitFor(timeout)` runs — the timeout never fires; a hung `mvn` blocks `load_java_project` forever | RT:P-18 | AP-5.7 |
| N22 ✅ | ZIP/archive projects with a Maven layout are loaded as RAW (without pom) (`findSingleRoot` only checks depth 3) | RT:P-04 | AP-5.1 |
| N23 ✅ | `LombokDetector`: `@Value`/`@Log`/`@With` without an import check → Spring projects count as Lombok projects (download, delombok); for delombok Maven projects the dependency classpath is missing (no pom in the delombok directory) | RT:P-24, P-15 | AP-5.11, 5.10 |
| N24 ✅ | `pom.xml` compiles for Java 21, the README promises Java 17+; `rewrite-java-17` does not parse Java 21 syntax | RT:C-01 | AP-0.2 |
| N25 ✅ | Source files in ISO-8859-1/Cp1252 → `MalformedInputException`; the file is silently missing from the snapshot or gets re-encoded as UTF-8 | ED:E-07, SN:S-13 | AP-1.15 |
| N26 ✅ | `unload_java_project` does not resolve aliases; `reload expired=true` makes a read-only project editable again | RD:R-07, R-08 | AP-3.14, 3.15 |
| N27 ✅ | **Gradle support effectively dead:** the task allowlist rejects `compileClasspath` (value of `--configuration`) → `GOAL_NOT_ALLOWED` on every resolve; the edit tools swallow the exception; the tests accept any error. In addition, the Gradle “classpath” consists of Maven coordinates instead of jar paths | BT:B-01, B-02, T-05 | AP-5.21, 5.22 |
| N28 ✅ | Build processes: Gradle reads output until EOF before `waitFor(timeout)` (timeout never fires); under Windows `destroyForcibly` only kills `cmd.exe`, the build JVM remains as a zombie | BT:B-04, B-05 | AP-5.23 |
| N29 ✅ | The Maven resolver writes `.effective-pom.xml`/`.maven-classpath.txt` into the project root and is not synchronized: parallel calls → silently empty classpath in the cache; multi-module delivers only one module, language level hardcoded to `17` | BT:B-06, B-07 | AP-5.24, 5.25 |
| N30 ✅ | **Observed 2026-10-25 (test run, once):** `EditManager.writeFile` sporadically throws `AccessDeniedException` on Windows during `Files.move(.mcp-tmp → target, ATOMIC_MOVE)` (`EditLineToolTest.trailingNewlineInNewContentStripped` under parallel load; green again on repeat). Suspected cause: target file briefly opened by another thread/scanner; no retry, temp file may be left behind | Test run | **Fixed 2026-10-25** via retry with backoff (`EditManager.moveReplacing`, 6 attempts); occurred in two different tests, effectiveness only provable through repeated runs |
| N32 ✅ | **FIXED 2026-10-26:** Spoon now reads only from Rewrite. `ProjectManager.ensureSpoonModel` rebuilds the model from snapshot + dirty files + transaction overlay (VirtualFile) as soon as the rewrite state has changed; called from `findEntry` of all read and edit tools. Limitations: delomboked projects keep the on-disk model; generated source directories are still read from disk; full rebuild per change (performance: AP open) | Test `spoonSeesTransactionOverlay_andRollbackRestoresIt`, `moveClassThenEditInTransaction_commitsConsistently` | done |
| N31 ✅ | **Found and fixed 2026-10-25 (during AP-1.7):** fingerprint, dirty and edited keys existed in short-name (RENTEN~1) or long-name form depending on the location; the tools write via PathUtils.resolveReal (long name). The lookup returned null and **the fingerprint check against external changes was silently skipped**. Fix: PathUtils.canonical for keys and lookups (`buildFingerprints`, `validateFingerprint` in both base classes, DirtyChecker, ProjectEntry.isFileDirty/isFileEdited, EditManager.writeFile) | Test MultiFileWriteTest | done |
| N33 ✅ | **Review finding, fixed 2026-10-25:** `IgnoreRules` ignored the packages `build`/`target`/`out` when the project root itself lies in the source tree (`…/src/main/java`) | independent review H1 | done (test `rootInsideSourceTree_packageNamedBuildIsSource`) |
| N34 ✅ | **Review findings, fixed 2026-10-25:** rollback did not restore buffered deletions/moves in the snapshot (M1); `moveFile` to a target marked for deletion lost the content (M2); self-deleted/moved paths later failed on a stale fingerprint (M3); the pending overlay contained files of other projects (M5); the target directory was missing at commit after `moveFile` (N1) | independent review | done (tests in `TransactionTest`, `TransactionRollbackSnapshotTest`) |
| N35 ✅ | **Fixed 2026-11-18** (restore resets the original mtime, `TransactionCommitRestoreTest`; before:** after a failed commit, the restore recovered files via `writeString` (new mtime) → fingerprint stale, the next edit reports „modified since project load“ | Review M4 | AP-1.x (re-set the fingerprint after restore) |
| N36 ✅ | **Fixed 2026-11-18** (`isFileEdited` deleted; `editedFiles` stays: `check_project_dirty` reads it for its own changes, it is not dead code; before:** `ProjectEntry.isFileEdited`/`editedFiles` are no longer read anywhere after AP-1.9 → dead code | Review N2 | AP-6.x |
| N37 ✅ | **Fixed 2026-11-18** (`target`/`build` were already fully excluded, `buildFingerprints` uses `IgnoreRules`, `checkDirtyFullScan` removed, comparison now case-insensitive; before:** `IgnoreRules` ignores Maven `target/generated-sources` and Gradle `build/generated`, which Spoon can see as source roots; the comparison is case-sensitive; `buildFingerprints`/`DirtyChecker.checkDirtyFullScan` do not use `IgnoreRules` yet (after `mvn compile`, `check_project_dirty` then reports `target/**.java` as new) | Review N3 | AP-2.1 remainder |
| N38 ✅ | **Fixed 2026-11-18** (`CheckProjectDirtyTool` now counts only `editedFiles`; tests `CheckProjectDirtyAfterTransactionTest`; before:** `check_project_dirty` reported "Edited through rewisp since load: 7 file(s)" after `move_class` when 5 files had been written. Cause: `markDirty` after `move_class`/`add_package` marks every source file dirty, and the display also counted `dirtyFiles`; the check result ("No external changes") was correct, only the number was misleading. Found in the tictactoe roundtrip. |
| N38 ✅ | **FIXED 2026-10-26:** the watcher did not register new directories, terminated on every exception and discarded events within the debounce window. Now: new directories are registered and reported afterwards, errors per event are logged, debounce coalesces instead of discarding | `WorkspaceWatcherTest` (6), `ChangeTrackerTest` (9) | done. Open: directories end up as “dirty” in `sourceDirty` (noise) |
| N39 ✅ | **FIXED 2026-10-26:** the OpenRewrite engine passed jar paths to JavaParser.Builder.classpath(String...), which expects runtime artifact names — every project with a non-empty classpath ended in IllegalArgumentException: Unable to find runtime dependencies beginning with ...; moreover, only the first module was considered. Now classpath(Collection<Path>) over the union of all modules, missing entries are skipped | OpenRewriteEngineDiagnosticsTest (foreign jar type is attributed) | AP-4.9 done |
| N40 ✅ | **FIXED 2026-11-20 (found in the live test after the driver refactoring):** `add_class` rejects a body containing a field like `public static final char[] ALL = {...}` with `UNRESOLVED_TYPES`: the `AutoImportResolver` treats the uppercase field name `ALL` as a type. This already existed before the refactoring (same logic in `AddClassTool`), not a regression. Fix: `AutoImportResolver.isDeclaredVariableName` skips identifiers after a type that are followed by `=`, `;` or `,` | `DefaultRewispDriverTest.addClassAcceptsAnUppercaseFieldName` | done |
| N41 ✅ | **FIXED 2026-11-20 (found in the live test):** `remove_annotation` leaves a blank line with indentation at the annotation's position (whitespace only, compiles, but untidy). Fix: `RemoveAnnotationRecipe` resets the prefix of the next element or passes it on to the remaining first annotation | `DefaultRewispDriverTest.removeAnnotationLeavesNoWhitespaceLine` | done |
| N42 ✅ | **FIXED 2026-11-20 (found in the tictactoe live test):** `find_references` shows the owner as `?` for occurrences in the type header (`class A implements Stone`, `extends`, annotations on the type) (`ReferenceFinder.ownerOf` finds no enclosing member). Fix: `ownerOf` remembers the first enclosing type while ascending and reports `declaration of A`; `?` only if no type is found either | `DefaultRewispDriverTest.referenceInTheTypeHeaderNamesTheDeclaringType` | done |
| N43 ✅ | **FIXED 2026-11-28** (reproduced on current main with driver-level red test `EditAutoImportLiveReproTest.n43_addMethodInsertsImportForCrossPackageType`): `AddMethodRecipe`/`AddFieldRecipe`/`ReplaceMethodBodyRecipe` called `maybeAddImport(fqn)` (= onlyIfReferenced), which silently drops the import when the simple name is unattributed (RAW project without classpath) — the method was written without `import model.Loop;`. Fix: `maybeAddImport(fqn, false)` as in `AddAnnotationRecipe`/`RewriteSignatureRecipe` | ED:E-19, BUGS:#11 | AP-4.19 |
| N44 ✅ | **FIXED 2026-11-28** (red-first `AutoImportResolverTest` 3 new cases + `EditAutoImportLiveReproTest`): `TypeLookup.allNamesBySimpleName` indexes nested types too (FQN dot-separated, `a.Outer.Inner`), `AutoImportResolver.findInProject` uses it, `isValidImport` validates via `TypeLookup.find` (accepts `a.Outer.Inner`), and nested types of the target class (or its enclosing types) count as in scope — no import, no `UNRESOLVED_TYPES` | ED:E-19, BUGS:#11 | AP-4.19 |
| N45 ✅ | `search_source` matches literally, not as regex — alternations like `TODO\|FIXME` silently return "No results". **Decided 2026-11-28: behavior stays literal** (already stated in the tool schema, `SearchSourceTool`: "plain text, not a regex"); only the API-REFERENCE was missing the note — fixed there | RD:R-17 | doc-only, done |
| N46 ✅ | **FIXED 2026-11-28 (AP-10.4):** `ProjectLoader.resolveSource` maps MSYS/POSIX drive paths (`/c/...`) to `C:\...` on Windows (`toWindowsDrivePath`); Windows paths and `file:` URIs unchanged. Tests: `ProjectLoaderPathTest` (red-first) | RT:P-04 | AP-10.4 |
| N47 ✅ | **FIXED 2026-11-28 (AP-10.1):** new tool `typecheck_project` — full Spoon build of the effective Rewrite state against the build classpath (same check the edit tools run pre-write), read-only, reports all problems with file/line/symbol; RAW/no-classpath → parse-only with `typechecked=false` + explanatory note. `inspect_class`/`inspect_method`/`inspect_field` now carry a "Checks: parsed (Spoon AST) — not typechecked" hint. Tests: `TypecheckProjectTest` (3 cases) | RD:R-01, ED layer | AP-10.1 |
| N48 ✅ | **FIXED 2026-11-28 (AP-10.2):** `ProjectManager.effectiveSnapshot` now runs `RewriteStateService.refreshSnapshotFromDiskIfChanged` before every read — cheap probe (path/size/mtime walk, no hashing), full capture only on real changes; the fresh snapshot is adopted into the state. Never throws: on error the old snapshot stays (bug #14 respected). `search_source`/`get_file_content` append a one-time "Snapshot refreshed from disk: N file(s) changed externally" hint (or a ⚠️ on refresh failure). Tests: `SnapshotFreshnessTest` (red-first: external edit + external new file visible in `search_source` without reload) | BUGS:#15, SN:S-02 | AP-10.2 |
| N49 ✅ | **FIXED 2026-11-28 (AP-10.3):** the comparison already ran against the load/reload snapshot; the report now carries `baselineFiles` and the tool prints an explicit "Baseline: snapshot `<id>` with N file(s); disk now has M file(s)" line, so a drift (340→341) is visible instead of a bare "No external changes". New external files were and are listed as `New`. Test: `SnapshotFreshnessTest.n49_newExternalFileIsReportedAsAddedAgainstLoadBaseline` | SN:S-14, RD:R-03 | AP-10.3 |
| N50 ✅ | **FIXED 2026-11-28 (AP-10.5):** `ProjectBuildHelpers.findSourceDirs` — for non-Maven/Gradle projects all source roots are used: `<sourceFolder>` entries of root-level `.iml` files when present, otherwise every direct child named `src`/`src_*` containing `.java` within depth 3 (test roots and ignored dirs excluded); fallback unchanged. Tests: `MultiSourceRootTest` (red-first: .iml roots and src* siblings all in the model, plain-src regression) | RT:P-04, BT:B-12 | AP-10.5 |
| N51 ✅ | **CLOSED 2026-11-28 — not a rewisp tool:** `list_releases` does not exist in this server (38 tools, see API-REFERENCE); in the live session it came from the GitHub MCP connector, so the raw gateway error belongs there, not here | — | not applicable |
| N52 ✅ | **FIXED 2026-11-28 (AP-10.7):** `check_project_dirty` — `name` is now optional; with exactly one loaded project it defaults to it, with several the call fails listing the names. Test: `QuickWin1128Test` | — | AP-10.7 |
| N53 ✅ | **FIXED 2026-11-28 (AP-10.8):** `search_source` accepts an optional `queries` array — several plain-text terms in one call, merged results (literal, never regex), replacing the N45 workaround "search separately and merge". `query` still works alone; one of both is required. Tests: `QuickWin1128Test` + `SearchSourceToolTest` | RD:R-17 | AP-10.8 |

## Archive — resolved live-test bugs #11/#14/#15/#16 (fixed by 2026-11-29)

## Bug #14 — Failed `reload_java_project` ejects the project from the manager

**Status:** ✅ FIXED 2026-11-29 (live-verified on 1.1.3) · **Priority:** High · **Found:** 2026-10-03, live test

**Observation:** A `reload_java_project` that fails on unparseable source code
removes the project completely from the manager. The second
call reports „No project found with name or alias '...'“. All loaded
project data (model, fingerprints, dirty tracking, snapshot) is gone.

**Cause:** `ProjectManager.load()` removes the old entry at the very beginning
(`entries.remove(name)`), **before** parsing. If parsing fails with
`ProjectLoadException`, the old entry is already deleted and is not restored.

**Reproduction:**
1. Load the project
2. Modify a source file so that it is semantically broken
   (e.g. remove an import, the simple name remains)
3. `reload_java_project` → „Reload failed: Failed to parse project: ...“
4. `reload_java_project` again → „No project found“

**Fix idea:** Replace the old entry only after a successful load
(remove only immediately before registering the new entry), or restore the
old entry on `ProjectLoadException`.

**Regression test:** When fixing, add a test that triggers a failed
reload and then runs `find()`/edit on the project.

✅ **FIXED 2026-11-29:** `ProjectManager.loadLocked` keeps the old entry until the new one is
fully built (`registry.removeByName` only after `buildModel()`); on failure
`discardFailedLoad` preserves the old entry and only cleans up directories it does
not use. Regression test: `ProjectManagerFailedLoadTest.failedLoadWithSameName_keepsPreviouslyLoadedProject`.
Live-verified 2026-11-29 (server 1.1.3): reload with a broken source file keeps the
project loaded and readable (`list_loaded_projects`, `get_file_content`, `inspect_class`).

---

## Bug #15 — Read-after-write staleness: `get_file_content` returns the old snapshot

**Status:** ✅ FIXED 2026-11-29 (live-verified on 1.1.3, AP-10.2/10.3) · **Priority:** High · **Found:** 2026-10-03, live test

**Observation:** After a successful `add_method`,
`get_file_content` still returns the content **before** the edit. In the live test,
the newly inserted method and the added import were missing from the output,
even though both were on disk.

**Cause:** The REWRITE-layer snapshot (`ProjectState.snapshot()`) is not
updated during the edit itself — `refreshSnapshotForEdit()` only runs
**before** the next edit (narrow/broad scope) or on reload.
But read tools like `get_file_content` read exactly this snapshot.

**Consequence:** An agent that checks the file content after an edit
sees a wrong (old) state — even though the dirty-warning header points to staleness,
the content shown is misleading.

**Fix idea:** After a successful edit, update the snapshot for the affected
file (the new contents are available in the EditManager), or have
`get_file_content` read the current files from disk when the state is dirty.

✅ **FIXED 2026-11-29 via AP-10.2/10.3 (N48/N49):** every read goes through
`ProjectManager.effectiveSnapshot`, which probes the disk (metadata only) and adopts
a fresh snapshot on change — so after an edit writes to disk, `get_file_content`
returns the new content immediately (with a one-time "Snapshot refreshed from disk"
hint). Live-verified 2026-11-29 (server 1.1.3): `edit_line` → `get_file_content`
shows the new line at once.

---

## Bug #16 — Stale Spoon model trap in the pre-edit analysis (candidate)

**Status:** ✅ FIXED 2026-11-29 (live-verified on 1.1.3, N32 + AP-10.2) · **Priority:** High ·
**Found:** 2026-10-03, live test

**Observation:** `add_method` suppressed an actually needed import
and wrote a non-compiling file because `AutoImportResolver` reads the
import scope from the **Spoon model** — and `edit_line` does not update
the Spoon model. The model still had the state from `load`
(including an import line that had since been removed).

**Cause:** The pre-edit analysis (phase 1: Spoon, read-only) and the
edit pipeline (phase 2: OpenRewrite via snapshots) have different
freshness. `refreshSnapshotForEdit()` only refreshes the REWRITE snapshots,
not the Spoon model. The dirty warning tells the agent to reload — if that
does not happen, the analysis works with wrong data.

**Connection:** Exactly the gap for which the old stale map between
REWRITE and SPOON could be reintroduced (analyses against individual
files only check that one file; broad analyses still need a rebuild).

**Fix idea (alternative):** In `BaseEditTool`, before phase 1, check whether the
target file is dirty; if so, derive the import scope directly from the current
file content (disk/EditManager buffer) instead of from the Spoon model.

**Workaround until then:** After text edits (`edit_line`) and before the next
structured analysis, call `reload_java_project`.

✅ **FIXED 2026-11-29 via N32 + AP-10.2:** the Spoon model is rebuilt from the effective
state (snapshot + dirty files + transaction overlay, which since AP-10.2 also picks
up external disk changes) whenever the Rewrite state changed, so the pre-edit
analysis sees the current import scope. Live-verified 2026-11-29 (server 1.1.3):
after `edit_line` removed `import java.util.ArrayList;`, `add_method` correctly
reported `UNRESOLVED_TYPES [ArrayList]` instead of silently suppressing the import,
and re-added it via the `imports` parameter.

---

## Bug #11 — `UNRESOLVED_TYPES` false positives (documentation candidate)

**Status:** ✅ FIXED 2026-11-29 (AP-10.9, live-verified on 1.1.3) · **Priority:** Medium ·
**Found:** 2026-10-03, Battleship dogfooding

**Observation:** `AutoImportResolver` only knows a type index, no
field/constant scope. Falsely reported as „unresolved“:

- Self-references in the `add_class` body (`Battleship::new`, constructor name)
- Constants as array sizes (`new JLabel[GRID][GRID]`)
- Self-declared constants in the body (`private static final int GRID = 8;`)
- Field constants in method bodies (even when created via `add_field`
  and present in the model after a reload)

**Decision needed:** Costly fix (scope analysis in
`extractTypeNames`) or document as a known limitation in ARCHITEKTUR.md
including workarounds (constants via `add_field` after reload,
literals instead of constants in bodies, no self-reference in the `add_class` body).

✅ **FIXED 2026-11-29 (AP-10.9):** `AutoImportResolver.resolve` gained a `selfSimpleName`
parameter (used by `add_class`, where the target class does not exist yet) so
self-references (`new Grid()`, `Grid.create()`) are no unresolved types; additionally,
names declared in the body text itself (`int SIZE = 8;`) and fields/constants of the
target class (incl. superclasses) are recognized as member accesses and skipped.
Regression tests: `AutoImportResolverTest` n11_* (4 cases, red-first). Live-verified
2026-11-29 (server 1.1.3): the former repro body (`new int[SIZE]`, `new Grid()`) now
resolves without `UNRESOLVED_TYPES`.

## Archive — resolved live bugs 2026-12-06 (6 reports from docs/bugs/, all fixed same day)

Reports lived in `docs/bugs/` from `cee0e59` until resolved; the folder is intentionally
left empty — new reports go there again, resolved ones are archived here.

- `load-java-project-ignores-build-helper-source-roots.md` (HIGH) → fixed `e1a6cf8`: custom `<sourceDirectory>` + build-helper `add-source` roots parsed per module pom and added to `mavenSourceDirs` + `MavenLauncher` input resources. Test: `MavenSourceDirsTest` (5).
- `yaml-stock-openrewrite-recipes-silently-noop.md` (HIGH) → fixed `42f7a3c`: unresolvable `recipeList`/`preconditions` names are extracted from the YAML and fail hard with `INVALID_PARAMS` (OpenRewrite silently dropped them; `org.openrewrite.java.ChangeLiteral` is only a visitor since OR 8.90.x). Test: `TransformProjectToolTest`.
- `transform-project-zero-changes-without-diagnosis.md` (LOW) → fixed `42f7a3c`: NO_CHANGES now reports recipe name, recipeList size, parameters and scope extent.
- `recipe-scope-param-is-mode-string-silent-no-match.md` (MEDIUM) → fixed `42f7a3c`: `scope` required hard for `remove-member`/`rename-symbol`, documented in `list_recipes` output.
- `replace-method-body-loses-comment-formatting.md` (MEDIUM) → fixed `18aeabf`: comment prefixes re-indented to the body indentation after the JavaTemplate substitution (`fixBodyCommentIndentation`).
- `remove-add-member-moves-declaration-drops-javadoc.md` (MEDIUM) → fixed `f5d0cc9` (+ regression fix `ea3a89b`): leading comments of a removed member transfer to the next statement; `add-field` got optional `index` parameter for positional insert.


## Archive — resolved live bugs 2026-12-06 (2nd batch, reports from docs/bugs/)

- `edit-validator-ignores-external-source-roots.md` (HIGH) → fixed `34af0e1`: validation launcher now gets all input dirs not covered by snapshot files (external build-helper roots) as real input resources.
- `replace-method-body-param-is-newBody-not-body.md` (HIGH) → fixed `0aac504`: `ReplaceMethodBodyRecipe.validate()` requires `newBody`; external YAML recipes are `validateAll()`-checked → `INVALID_PARAMS` instead of a silently emptied body.

## Archive — resolved live bugs 2026-12-06 (3rd batch, reports from docs/bugs/)

- `replace-method-body-does-not-match-anonymous-inner-classes.md` (MEDIUM) → fixed `3cfe716`: anonymous inner class methods (`new X() { ... }`) now match via `J.NewClass`-aware pattern matching and `Outer$N` className.
- `transaction-survives-project-reload.md` (LOW) → fixed `544de31`: `reload_java_project` rolls back an open transaction (reported in `ReloadResult`), so the next `begin_transaction` no longer fails with DOMAIN_ERROR.

## Archive — resolved live bugs 2026-12-06 (4th batch, report from docs/bugs/)

- `replace-method-body-deleted-package-private-getters.md` (HIGH) → fixed `537df60`: `className` now also constrains `pattern` mode in `ReplaceMethodBodyRecipe`/`RemoveMemberRecipe` (no more wildcard hits on same-named members in other classes); template substitution verifies the method declaration survives, so a body replace can never delete the method.

## Archive — resolved findings 2026-12-10 (4 reports from docs/bugs/)

- `2026-12-10-edit-line-snapshot-lookup-absolute-vs-relative-keys.md` → fixed `14b7ccd`: canonicalized, root-aware snapshot keys (absolute and relative paths both match).
- `2026-12-10-edit-line-stale-line-numbers.md` → fixed `14b7ccd` (+ `dd2c49d`): fail-closed on stale snapshot with current fingerprint; fresh read from disk when expectedFingerprint matches.
- `2026-12-10-remove-member-scope-defaults-to-method.md` → fixed `e060e43`: scope auto-detected from the Spoon model; MEMBER_NOT_FOUND hints at the other member kind.
- `2026-12-10-test-classes-not-loaded.md` → fixed `8cbd6d6`: `includeTests=true` on load adds test source roots (Maven testSourceDirectory/add-test-source, wjj `test/`, Gradle/RAW), remembered across reloads.
