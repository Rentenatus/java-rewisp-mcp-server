# API reference — rewisp

**Version:** 1.1.3
**Last updated:** 2026-12-22 (tool inventory 57 checked against `JavaMcpServer.start()`; edits run on the jsonCasted Lite Parser since the 2026-12-21 cutover — see `docs/UMSTELLUNGSKONZEPT-rewisp-lite.md`)
**Tools:** 57 MCP tools

---

## Design philosophy (mistral_lab)

This branch is the lab version of the server, built from the perspective
of an AI agent working with the server:

- **One write path.** All edits go through the jsonCasted Lite Parser preview →
  EditManager (fingerprint lock, backup, atomic writes,
  line-ending preservation). The old plan-based apply path
  (`rewrite_preview`/`rewrite_apply`/`rewrite_validate`,
  PlanStore/CommitService with TTL) is removed — `dryRun=true` on
  every edit tool replaces it.

- **Spoon only reads.** Analysis is strictly read-only; edits are
  exclusively the jsonCasted Lite Parser (`de.jare.javaparser.lite`, from the
  jsonCasted artifact — not OpenRewrite). Lite edits are byte-exact splices
  wherever possible: unchanged code keeps its exact bytes — files are never
  re-formatted wholesale (`edit_line` is a line-based text edit, byte-exact
  except the edited line). The server also sends this as `instructions` at
  initialize, and tool descriptions are tagged `[SPOON]` (reads), `[EDIT]`
  (line edit), `[REWRITE]` (structure edits), `[PROJECT]` (lifecycle),
  `[TX]` (transactions).

- **Point edits vs. bulk transforms.** The REWRITE tools edit single target
  elements. For mechanical refactorings across many methods/classes use
  `transform_project` (one recipe from the Lite catalog over the whole project,
  optional `pattern` in MethodMatcher-like signature syntax to hit N targets,
  `dryRun` defaults to true); `list_recipes` shows the Lite recipe catalog.
  External declarative `rewrite.yml` (`recipeYaml`/`recipeFile`) is no longer
  supported (rejected with INVALID_PARAMS).

- **Few, powerful tools.** Any individual question that
  `inspect_class`/`search_source`/`find_references` already
  answer no longer has its own tool.

- **Transactions everywhere.** `begin/commit/rollback` with
  delete-at-commit semantics; `dryRun` on every edit tool.

---

## Project lifecycle (10 tools)

| Tool | Description |
|------|-------------|
| `load_java_project` | load project (local path — Windows, MSYS/POSIX `/c/...` and `file:` URI —, Git URL, archive); auto-delombok; `includeTests=true` loads test source roots, `includeTests="lenient"` falls back to main sources with a warning when test imports don't resolve |
| `list_loaded_projects` | list loaded projects |
| `unload_java_project` | unload project |
| `reload_java_project` | reload project (after external changes); `lenient=true` keeps the old model and refreshes only the text snapshot when the source no longer parses |
| `project_metadata` | counters, build type, directory (no module list) |
| `project_refresh_build` | re-resolve the build context (classpath) |
| `check_project_dirty` | check whether the Spoon model is stale since the last edit |
| `typecheck_project` | standalone typecheck of the effective state against the build classpath (parses ≠ compiles); read-only |
| `reboot_spoon` | hard-reset the Spoon state |
| `get_usage_stats` | usage statistics since server start: per tool calls, errors, run time, flat token estimate (approx. 4 characters per token); number of projects and files; effective timeouts (project lifetime, grace, build resolution) |

## SPOON analysis, read-only (10 tools)

| Tool | Description |
|------|-------------|
| `list_classes` | all top-level classes (package filter exact, without subpackages; inner classes are not listed) |
| `inspect_class` | class detail incl. methods, fields, annotations |
| `inspect_method` | method detail (signature, parameters, body, annotations) |
| `inspect_field` | field detail |
| `get_file_content` | file content from the snapshot (without line numbers and fingerprint) |
| `get_element_position` | exact position (file, line, column) of an element |
| `search_source` | text search in the source (plain text, **not** a regex); `query` for one term or `queries` array for several literal terms (merged); optional `pathGlob`, `wholeWord`, `caseSensitive`, `limit`/`offset` — paginated results carry `searchId` + a ready-to-use `next` hint for `search_next` |
| `find_references` | all references to a symbol (class/method/field); regex blob fallback over the lite model (untyped) when the type is not in the Spoon model |
| `find_implementations` | implementations of an interface |
| `get_type_hierarchy` | inheritance hierarchy of a class |

## REWRITE edits (15 tools)

All edit tools except `add_package` accept `dryRun` (optional, boolean): preview only,
nothing is written. `transform_project` defaults to `dryRun=true` (bulk edits: review first).

`edit_line` is the line-based text edit (`[EDIT]`); all other edit tools are jsonCasted
Lite Parser structure edits (`[REWRITE]`, byte-exact splices — no reformatting of
untouched code). Every edit is validated against a Spoon model of the result before
writing (`EDIT_BREAKS_COMPILATION` otherwise; see README).

| Tool | Description |
|------|-------------|
| `edit_line` | replace a single line (fingerprint-checked, self-refreshing); byte-exact except that line |
| `rename_symbol` | rename class/method/field; callers updated via typed Spoon references (overrides incl.), optional `updateCallers=false` |
| `replace_method_body` | replace a method **or constructor** body (methodName = class name or `<init>`); anonymous classes on field level are addressable as `Owner$1` |
| `add_method` | add a method; `@Override` added automatically when overriding a supertype (`autoOverride=false` disables) |
| `add_field` | add a field; `validate=false` skips the compile check for this edit (e.g. `final` before ctor assignment) |
| `remove_member` | remove a method/field; `scope` auto-detected; `mode=hard` skips the compile check |
| `add_annotation` | add an annotation |
| `remove_annotation` | remove an annotation |
| `edit_annotation` | change annotation attributes |
| `rewrite_signature` | change a method signature (declaration only or incl. callers as TODO markers); `allowBreakingChanges=true` skips the check |
| `add_package` | create a package directory (optional package-info.java); **no** `dryRun` |
| `add_class` | create a new class/interface/enum |
| `move_class` | move a class to another package (typed import updates) |
| `list_recipes` | list the Lite recipe catalog (id, description, allowedParameters, optional `pattern`); read-only |
| `transform_project` | run one Lite recipe project-wide (`recipeId` + parameters; optional `pattern` hits N targets; `scopeFiles`; external `recipeYaml`/`recipeFile` rejected); dryRun defaults to true |
| `merge_generated` | three-way merge of generated artifacts into project files (sidecar `.gen/<file>.base`; `MERGE` default with per-file conflict report, `WHOLESALE` overwrites); transaction-aware, compile-checked |

## JSON editing (13 tools)

Backed by the MCP-free edit server of jsonCasted_edit (`de.jare.jsoncasted.server.JsonEditServer`).
Edits are in-memory commands until `json_save`; `json_diff` previews pending changes. Parse errors
are reported as `JSON_PARSE_ERROR` with line/column; containment (allowed roots) and resource limits
(max file size, sessions, tree lines, depth, search hits) are enforced server-side.

| Tool | Description |
|------|-------------|
| `json_load` | load a JSON file as a session; optional `descriptorFile` for model-based validation |
| `json_sessions` | list open JSON sessions |
| `json_tree` | render the node tree (ids + names); optional `nodeId` for a subtree |
| `json_get` | node detail by edit id |
| `json_find` | first node with the given member name |
| `json_search` | content search over all nodes (name/value contains), capped hits |
| `json_set_value` | set a node's scalar value (in-memory until `json_save`) |
| `json_undo` / `json_redo` | undo/redo the last edit command |
| `json_diff` | diff against the load/save baseline (writes nothing) |
| `json_save` | write the session to its file (containment-checked) |
| `json_validate` | validate against the model descriptor (core validators otherwise) |
| `json_close` | close a session (unsaved changes are lost) |

## Search sessions (3 tools)

Pagination for `search_source`, `find_references`, `list_classes` (see `docs/KONZEPT-search-pagination.md`).

| Tool | Description |
|------|-------------|
| `search_next` | next page of a search session (`searchId` + optional `limit`); `SEARCH_SESSION_STALE` when the project changed since creation |
| `search_list` | active search sessions of a project |
| `search_close` | discard a search session |

## Transactions (6 tools)

| Tool | Description |
|------|-------------|
| `begin_transaction` | buffer edits instead of writing |
| `commit_transaction` | write everything atomically (incl. buffered deletions) |
| `rollback_transaction` | discard buffered changes and read the snapshot of the affected files back from disk (exception: already created directories remain, AP-1.13) |
| `get_edit_summary` | edit log of the running session |
| `get_transaction_diff` | diff between the frozen state (contents at the first access of the transaction) and the running transaction state; `statOnly` for a file overview; writes nothing |
| `undo_last_edit` | restore the before-state of the last committed lite edit of a project (jc `LiteUndoHistory`); writes the restored files back and pops the history entry |

---

## Statistics

| Category | Count |
|----------|-------|
| Project lifecycle | 10 |
| SPOON analysis (read-only, paginated) | 10 |
| REWRITE edits (jsonCasted Lite Parser) | 15 |
| Generator merge | 1 |
| JSON editing | 13 |
| Search sessions | 3 |
| Transactions | 5 |
| **Total** | **57** |

Compared to 53 tools before the 2026-12-21 cutover: added `merge_generated` +
`search_next`/`search_list`/`search_close`; removed were the plan-based apply path
(4 tools + PlanStore/CommitService/RewriteTransactionManager/ValidationPipeline/
TransactionJournal) and 14 redundant single-purpose read tools.

---

## Known deviations (review 2026-10-25)

- This file contains no parameter schemas; the `inputSchema` in the tool classes is authoritative.
- `reload_java_project`, `unload_java_project`, `reboot_spoon`, `check_project_dirty` change manager state even though their description says `[SPOON]`.
- `find_references`, `search_source` and the caller counting of the edit tools only cover method bodies of top-level types (plus the untyped lite fallback for `find_references`); "no references" is no guarantee.
- The earlier, never registered tools `find_unused_code`, `find_unreachable_code`, `find_deprecated_usages` were deleted (decision D1).
- Details and work packages: [REVIEW-PLAN.md](REVIEW-PLAN.md).

---

## See also

- [ARCHITEKTUR.md](ARCHITEKTUR.md) — layer model and ADRs
- [TESTING.md](TESTING.md) — suite, parallelism, timeouts, skips
