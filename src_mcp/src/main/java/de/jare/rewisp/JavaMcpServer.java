/*
 * MIT License
 *
 * Copyright (c) 2026 Alejandro Ferreira
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

package de.jare.rewisp;

import java.nio.file.StandardCopyOption;
import java.util.stream.Collectors;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;

import de.jare.rewisp.tools.base.ToolCallGuard;
import de.jare.rewisp.tools.edit.AddAnnotationTool;
import de.jare.rewisp.tools.edit.AddClassTool;
import de.jare.rewisp.tools.edit.AddFieldTool;
import de.jare.rewisp.tools.edit.AddMethodTool;
import de.jare.rewisp.tools.edit.AddPackageTool;
import de.jare.rewisp.tools.edit.EditAnnotationTool;
import de.jare.rewisp.tools.edit.EditLineTool;
import de.jare.rewisp.tools.edit.MoveClassTool;
import de.jare.rewisp.tools.edit.RemoveAnnotationTool;
import de.jare.rewisp.tools.edit.RemoveMemberTool;
import de.jare.rewisp.tools.edit.RenameSymbolTool;
import de.jare.rewisp.tools.edit.ReplaceMethodBodyTool;
import de.jare.rewisp.tools.edit.RewriteSignatureTool;
import de.jare.rewisp.tools.project.CheckProjectDirtyTool;
import de.jare.rewisp.tools.project.ListLoadedProjectsTool;
import de.jare.rewisp.tools.project.LoadJavaProjectTool;
import de.jare.rewisp.tools.project.ProjectMetadataTool;
import de.jare.rewisp.tools.project.ProjectRefreshBuildTool;
import de.jare.rewisp.tools.project.RebootSpoonTool;
import de.jare.rewisp.tools.project.ReloadJavaProjectTool;
import de.jare.rewisp.tools.project.UnloadJavaProjectTool;
import de.jare.rewisp.tools.read.FindImplementationsTool;
import de.jare.rewisp.tools.read.FindReferencesTool;
import de.jare.rewisp.tools.read.GetElementPositionTool;
import de.jare.rewisp.tools.read.GetFileContentTool;
import de.jare.rewisp.tools.read.GetTypeHierarchyTool;
import de.jare.rewisp.tools.read.InspectClassTool;
import de.jare.rewisp.tools.read.InspectFieldTool;
import de.jare.rewisp.tools.read.InspectMethodTool;
import de.jare.rewisp.tools.read.ListClassesTool;
import de.jare.rewisp.tools.read.SearchSourceTool;
import de.jare.rewisp.tools.rewrite.ListRecipesTool;
import de.jare.rewisp.tools.rewrite.TransformProjectTool;
import de.jare.rewisp.tools.json.JsonTools;
import de.jare.rewisp.tools.txn.TransactionTools;

import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapperSupplier;
import io.modelcontextprotocol.server.McpServerFeatures;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.spec.McpSchema;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;


import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.Yaml;

/**
 * The {@code JavaMcpServer} class.
 *
 * @author Alejandro Ferreira
 * @author Janusch Rentenatus
 */
public class JavaMcpServer {

    /**
     * Server instructions sent to the agent at initialize. Central clarification: edits are applied
     * exclusively via REWRITE Lite (de.jare.javaparser.lite) with byte-exact splices where possible
     * (unchanged code keeps its exact bytes — files are never re-formatted wholesale); Spoon is used
     * read-only for analysis only. For bulk mechanical refactorings use transform_project (one recipe,
     * N targets via 'pattern', dryRun by default).
     */
    static final String SERVER_INSTRUCTIONS =
            "rewisp edits Java code exclusively via the jsonCasted Lite Parser (de.jare.javaparser.lite) with byte-exact splices where possible: "
            + "unchanged code keeps its exact formatting — files are never re-formatted wholesale. Spoon is "
            + "used read-only for analysis (inspect_*, search_source, find_*), never for writing. "
            + "edit_line is a line-based text edit (byte-exact except the edited line). "
            + "Single structural edits: the edit tools (add_method, replace_method_body, rename_symbol, ...). "
            + "Bulk mechanical refactorings across many methods/classes: transform_project with a recipe "
            + "(see list_recipes), optionally with a 'pattern' (MethodMatcher-like signature syntax) so one "
            + "recipe hits N targets — dryRun defaults to true. "
            + "Generated code (model-first generation) is merged with merge_generated: three-way structured "
            + "merge against the sidecar .gen/<file>.base — user edits win, conflicts are reported per file.";

    private final ProjectManager projectManager = new ProjectManager();
    private final de.jare.rewisp.edit.EditManager editManager = new de.jare.rewisp.edit.EditManager();
    
    // REWRITE Lite: kein OpenRewrite-Engine mehr — Edit-Schicht laeuft auf de.jare.javaparser.lite
    private final de.jare.rewisp.rewrite.RewriteEngine rewriteEngine = null;

    /** JSON edit server (jsonCasted_edit, MCP-free backend) — sessions + containment + limits. */
    private final de.jare.jsoncasted.server.JsonEditServer jsonEditServer;

    // Phase 8: Hardening und Observability
    private final de.jare.rewisp.snapshot.WorkspaceRegistry workspaceRegistry;
    private final de.jare.rewisp.snapshot.ChangeTracker changeTracker = new de.jare.rewisp.snapshot.ChangeTracker();
    private final de.jare.rewisp.snapshot.WorkspaceWatcher workspaceWatcher;

    {
        projectManager.setEditManager(editManager);

        // Lite-Parser/Spoon im Hintergrund vorwaermen: der erste Edit soll keine Anlaufzeit mehr tragen
        Warmup.start();

        // Phase 8: Hardening und Observability initialisieren
        // WorkspaceRegistry mit erlaubten Roots aus Konfiguration
        List<String> allowedRoots = new ArrayList<>();
        String workspaceAllowedRoots = System.getProperty("workspace.allowedRoots");
        if (workspaceAllowedRoots != null && !workspaceAllowedRoots.isBlank()) {
            for (String root : workspaceAllowedRoots.split(",")) {
                allowedRoots.add(root.trim());
            }
        }
        this.workspaceRegistry = new de.jare.rewisp.snapshot.WorkspaceRegistry(allowedRoots);
        this.jsonEditServer = new de.jare.jsoncasted.server.JsonEditServer(
                allowedRoots.stream().map(java.nio.file.Path::of).toList());
        
        // DebounceMillis aus Konfiguration
        long debounceMillis = 200; // Default
        String debounceStr = System.getProperty("workspace.debounceMillis");
        if (debounceStr != null && !debounceStr.isBlank()) {
            try {
                debounceMillis = Long.parseLong(debounceStr);
            } catch (NumberFormatException e) {
                // Verwende Default
                // Logger erst hier holen: ein statisches Feld wuerde slf4j vor configureLogFile() initialisieren
                LoggerFactory.getLogger(JavaMcpServer.class).warn("Ignoring invalid workspace debounce value '{}': {}", debounceStr, e.getMessage());
            }
        }
        
        // IgnoredDirectories aus Konfiguration
        List<String> ignoredDirs = new ArrayList<>();
        String ignoredDirsStr = System.getProperty("workspace.ignoredDirectories");
        if (ignoredDirsStr != null && !ignoredDirsStr.isBlank()) {
            // Beispiel: "target,build,.git,.gradle" -> ["target", "build", ".git", ".gradle"]
            for (String dir : ignoredDirsStr.split(",")) {
                ignoredDirs.add(dir.trim());
            }
        } else {
            // Default-IgnoredDirectories
            ignoredDirs = List.of("target", "build", ".git", ".gradle", ".idea", "out");
        }
        
        this.workspaceWatcher = new de.jare.rewisp.snapshot.WorkspaceWatcher(
                changeTracker, debounceMillis, ignoredDirs);
        
        // WorkspaceWatcher Integration in ProjectManager
        projectManager.setWorkspaceRegistry(workspaceRegistry);
        projectManager.setChangeTracker(changeTracker);
        projectManager.setWorkspaceWatcher(workspaceWatcher);
        
        // Shutdown-Hook für WorkspaceWatcher
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (workspaceWatcher != null) {
                workspaceWatcher.shutdown();
            }
        }));
    }

/**
 * Entry point that loads logging configuration and starts the MCP server.
 */
    public static void main(String[] args) {
        configureLogFile();
        loadLoggingConfig();
        JavaMcpServer server = new JavaMcpServer();
        server.start();
    }

/**
 * Configures the server log file (slf4j-simple) before the first logger is
 * initialized. Default: ~/.rewisp/logs/mcp-server.log;
 * overridable via the system property mcp.server.logFile. Above 10 MB the
 * previous file is moved to .old once.
 *
 * <p>Basis for the ToolCallGuard: every tool call writes a CALL/DONE line with a
 * trace ID; domain errors reference file and trace ID in the body (logHint) so the
 * details stay findable even when the MCP client only shows isError results
 * generically.</p>
 */
    private static void configureLogFile() {
        try {
            String configured = System.getProperty("mcp.server.logFile");
            Path logFile = (configured != null && !configured.isBlank())
                    ? Path.of(configured)
                    : Path.of(System.getProperty("user.home"),
                            ".rewisp", "logs", "mcp-server.log");
            Files.createDirectories(logFile.getParent());
            // Einmalige Rotation bei >10 MB (slf4j-simple kann nicht rollen)
            if (Files.exists(logFile)
                    && Files.size(logFile) > 10L * 1024 * 1024) {
                Files.move(logFile,
                        logFile.resolveSibling(logFile.getFileName() + ".old"),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            System.setProperty("org.slf4j.simpleLogger.logFile", logFile.toString());
            System.setProperty("org.slf4j.simpleLogger.cacheOutputStream", "true");
            // stdout gehoert dem JSON-RPC-Protokoll (stdio-Transport) - nur stderr verwenden
            System.err.println("rewisp logging to " + logFile);
        } catch (Exception e) {
            System.err.println("Warning: could not set up log file, logging to stderr: " + e.getMessage());
        }
    }

/**
 * Loads the YAML logging configuration from the classpath and sets system properties.
 */
    private static void loadLoggingConfig() {
        try (InputStream in = JavaMcpServer.class.getResourceAsStream("/application.yaml")) {
            if (in != null) {
                Yaml yaml = new Yaml();
                Map<String, Object> config = yaml.load(in);
                flatten("", config);
            }
        } catch (Exception e) {
            System.err.println("Warning: could not load application.yaml: " + e.getMessage());
        }
    }

/**
 * Flattens a nested map into dot-separated system property keys.
 *
 * <p>Scalar lists become comma-joined values (e.g. workspace.allowedRoots:
 * [a, b] -> "a,b"); an empty list becomes "" so that consumers treating a
 * blank value as "not configured" work correctly. Lists containing maps
 * (e.g. rewrite.recipes) are skipped — their readers load the original
 * YAML directly.</p>
 */
    @SuppressWarnings("unchecked")
    static void flatten(String prefix, Map<String, Object> map) {
        map.forEach((key, value) -> {
            String fullKey = prefix.isEmpty() ? key : prefix + "." + key;
            if (value instanceof Map) {
                flatten(fullKey, (Map<String, Object>) value);
            } else if (value instanceof List<?> list) {
                boolean scalarsOnly = list.stream().allMatch(
                        v -> v == null || v instanceof String || v instanceof Number || v instanceof Boolean);
                if (scalarsOnly) {
                    String joined = list.stream()
                            .map(v -> v == null ? "" : String.valueOf(v))
                            .collect(Collectors.joining(","));
                    setDefault(fullKey, joined);
                }
            } else {
                setDefault(fullKey, String.valueOf(value));
            }
        });
    }

    /** Sets the property only if it is not already set (e.g. via -D). */
    private static void setDefault(String key, String value) {
        if (System.getProperty(key) == null) {
            System.setProperty(key, value);
        }
    }

/**
 * Builds and starts the MCP server with all registered tools over stdio transport.
 */
    private void start() {
        String serverVersion = VersionLoader.getVersion();
        Logger log = LoggerFactory.getLogger(JavaMcpServer.class);

        List<McpServerFeatures.SyncToolSpecification> toolSpecs = List.of(
                // --- Projekt-Lifecycle ---
                new LoadJavaProjectTool(projectManager).build(),
                new ListLoadedProjectsTool(projectManager).build(),
                new de.jare.rewisp.tools.project.UsageStatsTool(projectManager).build(),
                new de.jare.rewisp.tools.project.StatusTool(projectManager).build(),
                new UnloadJavaProjectTool(projectManager).build(),
                new ReloadJavaProjectTool(projectManager).build(),
                new ProjectMetadataTool(projectManager).build(),
                new ProjectRefreshBuildTool(projectManager).build(),
                new CheckProjectDirtyTool(projectManager).build(),
                new de.jare.rewisp.tools.project.TypecheckProjectTool(projectManager).build(),
                new RebootSpoonTool(projectManager, editManager).build(),
                // --- SPOON-Analyse (read-only) ---
                new ListClassesTool(projectManager).build(),
                new InspectClassTool(projectManager).build(),
                new InspectMethodTool(projectManager).build(),
                new InspectFieldTool(projectManager).build(),
                new GetFileContentTool(projectManager).build(),
                new GetElementPositionTool(projectManager).build(),
                new SearchSourceTool(projectManager).build(),
                new FindReferencesTool(projectManager).build(),
                // --- Search-Sessions / Pagination (search_next, search_list, search_close) ---
                new de.jare.rewisp.tools.search.SearchNextTool(projectManager).build(),
                new de.jare.rewisp.tools.search.SearchListTool(projectManager).build(),
                new de.jare.rewisp.tools.search.SearchCloseTool(projectManager).build(),
                new FindImplementationsTool(projectManager).build(),
                new GetTypeHierarchyTool(projectManager).build(),
                // --- REWRITE-Edits (alle über OpenRewrite + EditManager) ---
                new EditLineTool(projectManager, editManager).build(),
                new RenameSymbolTool(projectManager, editManager, rewriteEngine).build(),
                new ReplaceMethodBodyTool(projectManager, editManager, rewriteEngine).build(),
                new AddMethodTool(projectManager, editManager, rewriteEngine).build(),
                new AddFieldTool(projectManager, editManager, rewriteEngine).build(),
                new RemoveMemberTool(projectManager, editManager, rewriteEngine).build(),
                new AddAnnotationTool(projectManager, editManager, rewriteEngine).build(),
                new RemoveAnnotationTool(projectManager, editManager, rewriteEngine).build(),
                new EditAnnotationTool(projectManager, editManager, rewriteEngine).build(),
                new RewriteSignatureTool(projectManager, editManager, rewriteEngine).build(),
                new AddPackageTool(projectManager, editManager).build(),
                new AddClassTool(projectManager, editManager, rewriteEngine).build(),
                new MoveClassTool(projectManager, editManager, rewriteEngine).build(),
                // --- REWRITE-Transformationen (projekt-weit) ---
                new ListRecipesTool(projectManager, rewriteEngine).build(),
                new TransformProjectTool(projectManager, editManager, rewriteEngine).build(),
                // --- Generator-Merges (REWRITE Lite three-way merge, TX-anbindung) ---
                new de.jare.rewisp.tools.gen.MergeGeneratedTool(projectManager, editManager).build(),
                // --- JSON editing (jsonCasted_edit edit server) ---
                new JsonTools.Load(projectManager, jsonEditServer).build(),
                new JsonTools.Sessions(projectManager, jsonEditServer).build(),
                new JsonTools.Tree(projectManager, jsonEditServer).build(),
                new JsonTools.Get(projectManager, jsonEditServer).build(),
                new JsonTools.Find(projectManager, jsonEditServer).build(),
                new JsonTools.Search(projectManager, jsonEditServer).build(),
                new JsonTools.SetValue(projectManager, jsonEditServer).build(),
                new JsonTools.Undo(projectManager, jsonEditServer).build(),
                new JsonTools.Redo(projectManager, jsonEditServer).build(),
                new JsonTools.Diff(projectManager, jsonEditServer).build(),
                new JsonTools.Save(projectManager, jsonEditServer).build(),
                new JsonTools.Validate(projectManager, jsonEditServer).build(),
                new JsonTools.Close(projectManager, jsonEditServer).build(),
                // --- Transaktionen ---
                new TransactionTools.Begin(projectManager, editManager).build(),
                new TransactionTools.Commit(projectManager, editManager).build(),
                new TransactionTools.Rollback(projectManager, editManager).build(),
                new TransactionTools.GetEditSummary(projectManager, editManager).build(),
                new TransactionTools.GetDiff(projectManager, editManager).build(),
                new de.jare.rewisp.tools.txn.UndoLastEditTool(projectManager, editManager).build()
        );

        // stdin-EOF (Client trennt) beendet den Server: der Transport meldet das nicht selbst nach aussen
        CountDownLatch latch = new CountDownLatch(1);
        // N130: JsonLineGuard beantwortet malformed Frames mit -32700 und haelt den Reader-Loop am
        // Leben (sonst starb der SDK-Reader-Thread und der Server hing ewig, EOF wurde nicht signalisiert)
        System.setIn(new de.jare.rewisp.util.EofSignalingInputStream(
                new de.jare.rewisp.util.JsonLineGuardInputStream(System.in), latch::countDown));
        // N130-Backstop: stirbt doch ein SDK-Reader-Thread an einer Exception, nicht ewig haengen,
        // sondern das EOF-Latch ausloesen -> Grace-Shutdown wie bei stdin-close
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            log.error("Uncaught exception in thread {} — triggering graceful shutdown (N130 backstop)",
                    thread.getName(), ex);
            latch.countDown();
        });

        McpJsonMapper jsonMapper = new JacksonMcpJsonMapperSupplier().get();
        StdioServerTransportProvider transportProvider = new StdioServerTransportProvider(jsonMapper);

        // N125: Tool-Calls strikt in Eingabereihenfolge ausfuehren (ein Thread), damit z.B. ein
        // load_java_project garantiert vor nachfolgenden Edit-Calls abgeschlossen ist — paralleles
        // Dispatching liess Edits sonst vor dem Load durchlaufen ("no project found").
        java.util.concurrent.ExecutorService toolExecutor = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "rewisp-tool-serial");
            t.setDaemon(true);
            return t;
        });
        List<McpServerFeatures.SyncToolSpecification> serializedSpecs = toolSpecs.stream()
                .map(spec -> new McpServerFeatures.SyncToolSpecification(spec.tool(),
                        (exchange, request) -> {
                            try {
                                return toolExecutor.submit(() -> spec.callHandler().apply(exchange, request)).get();
                            } catch (java.util.concurrent.ExecutionException e) {
                                Throwable c = e.getCause();
                                if (c instanceof RuntimeException re) throw re;
                                if (c instanceof Error err) throw err;
                                throw new RuntimeException(c);
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                throw new RuntimeException(ie);
                            }
                        }))
                .toList();

        var server = McpServer.sync(transportProvider)
                .serverInfo("rewisp", serverVersion)
                .instructions(SERVER_INSTRUCTIONS)
                .capabilities(McpSchema.ServerCapabilities.builder()
                        .tools(true)
                        .build())
                .tools(serializedSpecs)
                .build();

        log.info("MCP server started (rewisp v{}).", serverVersion);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            // N125: closeGracefully() wird bereits im Hauptthread (mit Timeout) ausgefuehrt —
            // ein zweiter Aufruf im Hook kann blockieren und den JVM-Exit verzoegern/vehindern
            log.info("Shutting down rewisp...");
            latch.countDown();
        }));

        try {
            latch.await();
        } catch (InterruptedException e) {
            log.warn("Main thread interrupted", e);
            Thread.currentThread().interrupt();
        }
        // N125: stdin-EOF -> Grace-Shutdown statt sofortigem Exit: erst alle bereits dispatchten
        // Tool-Calls zu Ende fuehren (Responses flushen), dann closeGracefully — sonst gingen
        // Antworten verloren, waehrend die Datei-Writes trotzdem passierten.
        log.info("stdin closed - draining in-flight tool calls (max 60s) ...");
        toolExecutor.shutdown();
        try {
            boolean drained = toolExecutor.awaitTermination(60, java.util.concurrent.TimeUnit.SECONDS);
            log.info("stdin closed - tool calls drained (drained={}).", drained);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.info("stdin closed - interrupted while draining.");
        }
        Thread closer = new Thread(() -> server.closeGracefully(), "rewisp-close");
        closer.setDaemon(true);
        closer.start();
        try {
            closer.join(15000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        log.info("stdin closed - exiting.");
        Runtime.getRuntime().halt(0); // halt statt exit: Shutdown-Hook darf den Exit nicht blockieren (N125)
    }
}
