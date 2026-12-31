/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.analysis.ReferenceFinder;
import de.jare.rewisp.analysis.SignatureFormatter;
import de.jare.rewisp.analysis.TypeLookup;
import de.jare.rewisp.analysis.TypeNotFoundException;
import de.jare.rewisp.build.BuildContext;
import de.jare.rewisp.build.BuildResolutionException;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.lombok.LombokMemberPredictor;
import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.model.ProjectLoadException;
import de.jare.rewisp.project.ProjectLock;
import de.jare.rewisp.rewrite.RewriteEngine;

import spoon.reflect.declaration.CtClass;
import spoon.reflect.declaration.CtType;

/**
 * Standard implementation of {@link RewispDriver} based on the {@link ProjectManager}.
 * It contains no MCP dependency; the MCP tools and other Java applications use
 * the same class.
 *
 * @author Janusch Rentenatus
 */
public class DefaultRewispDriver implements RewispDriver {

    private final ProjectManager manager;
    private final EditManager editManager;
    private final RewriteEngine engine;
    private final EditPipeline pipeline;

    /** Uses the {@link EditManager} carried by the {@link ProjectManager} (may be {@code null}). */
    public DefaultRewispDriver(ProjectManager manager) {
        this(manager, manager.editManager());
    }

    public DefaultRewispDriver(ProjectManager manager, EditManager editManager) {
        this(manager, editManager, null);
    }

    /** With rewrite engine for the edit operations (without an engine they are not available). */
    public DefaultRewispDriver(ProjectManager manager, EditManager editManager, RewriteEngine engine) {
        this.manager = Objects.requireNonNull(manager, "manager");
        this.editManager = editManager;
        this.engine = engine;
        this.pipeline = new EditPipeline(manager);
    }

    /** The underlying project manager (for extensions in the same process). */
    public ProjectManager manager() {
        return manager;
    }

    // ==================== Projektverwaltung ====================

    @Override
    public ProjectInfo loadProject(LoadRequest request) {
        ProjectEntry entry;
        ProjectLock.lock();
        try {
            entry = manager.load(request.source(), request.alias(), request.expiry(), request.delombok(),
                    request.editable(), request.includeTests(), request.lenientTests(), request.lenient());
        } catch (ProjectLoadException e) {
            throw new RewispException(e.getType(), e.getMessage());
        } finally {
            ProjectLock.unlock();
        }
        return info(entry);
    }

    @Override
    public String unloadProject(String nameOrAlias) {
        ProjectLock.lock();
        try {
            ProjectEntry removed = manager.remove(nameOrAlias);
            return removed == null ? null : removed.name();
        } finally {
            ProjectLock.unlock();
        }
    }

    @Override
    public List<ProjectInfo> listProjects() {
        return manager.list().stream().map(DefaultRewispDriver::info).toList();
    }

    private static ProjectInfo info(ProjectEntry e) {
        int types = e.model() == null ? -1 : e.model().getAllTypes().size();
        return new ProjectInfo(e.name(), e.alias(), types, e.buildType(), e.delomboked(), e.lombokVersion(),
                e.editable(), e.expiryDate(), e.expired());
    }

    @Override
    public ReloadResult reloadProjects(String nameOrAlias, boolean expired) {
        return reloadProjects(nameOrAlias, expired, false);
    }

    @Override
    public ReloadResult reloadProjects(String nameOrAlias, boolean expired, boolean lenient) {
        ProjectLock.lock();
        try {
            // offene TX überlebt den Reload nicht: zurückrollen, damit das nächste
            // begin_transaction nicht mit DOMAIN_ERROR "already active" fehlschlägt
            EditManager em = editManager; // may be null (driver without EditManager)
            boolean txRolledBack = em != null && em.isInTransaction();
            int discarded = txRolledBack ? em.getPendingChangeCount() : 0;
            if (txRolledBack) {
                em.rollbackTransaction();
            }
            var outcome = ProjectOperations.reload(manager, nameOrAlias, expired, lenient);
            List<ProjectInfo> infos = outcome.reloaded().stream()
                    .map(manager::find).filter(Objects::nonNull).map(DefaultRewispDriver::info).toList();
            return new ReloadResult(infos, txRolledBack, discarded, outcome.warnings());
        } finally {
            ProjectLock.unlock();
        }
    }

    @Override
    public void beginTransaction() {
        ProjectLock.lock();
        try {
            TransactionOperations.begin(editManager());
        } finally {
            ProjectLock.unlock();
        }
    }

    @Override
    public CommitResult commitTransaction() {
        ProjectLock.lock();
        try {
            return TransactionOperations.commit(manager, editManager());
        } finally {
            ProjectLock.unlock();
        }
    }

    @Override
    public void rollbackTransaction() {
        ProjectLock.lock();
        try {
            TransactionOperations.rollback(new EditPipeline(manager), editManager());
        } finally {
            ProjectLock.unlock();
        }
    }

    @Override
    public TransactionDiff transactionDiff(boolean statOnly) {
        return TransactionOperations.diff(manager, editManager(), statOnly);
    }

    @Override
    public List<String> editLog() {
        return editManager().getEditLog();
    }

    private EditManager editManager() {
        if (editManager == null) {
            throw new IllegalStateException("no EditManager configured");
        }
        return editManager;
    }

    @Override
    public RenameResult renameSymbol(RenameRequest request) {
        ProjectLock.lock();
        try {
            ProjectEntry entry = readEntry(request.project());
            return RenameOperations.rename(manager, editManager(), engine, pipeline, entry, request);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } finally {
            ProjectLock.unlock();
        }
    }

    /** Action of an edit operation on the current entry; may write files. */
    @FunctionalInterface
    private interface EditAction<T> {
        T run(ProjectEntry entry) throws java.io.IOException;
    }

    /** Runs a mutating operation under the project lock (read entry, execute, unlock). */
    private <T> T editing(String project, EditAction<T> action) {
        ProjectLock.lock();
        try {
            return action.run(readEntry(project));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } finally {
            ProjectLock.unlock();
        }
    }

    @Override
    public ProjectMetadata projectMetadata(String project) {
        return ProjectOperations.metadata(readEntry(project));
    }

    @Override
    public BuildContext refreshBuild(String project) {
        entry(project); // validiert, dass das Projekt existiert
        ProjectLock.lock();
        try {
            return manager.ensureBuildContext(project);
        } catch (BuildResolutionException e) {
            throw new RewispException(ErrorType.BUILD_RESOLUTION_ERROR, e.getMessage());
        } finally {
            ProjectLock.unlock();
        }
    }

    @Override
    public RebootResult reboot() {
        if (editManager == null) {
            throw new IllegalStateException("no EditManager configured");
        }
        ProjectLock.lock();
        try {
            return ProjectOperations.reboot(manager, editManager);
        } finally {
            ProjectLock.unlock();
        }
    }

    @Override
    public DirtyReport checkDirty(String project) {
        ProjectEntry entry = entry(project);
        return ProjectOperations.checkDirty(manager, entry, project);
    }

    @Override
    public TypecheckResult typecheckProject(String project) {
        ProjectEntry entry = readEntry(project);
        var outcome = manager.typecheck(entry.name());
        return new TypecheckResult(entry.name(), outcome.typechecked(), outcome.note(),
                outcome.filesChecked(), outcome.problems());
    }

    @Override
    public EditResult replaceMethodBody(ReplaceBodyRequest request) {
        return editing(request.project(), entry -> ReplaceMethodBodyOperations.replace(manager, editManager(), engine,
                pipeline, entry, request));
    }

    @Override
    public EditResult transformProject(TransformRequest request) {
        return editing(request.project(),
                entry -> TransformProjectOperations.transform(manager, editManager(), engine, pipeline, entry, request));
    }

    @Override
    public GenMergeResult mergeGenerated(GenMergeRequest request) {
        return editing(request.project(),
                entry -> GenMergeOperations.merge(manager, editManager(), pipeline, entry, request));
    }


    @Override
    public SignatureResult rewriteSignature(SignatureRequest request) {
        RewriteSignatureOperations.requireValidMode(request);
        return editing(request.project(), entry -> RewriteSignatureOperations.rewrite(manager, editManager(), engine,
                pipeline, entry, request));
    }


    @Override
    public MoveClassResult moveClass(MoveClassRequest request) {
        return editing(request.project(), entry -> MoveClassOperations.move(manager, editManager(), engine,
                pipeline, entry, request));
    }


    @Override
    public EditResult addMethod(AddMethodRequest request) {
        return editing(request.project(), entry -> AddMethodOperations.add(manager, editManager(), engine, pipeline,
                entry, request));
    }


    @Override
    public EditResult addField(AddFieldRequest request) {
        return editing(request.project(), entry -> AddFieldOperations.add(manager, editManager(), engine, pipeline, entry,
                request));
    }


    @Override
    public AddClassResult addClass(AddClassRequest request) {
        AddClassOperations.requireValid(request);
        return editing(request.project(), entry -> AddClassOperations.add(manager, editManager(), entry, request));
    }


    @Override
    public EditResult addAnnotation(AddAnnotationRequest request) {
        return editing(request.project(), entry -> AnnotationOperations.add(manager, editManager(), engine, pipeline, entry,
                request));
    }


    @Override
    public EditResult editAnnotation(EditAnnotationRequest request) {
        return editing(request.project(), entry -> AnnotationOperations.edit(manager, editManager(), engine, pipeline, entry,
                request));
    }


    @Override
    public EditResult removeAnnotation(RemoveAnnotationRequest request) {
        return editing(request.project(), entry -> AnnotationOperations.remove(manager, editManager(), engine, pipeline, entry,
                request));
    }


    @Override
    public RemoveMemberResult removeMember(RemoveMemberRequest request) {
        return editing(request.project(), entry -> RemoveMemberOperations.remove(manager, editManager(), engine, pipeline,
                entry, request));
    }


    @Override
    public EditLineResult editLine(EditLineRequest request) {
        if (request.lineNumber() < 1) {
            throw new RewispException(ErrorType.DOMAIN_ERROR, "lineNumber must be >= 1");
        }
        return editing(request.project(), entry -> EditLineOperations.edit(manager, editManager(), entry,
                request));
    }


    @Override
    public AddPackageResult addPackage(AddPackageRequest request) {
        AddPackageOperations.requireValid(request);
        return editing(request.project(), entry -> AddPackageOperations.add(manager, editManager(), entry,
                request));
    }


    // ==================== Lesende Analyse ====================

    @Override
    public List<TypeSummary> listClasses(String project, String packageFilter, boolean recursive,
            boolean includeNested) {
        ProjectEntry entry = readEntry(project);
        String filter = packageFilter == null ? null : packageFilter.trim();
        List<CtType<?>> source = includeNested ? TypeLookup.allTypes(entry.model())
                : new ArrayList<CtType<?>>(entry.model().getAllTypes());
        return source.stream()
                .filter(t -> filter == null || filter.isEmpty() || inPackage(t, filter, recursive))
                .sorted(Comparator.comparing(CtType::getQualifiedName))
                .map(t -> new TypeSummary(t.getQualifiedName(), kind(t), t.getMethods().size(), t.isPublic()))
                .toList();
    }

    @Override
    public TypeDetails inspectClass(String project, String className, boolean withJavadoc) {
        ProjectEntry entry = readEntry(project);
        CtType<?> type = type(entry, className, "Class not found: ");

        String doc = withJavadoc ? type.getDocComment() : null;
        String javadoc = doc == null || doc.isBlank() ? null : doc.stripIndent().strip();
        String visibility = type.isPublic() ? "public" : type.isProtected() ? "protected"
                : type.isPrivate() ? "private" : "package-private";
        List<FieldInfo> fields = type.getFields().stream().map(f -> new FieldInfo(
                f.isPublic() ? "public" : f.isProtected() ? "protected" : f.isPrivate() ? "private" : "",
                String.valueOf(f.getType()), f.getSimpleName(), f.isStatic(), f.isFinal())).toList();
        List<String> constructors = type instanceof CtClass<?> cls
                ? cls.getConstructors().stream().filter(c -> !c.isImplicit())
                        .map(c -> SignatureFormatter.constructor(c)).toList()
                : List.of();
        boolean lombokDetected = !entry.delomboked() && LombokMemberPredictor.hasLombokAnnotations(type);
        List<PredictedMember> predicted = lombokDetected
                ? LombokMemberPredictor.predict(type).stream()
                        .sorted(Comparator.comparing(LombokMemberPredictor.PredictedMember::signature))
                        .map(m -> new PredictedMember(String.valueOf(m.kind()), m.signature())).toList()
                : List.of();
        return new TypeDetails(entry.name(), type.getQualifiedName(), kind(type), visibility,
                type.isAbstract(), type.isFinal(), type.isStatic(),
                type.getSuperclass() == null ? null : type.getSuperclass().getQualifiedName(),
                type.getSuperInterfaces().stream().map(i -> i.getQualifiedName()).toList(),
                javadoc, fields, constructors,
                type.getMethods().stream().map(m -> SignatureFormatter.method(m)).toList(),
                type.getNestedTypes().stream().map(n -> n.getQualifiedName()).toList(),
                type.getAnnotations().stream().map(String::valueOf).toList(),
                entry.delomboked(), entry.lombokVersion(), lombokDetected, predicted);
    }

    @Override
    public ReferenceResult findReferences(String project, String className, String memberName,
            String memberKind, List<String> parameterTypes) {
        ProjectEntry entry = readEntry(project);
        try {
            CtType<?> target = type(entry, className, "Type not found: ");
            List<ReferenceFinder.Reference> refs = ReferenceFinder.find(entry.model(), target, memberName,
                    memberKind, parameterTypes, entry.originalProjectDir());
            List<Reference> out = refs.stream()
                    .map(r -> new Reference(r.file(), r.location(), r.owner(), r.description())).toList();
            return new ReferenceResult(entry.name(), out, ReferenceFinder.files(refs).size());
        } catch (RewispException e) {
            // jc-LiteUsageQuery-Fallback: wenn der Typ im Spoon-Modell fehlt (z.B. lenient load mit
            // kaputter Datei), liefern wir untypisierte Regex-Treffer ueber das LiteProject
            if (!de.jare.rewisp.model.ErrorType.TYPE_NOT_FOUND.name().equals(e.code())) throw e;
            return liteUsageFallback(entry, className, memberName, memberKind);
        }
    }

    @Override
    public UndoResult undoLastEdit(String project) {
        ProjectEntry entry = readEntry(project);
        ProjectLock.lock();
        try {
            var history = editManager().undoHistory();
            var committed = history.getCommitted();
            final ProjectEntry baseEntry = entry;
            final java.nio.file.Path root = de.jare.rewisp.util.PathUtils.canonical(entry.originalProjectDir());
            // letzte committete Transaktion, deren Edit in dieses Projekt faellt
            var tx = committed.stream().filter(t -> t.edits().stream().anyMatch(
                            e -> e.description() != null && java.nio.file.Path.of(e.description())
                                    .toAbsolutePath().normalize().startsWith(root)))
                    .reduce((first, second) -> second) // letzte
                    .orElseThrow(() -> new RewispException(
                            de.jare.rewisp.model.ErrorType.NOT_FOUND.name(),
                            "Nothing to undo for project '" + baseEntry.name() + "'."));
            List<String> restored = new ArrayList<>();
            for (var edit : tx.edits()) {
                java.nio.file.Path f = java.nio.file.Path.of(edit.description());
                if (!f.toAbsolutePath().normalize().startsWith(root)) continue;
                String content = de.jare.javaparser.lite.JavaLitePrinter.print(edit.unit());
                entry = editManager().writeFile(entry, f, content, null);
                manager.updateEntry(entry);
                restored.add(f.toString());
            }
            history.undoLastCommitted();
            return new UndoResult(entry.name(), restored, "undone: " + restored.size() + " file(s)");
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } finally {
            ProjectLock.unlock();
        }
    }

    /** Fallback via jc {@code LiteUsageQuery}: regex ueber maskierte Rohtexte, optionaler Import-Filter. */
    private ReferenceResult liteUsageFallback(ProjectEntry entry, String className, String memberName,
                                              String memberKind) {
        try {
            java.nio.file.Path root = de.jare.rewisp.analysis.SpoonModelService.resolveSourceRoot(entry);
            java.nio.file.Path base = root != null ? root : entry.projectDir();
            de.jare.javaparser.lite.LiteProject lp =
                    de.jare.javaparser.lite.JavaLiteProjectService.loadProject(base, entry.name());
            String simple = className.contains(".") ? className.substring(className.lastIndexOf('.') + 1) : className;
            boolean method = memberKind != null && memberKind.toLowerCase().contains("method");
            String regex = "\\b" + java.util.regex.Pattern.quote(memberName)
                    + (method ? "\\s*\\(" : "\\b");
            // Import-Filter nur bei package-qualifiziertem Namen — same-package braucht keinen Import
            String importFilter = className.contains(".") ? simple : null;
            List<de.jare.javaparser.lite.LiteUsageQuery.UsageHit> hits = de.jare.javaparser.lite.LiteUsageQuery
                    .search(lp, java.util.regex.Pattern.compile(regex), importFilter);
            List<Reference> out = hits.stream()
                    .map(h -> new Reference(h.file(), "line " + h.line(), "(lite fallback, untyped)",
                            h.matchedText().trim()))
                    .toList();
            return new ReferenceResult(entry.name(), out,
                    (int) out.stream().map(Reference::file).distinct().count());
        } catch (Exception e) {
            throw new RewispException(de.jare.rewisp.model.ErrorType.DOMAIN_ERROR.name(),
                    "lite usage fallback failed for " + className + "." + memberName + ": " + e.getMessage());
        }
    }

    @Override
    public ImplementationResult findImplementations(String project, String className) {
        ProjectEntry entry = readEntry(project);
        return TypeQueries.findImplementations(entry, type(entry, className, "Type not found: "), className);
    }

    @Override
    public TypeHierarchy typeHierarchy(String project, String className) {
        ProjectEntry entry = readEntry(project);
        return TypeQueries.typeHierarchy(entry, type(entry, className, "Class not found: "));
    }

    @Override
    public MethodOverloads inspectMethod(String project, String className, String methodName, boolean withJavadoc) {
        ProjectEntry entry = readEntry(project);
        return TypeQueries.inspectMethod(entry, type(entry, className, "Class not found: "), className, methodName,
                withJavadoc);
    }

    @Override
    public FieldDetails inspectField(String project, String className, String fieldName, boolean withJavadoc) {
        ProjectEntry entry = readEntry(project);
        return TypeQueries.inspectField(entry, type(entry, className, "Class not found: "), className, fieldName,
                withJavadoc);
    }

    @Override
    public SearchResult searchSource(String project, String query, boolean caseSensitive, int maxResults) {
        return SourceQueries.searchSource(manager, readEntry(project), project, query, caseSensitive, maxResults);
    }

    @Override
    public SearchResult searchSource(String project, java.util.List<String> queries, boolean caseSensitive, int maxResults) {
        return SourceQueries.searchSource(manager, readEntry(project), project, queries, caseSensitive, maxResults);
    }

    @Override
    public SearchResult searchSource(String project, java.util.List<String> queries, boolean caseSensitive,
            int maxResults, String pathGlob, boolean wholeWord) {
        return SourceQueries.searchSource(manager, readEntry(project), project, queries, caseSensitive, maxResults,
                pathGlob, wholeWord);
    }

    // ==================== paged search + sessions (docs/KONZEPT-search-pagination.md) ====================

    private de.jare.rewisp.search.SearchSessions searchSessions() {
        return manager.searchSessions();
    }

    private String snapshotKeyOf(ProjectEntry entry) {
        try {
            var snap = manager.effectiveSnapshot(entry);
            return de.jare.rewisp.search.SearchSessions.snapshotKey(snap == null ? null : snap.id());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Override
    public de.jare.rewisp.search.SearchSessions.Page<SearchHit> searchSourcePaged(String project,
            List<String> queries, boolean caseSensitive, Integer limit, Integer offset,
            String pathGlob, boolean wholeWord) {
        ProjectEntry entry = readEntry(project);
        int lim = de.jare.rewisp.search.SearchSessions.normalizeLimit(limit);
        int off = Math.max(0, offset == null ? 0 : offset);
        String snapKey = snapshotKeyOf(entry);
        var w = SourceQueries.searchSourceWindowed(manager, entry, entry.name(), queries, caseSensitive,
                off, off + lim, pathGlob, wholeWord);
        Map<String, Object> params = de.jare.rewisp.search.SearchSessions.params(
                "queries", List.copyOf(queries), "caseSensitive", caseSensitive,
                "pathGlob", pathGlob, "wholeWord", wholeWord);
        return searchSessions().envelope(entry.name(), de.jare.rewisp.search.SearchSessions.Kind.SEARCH_SOURCE,
                params, snapKey, off, lim, w.matchingLines(), w.hits(),
                Map.of("occurrences", w.occurrences(), "files", w.files()));
    }

    @Override
    public de.jare.rewisp.search.SearchSessions.Page<Reference> findReferencesPaged(String project,
            String className, String memberName, String memberKind, List<String> parameterTypes,
            Integer limit, Integer offset) {
        ProjectEntry entry = readEntry(project);
        int lim = de.jare.rewisp.search.SearchSessions.normalizeLimit(limit);
        int off = Math.max(0, offset == null ? 0 : offset);
        String snapKey = snapshotKeyOf(entry);
        List<Reference> all = findReferences(project, className, memberName, memberKind, parameterTypes)
                .references().stream()
                .sorted(Comparator.comparing(Reference::file).thenComparing(Reference::location))
                .toList();
        int total = all.size();
        int to = Math.min(total, off + lim);
        Map<String, Object> params = de.jare.rewisp.search.SearchSessions.params(
                "className", className, "memberName", memberName, "memberKind", memberKind,
                "parameterTypes", parameterTypes == null ? List.of() : List.copyOf(parameterTypes));
        return searchSessions().envelope(entry.name(), de.jare.rewisp.search.SearchSessions.Kind.FIND_REFERENCES,
                params, snapKey, off, lim, total, all.subList(Math.min(off, total), to));
    }

    @Override
    public de.jare.rewisp.search.SearchSessions.Page<TypeSummary> listClassesPaged(String project,
            String packageFilter, boolean recursive, boolean includeNested, Integer limit, Integer offset) {
        ProjectEntry entry = readEntry(project);
        int lim = de.jare.rewisp.search.SearchSessions.normalizeLimit(limit);
        int off = Math.max(0, offset == null ? 0 : offset);
        String snapKey = snapshotKeyOf(entry);
        List<TypeSummary> all = listClasses(project, packageFilter, recursive, includeNested);
        int total = all.size();
        int to = Math.min(total, off + lim);
        Map<String, Object> params = de.jare.rewisp.search.SearchSessions.params(
                "packageFilter", packageFilter, "recursive", recursive, "includeNested", includeNested);
        return searchSessions().envelope(entry.name(), de.jare.rewisp.search.SearchSessions.Kind.LIST_CLASSES,
                params, snapKey, off, lim, total, all.subList(Math.min(off, total), to));
    }

    @Override
    @SuppressWarnings("unchecked")
    public de.jare.rewisp.search.SearchSessions.Page<?> searchNext(String searchId, Integer limit) {
        ProjectLock.lock();
        try {
            var raw = searchSessions().findRaw(searchId);
            if (raw == null) {
                throw new RewispException(ErrorType.SEARCH_SESSION_NOT_FOUND,
                        "Unknown or expired search session '" + searchId + "'. Re-run the original search.",
                        Map.of("searchId", searchId));
            }
            ProjectEntry entry = readEntry(raw.project());
            String snapKey = snapshotKeyOf(entry);
            var s = searchSessions().require(searchId, snapKey);
            int lim = limit == null ? s.limit() : de.jare.rewisp.search.SearchSessions.normalizeLimit(limit);
            int off = s.nextOffset();
            Map<String, Object> p = s.params();
            return switch (s.kind()) {
                case SEARCH_SOURCE -> searchSourcePaged(raw.project(),
                        (List<String>) p.get("queries"), (Boolean) p.get("caseSensitive"),
                        lim, off, (String) p.get("pathGlob"), (Boolean) p.get("wholeWord"));
                case FIND_REFERENCES -> findReferencesPaged(raw.project(), (String) p.get("className"),
                        (String) p.get("memberName"), (String) p.get("memberKind"),
                        (List<String>) p.get("parameterTypes"), lim, off);
                case LIST_CLASSES -> listClassesPaged(raw.project(), (String) p.get("packageFilter"),
                        (Boolean) p.get("recursive"), (Boolean) p.get("includeNested"), lim, off);
            };
        } finally {
            ProjectLock.unlock();
        }
    }

    @Override
    public List<de.jare.rewisp.search.SearchSessions.SessionInfo> searchList(String project) {
        ProjectEntry entry = readEntry(project);
        return searchSessions().list(entry.name(), snapshotKeyOf(entry));
    }

    @Override
    public boolean searchClose(String searchId) {
        return searchSessions().close(searchId);
    }

    @Override
    public FileContent fileContent(String project, String className, Integer startLine, Integer endLine) {
        if ((startLine != null && startLine < 1) || (endLine != null && endLine < 1)
                || (startLine != null && endLine != null && endLine < startLine)) {
            throw new IllegalArgumentException("startLine/endLine must be >= 1 and endLine >= startLine");
        }
        ProjectEntry entry = readEntry(project);
        return SourceQueries.fileContent(manager, entry, project, type(entry, className, "Type not found: "),
                className, startLine, endLine);
    }

    @Override
    public ElementPosition elementPosition(String project, String className, String element, String elementType) {
        ProjectEntry entry = readEntry(project);
        return SourceQueries.elementPosition(entry, type(entry, className, "Class not found: "), className,
                element.trim(), elementType);
    }

    // ==================== Hilfen ====================

    /**
     * Entry for read-only analysis: Spoon reads only from the Rewrite state (snapshot plus transaction overlay),
     * the model is rebuilt when needed.
     */
    ProjectEntry readEntry(String nameOrAlias) {
        return manager.ensureSpoonModel(entry(nameOrAlias).name());
    }

    /** Finds the project; unknown names are reported as a domain error. */
    ProjectEntry entry(String nameOrAlias) {
        ProjectEntry entry = manager.find(nameOrAlias);
        if (entry == null) {
            throw new RewispException(ErrorType.DOMAIN_ERROR, "no Java project found with name or alias '"
                    + nameOrAlias + "'. Call load_java_project first.");
        }
        return entry;
    }

    private static CtType<?> type(ProjectEntry entry, String className, String messagePrefix) {
        try {
            return TypeLookup.require(entry.model(), className, messagePrefix);
        } catch (TypeNotFoundException e) {
            // Fallback: Shadow-Type aus dem Build-Classpath (Dependency-JARs, z. B. jme3 aus ~/.m2),
            // sofern der Launcher nicht im NoClasspath-Modus laeuft
            CtType<?> shadow = shadowType(entry, e.typeName());
            if (shadow != null) {
                return shadow;
            }
            throw new RewispException(ErrorType.TYPE_NOT_FOUND, e.getMessage(),
                    Map.of("className", e.typeName()));
        }
    }

    /** Shadow-CtType fuer eine Klasse auf dem Classpath (Dependency-JAR), oder {@code null}. */
    private static CtType<?> shadowType(ProjectEntry entry, String className) {
        try {
            if (entry.launcher() == null || entry.launcher().getEnvironment().getNoClasspath()) {
                return null;
            }
            // Type().get(String) liefert nur Modell-Typen; Shadow-Types kommen ueber getTypeDeclaration()
            CtType<?> t = entry.launcher().getFactory().Type()
                    .createReference(className.trim().replace('$', '.')).getTypeDeclaration();
            return t != null && t.isShadow() ? t : null;
        } catch (Exception ex) {
            return null;
        }
    }

    private static boolean inPackage(CtType<?> type, String filter, boolean recursive) {
        if (type.getPackage() == null) return false;
        String pkg = type.getPackage().getQualifiedName();
        return pkg.equals(filter) || (recursive && pkg.startsWith(filter + "."));
    }

    private static TypeKind kind(CtType<?> type) {
        if (type.isClass()) return TypeKind.CLASS;
        if (type.isInterface()) return TypeKind.INTERFACE;
        if (type.isEnum()) return TypeKind.ENUM;
        if (type.isAnnotationType()) return TypeKind.ANNOTATION;
        return TypeKind.TYPE;
    }
}
