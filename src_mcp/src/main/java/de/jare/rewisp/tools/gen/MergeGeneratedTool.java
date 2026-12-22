/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.gen;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.DefaultRewispDriver;
import de.jare.rewisp.api.RewispDriver;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.tools.base.BaseEditTool;
import de.jare.rewisp.tools.base.ToolCallGuard;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * The {@code MergeGeneratedTool} — merges generated artifacts (model-first code generation) into
 * project files with a three-way structured merge (REWRITE Lite: base = sidecar {@code .gen/<rel>.base},
 * ours = the new artifact, theirs = the current file incl. user edits and pending transaction changes).
 * Additive changes merge cleanly; body conflicts are reported per file, never silently overwritten.
 * Transaction-aware: inside a transaction the writes are buffered and only hit disk on commit
 * (fingerprint precheck + Spoon D2 compile check before anything is written). {@code dryRun} shows the
 * diff without writing.
 *
 * @author Janusch Rentenatus
 */
public class MergeGeneratedTool extends BaseEditTool {

    public MergeGeneratedTool(ProjectManager manager, EditManager editManager) {
        super(manager);
        this.driver = new DefaultRewispDriver(manager, editManager);
    }

    @Override protected String toolName() { return "merge_generated"; }
    @Override protected String toolDescription() {
        return "[jsonCasted Lite Parser] Merges generated artifacts into project files via three-way structured merge "
                + "(base = sidecar .gen/<rel>.base, ours = artifact, theirs = current file with user edits). "
                + "mode 'MERGE' (default) merges additively and reports body conflicts per file; "
                + "'WHOLESALE' overwrites the target. Paths are relative to the project root and may not "
                + "escape it. Transaction-aware (pending changes are the 'theirs' side); dryRun shows the "
                + "diff without writing. Merged Java files must still compile (Spoon D2 check).";
    }
    @Override protected Map<String, Object> toolProperties() {
        return Map.of(
            "name", Map.of("type", "string", "description", "Project name or alias"),
            "artifacts", Map.of("type", "array", "description",
                "Generated artifacts: each entry {\"relativePath\": \"src/main/java/p/Gen.java\", "
                + "\"content\": \"...\", \"mode\": \"MERGE\"|\"WHOLESALE\" (optional, default MERGE)}."),
            "dryRun", Map.of("type", "boolean", "description",
                "If true, only preview the diff - no files are written")
        );
    }
    @Override protected List<String> toolRequired() { return req("name", "artifacts"); }

    @Override
    @SuppressWarnings("unchecked")
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) throws Exception {
        String name = arg(request, "name");
        boolean dryRun = boolArg(request, "dryRun");

        List<RewispDriver.GenArtifactSpec> artifacts = new ArrayList<>();
        Object raw = request.arguments() == null ? null : request.arguments().get("artifacts");
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m)) continue;
                artifacts.add(new RewispDriver.GenArtifactSpec(
                        str(m.get("relativePath")), str(m.get("content")), str(m.get("mode"))));
            }
        }

        var result = driver.mergeGenerated(new RewispDriver.GenMergeRequest(name, artifacts, dryRun));
        ToolCallGuard.noteProject(result.project());
        if (result.dryRun()) {
            return dryRunResult(result.preview(), result.dryRunSnapshot());
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Merge applied [lite]: ").append(result.files().size()).append(" artifact(s), ")
                .append(result.preview().changedFiles()).append(" file(s) changed\n");
        for (var f : result.files()) {
            sb.append("  ").append(f.status()).append(' ').append(f.relativePath());
            if (!f.conflicts().isEmpty()) {
                sb.append(" — conflicts: ").append(f.conflicts());
            }
            if (!f.note().isBlank()) {
                sb.append(" (").append(f.note()).append(')');
            }
            sb.append('\n');
        }
        return ok(sb);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }
}
