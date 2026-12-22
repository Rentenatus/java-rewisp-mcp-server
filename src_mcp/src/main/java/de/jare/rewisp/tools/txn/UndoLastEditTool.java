/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.txn;

import java.util.List;
import java.util.Map;

import de.jare.rewisp.ProjectManager;
import de.jare.rewisp.api.RewispDriver.UndoResult;
import de.jare.rewisp.edit.EditManager;
import de.jare.rewisp.tools.base.BaseEditTool;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

/**
 * {@code undo_last_edit} — macht den letzten Lite-Edit eines Projekts rueckgaengig
 * (jc {@code LiteUndoHistory}, Member-Snapshots pro Datei).
 */
public class UndoLastEditTool extends BaseEditTool {

    public UndoLastEditTool(ProjectManager manager, EditManager editManager) {
        super(manager);
        this.driver = new de.jare.rewisp.api.DefaultRewispDriver(manager, editManager);
    }

    @Override protected String toolName() { return "undo_last_edit"; }

    @Override protected String toolDescription() {
        return "[TX] Undo the last committed lite edit of a project (jc LiteUndoHistory) — restores the "
                + "file snapshot taken before that edit. Read-only-safe: reports the restored files.";
    }

    @Override protected Map<String, Object> toolProperties() {
        return Map.of("name", Map.of("type", "string", "description", "Project name or alias"));
    }

    @Override protected List<String> toolRequired() { return List.of("name"); }

    @Override
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) {
        UndoResult result = driver.undoLastEdit(arg(request, "name"));
        StringBuilder sb = new StringBuilder("Undone last edit of `").append(result.project()).append("`: ")
                .append(result.note()).append('\n');
        for (String f : result.restoredFiles()) {
            sb.append("  - restored ").append(f).append('\n');
        }
        return ok(sb);
    }
}
