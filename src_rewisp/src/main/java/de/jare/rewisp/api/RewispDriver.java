/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Java interface to the rewisp backend: everything the MCP tools can do can be called here without
 * stdio and without MCP libraries (embedding in other applications). The MCP layer
 * ({@code src_mcp}) is a thin adapter that parses arguments, calls this driver and renders the
 * result as text.
 *
 * <p>Results are immutable records. Domain errors are reported as
 * {@link RewispException}. Multiple parallel calls are allowed; write
 * operations run under the process-wide {@code ProjectLock}.</p>
 *
 * <p>This interface grows step by step: first project management and read-only analysis,
 * then edit operations and transactions.</p>
 *
 * @author Janusch Rentenatus
 */
public interface RewispDriver {

    // ==================== Projektverwaltung ====================

    /** Loads a project (path, file:// URI, Git URL or archive). */
    ProjectInfo loadProject(LoadRequest request);

    /** Removes a project from memory; {@code null} if it was not loaded. */
    String unloadProject(String nameOrAlias);

    /** All loaded projects. */
    List<ProjectInfo> listProjects();

    /**
     * Reloads a project from its original source. With {@code expired=true}, all
     * expired projects are reloaded (plus {@code nameOrAlias}, if given).
     *
     * An open transaction is rolled back first (its pending changes are discarded),
     * so the next begin_transaction works after a reload.
     *
     * @return the reloaded projects and whether a transaction was rolled back
     */
    ReloadResult reloadProjects(String nameOrAlias, boolean expired);

    /**
     * Like {@link #reloadProjects(String, boolean)}, with {@code lenient=true} a project whose
     * source currently does not parse is reloaded leniently (previous model kept, text snapshot
     * refreshed from disk) and reported in {@link ReloadResult#warnings()} instead of failing (N115).
     */
    ReloadResult reloadProjects(String nameOrAlias, boolean expired, boolean lenient);

    /** Reload outcome: reloaded projects plus info about a discarded open transaction. */
    record ReloadResult(List<ProjectInfo> projects, boolean transactionRolledBack, int discardedTxChanges,
            List<String> warnings) {
        public ReloadResult(List<ProjectInfo> projects, boolean transactionRolledBack, int discardedTxChanges) {
            this(projects, transactionRolledBack, discardedTxChanges, List.of());
        }
    }

    /** Numbers and directories of a loaded project. */
    ProjectMetadata projectMetadata(String project);

    /**
     * Resolves the build context (classpath, modules, source roots) when needed. The result is the
     * backend's build context.
     */
    de.jare.rewisp.build.BuildContext refreshBuild(String project);

    /**
     * Discards all projects and resets the edit state (transaction, backups, edit log) to recover from
     * parse errors or a broken model state.
     */
    RebootResult reboot();

    /**
     * Compares the disk state with the last synchronized state (external changes, own
     * edits, changed build files). Changes state: invalid build contexts are discarded.
     */
    DirtyReport checkDirty(String project);

    /**
     * Standalone typecheck of the effective Rewrite state against the project classpath
     * (BUGS N47): distinguishes "parses cleanly" from "compiles cleanly". Read-only.
     */
    TypecheckResult typecheckProject(String project);

    // ==================== Transaktionen ====================

    /** Starts a transaction; following edits are collected in memory until {@link #commitTransaction()}. */
    void beginTransaction();

    /** Atomically writes all collected changes to disk (all or nothing); the transaction ends. */
    CommitResult commitTransaction();

    /** Discards all collected changes; the Rewrite state is re-read from disk. */
    void rollbackTransaction();

    /** What the open transaction would change (diff against the frozen state); writes nothing. */
    TransactionDiff transactionDiff(boolean statOnly);

    /** Log of all edits since loading. */
    List<String> editLog();

    // ==================== Edits ====================

    /**
     * Renames a class, method or field, including all callers (OpenRewrite). With
     * {@code dryRun} nothing is written. Without a rewrite engine on the driver: error {@code OPENREWRITE_REQUIRED}.
     *
     * @throws RewispException {@code TYPE_NOT_FOUND}, {@code SYMBOL_NOT_FOUND}, {@code OVERLOADED_METHOD},
     *                         {@code INVALID_SCOPE}, {@code CLASS_EXISTS}, {@code EDIT_BREAKS_COMPILATION}, ...
     */
    RenameResult renameSymbol(RenameRequest request);

    /**
     * Replaces the entire body of an existing method (OpenRewrite); missing imports are resolved.
     *
     * @throws RewispException {@code INVALID_PARAMS}, {@code METHOD_NOT_FOUND}, {@code SIGNATURE_NOT_FOUND},
     *                         {@code OVERLOADED_METHOD}, {@code NO_BODY}, {@code UNRESOLVED_TYPES}, ...
     */
    EditResult replaceMethodBody(ReplaceBodyRequest request);

    /**
     * Runs a recipe project-wide ({@code transform_project}): either a registered
     * {@code recipeId} with {@code parameters}, or an external declarative OpenRewrite YAML
     * ({@code recipeYaml} inline or {@code recipeFile}). External recipes are resolved against
     * the server classpath only. With {@code dryRun} (default) nothing is written; the preview
     * diff is returned. {@code scopeFiles} optionally limits the run to specific files
     * (relative to the project); empty = whole project.
     *
     * @throws RewispException {@code INVALID_PARAMS} (unknown recipe/parameter, invalid YAML),
     *                         {@code SECURITY_ERROR} (recipeFile outside the allowed roots),
     *                         {@code NO_CHANGES}, {@code EDIT_BREAKS_COMPILATION}, ...
     */
    EditResult transformProject(TransformRequest request);

    /**
     * Merges generated artifacts into project files (three-way structured merge via REWRITE Lite,
     * sidecar {@code .gen/<rel>.base}); transaction-aware: "theirs" is the effective content (disk +
     * pending overlay), writes go through the TX layer with fingerprint precheck and D2 compile check.
     * With {@code dryRun} nothing is written; the preview diff is returned.
     *
     * @throws RewispException {@code INVALID_PARAMS} (empty artifacts, unknown mode),
     *                         {@code SECURITY_ERROR} (artifact path escapes the project),
     *                         {@code EDIT_BREAKS_COMPILATION}, ...
     */
    GenMergeResult mergeGenerated(GenMergeRequest request);


    /**
     * Changes a method's signature (return type and/or parameters); with mode
     * {@code signature_and_callers}, call sites are marked with TODO comments.
     *
     * @throws RewispException {@code INVALID_MODE}, {@code INVALID_PARAMS}, {@code METHOD_NOT_FOUND},
     *                         {@code OVERLOADED_METHOD}, {@code UNRESOLVED_TYPES}, {@code EDIT_BREAKS_COMPILATION}, ...
     */
    SignatureResult rewriteSignature(SignatureRequest request);


    /**
     * Moves a class to another package (package declaration, imports, source file).
     *
     * @throws RewispException {@code TYPE_NOT_FOUND}, {@code CLASS_EXISTS}, {@code NO_SOURCE_ROOT},
     *                         {@code EDIT_BREAKS_COMPILATION}, ...
     */
    MoveClassResult moveClass(MoveClassRequest request);


    /**
     * Adds a method to a class or interface (erasure check, automatic imports).
     *
     * @throws RewispException {@code INVALID_PARAMS}, {@code ERASURE_COLLISION}, {@code UNRESOLVED_TYPES}, ...
     */
    EditResult addMethod(AddMethodRequest request);


    /**
     * Adds a field to a class (duplicate check, automatic imports for type and initializer).
     *
     * @throws RewispException {@code INVALID_PARAMS}, {@code FIELD_EXISTS}, {@code UNRESOLVED_TYPES}, ...
     */
    EditResult addField(AddFieldRequest request);


    /**
     * Creates a new class, enum, interface or abstract class. The generated source text is
     * validated by the OpenRewrite parser and written in normalized form.
     *
     * @throws RewispException {@code INVALID_PARAMS}, {@code INVALID_TYPE}, {@code INVALID_PACKAGE},
     *                         {@code INVALID_CLASS_NAME}, {@code CLASS_EXISTS}, {@code PARSE_ERROR},
     *                         {@code EDIT_BREAKS_COMPILATION}, ...
     */
    AddClassResult addClass(AddClassRequest request);


    /**
     * Adds an annotation to a class, method or field (duplicate and {@code @Override} check).
     *
     * @throws RewispException {@code INVALID_PARAMS}, {@code MISSING_TARGET_NAME}, {@code INVALID_TARGET_TYPE},
     *                         {@code DUPLICATE_ANNOTATION}, {@code OVERLOADED_METHOD}, {@code OVERRIDE_INVALID}, ...
     * @throws IllegalArgumentException if the target method or field does not exist
     */
    EditResult addAnnotation(AddAnnotationRequest request);


    /**
     * Changes the attributes of an existing annotation on a class, method or field.
     *
     * @throws RewispException {@code INVALID_PARAMS}, {@code INVALID_TARGET}, {@code ANNOTATION_NOT_FOUND},
     *                         {@code TARGET_NOT_FOUND}, {@code OVERLOADED_METHOD}, ...
     */
    EditResult editAnnotation(EditAnnotationRequest request);


    /**
     * Removes an annotation from a class, method or field.
     *
     * @throws RewispException {@code INVALID_PARAMS}, {@code INVALID_TARGET}, {@code ANNOTATION_NOT_FOUND},
     *                         {@code TARGET_NOT_FOUND}, {@code OVERLOADED_METHOD}, ...
     */
    EditResult removeAnnotation(RemoveAnnotationRequest request);


    /**
     * Removes a method or field. In {@code safe} mode (default) the call is rejected when references
     * exist; in {@code hard} mode it is removed anyway (without compile check) and the dangling
     * references are reported.
     *
     * @throws RewispException {@code INVALID_SCOPE}, {@code REFERENCES_EXIST}, {@code MEMBER_NOT_FOUND},
     *                         {@code SIGNATURE_NOT_FOUND}, {@code OVERLOADED_METHOD}, ...
     */
    RemoveMemberResult removeMember(RemoveMemberRequest request);


    /**
     * Replaces a single line of a source file (no recipe, direct file edit with fingerprint check).
     * CR characters are removed before the comparison; the written line takes over the file's line ending.
     *
     * @throws RewispException {@code DOMAIN_ERROR} (line outside, file missing, {@code lineNumber < 1}),
     *                         {@code SECURITY_ERROR} (file outside the project), fingerprint conflicts, ...
     */
    EditLineResult editLine(EditLineRequest request);


    /**
     * Creates a package (directory structure), optionally with {@code package-info.java}.
     *
     * @throws RewispException {@code INVALID_PACKAGE}, {@code DOMAIN_ERROR} (package or
     *                         {@code package-info.java} already exists, no source directory)
     */
    AddPackageResult addPackage(AddPackageRequest request);


    // ==================== Lesende Analyse ====================

    /** Lists types of a project, optionally filtered by package. */
    List<TypeSummary> listClasses(String project, String packageFilter, boolean recursive, boolean includeNested);

    /** Details of a type (fields, methods, inheritance, annotations, incl. Lombok prediction if applicable). */
    TypeDetails inspectClass(String project, String className, boolean withJavadoc);

    /** All references to a type or member. */
    ReferenceResult findReferences(String project, String className, String memberName, String memberKind,
            List<String> parameterTypes);

    /** Undoes the last committed lite edit of a project (jc {@code LiteUndoHistory}). */
    UndoResult undoLastEdit(String project);

    /** Implementations of an interface or abstract class (transitive, incl. nested types). */
    ImplementationResult findImplementations(String project, String className);

    /** Superclass chain, all interfaces and all subtypes of a type. */
    TypeHierarchy typeHierarchy(String project, String className);

    /** All overloads of a method incl. signature, modifiers, annotations and body. */
    MethodOverloads inspectMethod(String project, String className, String methodName, boolean withJavadoc);

    /** A field with type, modifiers, initializer and annotations. */
    FieldDetails inspectField(String project, String className, String fieldName, boolean withJavadoc);

    /**
     * Text search in the effective Rewrite state (snapshot, dirty files, transaction overlay).
     *
     * @param maxResults at most this many hit lines are listed; the counters remain exact
     */
    SearchResult searchSource(String project, String query, boolean caseSensitive, int maxResults);

    /** N53: literal search for several terms at once (merged; terms are plain text, never regex). */
    SearchResult searchSource(String project, List<String> queries, boolean caseSensitive, int maxResults);

    /**
     * Paged variant of {@link #searchSource(String, List, boolean, int)} with the uniform search
     * envelope (searchId/offset/limit/total/hasMore/next) — see
     * {@code docs/KONZEPT-search-pagination.md}. {@code limit} default 100, max 1000.
     */
    de.jare.rewisp.search.SearchSessions.Page<SearchHit> searchSourcePaged(String project,
            List<String> queries, boolean caseSensitive, Integer limit, Integer offset,
            String pathGlob, boolean wholeWord);

    /** Paged variant of {@link #findReferences}. */
    de.jare.rewisp.search.SearchSessions.Page<Reference> findReferencesPaged(String project,
            String className, String memberName, String memberKind, List<String> parameterTypes,
            Integer limit, Integer offset);

    /** Paged variant of {@link #listClasses}. */
    de.jare.rewisp.search.SearchSessions.Page<TypeSummary> listClassesPaged(String project,
            String packageFilter, boolean recursive, boolean includeNested, Integer limit, Integer offset);

    /**
     * Continues a paginated search: replays the stored parameters deterministically at the
     * session's next offset and returns the next page. Throws {@code SEARCH_SESSION_NOT_FOUND} /
     * {@code SEARCH_SESSION_STALE} (project changed since creation — re-run the original search).
     */
    de.jare.rewisp.search.SearchSessions.Page<?> searchNext(String searchId, Integer limit);

    /** Active search sessions of a project (for {@code search_list}). */
    List<de.jare.rewisp.search.SearchSessions.SessionInfo> searchList(String project);

    /** Discards a search session ({@code search_close}). */
    boolean searchClose(String searchId);

    /**
     * Like {@link #searchSource(String, List, boolean, int)}, additionally with a glob filter on the
     * project-relative path ({@code pathGlob}, e.g. {@code src/main/&#42;&#42;} or {@code &#42;&#42;/*Test.java};
     * a pattern without {@code /} matches the file name only) and optional whole-word matching
     * ({@code wholeWord}: occurrences at identifier boundaries only).
     */
    SearchResult searchSource(String project, List<String> queries, boolean caseSensitive, int maxResults,
            String pathGlob, boolean wholeWord);

    /**
     * Source text of the file containing a type, incl. fingerprint (for the optimistic locking of
     * {@code edit_line}).
     *
     * @param startLine first line (1-based) or {@code null}
     * @param endLine   last line (inclusive) or {@code null}
     */
    FileContent fileContent(String project, String className, Integer startLine, Integer endLine);

    /**
     * Exact position (file, line, column) of a class, method, constructor or field.
     *
     * @param element     name, for methods/constructors optionally with parameter types ({@code run(String,int)});
     *                    constructor: {@code <init>}
     * @param elementType {@code CLASS}, {@code METHOD}, {@code FIELD}, {@code CONSTRUCTOR} or {@code null}
     *                    (automatic; ambiguous = error {@code AMBIGUOUS_ELEMENT})
     */
    ElementPosition elementPosition(String project, String className, String element, String elementType);

    // ==================== Datentypen ====================

    /**
     * Parameters of {@link #loadProject}.
     *
     * @param source   path, file:// URI, Git URL or archive
     * @param alias    optional alias
     * @param expiry   optional expiry date (otherwise default lifetime)
     * @param delombok {@code true} (default): detect Lombok and delombok
     * @param editable {@code null}: default (editable); {@code false}: read-only
     * @param lenient  {@code true}: a load that fails with PARSE_ERROR because of broken source
     *                 files is retried without those files (excluded from the Spoon model, but
     *                 present in the text snapshot — repairable via edit tools); a warning is
     *                 stored per project (N124)
     */
    record LoadRequest(String source, String alias, Instant expiry, boolean delombok, Boolean editable,
                       Boolean includeTests, boolean lenientTests, boolean lenient) {
        public LoadRequest(String source, String alias, Instant expiry, boolean delombok, Boolean editable) {
            this(source, alias, expiry, delombok, editable, null, false, false);
        }
        public LoadRequest(String source, String alias, Instant expiry, boolean delombok, Boolean editable,
                           Boolean includeTests) {
            this(source, alias, expiry, delombok, editable, includeTests, false, false);
        }
        public LoadRequest(String source, String alias, Instant expiry, boolean delombok, Boolean editable,
                           Boolean includeTests, boolean lenientTests) {
            this(source, alias, expiry, delombok, editable, includeTests, lenientTests, false);
        }
        public static LoadRequest of(String source) {
            return new LoadRequest(source, null, null, true, null, null, false, false);
        }
    }

    /**
     * A loaded project.
     *
     * @param types number of types; {@code -1} when the Spoon model has been released (rebuilt on access)
     */
    record ProjectInfo(String name, String alias, int types, String build, boolean delomboked,
            String lombokVersion, boolean editable, Instant expiry, boolean expired) {
        public boolean modelReleased() {
            return types < 0;
        }
    }

    /** Numbers and directories of a project ({@code analysedDirectory} only for a delomboked project). */
    record ProjectMetadata(String name, String alias, String build, String directory, String analysedDirectory,
            int modulesLoaded, int modulesDetected, long packages, long classes, long interfaces, long enums,
            long methods, long fields) { }

    /** Result of {@link #reboot}. */
    record RebootResult(List<String> removedProjects, int discardedChanges) { }

    /**
     * Result of {@link #checkDirty}. {@code baselineMissing}: there is no usable baseline snapshot
     * (state unknown; {@code changed}/{@code deleted}/{@code added} are then empty). {@code state} is
     * {@code null} when no state is tracked for the project. {@code baselineFiles}: file count of the
     * baseline (load/reload snapshot) the comparison ran against — N49, so a size drift
     * ({@code baselineFiles} vs {@code filesChecked}) is visible in the output.
     * {@code metadataVerified}: AP-8.5 — {@code true} when a clean result comes from the metadata
     * fast path (size/mtime unchanged, no content hashing); {@code false} when a full
     * content-hash comparison ran (or the baseline is missing).
     */
    record DirtyReport(String project, String previousSnapshotId, String currentSnapshotId, boolean baselineMissing,
            int filesChecked, List<String> changed, List<String> deleted, List<String> added, int editedFiles,
            List<String> changedBuildFiles, DirtyFlags state, int baselineFiles, boolean metadataVerified) {
        /** {@code true} when there are external changes to source files. */
        public boolean external() {
            return !changed.isEmpty() || !deleted.isEmpty() || !added.isEmpty();
        }
    }

    /**
     * Result of {@link #typecheckProject}. {@code typechecked=false} means only a parse-level
     * check was possible (e.g. RAW project without classpath); {@code note} explains why.
     * {@code problems} holds the compiler messages (file, line, symbol) when compilation fails.
     */
    record TypecheckResult(String project, boolean typechecked, String note, int filesChecked,
            List<String> problems) { }

    /** State flags of a project. */
    record DirtyFlags(boolean buildModelDirty, boolean classpathDirty, boolean buildFilesChanged,
            boolean requiresFullSemanticRefresh) { }

    /** Result of {@link #commitTransaction()}. */
    record CommitResult(int filesWritten, int filesDeleted) { }

    /**
     * A change of the open transaction. {@code kind} is {@code create}, {@code modify}, {@code delete}
     * or {@code mkdir}; {@code diff} is {@code null} for {@code statOnly} and for kinds without a line diff.
     */
    record FileChange(String kind, String path, int added, int removed, String diff) { }

    /**
     * Result of {@link #transactionDiff}. {@code restored}: touched files that are back at the
     * frozen state. There is no net change when {@code changes} is empty.
     */
    record TransactionDiff(List<FileChange> changes, int files, int added, int removed, int restored) { }

    /**
     * Parameter von {@link #renameSymbol}.
     *
     * @param scope         {@code method} (default), {@code field} or {@code class}
     * @param updateCallers {@code null}/{@code true}: update all callers; {@code false}: declaration only
     */
    record RenameRequest(String project, String className, String oldName, String newName, String scope,
            Boolean updateCallers, boolean dryRun) { }

    /**
     * Result of {@link #renameSymbol}. With {@code dryRun} nothing is written; {@code dryRunSnapshot}
     * is used to render the diff. {@code unresolved} (string literals with the old name) is
     * {@code null} for {@code dryRun}.
     */
    record RenameResult(String project, int declarationsRenamed, int callersUpdated, boolean updateCallers,
            de.jare.rewisp.rewrite.RewriteResult preview, de.jare.rewisp.snapshot.ProjectSnapshot dryRunSnapshot,
            boolean dryRun, de.jare.rewisp.edit.StringLiteralScanner.Result unresolved, int modulesDetected,
            int modulesLoaded) {
        public int changedFiles() {
            return preview.changedFiles().size();
        }
    }

    /** Kind of a type. */
    enum TypeKind { CLASS, INTERFACE, ENUM, ANNOTATION, TYPE }

    /** Short description of a type for {@link #listClasses}. */
    record TypeSummary(String qualifiedName, TypeKind kind, int methods, boolean isPublic) { }

    /** A field in {@link TypeDetails}. */
    record FieldInfo(String visibility, String type, String name, boolean isStatic, boolean isFinal) { }

    /** Member generated by Lombok at compile time, not present in the AST. */
    record PredictedMember(String kind, String signature) { }

    /**
     * Details of a type. {@code visibility} is {@code public}, {@code protected}, {@code private}
     * or {@code package-private}. {@code lombokDetected} only applies when the project is not delomboked.
     */
    record TypeDetails(String project, String qualifiedName, TypeKind kind, String visibility,
            boolean isAbstract, boolean isFinal, boolean isStatic, String superclass,
            List<String> interfaces, String javadoc, List<FieldInfo> fields, List<String> constructors,
            List<String> methods, List<String> nestedTypes, List<String> annotations,
            boolean delomboked, String lombokVersion, boolean lombokDetected,
            List<PredictedMember> predictedMembers) { }

    /** A reference to a symbol. {@code file} is {@code null} when no position is known. */
    record Reference(String file, String location, String owner, String description) { }

    /** Result of {@link #findImplementations}; all lists are sorted. */
    record ImplementationResult(String project, List<String> concrete, List<String> abstractTypes,
            List<String> subInterfaces) {
        public boolean isEmpty() {
            return concrete.isEmpty() && abstractTypes.isEmpty() && subInterfaces.isEmpty();
        }
    }

    /** Entry with indentation depth (0 = direct) in the type hierarchy. */
    record HierarchyNode(String name, String kind, int depth) { }

    /**
     * Result of {@link #typeHierarchy}. {@code superclasses} starts with the direct superclass;
     * {@code interfaces} and {@code subtypes} are in output order (depth for indentation);
     * {@code kind} is empty for interfaces.
     */
    record TypeHierarchy(String project, String qualifiedName, List<String> superclasses,
            List<HierarchyNode> interfaces, List<HierarchyNode> subtypes) { }

    /** A method in {@link MethodOverloads}. {@code body} is {@code null} for abstract/native methods. */
    record MethodDetails(String signature, String javadoc, String returnType, int parameterCount,
            String visibility, boolean isStatic, boolean isAbstract, boolean isFinal,
            List<String> annotations, String body) { }

    /** Result of {@link #inspectMethod}: one entry per overload. */
    record MethodOverloads(String project, List<MethodDetails> overloads) { }

    /** Result of {@link #inspectField}. {@code initializer} is {@code null} when there is no initializer. */
    record FieldDetails(String project, String javadoc, String type, String visibility, boolean isStatic,
            boolean isFinal, boolean isTransient, boolean isVolatile, String initializer,
            List<String> annotations) { }

    /** Hit line of the text search ({@code file} with forward slashes, {@code line} 1-based). */
    record SearchHit(String file, int line, String text) { }

    /**
     * Result of {@link #searchSource}: {@code hits} is limited to {@code maxResults},
     * {@code matchingLines} counts all hit lines, {@code occurrences} all occurrences.
     */
    record SearchResult(String project, List<SearchHit> hits, int occurrences, int matchingLines, int files) { }

    /**
     * Result of {@link #fileContent}: {@code lines} contains the lines {@code from..to}
     * (1-based, inclusive); {@code fingerprint} is {@code null} when unknown.
     */
    record FileContent(String project, String path, String absolutePath, String fingerprint, int totalLines,
            int from, int to, List<String> lines) { }

    /** Result of {@link #elementPosition}; {@code kind} is the Spoon element type (e.g. {@code CtMethodImpl}). */
    record ElementPosition(String project, String kind, String file, int line, int column, String fingerprint) { }

    /** Result of {@link #findReferences}. */
    record ReferenceResult(String project, List<Reference> references, int fileCount) { }

    /** Result of {@link #undoLastEdit}: restored files + note. */
    record UndoResult(String project, List<String> restoredFiles, String note) { }

    /**
     * Common result of the rewrite edits. With {@code dryRun} nothing is written; {@code dryRunSnapshot}
     * is used to render the diff. {@code importsAdded} are the automatically added imports (never
     * {@code null}).
     */
    record EditResult(String project, de.jare.rewisp.rewrite.RewriteResult preview,
            de.jare.rewisp.snapshot.ProjectSnapshot dryRunSnapshot, boolean dryRun, int modulesDetected,
            int modulesLoaded, List<String> importsAdded) {
        public int changedFiles() {
            return preview.changedFiles().size();
        }
    }

    /**
     * Parameters of {@link #transformProject}: either {@code recipeId} + {@code parameters}, or an
     * external YAML recipe ({@code recipeYaml} inline, or {@code recipeFile} — allowed only inside
     * the project directory or under {@code ~/.rewisp/recipes}). {@code recipeName} selects one
     * recipe when the YAML defines several. {@code dryRun} defaults to {@code true} at the tool level.
     */
    record TransformRequest(String project, String recipeId, Map<String, String> parameters,
            String recipeYaml, String recipeFile, String recipeName, boolean dryRun,
            List<String> scopeFiles) {
        public TransformRequest {
            parameters = parameters == null ? Map.of() : Map.copyOf(parameters);
            scopeFiles = scopeFiles == null ? List.of() : List.copyOf(scopeFiles);
        }
    }

    /** One generated artifact of {@link #mergeGenerated}: path relative to the project root, content, mode. */
    record GenArtifactSpec(String relativePath, String content, String mode) {
        public GenArtifactSpec {
            mode = mode == null || mode.isBlank() ? "MERGE" : mode;
        }
    }

    /** Parameters of {@link #mergeGenerated}. */
    record GenMergeRequest(String project, List<GenArtifactSpec> artifacts, boolean dryRun) {
        public GenMergeRequest {
            artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
        }
    }

    /**
     * Result of {@link #mergeGenerated}: per-file merge reports plus the usual preview/dry-run data.
     */
    record GenMergeResult(String project, de.jare.rewisp.rewrite.RewriteResult preview,
            de.jare.rewisp.snapshot.ProjectSnapshot dryRunSnapshot, boolean dryRun,
            List<FileMergeReport> files, int modulesDetected, int modulesLoaded) {

        /** Per-file merge report (mirrors the jc {@code GenRunReport.FileReport} semantics). */
        public record FileMergeReport(String relativePath, String status, String mode, List<String> conflicts,
                boolean sidecarUpdated, String note) {
        }
    }

    /**
     * Parameter von {@link #replaceMethodBody}.
     *
     * @param signature comma-separated parameter types to select an overload; {@code null}/empty: unique
     * @param newBody   new body without enclosing braces
     * @param imports   optional fully qualified imports for disambiguation; {@code null} same as empty
     */
    record ReplaceBodyRequest(String project, String className, String methodName, String signature,
            String newBody, List<String> imports, boolean dryRun) { }

    /**
     * Parameter von {@link #rewriteSignature}.
     *
     * @param newReturnType        {@code null}: return type unchanged
     * @param newParameters        {@code null}: parameters unchanged; empty: remove all parameters
     * @param mode                 {@code signature_only} or {@code signature_and_callers} (default, {@code null})
     * @param allowBreakingChanges {@code true}: apply the change even if callers no longer compile afterwards
     */
    record SignatureRequest(String project, String className, String methodName, String newReturnType,
            String newParameters, String mode, List<String> imports, boolean allowBreakingChanges,
            boolean dryRun) { }

    /**
     * Result of {@link #rewriteSignature}. {@code unchanged}: the signature was already as requested, nothing
     * was changed ({@code edit} is then {@code null}). {@code oldParameters} is the previous parameter list
     * ({@code Type name, ...}), {@code newDeclaration} the new declaration without modifiers.
     */
    record SignatureResult(String project, boolean unchanged, String oldParameters, String newDeclaration,
            String mode, int callersUpdated, EditResult edit) { }

    /** Parameter von {@link #moveClass}. */
    record MoveClassRequest(String project, String className, String newPackage, boolean dryRun) { }

    /**
     * Result of {@link #moveClass}. {@code alreadyThere}: the class is already in the target package, nothing was
     * changed ({@code edit} is then {@code null}). {@code movedTo}: package + simple name of the class at the target.
     * {@code deletionDeferred}: the old file is only deleted when
     * the open transaction is committed.
     */
    record MoveClassResult(String project, boolean alreadyThere, String movedTo, int importsUpdated,
            boolean deletionDeferred, EditResult edit) { }

    /**
     * Parameter von {@link #addMethod}.
     *
     * @param parameters comma-separated {@code Type name} pairs; {@code null}/empty: no parameters
     * @param modifiers  optional modifiers (e.g. {@code public static})
     * @param body       optional body without braces; for interfaces without body abstract, with body {@code default}
     */
    record AddMethodRequest(String project, String className, String methodName, String returnType,
            String parameters, String modifiers, String body, List<String> imports, boolean dryRun,
            boolean autoOverride) {
        /** Legacy constructor: @Override wird automatisch gesetzt (default). */
        public AddMethodRequest(String project, String className, String methodName, String returnType,
                String parameters, String modifiers, String body, List<String> imports, boolean dryRun) {
            this(project, className, methodName, returnType, parameters, modifiers, body, imports, dryRun, true);
        }
    }

    /**
     * Parameter von {@link #addField}.
     *
     * @param modifiers   optional modifiers (e.g. {@code private static final})
     * @param initializer optional initializer expression
     */
    record AddFieldRequest(String project, String className, String fieldName, String type, String modifiers,
            String initializer, List<String> imports, boolean dryRun, boolean validate) {
        /** Legacy constructor: compile check stays enabled (default). */
        public AddFieldRequest(String project, String className, String fieldName, String type, String modifiers,
                String initializer, List<String> imports, boolean dryRun) {
            this(project, className, fieldName, type, modifiers, initializer, imports, dryRun, true);
        }
    }

    /**
     * Parameter von {@link #addClass}.
     *
     * @param type       {@code class} (default, {@code null}), {@code enum}, {@code interface} or {@code abstract}
     * @param visibility {@code public} (default, {@code null}/empty) or {@code package}
     * @param body       optional class body (members)
     */
    record AddClassRequest(String project, String packageName, String className, String type, String visibility,
            String body, List<String> imports, boolean dryRun) { }

    /**
     * Result of {@link #addClass}. {@code content} is the (normalized) source text of the new file
     * {@code file}; with {@code dryRun} nothing was written.
     */
    record AddClassResult(String project, boolean dryRun, java.nio.file.Path file, String content,
            int modulesDetected, int modulesLoaded) { }

    /**
     * Parameter von {@link #addAnnotation}.
     *
     * @param targetType {@code class}, {@code method} or {@code field}
     * @param targetName method or field name; {@code null} for {@code class}
     * @param attributes optional {@code key=value} pairs
     */
    record AddAnnotationRequest(String project, String targetType, String className, String targetName,
            String annotation, String attributes, boolean dryRun) { }

    /**
     * Parameter von {@link #editAnnotation}.
     *
     * @param targetType {@code class} (default, {@code null}), {@code method} or {@code field}
     * @param targetName method or field name; {@code null} for {@code class}
     */
    record EditAnnotationRequest(String project, String targetType, String className, String targetName,
            String annotation, String newAttributes, boolean dryRun) { }

    /**
     * Parameter von {@link #removeAnnotation}.
     *
     * @param targetType {@code class}, {@code method} or {@code field}
     * @param targetName method or field name; {@code null} for {@code class}
     */
    record RemoveAnnotationRequest(String project, String targetType, String className, String targetName,
            String annotation, boolean dryRun) { }

    /**
     * Parameter von {@link #removeMember}.
     *
     * @param scope     {@code method} (default, {@code null}) or {@code field}
     * @param mode      {@code safe} (default) or {@code hard}
     * @param signature comma-separated parameter types to select an overload; {@code null}/empty: unique
     */
    record RemoveMemberRequest(String project, String className, String memberName, String scope, String mode,
            String signature, boolean dryRun) { }

    /**
     * Result of {@link #removeMember}. {@code danglingReferences}: references that no longer compile after a
     * {@code hard} removal; {@code stringReferences}: prepared lines for
     * string literals with the member name (determined after writing, empty for {@code dryRun}).
     */
    record RemoveMemberResult(EditResult edit, boolean hard, List<String> danglingReferences,
            List<String> stringReferences) { }

    /**
     * Parameter von {@link #editLine}.
     *
     * @param file                path relative to the source root or absolute
     * @param lineNumber          1-based
     * @param newContent          new line content without line ending; {@code null} same as empty
     * @param expectedFingerprint optional, for optimistic locking
     */
    record EditLineRequest(String project, String file, int lineNumber, String newContent,
            String expectedFingerprint, boolean dryRun, boolean validate) {
        public EditLineRequest(String project, String file, int lineNumber, String newContent,
                String expectedFingerprint, boolean dryRun) {
            this(project, file, lineNumber, newContent, expectedFingerprint, dryRun, true);
        }
    }

    /**
     * Result of {@link #editLine}. {@code oldLine}/{@code newLine} are the line before and after the change
     * (without line ending); with {@code dryRun} nothing was written.
     */
    record EditLineResult(String project, boolean dryRun, java.nio.file.Path file, int lineNumber, String oldLine,
            String newLine, int modulesDetected, int modulesLoaded) { }

    /** Parameter von {@link #addPackage}. */
    record AddPackageRequest(String project, String packageName, boolean generatePackageInfo, boolean dryRun) { }

    /**
     * Result of {@link #addPackage}. {@code sourceRoot} is the source root, {@code packageDir} the
     * (new) package directory; with {@code dryRun} nothing was written.
     */
    record AddPackageResult(String project, boolean dryRun, java.nio.file.Path sourceRoot,
            java.nio.file.Path packageDir, boolean packageInfoCreated, int modulesDetected, int modulesLoaded) { }
}
