/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.api;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.Map;

import de.jare.rewisp.analysis.TypeLookup;
import de.jare.rewisp.analysis.TypeNotFoundException;
import de.jare.rewisp.model.ErrorType;
import de.jare.rewisp.model.ProjectEntry;
import de.jare.rewisp.rewrite.RewriteResult;
import de.jare.rewisp.util.PathUtils;

import spoon.reflect.declaration.CtType;

/**
 * Common helpers of the edit operations ({@code XxxOperations}): error context, type lookup, source file and the
 * standard preview/write flow via the {@link EditPipeline}.
 *
 * @author Janusch Rentenatus
 */
final class EditSupport {

    /** Standard hint at the end of the rejection by the compile check. */
    static final String DEFAULT_COMPILE_HINT = "(Disable this check with -Dedit.validate=false.)";

    private EditSupport() {
    }

    /** Builds a (null-tolerant, ordered) context map from key-value pairs. */
    static Map<String, Object> ctx(Object... pairs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            m.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return m;
    }

    /**
     * True when the file (after resolving {@code ..} and symlinks) lies under the project directory.
     * Containment check for all write paths built from user input (ED:E-51).
     */
    static boolean isInsideProject(ProjectEntry entry, Path file) {
        if (file == null) {
            return false;
        }
        Path real = PathUtils.canonical(file);
        for (Path root : new Path[] {entry.originalProjectDir(), entry.projectDir()}) {
            if (root != null && real.startsWith(PathUtils.canonical(root))) {
                return true;
            }
        }
        return false;
    }

    /** Looks up the type; an unknown type is reported as {@code TYPE_NOT_FOUND}. */
    static CtType<?> requireType(ProjectEntry entry, String className) {
        try {
            return TypeLookup.require(entry.model(), className, "Type not found: ");
        } catch (TypeNotFoundException e) {
            throw new RewispException(ErrorType.TYPE_NOT_FOUND, e.getMessage(), ctx("className", e.typeName()));
        }
    }

    /**
     * D2 compile check for lite edits (Spoon-based, unchanged): throws EDIT_BREAKS_COMPILATION when
     * the change would break the project build — nothing is written then. Runs for dry runs too.
     */
    static void requireCompiles(EditPipeline pipeline, ProjectEntry entry, RewriteResult preview,
            Map<Path, Path> fileMoves, String hint) {
        // validateEdit arbeitet mit projekt-relativen Snapshot-Keys — absolute Lite-Pfade relativieren
        Map<Path, de.jare.rewisp.rewrite.RewrittenFile> relChanged = new LinkedHashMap<>();
        for (Map.Entry<Path, de.jare.rewisp.rewrite.RewrittenFile> e : preview.changedFiles().entrySet()) {
            relChanged.put(PathUtils.relativizeFromRoot(entry.originalProjectDir(), e.getKey()), e.getValue());
        }
        Set<Path> relDeleted = new java.util.LinkedHashSet<>();
        for (Path d : preview.deletedFiles()) {
            relDeleted.add(PathUtils.relativizeFromRoot(entry.originalProjectDir(), d));
        }
        Map<Path, Path> relMoves = new LinkedHashMap<>();
        for (Map.Entry<Path, Path> e : fileMoves.entrySet()) {
            relMoves.put(PathUtils.relativizeFromRoot(entry.originalProjectDir(), e.getKey()),
                    PathUtils.relativizeFromRoot(entry.originalProjectDir(), e.getValue()));
        }
        pipeline.rejectIfNotCompiling(entry,
                new RewriteResult(relChanged, relDeleted, preview.createdFiles(), preview.diagnostics()),
                relMoves, hint);
    }

    /** Source file of the type or {@code null} when it is not known. */
    static Path sourceFile(CtType<?> type) {
        return type.getPosition().getFile() != null ? type.getPosition().getFile().toPath() : null;
    }

    /**
     * Current content of {@code file}: pending changes of an active transaction (e.g. after
     * {@code move_class} the file exists only at its new path in the overlay) take precedence over the disk.
     */
    static String readCurrent(de.jare.rewisp.edit.EditManager editManager, Path file) throws java.io.IOException {
        String pending = editManager.getPendingChanges().get(PathUtils.canonical(file));
        return pending != null ? pending : de.jare.rewisp.util.SourceFiles.readText(file);
    }

}
