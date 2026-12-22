/*
 * MIT License
 *
 * Copyright (c) 2026 Janusch Rentenatus
 */
package de.jare.rewisp.tools.project;

import de.jare.rewisp.tools.base.BaseProjectTool;
import de.jare.rewisp.tools.base.UsageStats;
import de.jare.rewisp.VersionLoader;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * N129: {@code status} — kompakter Server-Ueberblick: Version, Uptime, geladene Projekte,
 * aktive Search-Sessions, aggregierte Usage-Stats.
 */
public class StatusTool extends BaseProjectTool {

    public StatusTool(de.jare.rewisp.ProjectManager manager) {
        super(manager);
    }

    @Override protected String toolName() { return "status"; }

    @Override protected String toolDescription() {
        return "[PROJECT] Server status: MCP server version, uptime, loaded projects, active search "
                + "sessions and aggregated tool usage stats. Read-only.";
    }

    @Override protected Map<String, Object> toolProperties() { return Map.of(); }

    @Override protected List<String> toolRequired() { return List.of(); }

    @Override
    public CallToolResult doHandle(McpSyncServerExchange exchange, CallToolRequest request) {
        StringBuilder sb = new StringBuilder("# rewisp status\n\n");
        sb.append("- **Version:** ").append(VersionLoader.getVersion()).append('\n');
        Instant started = UsageStats.startedAt();
        if (started != null) {
            sb.append("- **Uptime:** ").append(java.time.Duration.between(started, Instant.now()).toMinutes())
                    .append(" min (since ").append(started).append(")\n");
        }

        var projects = driver.listProjects();
        sb.append("- **Loaded projects:** ").append(projects.size()).append('\n');
        for (var p : projects) {
            sb.append("  - **").append(p.name()).append("**");
            if (!p.alias().equals(p.name())) sb.append(" (alias: `").append(p.alias()).append("`)");
            sb.append(" — ").append(p.types()).append(" types, build: ").append(p.build())
                    .append(", editable: ").append(p.editable()).append('\n');
        }

        var sessions = manager.searchSessions().listAll();
        sb.append("- **Active search sessions:** ").append(sessions.size()).append('\n');
        for (var s : sessions) {
            sb.append("  - `").append(s.id()).append("` — ").append(s.kind()).append(" on `")
                    .append(s.project()).append("`, offset ").append(s.offset()).append('\n');
        }

        var rows = UsageStats.snapshot();
        long calls = rows.stream().mapToLong(UsageStats.Row::calls).sum();
        long errors = rows.stream().mapToLong(UsageStats.Row::errors).sum();
        sb.append("- **Tool calls:** ").append(calls).append(" (errors: ").append(errors).append(")\n");

        return ok(sb);
    }
}
