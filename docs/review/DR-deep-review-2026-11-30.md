# DR — Deep code review 2026-11-30 (rewisp @ bbd9d50)

Read-only deep review of the whole codebase (src_rewisp main 125 files / 19,532 lines, src_mcp main 42 files / 5,751 lines; tests 166 files / 889 `@Test`). Method: five parallel layer reviews (edit/transaction, snapshot/dirty, rewrite/build/lombok/analysis/util, MCP server layer, cross-cutting), each finding disproof-checked against callers, guards and tests; the two HIGH findings were additionally re-verified manually at code level. Findings are registered in [BUGS.md](../BUGS.md) as N54–N114, sorted by severity. IDs here: `DR:H-*` (high), `DR:M-*` (medium), `DR:L-*` (low).

Severity: **HIGH** = data loss / wrong results / security / crash · **MEDIUM** = fragility, misleading behavior, perf · **LOW** = hygiene/hardening.

---

## HIGH

### DR:H-01 (BUGS N54) — Lombok version string: path traversal, arbitrary file write, URL manipulation, code execution via crafted project
- `lombok/LombokDetector.java:46-50` — `MAVEN_COORD` captures `<version>` as `([^<\s]+)` (e.g. `1.18.46/../../../../evil`); Gradle `GRADLE_DEP` (:60-63) only requires a leading digit.
- `LombokDetector.normalizeVersion` (:173-180) — trims and strips a leading `v` only; **no character/path validation**.
- `LombokDelomboker.effectiveLombokVersion` (:636-645) — `parseVersion` reads leading digits per `.`-segment, so `1.18.46/../../x` → `[1,18,46]` ≥ minimum and the string is passed through **unchanged** (verified).
- `LombokDelomboker.resolveLombokJar:501` — `LOMBOK_CACHE_DIR.resolve("lombok-" + v + ".jar")`: `../` segments escape `~/.rewisp/lombok` arbitrarily far.
- `:527` — `String.format(MAVEN_CENTRAL_LOMBOK_URL, v, v)` (`https://repo1.maven.org/maven2/org/projectlombok/lombok/%s/lombok-%s.jar`) — URL path manipulable via `../` (host stays repo1.maven.org).
- `:530` — `Files.copy(in, cached, REPLACE_EXISTING)` — writes the downloaded bytes to the traversed path (arbitrary overwrite).
- `:137-139` — delombok output dir `DELOMBOK_CACHE_DIR.resolve(fileName + "_" + version + "_" + ts)`; the "no .java files" branch calls `deleteRecursively(dest)` **without** a `startsWith(DELOMBOK_CACHE_DIR)` guard (unlike `cleanup()` ~:660) → arbitrary directory deletion.
- The resolved jar path is then put on the `java -cp` command line (`runDelombok` ~:560) → code execution with the cached jar.
- Reachable by loading a project whose pom/gradle declares a malicious lombok version (auto-delombok is default ON). No checksum/signature verification on download (TLS only). Tests cover only `v1.18.46`/whitespace (`LombokDetectorTest:101-106`).
- Fix direction: harden `normalizeVersion` to `^[0-9]+(\.[0-9]+){0,3}([-.][A-Za-z0-9]+)*$`; guard `cached`/`dest` with `startsWith(cacheDir)`; download to temp file + verify SHA-256 against Maven Central `.sha256` + atomic move; same guard for `deleteRecursively(dest)`.

### DR:H-02 (BUGS N55) — Delomboked projects: edit write targets point into the throwaway temp dir `~/.rewisp/delombok`, not the real project
- `ProjectManager.loadLocked:187-225` — `sourceToAnalyze = delombokedDir` (temp under `~/.rewisp/delombok`), and the `ProjectEntry` is built with it; but `EditPipeline.commit:154` writes to `entry.originalProjectDir()`.
- `api/EditLineOperations.resolveFile:138` — tries `entry.projectDir()` (the temp dir) **first**; `EditSupport.isInsideProject` (:52-66) explicitly allows `projectDir`, so containment does not fire. Fingerprint lookup has no entry under temp paths → check is a no-op; the overlay filters temp paths out → the edit is invisible and lost at cleanup.
- Also affected: `AddClassOperations` (`resolveSourceRoot`:106), `AddPackageOperations`:54, `MoveClassOperations`:82/147 (moveFile moves only the temp file while commit writes the real project → renamed class in old file name).
- Consequence: with auto-delombok (default), every edit tool reports success with a temp path; the change is not present in the real project → silent data loss / inconsistent state. No tests for edit tools on delomboked projects; N32 documents only the model limitation.
- Fix direction: resolve all edit targets against `originalProjectDir` (map model positions back), or reject edits on delomboked projects explicitly (veto instead of `editable=true` + success message).

---

## MEDIUM — behavior (correctness / robustness / operability)

### DR:M-01 (N56) — Metadata fast-path blind spot also applies to the read-refresh path (AP-10.2)
`SnapshotService.probeDiskChanged` (:210-247) compares only file count, `size`, `lastModifiedMillis`; `RewriteStateService.refreshSnapshotFromDiskIfChanged` (:143-145) therefore never re-hashes when size+mtime are preserved (e.g. `touch -r`, restore, same-millisecond writes on NTFS via `toMillis()` truncation) — reads (`search_source`, `get_file_content`) and the Spoon rebuild can serve stale content indefinitely, without any hint. The escape hatch `-Drewisp.dirty.metadataFastPath=false` exists only for `check_project_dirty`, not for the read refresh. Documented (ADR-004) but not handled. Fix: racy-window (`RACY_WINDOW_MILLIS` analog) in `probeDiskChanged`; set refresh hint also on probe-hit + hash-equal.

### DR:M-02 (N57) — Empty baseline snapshot is discarded on disk refresh
`DirtyChecker.checkDirtyAgainstSnapshot` (:54-56) returns 0/empty for an empty baseline ("unknown, not clean"), so `refreshSnapshotFromDiskIfChanged` (:149-151) treats it as `changed==0` and **discards** the fresh snapshot — externally added `.java` files after loading a project without sources stay invisible forever, without error or hint. Inconsistent with `checkDirty`, which reports `baselineMissing` → "unknown, call reload". Fix: adopt the fresh snapshot (or report unknown) when the baseline is empty.

### DR:M-03 (N58) — mtime-only change (touch) triggers a full capture+hash on every read, result discarded
`refreshSnapshotFromDiskIfChanged` (:143-155): probe fires → full `captureStable` → hash-diff `changed==0` → early return **before** `state.setSnapshot`/`lastRefresh` → stored snapshot keeps the old mtime → probe fires again on the next read. A once-touched file causes permanent full scans per read on large projects. Fix: always adopt on probe-hit (even `changed==0`) or at least update the stored metadata.

### DR:M-04 (N59) — `check_project_dirty` reports fingerprint mismatch on own edit files as CONTENT_CHANGED without hash confirm
`ProjectOperations.addExternalChangesToOwnFiles` (:190-224, esp. :216) compares only mtime+size for `editedFiles`/`dirtyFiles`; a mere `touch` of an own file is reported as a content change. The write lock has the hash confirm (AP-8.5, `FingerprintValidator` 4-arg), this reporting path does not. Fix: reuse the `baselineContentHash` lookup as confirm.

### DR:M-05 (N60) — `gradle/libs.versions.toml` does not invalidate the BuildContext cache → stale classpath
`util/ProjectLayout.java:31-35` — `GRADLE_CONFIG_FILES` lacks `gradle/libs.versions.toml`; `GradleBuildResolver:43-45` includes it only in the resolver fingerprint. `BuildFileHasher`/`isBuildConfigFile` use the ProjectLayout list, so editing the version catalog changes neither the hash nor the dirty flag; `BuildContextService.ensureLocked` keeps serving old jar paths. Fix: add the toml to `ProjectLayout.GRADLE_CONFIG_FILES`.

### DR:M-06 (N61) — D2 pre-write compile check has holes; some recipes can emit non-compiling code
`ReplaceMethodBodyRecipe:124-126` — empty `newBody` → `";"` → `void m();` (missing body); `AddMethodRecipe:215-218` — `abstract` modifier in a concrete class; `AddFieldRecipe` — `private` field in an interface. All edit operations go through `RewriteEdit` with `checkCompiles=true` and `EditPipeline.rejectIfNotCompiling` catches these via Spoon — but `SpoonModelService.validateEdit` (:262-267) skips the check for delomboked projects, broken baseline, >3000 sources (`edit.validate.maxSources`) and `-Dedit.validate=false`. Fix: map empty body to `{}` / reject `abstract` in concrete class / reject field modifiers in interfaces early.

### DR:M-07 (N62) — `GradleBuildResolver.parseClasspathJars` — uncaught `InvalidPathException`
`build/GradleBuildResolver.java:272` — `Files.isRegularFile(Path.of(trimmed))` without try/catch; a marker line that is not a valid path (project-controlled characters) throws a RuntimeException out of `resolve()`; `BuildContextService` only catches `BuildResolutionException`. Contrast: `OpenRewriteEngineImpl.classpathOf` and `LombokDelomboker.existingEntries` do catch it. Fix: wrap `Path.of` and skip the line.

### DR:M-08 (N63) — Network policy not enforced on the Lombok path; download without integrity check
`LombokDelomboker:287` (`runMavenBuildClasspath(projectDir, false)`) and `:372` — offline always falls back to online, regardless of `ResolveOptions.networkAccess()` (honored only by the Maven/Gradle resolvers). `resolveLombokJar` (:527-530) downloads from Maven Central whenever the cache misses, without SHA-256/signature. Note: running `mvn`/`gradlew` in the project dir inherently executes project build scripts (`.mvn/maven.config`, `build.gradle`, `gradle-wrapper.properties` `distributionUrl`) — documented risk, not technically enforced beyond `--offline`. Fix: honor the network policy; verify checksum.

### DR:M-09 (N64) — `RecipeSupport.matchesClass` — simple-name fallback also on resolved, non-matching types
`rewrite/recipes/RecipeSupport.java:114-122` — with an attributed type of another package it still matches by simple name; inside the target file a nested class with the same simple name also matches → member lands in both classes. `matchesClassStrict` (:128-136) does it right (used by rename/rewrite_signature). Fix: strict return when `c.getType() != null`.

### DR:M-10 (N65) — `rename_symbol scope=class` (non-transaction): new file not marked dirty → class vanishes from snapshot/model
`api/RenameOperations.java:140-149` — after `pipeline.commit` follows `editManager.moveFile(oldFile, newFile)` without `updateEntry`/`markDirty`; the narrow `effectiveSnapshot` path refreshes only dirty files: old file no longer exists on disk → removed from snapshot; new file never added → model rebuild lacks the class until a full recapture. Transaction path is correct. Fix: after `moveFile`, mark new file dirty/edited, set fingerprint, remove old file.

### DR:M-11 (N66) — `EditManager.removedFiles` is global and only cleared on `hardReset()` — fingerprint check skipped after unload/reload
`EditManager.java:81` (`removedFiles`), cleared only in `hardReset()` (:337); `ProjectCleanupHelper.cleanupBackup` (:109-113) only resets backups. Sequence delete → unload/reload → edit same path: `writeFileTimed` :149 `if (!isRemovedByEdit(file))` skips validation although the fresh entry has fingerprints → external change since load is silently overwritten (lost update); also affects another project loaded later at the same path. Fix: clear per-project removed files on unload/reload.

### DR:M-12 (N67) — Recipe-driven write path without containment check (defense-in-depth gap)
`EditPipeline.commit:154` / `writeAll` (:222-240) do not call `isInsideProject`; `PathUtils.resolveReal` passes absolute keys through and only normalizes `..`; outside the root `stored == null` → fingerprint check is a no-op → write allowed. Today safe because `RewriteResult.changedFiles` keys are relative in-project paths from the snapshot, but a YAML recipe (from classpath) or engine bug emitting an absolute/`..` key would write anywhere with process rights. Contrast: `edit_line` (:46) and `move_class` (:105) do check. Fix: validate every resolved write file with `EditSupport.isInsideProject` → `SECURITY_ERROR`.

### DR:M-13 (N68) — `EditPipeline.commit` without precheck: multi-file writes sequential, no up-front validation, no finally-updateEntry
`EditPipeline.java:157-164` — else branch writes file-by-file without try/finally; six operations call with `precheckFingerprints=false` (AddMethod:145, AddField:122, Annotation:106/272/391, RemoveMember:109, ReplaceMethodBody:142). If a later `writeFile` fails, earlier files are already on disk (no rollback in immediate mode) and `updateEntry` never runs → registry entry has stale fingerprints → next edit on an already-written file wrongly reports "modified since project load". Fix: route all edits through `writeAll` (precheck + finally).

### DR:M-14 (N69) — URL download and git clone in `load_java_project` without timeout/size limit — blocks the global ProjectLock
`ProjectLoader.downloadAndExtract:205-220` (`new URL(url).openStream()` + `Files.copy`, no connect/read timeout, no max size — only extraction has a budget: 2 GB / 200k entries) and `gitClone` (:176-197, JGit `setDepth(1)`, `setCloneSubmodules(true)`, no timeout). Both run under `ProjectLock`, so a hanging URL freezes **all** mutating tools until TCP timeouts. Fix: connect/read timeouts (or HttpClient), Content-Length + byte cap, optionally async without the lock.

### DR:M-15 (N70) — `workspace.allowedRoots` allowlist deliberately does not apply to http(s) sources — SSRF / remote code execution by design
`ProjectManager.loadLocked:141-176` skips the allowlist check for `http://`/`https://`; `setWorkspaceRegistry` (:547-553) implicitly allows `ProjectLoader.tempBase()` recursively. The cloned/downloaded project is then delomboked / build-resolved — Maven/Gradle run **in the project directory** via ProcessRunner → project build scripts execute (also `.gitmodules` via `setCloneSubmodules(true)`). Internal-host URLs = SSRF; malicious repo = code execution on the server host. Partially documented design, but the allowlist suggests containment that does not exist for URL sources. Fix: clarify the security model in docs; optional host allowlist, block private IP ranges, size limits, `setCloneSubmodules(false)` or documented risk.

### DR:M-16 (N71) — stdout contract test covers only server start, not tool execution
`ServerStdoutContractTest` asserts only the first stdout line after `initialize` and exit-on-EOF. During `load_java_project`/edits, third-party libs (Spoon `MavenLauncher`, OpenRewrite, JGit) could theoretically write to `System.out` and corrupt the JSON-RPC stream — own code is clean (0 `System.out` in main; slf4j-simple is redirected to a log file before first logger use). Fix: extend the contract test with a full tool call and line-by-line JSON-RPC validation of stdout; optionally redirect `System.setOut` to stderr as defense-in-depth.

---

## MEDIUM — docs / tests / duplication (non-behavioral)

### DR:M-17 (N72) — `RewriteEdit` construction block duplicated 12× in 9 files
Same pattern (`relativizeFromRoot` + `new RewriteEdit(RECIPE_ID, params, Set.of(relativeFile), false, false, …)`) in AddField:112-122, AddMethod:134-145, AnnotationOperations:97/263/383, RemoveMember:100-109, ReplaceMethodBody:133-142, Rename:107, MoveClass:137, RewriteSignature:174. AP-8.2 centralized the recipe helpers, not the edit construction. Fix: factory helper in `EditSupport`/`RewriteEdit`.

### DR:M-18 (N73) — README tool counts wrong
`README.md:31` "19 tools (9 lifecycle + 10 analysis)" and `:75` "Lifecycle | 9" contradict `:52` ("38 tool classes") and the code: `JavaMcpServer.start()` registers 38 tools, 10 of them lifecycle (incl. `get_usage_stats`). Correct: 10+10+13+5 = 38 (`ARCHITEKTUR.md:87` is right).

### DR:M-19 (N74) — API-REFERENCE statistics table internally inconsistent
Header :4-5 says 38 tools, :33 lists 10 lifecycle tools, but the statistics table :96-103 sums 9+10+13+5 = **37**.

### DR:M-20 (N75) — TESTING.md stale
Claims 153 test files / 836 test methods / "11 @Disabled" / "7× assertTrue(true) in RecipeSecurityTest" / assumeTrue table — actual: 166 files with test annotations, **889** `@Test`, **0** `@Disabled`, 0 `assertTrue(true)`; the Gradle tests now run via `FakeGradle`/`FakeMaven`.

### DR:M-21 (N76) — 3 vacuous tests in `OpenRewriteEngineImplTest`
~:97-104, :136-141, :169-172 register recipe class `de.jare.rewisp.rewrite.recipes.RenameMethodRecipe`, which does not exist (only `RenameSymbolRecipe`); the thrown `RewriteException` is swallowed by a `catch` **inside** `assertDoesNotThrow` → the assertion can never fail. Fix: use an existing recipe or assert the concrete result.

### DR:M-22 (N77) — Log injection via unsanitized newlines
`ToolCallGuard.begin` logs `args={}` via `summarize(arguments)` (:161-176) and `end` logs `detail = e.getMessage()` (:100-127); `BaseTool.domainError` logs message+context (:343). Client/project-controlled strings keep their `\n` (slf4j-simple does not sanitize) → forged `DONE […] ok` lines in `mcp-server.log`, trace/grep hints can be obscured. Fix: strip `\r\n` in `summarize`/detail.

---

## LOW (hygiene / hardening)

Snapshot/dirty:
- **DR:L-01 (N78)** `WorkspaceWatcher.processKey:176-178` — OVERFLOW events silently dropped (no dirty mark, no re-scan; lazy reconciliation only via `check_project_dirty` build-file hashing).
- **DR:L-02 (N79)** `WorkspaceWatcher.watchLoop:157-171` — a `RuntimeException` from `take()`/`poll()` permanently ends the watch loop with only an error log; no restart, no state flag.
- **DR:L-03 (N80)** `WorkspaceWatcher.java:42-47` — scheduler thread created but never used (debounce runs via `Thread.sleep` in the loop); only `shutdown()` uses it.
- **DR:L-04 (N81)** `ContentHasher.sha256` (:24-35) hashes UTF-8 re-encoded text while `FileSnapshot.size` is raw bytes (`SnapshotService:193`) but `applyContents` sets `size = byteSize(content)` (:160-161) — inconsistent for ISO-8859-1 files in overlay snapshots; encoding-only changes are hash-invisible, newline changes hash differently (conservative direction).
- **DR:L-05 (N82)** `FileSnapshot.generated`/`deleted` never set (`removeFiles` removes the key instead); probe entries have null hash — would NPE in `DirtyChecker:74` if ever placed in a `ProjectSnapshot` (currently unreachable).
- **DR:L-06 (N83)** `refreshFiles`/`applyContents`/`removeFiles` trust the caller's key form — a non-normalized/absolute key would create a duplicate key and make `probeDiskChanged` fire forever; no defensive normalization in the service.
- **DR:L-07 (N84)** `" (read error)"` suffix (`ProjectOperations:231`) has no producer in main code — legacy/dead.

Rewrite/build/util:
- **DR:L-08 (N85)** `AutoImportResolver:415-433` — false positives for local type declarations (`class Local {}`) and capitalized method calls (`Bar();`) in a new body → edit blocked with `UNRESOLVED_TYPES` (safe direction).
- **DR:L-09 (N86)** `rename_symbol scope=class` on a nested class renames the outer file (`RenameOperations:116/:147`); `newName` is not validated with `JavaNames.isValidIdentifier` (only caught by the D2 check).
- **DR:L-10 (N87)** `ProcessRunner` — `getOutputStream().close()` before the try (:90) leaks the process on IOException; per-8k-chunk UTF-8 decode can split multibyte chars (cosmetic); `unsafeBatchArgument` false-positives on `&`/`%` in Windows user names for `mvn.cmd`/`gradlew.bat`.
- **DR:L-11 (N88)** Maven resolver temp dir without `deleteOnExit` (`MavenBuildResolver:83-89`) → leftovers on crash; `~/.rewisp/classpath/*.cp.txt` accumulates unbounded per build-file hash.
- **DR:L-12 (N89)** `EditManager.writeFile:170-179` — fixed temp sibling name `*.mcp-tmp`, cleanup only on IOException; a RuntimeException from `AtomicFiles.moveReplacing` leaves the temp file; stale temps after a crash are never cleaned.
- **DR:L-13 (N90)** `ProjectBuildHelpers.imlSourceFolders` (~:300) — `replace('/', '\\')` breaks `.iml` source folders on Linux; `$MODULE_DIR$/../…` accepted as input resource if it exists.
- **DR:L-14 (N91)** `ProjectBuildHelpers.applySourceEncoding` (~:185-205) — `Files.walk` over the whole tree incl. `.git`/`target`, reads every `.java` file completely just to detect encoding.
- **DR:L-15 (N92)** `RecipeSupport.splitTopLevel` (:60-86) tracks only `<…>`, not `()`/`[]` — commas in annotation arguments split wrong (unreachable via tools because `isValidParameterList` rejects annotated parameters — a false negative of the validator).
- **DR:L-16 (N93)** `RemoveMemberRecipe.signatureMatches` (~:170-190) fallback compares `vd.getTypeExpression().toString()` incl. annotations → no match → silently removes nothing when a signature is given (primary `methodType` path covers attributed cases).
- **DR:L-17 (N94)** `JavaNames.isValidIdentifier` (:44-60) does not know contextual keywords `record`/`sealed`/`yield` as type names nor Windows reserved names (`CON`, `NUL`).
- **DR:L-18 (N95)** `SourceCodeUtils.insertImports` (:36-40) dedup via `source.contains("import " + fqn + ";")` — an occurrence in a comment/string suppresses the import; CRLF files get `\n` import lines (mixed line endings).
- **DR:L-19 (N96)** `OpenRewriteEngineImpl.instantiateRecipe` (~:259-275) silently ignores parameters outside `allowedParameters` — a typo runs the recipe with defaults, usually `NO_CHANGES`.

Edit/transaction:
- **DR:L-20 (N97)** `DefaultRewispDriver.transactionDiff`/`editLog` (:149-156) take no `ProjectLock` (unlike all mutators) — race for embedders using the driver API directly; `TransactionState` uses plain `HashMap`/`ArrayList`.
- **DR:L-21 (N98)** `EditLineOperations:58/71/141/150/161` — snapshot lookups use absolute paths against relative snapshot keys → always miss; `edit_line` effectively always reads from disk (3-layer read path is dead code; harmless today because the pending overlay + fingerprint check cover it).
- **DR:L-22 (N99)** `LineEndings.detectFromFile` reads only the first 8192 bytes; a mixed file (LF first, CRLF later) is normalized entirely to the detected ending.
- **DR:L-23 (N100)** `MoveClassOperations:~117-122` — target with pending deletion is rejected as `CLASS_EXISTS` although `writeFile`/`moveFile` would handle the resurrect cleanly (conservative, no data loss).
- **DR:L-24 (N101)** `ProjectManager:624` `root.relativize(canonical(f))` throws `IllegalArgumentException` on a different drive/root — unreachable via the guarded user paths, theoretically possible via the recipe path (DR:M-12). Fix: try/catch → null (conservative).

MCP layer:
- **DR:L-25 (N102)** `BaseTool.arg` (:213-216) NPEs when `arguments` is null (tools with `required: []`, e.g. `reload_java_project`, which also reads `request.arguments()` unguarded at :86) → generic "internal error: null".
- **DR:L-26 (N103)** `LoadJavaProjectTool:66-68` hard `(String)` cast — non-string args yield `INTERNAL_ERROR` instead of `INVALID_PARAMS`.
- **DR:L-27 (N104)** `BaseTool.execute` (:141-176) catches only `Exception` — a `java.lang.Error` (e.g. `StackOverflowError` from Spoon) skips `ToolCallGuard.end()`: no DONE log line, `CURRENT` ThreadLocal stays set on the pooled thread until the next `begin()`.
- **DR:L-28 (N105)** silent defaulting of enum/bool args: `RemoveMemberOperations:55` (`mode:"haerd"` → safe), `BaseTool.toBoolean` (:243-250, `"yes"` → false, a dryRun arg silently false → writes to disk). Other enums validate cleanly.
- **DR:L-29 (N106)** mutating lifecycle tools describe themselves with a `[SPOON]` prefix (`UnloadJavaProjectTool:59`, `ReloadJavaProjectTool:53`, `RebootSpoonTool`, `ProjectRefreshBuildTool`) — documented as known deviation in API-REFERENCE:112.
- **DR:L-30 (N107)** temp base (`java.io.tmpdir/java-mcp-projects`) is not cleaned at server start (`ProjectLoader:62-67` static init only creates it) — clones/downloads of crashed server processes remain until unload/replace.

Cross-cutting:
- **DR:L-31 (N108)** nine dead private members (grep-verified, javalens-confirmed): `ProjectLoader.hasJavaFiles:341`, `MavenBuildResolver.tail:197`, `WorkspaceWatcher.lastEventTime:49`, `DirtyChecker.LOG:23`, `RebootSpoonTool.LOG:56`, `BaseEditTool.DOMAIN_ERROR_MAPPER:204` (duplicate of the used one in `BaseTool:290`), `RenameSymbolTool.RECIPE_ID:50`, `AddMethodTool.validateInputs:104`, `SnapshotListener` mechanism dead in production (`SnapshotService:35`, no `setListener` in main).
- **DR:L-32 (N109)** edit-tool preamble (`ToolCallGuard.noteProject` + `dryRun` short-circuit) duplicated in all 13 edit tools; `LoadJavaProjectTool` shadows `BaseTool.arg/boolArg` with private copies (:66/:73); path resolution inconsistent (`AddClassOperations:123` uses `srcDir.relativize`).
- **DR:L-33 (N110)** no Markdown escaping when embedding project/class names in backticks (`BaseTool.formatExpiredWarning`) — client-controlled aliases can break response Markdown.
- **DR:L-34 (N111)** code fallback for `ignoredDirectories` (6 entries in `JavaMcpServer`) ≠ `application.yaml` (8, incl. `node_modules`, `.vscode`) — only effective when the yaml is missing.
- **DR:L-35 (N112)** empty untracked dirs (`src_rewisp/.../event/`, `rewrite/recipe/` (singular), `src_rewisp/target/`, 9 empty test dirs); `ARCHITEKTUR.md:240` references non-existent `BaseTool.invoke` (means `execute`); `junit-platform.properties` comment mentions the deleted `EditEventBus`.
- **DR:L-36 (N113)** test hygiene: `CrossFrameworkIntegrationTest:85-87` catch-and-ignore; 22× `Thread.sleep` without polling (`ProjectManagerExpiryTest` 6×, `WorkspaceWatcherTest` 9×, …); `System.out/err` in 10 test files (29 lines, incl. `PerformanceSmokeTest`, `DebugEditToolsTest`).
- **DR:L-37 (N114)** open hardening questions: Windows MAX_PATH / >32k-char command line for the delombok `java -cp` invocation; SNAPSHOT dependencies / local `~/.m2` changes do not invalidate the BuildContext cache (TTL or invalidate tool?); `SpoonTempFiles.deleteNewSince` deletes by name pattern in the system-wide tmpdir (theoretical cross-project deletion for parallel Spoon builds with same-named files); `BuildContextService.ensure(entry, state=null)` bypasses the cache (always re-resolves) — is `state==null` reachable in practice?

---

## Checked and found OK (excerpt)
- `ProcessRunner`: argument list without shell, BatBadBut guard for `.bat/.cmd`, Maven goal allowlist, Gradle task/flag allowlist with temp-dir restriction for init scripts, env sanitizing (`MAVEN_OPTS`, `JAVA_TOOL_OPTIONS`, … removed), timeout + output cap + `killTree`, single merged reader thread (no pipe deadlock), stdin closed immediately.
- ZIP/Tar slip: `dest.resolve(name).normalize()` + `!out.startsWith(dest)`; symlink entries written as regular files; budgets 2 GB / 200k entries; cleanup only inside `TEMP_BASE`.
- Containment for user input: `edit_line`/`move_class` via canonical (`toRealPath`) + `isInsideProject`, tested (`EditLineContainmentTest`, `MoveClassContainmentTest`); load allowlist symlink-safe (`WorkspaceRegistry.toRealPath`).
- Locking: all mutating MCP paths under `ProjectLock` (`BaseEditTool` + 10 driver sites); reads lock-free by design.
- Fingerprint/write-lock: every `writeFile` validates; AP-8.5 wiring present at the only productive `new EditManager(` site (`JavaMcpServer:94`/`:105`); null lookup = conservative mode.
- Transaction overlay: delete+recreate, moveFile with pending content, rollback restores the snapshot — tested.
- Charset/line endings: UTF-8/ISO-8859-1 detection + `canEncode` guard; CRLF/LF preserve tested.
- `captureStable` double-read race detection with retry; never-throw refresh; Spoon rebuild only on `rootHash` mismatch.
- 38 registered tools = API-REFERENCE table; all `application.yaml` keys read, no dummy keys; 0 unused imports; 0 dead top-level classes; 0 `@Disabled`; `@TempDir` used broadly; fixture-hash test present; recursive deletes symlink-safe (no `FOLLOW_LINKS`); no `setAccessible`/`Runtime.exec`; no `System.out` in main code.

## Open questions for the author
1. DR:H-02: is writing into the delombok temp copy intended anywhere (besides N32's model note)? Is there a back-mapping we missed?
2. DR:M-12: can a classpath YAML recipe in practice produce absolute or `..` paths in `changedFiles`?
3. `reload_java_project` during an open transaction does not roll back; the buffer survives and commits later (baseline check only guards disk changes since buffering) — intended?
4. DR:M-15: is remote code execution via a URL source (build of the cloned repo, submodules) a consciously documented risk?
5. DR:M-01: how realistic is the size+mtime blind spot on NTFS (`toMillis()` truncation)?
6. Does the MCP SDK really pass `arguments == null` through for `required: []` (Reload-NPE, runtime unverified)?
7. Do third-party libs (Spoon `MavenLauncher`, OpenRewrite, JGit) write to `System.out` during tool calls? (DR:M-16)
