/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import de.jare.javaparser.lite.JavaLiteParserService;
import de.jare.javaparser.lite.JavaLitePrinter;
import de.jare.javaparser.lite.LiteCompilationUnit;
import de.jare.javaparser.lite.merge.LiteNorm;
import de.jare.javaparser.lite.merge.LiteThreeWayMerger;
import de.jare.javaparser.lite.merge.MergeConflict;
import de.jare.javaparser.lite.merge.MergeResult;
import de.jare.jsoncasted.gen.OverwriteMode;
import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.rewrite.RewriteResult;
import de.jare.rewisp.rewrite.RewrittenFile;
import de.jare.rewisp.snapshot.ContentHasher;
import de.jare.rewisp.util.PathUtils;

/**
 * Generator merge (Phase 6 of the REWRITE-Lite cutover): merges generated artifacts into project files
 * via the jc three-way merge ({@link LiteThreeWayMerger}) and wires it into the transaction layer —
 * "theirs" is the effective content (disk + pending transaction overlay), writes go through
 * {@link EditPipeline#writeAll} (fingerprint precheck, transaction-aware) and the D2 compile check runs
 * on the merged Java files before anything is written.
 *
 * <p>Sidecar {@code .gen/<rel>.base} (snapshot of the last generator emission) lives inside the project
 * root; the snapshot only tracks {@code .java} sources, so sidecars never show up as external changes.
 * Per-file abort policy (mirrors jc {@code MergeEngine}): unparseable theirs/ours/merge-result → ERROR,
 * old content kept; missing or unparseable sidecar → additive-only fallback. {@code WHOLESALE} artifacts
 * overwrite the target directly (still compile-checked).</p>
 *
 * @author Janusch Rentenatus
 */
public final class GenMergeOperations {

    /** Sidecar folder inside the project root (jc concept §6.5). */
    public static final String SIDECAR_FOLDER = ".gen";
    /** Sidecar suffix appended to the target file's relative path. */
    public static final String BASE_SUFFIX = ".base";

    private GenMergeOperations() {
    }

    /**
     * Merges the artifacts of {@code request} into the project. With {@code dryRun} nothing is written;
     * the preview diff is returned together with the effective snapshot.
     */
    public static RewispDriver.GenMergeResult merge(ProjectManager manager, EditManager editManager,
            EditPipeline pipeline, ProjectEntry entry, RewispDriver.GenMergeRequest request) throws IOException {
        if (request.artifacts() == null || request.artifacts().isEmpty()) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "merge_generated needs a non-empty 'artifacts' list.",
                    EditSupport.ctx("tool", "merge_generated"));
        }
        Path root = PathUtils.canonical(entry.originalProjectDir());
        Path sidecarRoot = root.resolve(SIDECAR_FOLDER).normalize();
        Map<Path, String> pending = editManager.getPendingChanges();

        Map<Path, String> changes = new LinkedHashMap<>();
        List<RewispDriver.GenMergeResult.FileMergeReport> reports = new ArrayList<>();
        for (RewispDriver.GenArtifactSpec artifact : request.artifacts()) {
            reports.add(mergeOne(entry, editManager, root, sidecarRoot, pending, artifact, changes));
        }

        ContentHasher hasher = new ContentHasher();
        Map<Path, RewrittenFile> changed = new LinkedHashMap<>();
        for (Map.Entry<Path, String> e : changes.entrySet()) {
            changed.put(e.getKey(), new RewrittenFile(e.getValue(), hasher.sha256(e.getValue()),
                    Files.isRegularFile(e.getKey()) ? "MODIFY" : "CREATE"));
        }
        RewriteResult preview = new RewriteResult(changed, Set.of(), Set.of(), List.of());

        // D2 compile check only over the merged Java files (sidecars are not compiled)
        Map<Path, RewrittenFile> javaOnly = new LinkedHashMap<>();
        for (Map.Entry<Path, RewrittenFile> e : changed.entrySet()) {
            if (e.getKey().toString().endsWith(".java")) javaOnly.put(e.getKey(), e.getValue());
        }
        if (!javaOnly.isEmpty()) {
            EditSupport.requireCompiles(pipeline, entry,
                    new RewriteResult(javaOnly, Set.of(), Set.of(), List.of()), Map.of(),
                    EditSupport.DEFAULT_COMPILE_HINT);
        }

        if (request.dryRun()) {
            return new RewispDriver.GenMergeResult(entry.name(), preview, manager.effectiveSnapshot(entry), true,
                    reports, entry.modulesDetected(), entry.modulesLoaded());
        }
        // writeAll schreibt Temp-Dateien (X.mcp-tmp) ins Zielverzeichnis — bei neuen Dateien
        // (z.B. Sidecar .gen/...) muss das Parent erst angelegt werden
        for (Path p : changes.keySet()) {
            Path parent = p.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        }
        ProjectEntry updated = pipeline.writeAll(entry, editManager, changes);
        editManager.logEdit("merge_generated (lite): " + reports.size() + " artifact(s), "
                + changes.size() + " file(s) written");
        return new RewispDriver.GenMergeResult(updated.name(), preview, null, false, reports,
                updated.modulesDetected(), updated.modulesLoaded());
    }

    /** Merges one artifact; returns its report and collects writes into {@code changes}. */
    private static RewispDriver.GenMergeResult.FileMergeReport mergeOne(ProjectEntry entry, EditManager editManager,
            Path root, Path sidecarRoot, Map<Path, String> pending, RewispDriver.GenArtifactSpec artifact,
            Map<Path, String> changes) throws IOException {
        String rel = artifact.relativePath();
        if (rel == null || rel.isBlank()) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Artifact 'relativePath' must not be empty.", EditSupport.ctx("tool", "merge_generated"));
        }
        Path relPath = Path.of(rel.replace('\\', '/')).normalize();
        if (relPath.isAbsolute() || relPath.startsWith("..")) {
            throw new RewispException(ErrorType.SECURITY_ERROR,
                    "Artifact path escapes the project root: " + rel,
                    EditSupport.ctx("tool", "merge_generated", "relativePath", rel));
        }
        Path target = root.resolve(relPath).normalize();
        if (!target.startsWith(root) || !EditSupport.isInsideProject(entry, target)) {
            throw new RewispException(ErrorType.SECURITY_ERROR,
                    "Artifact path escapes the project root: " + rel,
                    EditSupport.ctx("tool", "merge_generated", "relativePath", rel));
        }
        Path base = sidecarRoot.resolve(relPath + BASE_SUFFIX).normalize();
        if (!base.startsWith(sidecarRoot)) {
            throw new RewispException(ErrorType.SECURITY_ERROR,
                    "Sidecar path escapes the sidecar dir: " + rel,
                    EditSupport.ctx("tool", "merge_generated", "relativePath", rel));
        }
        OverwriteMode mode = artifact.mode() == null || artifact.mode().isBlank()
                ? OverwriteMode.MERGE
                : OverwriteMode.getByName(artifact.mode().trim().toUpperCase());
        if (mode == null) {
            throw new RewispException(ErrorType.INVALID_PARAMS,
                    "Unknown mode '" + artifact.mode() + "' — use MERGE or WHOLESALE.",
                    EditSupport.ctx("tool", "merge_generated", "relativePath", rel, "mode", artifact.mode()));
        }
        String oursContent = artifact.content() == null ? "" : artifact.content();
        Path targetKey = PathUtils.canonical(target);

        boolean exists = Files.isRegularFile(target) || pending.containsKey(targetKey);
        if (!exists) {
            changes.put(target, oursContent);
            changes.put(base, oursContent);
            return new RewispDriver.GenMergeResult.FileMergeReport(rel, "CREATED", mode.name(), List.of(), true, "");
        }
        if (mode == OverwriteMode.WHOLESALE) {
            changes.put(target, oursContent);
            changes.put(base, oursContent);
            return new RewispDriver.GenMergeResult.FileMergeReport(rel, "OK", mode.name(), List.of(), true,
                    "wholesale overwrite");
        }

        String theirsText = EditSupport.readCurrent(editManager, target);
        LiteCompilationUnit theirs = JavaLiteParserService.parse(theirsText);
        if (LiteNorm.hasErrors(theirs)) {
            return new RewispDriver.GenMergeResult.FileMergeReport(rel, "ERROR", mode.name(), List.of(), false,
                    "current file unparseable — skipped, old content kept");
        }
        LiteCompilationUnit ours = JavaLiteParserService.parse(oursContent);
        if (LiteNorm.hasErrors(ours)) {
            return new RewispDriver.GenMergeResult.FileMergeReport(rel, "ERROR", mode.name(), List.of(), false,
                    "generated content unparseable — skipped, old content kept");
        }
        Path baseKey = PathUtils.canonical(base);
        String baseText = pending.containsKey(baseKey) ? pending.get(baseKey)
                : (Files.isRegularFile(base) ? de.jare.rewisp.util.SourceFiles.readText(base) : null);
        LiteCompilationUnit baseUnit = null;
        String note;
        if (baseText != null) {
            baseUnit = JavaLiteParserService.parse(baseText);
            if (LiteNorm.hasErrors(baseUnit)) {
                note = "sidecar unparseable — additive-only fallback";
                baseUnit = null;
            } else {
                note = "";
            }
        } else {
            note = "no sidecar — additive-only fallback";
        }

        MergeResult result = LiteThreeWayMerger.merge(baseUnit, ours, theirs);
        String mergedText = JavaLitePrinter.print(result.getMerged());
        LiteCompilationUnit check = JavaLiteParserService.parse(mergedText);
        List<String> conflicts = new ArrayList<>();
        for (MergeConflict c : result.getConflicts()) {
            conflicts.add(c.toString());
        }
        if (LiteNorm.hasErrors(check)) {
            return new RewispDriver.GenMergeResult.FileMergeReport(rel, "ERROR", mode.name(), conflicts, false,
                    "merge result unparseable — aborted, old content kept");
        }
        changes.put(target, mergedText);
        changes.put(base, oursContent);
        return new RewispDriver.GenMergeResult.FileMergeReport(rel,
                result.isAdditiveOnly() ? "OK_ADDITIVE" : "OK", mode.name(), conflicts, true, note);
    }
}
