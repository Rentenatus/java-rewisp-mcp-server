# BUGS.md — Open Bugs

> Only open, unresolved issues. Fixed bugs are not tracked here — they are recorded in the
> commit messages, the corresponding regression tests, and archived in
> [`CHANGELOG.md`](../CHANGELOG.md) (sections "Archive").
> Last updated: 2026-11-30 (deep code review: N54–N114 registered from
> [`review/DR-deep-review-2026-11-30.md`](review/DR-deep-review-2026-11-30.md), sorted by severity —
> 2 HIGH, 22 MEDIUM, 37 LOW, all open; archive reorganized: N1–N53 and #11/#14/#15/#16 moved to
> CHANGELOG.md).
> Originally: 2026-10-25 after static code review (not
> executed/reproduced — line references checked, behavior not).
> Full original list (≈ 125 findings): [`review/`](review/); processing:
> [REVIEW-PLAN.md](REVIEW-PLAN.md). Bugs #11–#16 came from the live test
> of 2026-10-03 (resolved, archived).

---

> Resolved until 2026-11-30: N1–N53 and bugs #11/#14/#15/#16 are archived in
> [`CHANGELOG.md`](../CHANGELOG.md) (sections "Archive"). This file tracks only open issues.

## New from the 2026-11-30 deep code review (sorted by severity)


Detail report: [`review/DR-deep-review-2026-11-30.md`](review/DR-deep-review-2026-11-30.md) (IDs `DR:H/M/L-*`). Basis: five parallel layer reviews (edit/transaction, snapshot/dirty, rewrite/build, MCP layer, cross-cutting) at HEAD bbd9d50, each finding disproof-checked against callers and tests; the HIGH findings were additionally re-verified manually at code level. Fixed 2026-11-30 (details in [CHANGELOG.md](../CHANGELOG.md) "Unreleased"): N54–N80, N102, N104, N105, N107, N108 ✅. N65 verified already covered (regression test only, no code change). Still open: N81–N84, N85–N96, N97–N101, N103, N106, N109–N114.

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
| N65 ✅ | `rename_symbol scope=class` (non-transaction): `moveFile` without markDirty/updateEntry → the class disappears from snapshot/model until the next full recapture | DR:M-10 | — |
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
| N78–N80 ✅ | ~~snapshot/watcher: OVERFLOW silently dropped; RuntimeException from `take()` ends the watch loop; unused scheduler~~ **FIXED 2026-11-30:** OVERFLOW → `ChangeTracker.onOverflow` marks build dirty; watch loop survives RuntimeException (ClosedWatchServiceException still exits); scheduler removed | DR:L-01…L-03 | — |
| N81–N84 | hash over UTF-8 re-encode vs raw-byte size (ISO-8859-1 inconsistency); `FileSnapshot.generated/deleted` dead + null-hash NPE risk; `refreshFiles` without key normalization; dead `" (read error)"` suffix | DR:L-04…L-07 | — |
| N85–N96 | rewrite/build/util: AutoImportResolver false positives (local type declarations, capitalized method calls); class rename on nested class renames the outer file + `newName` unvalidated; ProcessRunner stdin-close leak + chunk-boundary split + BatBadBut false positive on `&`/`%`; resolver tempdir without deleteOnExit + unbounded classpath cache; fixed `.mcp-tmp` name without crash cleanup; `.iml` backslash replace breaks on Linux; `applySourceEncoding` walks `.git`/`target`; `splitTopLevel` ignores `()`/`[]`; `RemoveMemberRecipe` fallback match includes annotations; `isValidIdentifier` misses `record`/`sealed`/`yield` + Windows reserved names; `insertImports` substring dedup + CRLF mix; engine silently ignores unknown recipe parameters | DR:L-08…L-19 | — |
| N97–N101 | edit/driver: `transactionDiff`/`editLog` without ProjectLock; `edit_line` snapshot lookup always misses (absolute vs relative keys); LineEndings reads only the first 8 KB; move_class target with pending deletion falsely `CLASS_EXISTS`; `relativize` throws on a different drive | DR:L-20…L-24 | — |
| N102, N104, N105, N107 ✅ | ~~MCP: `arg()` NPE on missing `arguments`; `java.lang.Error` not caught; enum/bool typos swallowed; temp base not cleaned~~ **FIXED 2026-11-30:** `BaseTool.args()` null-safe (also ReloadJavaProjectTool); `catch (Throwable)` ends the trace; non-boolean text / unknown `mode` → INVALID_PARAMS; temp base entries >24 h cleaned at server start | DR:L-25, L-27, L-28, L-30 | — |
| N103, N106 | hard String cast in LoadJavaProjectTool → INTERNAL_ERROR (cosmetic); `[SPOON]` prefix on lifecycle tool descriptions | DR:L-26, L-29 | — |
| N108 ✅ | ~~9 dead private members~~ **FIXED 2026-11-30:** removed (ProjectLoader.hasJavaFiles, MavenBuildResolver.tail, WorkspaceWatcher.lastEventTime, DirtyChecker.LOG, RebootSpoonTool.LOG, BaseEditTool.DOMAIN_ERROR_MAPPER, RenameSymbolTool.RECIPE_ID, AddMethodTool.validateInputs) + SnapshotListener mechanism deleted | DR:L-31 | — |
| N109–N114 | edit-tool preamble duplicated 13× + arg/boolArg shadowing; no Markdown escaping in warnings; ignoredDirs fallback ≠ yaml; empty untracked dirs + stale doc references; test hygiene (catch-and-ignore, 22× sleep, System.out in tests); hardening questions (MAX_PATH, ~/.m2 invalidation, SpoonTempFiles cross-project) | DR:L-32…L-37 | — |

---

## Open non-bug topics (for completeness)

- **Performance:** Edits feel subjectively slow. Cause still to be measured —
  suspicion: snapshot refresh per edit resp. Spoon reload costs. Measurement
  possible via the DONE line of the ToolCallGuard (duration per call in the log).
- **Harness note (not a server bug):** The Vibe MCP harness shows the agent
  only `mcp_tool_error` without a body on tool errors — `traceId`/`logHint`
  are only accessible there via the log. Consider passing the body through.
