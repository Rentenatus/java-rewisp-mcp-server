# Roadmap & next steps

**Version:** 1.1.3
**Last updated:** 2026-11-30
**Status:** stabilization phase — review completed, implementation per [REVIEW-PLAN.md](REVIEW-PLAN.md)

---

## Current state

### Completed

| Group | Title | Result |
|-------|-------|--------|
| 7, 8 | (early groups) | completed |
| 9 | 3-layer architecture (`BaseReadTool`/`BaseEditTool`) | `BaseJavaTool` removed |
| 10 | Snapshot service: content hash and race detection | **already implemented** (previously listed as "planned"): `ContentHasher`, `SnapshotService.captureStable` (double read, `MAX_RETRIES=3`, race events), `refreshFiles`/`applyContents`, tests present. Optimization (AP-7.2) and platform determinism (`rootHash`, AP-2.12) are also done (2026-10-28 / 2026-10-26). |
| — | ADR-002: one write path | plan-based apply path removed (35 tools) |
| — | Phase 8 "Observability/Workspace": `WorkspaceWatcher`, `ChangeTracker`, `WorkspaceRegistry`, `EditEventBus`, `MetricsCollector` | watcher reduced to build files (AP-2.8), `EditEventBus`/`MetricsCollector` deleted as dead code (phases 6/8.3); tests present: `WorkspaceWatcherTest` (9), `ChangeTrackerTest` (8) |

### Review 2026-10-25

Static review of the entire code: ≈ 125 independent bugs, ≈ 50 dead-code findings, 35 inefficiencies, 43 concept points (incl. the `build/` package and test hygiene). Result: [REVIEW-PLAN.md](REVIEW-PLAN.md) with 149 work packages in 10 phases, detailed reports in [`review/`](review/).

---

## Phase status

| Phase | Goal | Status |
|-------|------|--------|
| **0 Foundation** | build reproducible under JDK 21, unify Java target, create Git repo | ✅ done |
| **1 Edit consistency** | eliminate silent data loss in the edit/transaction path | ✅ done |
| **2 Snapshot/watcher** | one ignore rule, correct watcher, honest dirty detection | ✅ done |
| **3 Read tools** | same freshness, complete reference search, bugs #14–#16 | ✅ done (incl. #14–#16 via AP-10.2/10.3) |
| **4 Recipes** | close rename/signature/import gaps | ✅ done |
| **5–6 Lifecycle / dead code** | clean up lifecycle/Lombok/build; remove dead code | ✅ done |
| **7 Performance** | measure first, then snapshot/parser caching, incremental Spoon update | ✅ measured + done (7.5 reverted after measurement) |
| **8 Concept refactorings** | template method, shared helpers, roles documented not merged | ✅ done (8.1–8.7) |
| **9 Tests & docs maintenance** | regression test per bug fix; changelog after each phase | ongoing (9.1/9.5) |
| **10 Live-session improvements 2026-11-28** | N46–N53 quick wins | ✅ done 2026-11-28/29 |

### Group 11: post-edit validation with Spoon (implemented, D2)

**Status:** implemented (2026-10-29) as a lean pre-write check: `SpoonModelService.validateEdit` builds a candidate model from the rewrite state plus the edit before writing and rejects edits that would make the project uncompilable with `EDIT_BREAKS_COMPILATION` (nothing is written). The validated model is adopted after the write (one build per edit, otherwise fallback to the regular rebuild). Not checked: `edit_line`, RAW/noclasspath projects (Spoon reports no type errors there), delomboked projects and already broken projects. The earlier `SpoonEngine` layer was deleted. Open: type errors in RAW projects would only be checkable with a real compiler (javac run).

---

## Technical improvements

### Analysis features

The tools `find_unused_code`, `find_unreachable_code`, `find_deprecated_usages` existed as code but were not registered, untested and buggy (among others an endless loop on cycles in the call graph). Recommendation (D1): delete and, if needed, rebuild with a correct call graph (constructors, overrides, method references, entry points). The earlier reference to "Java Lens equivalents" is obsolete.

### Code quality

| Improvement | Package | Status |
|-------------|---------|--------|
| template method for the 13-times copied edit flow | AP-8.1 | ✅ done 2026-10-31 |
| shared recipe helper class | AP-8.2 | ✅ done 2026-11-30 |
| uniform `IgnoreRules` | AP-2.1 | ✅ done 2026-10-25 |
| wire up or remove configuration | AP-5.18 | ✅ done 2026-10-26 |

---

## Success metrics

| Metric | Today | Goal |
|--------|-------|------|
| Registered tools | 38 | 38 ✅ |
| `@Test` methods (statically counted 2026-11-30) | 889 | 650+ ✅ reached (every bug fix with regression test) |
| Open bugs (high priority) | 0 (see BUGS.md) | 0 ✅ |
| Dead-code findings | 0 (phase 6 + AP-9.8 verified) | 0 ✅ |
| Tests for `WorkspaceWatcher`/`ChangeTracker` | 17 (`WorkspaceWatcherTest` 9 + `ChangeTrackerTest` 8) | ≥ 10 ✅ |

---

## Changelog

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

### 2026-11-23
- Version set to **1.1.2** (root `pom.xml` + parent references in `src_rewisp`/`src_mcp`; `version.properties` follows via `${project.version}`).
- All Markdown docs translated to English (README + `docs/*`); Javadoc of both modules reviewed, set to English and AI-agent references generalized to "AI agent".
- `build.ps1` created: `.\build.ps1 test` (reactor test run over both modules), `.\build.ps1 -Jar` (fat JAR `src_mcp\target\rewisp-standalone.jar`); checks JDK 21, sets `MAVEN_ARGS` with `settings-central.xml` (Maven Central instead of a corporate mirror, also for resolver child processes). Doc references (README, ARCHITEKTUR, TESTING) switched back to `build.ps1`.
- Doc alignment after the module split: ARCHITEKTUR package overview split across `src_rewisp`/`src_mcp` (`api`/`observability` added, `event` and deleted classes removed), tool count 37, test counts 478/358; `docs/review/*` marked as historical status 2026-10-25; outdated root `target/` deleted.
- Maven build output moved out of the modules: `<directory>` in both module POMs points to `build/<artifactId>` in the repo root — `src_rewisp`/`src_mcp` stay clean without `target/`; fat JAR under `build/rewisp-mcp/rewisp-standalone.jar` (`build.ps1` and docs adjusted).

### 2026-11-18
- Two Maven modules under a parent POM: `src_rewisp` (rewisp-core, backend without MCP SDK) and `src_mcp` (rewisp-mcp, MCP binding). Backend directly usable from Java via `de.jare.rewisp.api.RewispDriver` (see ARCHITEKTUR, section "Module boundary").

### 2026-10-25
- Review of all packages; docs (ARCHITEKTUR, ROADMAP, API-REFERENCE, TESTING, BUGS, README) updated against the code; `CODE-CLEANUP-ANALYSIS.md` marked historical.

- ROADMAP: group 10 booked as implemented; group 11 re-evaluated.

### Version 2.0.0 (mistral_lab)
- ADR-002: one write path, 14 redundant read tools removed, 35 tools.

### Version 1.1.1-REWRITE
- Group 9: 3-layer migration, `BaseJavaTool` removed.

### Version 1.1.0
- Groups 7 and 8 completed.
