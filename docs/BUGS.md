# BUGS.md — Open Bugs

> Only open, unresolved issues. Fixed bugs are not tracked here — they are recorded in the
> commit messages, the corresponding regression tests, and archived in
> [`CHANGELOG.md`](../CHANGELOG.md) (sections "Archive").
> Last updated: 2026-11-30 (deep code review: N54–N114 registered from
> [`review/DR-deep-review-2026-11-30.md`](review/DR-deep-review-2026-11-30.md), sorted by severity;
> the fixed findings N54–N80, N102, N104, N105, N107, N108 were archived in
> [`CHANGELOG.md`](../CHANGELOG.md) on 2026-11-30 — 29 LOW findings remain open).
> Originally: 2026-10-25 after static code review (not
> executed/reproduced — line references checked, behavior not).
> Full original list (≈ 125 findings): [`review/`](review/); processing:
> [REVIEW-PLAN.md](REVIEW-PLAN.md). Bugs #11–#16 came from the live test
> of 2026-10-03 (resolved, archived).

---

> Resolved and archived in [`CHANGELOG.md`](../CHANGELOG.md) (sections "Archive"):
> N1–N53, bugs #11/#14/#15/#16, and the deep-review findings N54–N80, N102, N104, N105,
> N107, N108 (all fixed 2026-11-30). This file tracks only open issues.

## Open from the 2026-11-30 deep code review (all LOW, sorted by severity)

Detail report: [`review/DR-deep-review-2026-11-30.md`](review/DR-deep-review-2026-11-30.md) (IDs `DR:H/M/L-*`). Basis: five parallel layer reviews (edit/transaction, snapshot/dirty, rewrite/build, MCP layer, cross-cutting) at HEAD bbd9d50, each finding disproof-checked against callers and tests; the HIGH findings were additionally re-verified manually at code level. Fixed 2026-11-30 and archived in [CHANGELOG.md](../CHANGELOG.md) ("Unreleased" = fix details + regression tests, "Archive" = the finding rows): N54–N80, N102, N104, N105, N107, N108 (N65 verified already covered — regression test only, no code change). Still open: N81–N84, N85–N96, N97–N101, N103, N106, N109–N114.

#### Low — hygiene / hardening

| No. | Finding | Reference | Plan |
|-----|---------|-----------|------|
| N81–N84 | hash over UTF-8 re-encode vs raw-byte size (ISO-8859-1 inconsistency); `FileSnapshot.generated/deleted` dead + null-hash NPE risk; `refreshFiles` without key normalization; dead `" (read error)"` suffix | DR:L-04…L-07 | — |
| N85–N96 | rewrite/build/util: AutoImportResolver false positives (local type declarations, capitalized method calls); class rename on nested class renames the outer file + `newName` unvalidated; ProcessRunner stdin-close leak + chunk-boundary split + BatBadBut false positive on `&`/`%`; resolver tempdir without deleteOnExit + unbounded classpath cache; fixed `.mcp-tmp` name without crash cleanup; `.iml` backslash replace breaks on Linux; `applySourceEncoding` walks `.git`/`target`; `splitTopLevel` ignores `()`/`[]`; `RemoveMemberRecipe` fallback match includes annotations; `isValidIdentifier` misses `record`/`sealed`/`yield` + Windows reserved names; `insertImports` substring dedup + CRLF mix; engine silently ignores unknown recipe parameters | DR:L-08…L-19 | — |
| N97–N101 | edit/driver: `transactionDiff`/`editLog` without ProjectLock; `edit_line` snapshot lookup always misses (absolute vs relative keys); LineEndings reads only the first 8 KB; move_class target with pending deletion falsely `CLASS_EXISTS`; `relativize` throws on a different drive | DR:L-20…L-24 | — |
| N103, N106 | hard String cast in LoadJavaProjectTool → INTERNAL_ERROR (cosmetic); `[SPOON]` prefix on lifecycle tool descriptions | DR:L-26, L-29 | — |
| N109–N114 | edit-tool preamble duplicated 13× + arg/boolArg shadowing; no Markdown escaping in warnings; ignoredDirs fallback ≠ yaml; empty untracked dirs + stale doc references; test hygiene (catch-and-ignore, 22× sleep, System.out in tests); hardening questions (MAX_PATH, ~/.m2 invalidation, SpoonTempFiles cross-project) | DR:L-32…L-37 | — |

---

## Open from live session 2026-12-17 (jc/jce/wjj work, all reproduced with traceIds)

Detail files: [`bugs/2026-12-17-*.md`](bugs/).

| No. | Finding | Reference | Plan |
|-----|---------|-----------|------|
| N115 | `reload_java_project` fails hard on uncompilable source (PARSE_ERROR) and `edit_line` goes stale after every own write — multi-step structural edits blocked until external fix; sequential `edit_line` calls on the same file need a manual reload in between | bugs/2026-12-17-reload-fails-on-uncompilable-source-blocks-sequential-edits.md (t918ce, t6532f, t75cd5, t8010d) | lenient reload / self-refreshing fingerprint |
| N116 | `replace_method_body` cannot target constructors (METHOD_NOT_FOUND when methodName = class name) | bugs/2026-12-17-replace-method-body-cannot-target-constructors.md (t10dfa) | scope "constructor" |
| N117 | `add_field` with `final` rejected (EDIT_BREAKS_COMPILATION) until a ctor initializes it — no atomic field+ctor edit, no per-edit `validate:false` escape | bugs/2026-12-17-add-field-final-rejected-until-ctor-initializes.md (t9811) | auto ctor sync or validate flag |
| N118 | `load_java_project(includeTests: true)` hard PARSE_ERROR when a test import (e.g. org.testng) is unresolvable — whole load fails instead of partial/lenient load | bugs/2026-12-17-load-java-project-includeTests-hard-parse-error.md (t4818) | lenient test loading |
| N119 | `add_method` never adds `@Override` automatically (inconsistent with hand-written code; needed manual `add_annotation`) | bugs/2026-12-17-add-method-no-automatic-override-annotation.md | Spoon supertype check |

---

## Open non-bug topics (for completeness)

- **Performance:** Edits feel subjectively slow. Cause still to be measured —
  suspicion: snapshot refresh per edit resp. Spoon reload costs. Measurement
  possible via the DONE line of the ToolCallGuard (duration per call in the log).
- **Harness note (not a server bug):** The Vibe MCP harness shows the agent
  only `mcp_tool_error` without a body on tool errors — `traceId`/`logHint`
  are only accessible there via the log. Consider passing the body through.

---

## Open from bug handover (jc docs/bugs -> docs/bugs, via sync-to-rewisp.sh)

Hinweis: `bugs/2026-12-10-edit-line-snapshot-lookup-absolute-vs-relative-keys.md` ist bereits als N97–N101 (DR:L-20…L-24) getrackt; `2026-12-10-edit-line-stale-line-numbers.md` siehe N121 (verwandt mit N115).

| No. | Finding | Reference | Plan |
|-----|---------|-----------|------|
| N121 | Bug: `edit_line` zeilennummernbasiert ohne Stale-Schutz nach externen Änderungen (Schwere: mittel (Edit landet an falscher Zeile, Quelle wird korrupt)) | bugs/2026-12-10-edit-line-stale-line-numbers.md | — |
| N122 | Unannehmlichkeit: `remove_member` defaultet `scope` auf "method" (Schwere: niedrig (UX)) | bugs/2026-12-10-remove-member-scope-defaults-to-method.md | — |
| N123 | Bug: Testklassen werden nicht geladen — Edit-Tools nur für Haupt-Quellen (Schwere: mittel (Edit-Features für Tests unbenutzbar)) | bugs/2026-12-10-test-classes-not-loaded.md | — |
