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

### Search pagination / sessions

Concept: [`KONZEPT-search-pagination.md`](KONZEPT-search-pagination.md) — every search tool (search_source, find_references, list_classes) gets `limit`/`offset` plus a uniform envelope (`searchId`, `total`, `hasMore`, `next` hint) and a `search_next(searchId, limit)` continuation tool backed by a stateless-replay session registry (rootHash-checked, stale-safe). Status: ✅ done 2026-12-22 (SearchPaginationTest 7/7).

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
| Registered tools | 53 | 53 ✅ |
| `@Test` methods (statically counted 2026-11-30) | 889 | 650+ ✅ reached (every bug fix with regression test) |
| Open bugs (high priority) | 0 (see BUGS.md) | 0 ✅ |
| Dead-code findings | 0 (phase 6 + AP-9.8 verified) | 0 ✅ |
| Tests for `WorkspaceWatcher`/`ChangeTracker` | 17 (`WorkspaceWatcherTest` 9 + `ChangeTrackerTest` 8) | ≥ 10 ✅ |

---


## Changelog

Completed work (bugfixes, CRs, refactors, review phases, version bumps) is archived in
[`CHANGELOG.md`](../CHANGELOG.md) — this file keeps only the current state.
Latest archived release: **1.1.3** (2026-11-30).
