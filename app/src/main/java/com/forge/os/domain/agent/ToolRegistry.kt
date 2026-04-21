package com.forge.os.domain.agent

import com.forge.os.data.api.FunctionDefinition
import com.forge.os.data.api.FunctionParameters
import com.forge.os.data.api.ParameterProperty
import com.forge.os.data.api.ToolDefinition
import com.forge.os.data.sandbox.SandboxManager
import com.forge.os.domain.agents.AggregationStrategy
import com.forge.os.domain.agents.DelegationManager
import com.forge.os.domain.config.ConfigMutationEngine
import com.forge.os.domain.config.ConfigRepository
import com.forge.os.domain.cron.CronManager
import com.forge.os.domain.cron.TaskType
import com.forge.os.domain.heartbeat.HeartbeatMonitor
import com.forge.os.domain.memory.MemoryManager
import com.forge.os.domain.memory.MemoryTier
import com.forge.os.domain.plugins.PluginManager
import com.forge.os.domain.security.PermissionManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

data class ToolResult(
    val toolCallId: String,
    val toolName: String,
    val output: String,
    val isError: Boolean = false
)

@Singleton
class ToolRegistry @Inject constructor(
    private val sandboxManager: SandboxManager,
    private val configRepository: ConfigRepository,
    private val configMutationEngine: ConfigMutationEngine,
    private val permissionManager: PermissionManager,
    private val heartbeatMonitor: HeartbeatMonitor,
    private val memoryManager: MemoryManager,
    private val cronManager: CronManager,
    private val pluginManager: PluginManager,
    private val delegationManager: DelegationManager
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun getDefinitions(): List<ToolDefinition> {
        val config = configRepository.get()
        val builtins = ALL_TOOLS.filter { it.function.name in config.toolRegistry.enabledTools }
        val pluginTools = pluginManager.listAllTools().map { (_, tool) ->
            ToolDefinition(
                function = FunctionDefinition(
                    name = tool.name,
                    description = "[plugin] " + tool.description,
                    parameters = FunctionParameters(
                        properties = tool.params.mapValues { (_, spec) ->
                            val parts = spec.split(":", limit = 2)
                            ParameterProperty(type = parts[0], description = parts.getOrElse(1) { "" })
                        },
                        required = tool.params.keys.toList()
                    )
                )
            )
        }
        return builtins + pluginTools
    }

    suspend fun dispatch(toolName: String, argsJson: String, toolCallId: String): ToolResult {
        Timber.d("Tool dispatch: $toolName args=$argsJson")
        val check = permissionManager.checkTool(toolName, parseArgs(argsJson))
        if (!check.allowed) {
            return ToolResult(toolCallId, toolName, "❌ Permission denied: ${check.reason}", isError = true)
        }
        return try {
            val args = parseArgs(argsJson)
            val output = when (toolName) {
                "file_read"          -> fileRead(args)
                "file_write"         -> fileWrite(args)
                "file_list"          -> fileList(args)
                "file_delete"        -> fileDelete(args)
                "shell_exec"         -> shellExec(args)
                "python_run"         -> pythonRun(args)
                "workspace_info"     -> workspaceInfo()
                "config_read"        -> configRead()
                "config_write"       -> configWrite(args)
                "config_rollback"    -> configRollback(args)
                "heartbeat_check"    -> heartbeatCheck()
                "memory_store"       -> memoryStore(args)
                "memory_recall"      -> memoryRecall(args)
                "memory_store_skill" -> memoryStoreSkill(args)
                "memory_summary"     -> memorySummary()
                "cron_add"           -> cronAdd(args)
                "cron_list"          -> cronList()
                "cron_remove"        -> cronRemove(args)
                "cron_run_now"       -> cronRunNow(args)
                "cron_history"       -> cronHistory()
                "plugin_list"        -> pluginList()
                "plugin_install"     -> pluginInstall(args)
                "plugin_uninstall"   -> pluginUninstall(args)
                "plugin_execute"     -> pluginExecute(args)
                "delegate_task"      -> delegateTask(args)
                "delegate_batch"     -> delegateBatch(args)
                "agents_list"        -> agentsList()
                "agent_status"       -> agentStatus(args)
                "agent_cancel"       -> agentCancel(args)
                else -> {
                    // Try as a plugin-provided tool
                    if (pluginManager.resolveTool(toolName) != null) {
                        val r = pluginManager.executeTool(toolName, args)
                        if (!r.success) return ToolResult(toolCallId, toolName, r.output, isError = true)
                        r.output
                    } else "Unknown tool: $toolName"
                }
            }
            ToolResult(toolCallId, toolName, output)
        } catch (e: Exception) {
            Timber.e(e, "Tool $toolName failed")
            ToolResult(toolCallId, toolName, "Error: ${e.message}", isError = true)
        }
    }

    private fun fileRead(args: Map<String, Any>): String {
        val path = args["path"]?.toString() ?: return "Error: path required"
        return sandboxManager.readFile(path)
    }

    private fun fileWrite(args: Map<String, Any>): String {
        val path = args["path"]?.toString() ?: return "Error: path required"
        val content = args["content"]?.toString() ?: return "Error: content required"
        sandboxManager.writeFile(path, content)
        return "✅ Written ${content.length} chars to $path"
    }

    private fun fileList(args: Map<String, Any>): String {
        val path = args["path"]?.toString() ?: ""
        return sandboxManager.listFiles(path)
    }

    private fun fileDelete(args: Map<String, Any>): String {
        val path = args["path"]?.toString() ?: return "Error: path required"
        sandboxManager.deleteFile(path)
        return "✅ Deleted $path"
    }

    private fun shellExec(args: Map<String, Any>): String {
        val command = args["command"]?.toString() ?: return "Error: command required"
        return sandboxManager.executeShell(command)
    }

    private fun pythonRun(args: Map<String, Any>): String {
        val code = args["code"]?.toString() ?: return "Error: code required"
        return sandboxManager.executePython(code)
    }

    private fun workspaceInfo(): String = sandboxManager.getWorkspaceInfo()

    private fun configRead(): String {
        val config = configRepository.get()
        return buildString {
            appendLine("Config v${config.version}:")
            appendLine("• Agent: ${config.agentIdentity.name}")
            appendLine("• Model: ${config.modelRouting.defaultProvider}/${config.modelRouting.defaultModel}")
            appendLine("• Auto-confirm: ${config.behaviorRules.autoConfirmToolCalls}")
            appendLine("• Max iterations: ${config.behaviorRules.maxIterations}")
            appendLine("• Enabled tools: ${config.toolRegistry.enabledTools.size}")
            appendLine("• Heartbeat: ${config.heartbeatSettings.intervalSeconds}s")
        }
    }

    private suspend fun configWrite(args: Map<String, Any>): String {
        val request = args["request"]?.toString() ?: return "Error: request required"
        return when (val result = configMutationEngine.processConfigRequest(request)) {
            is com.forge.os.domain.config.ConfigMutationResult.Success -> result.message
            is com.forge.os.domain.config.ConfigMutationResult.Error -> "❌ ${result.reason}"
        }
    }

    private fun configRollback(args: Map<String, Any>): String {
        val version = args["version"]?.toString() ?: return "Error: version required"
        return try {
            configMutationEngine.rollbackToVersion(version)
            "✅ Config rolled back to v$version"
        } catch (e: Exception) {
            "❌ ${e.message}"
        }
    }

    private suspend fun heartbeatCheck(): String {
        val status = heartbeatMonitor.checkNow()
        return buildString {
            appendLine("💓 System Health: ${status.overallHealth}")
            status.components.forEach { (name, comp) ->
                appendLine("  $name: ${comp.health} ${comp.message?.let { "— $it" } ?: ""}")
                comp.metrics.forEach { (k, v) -> appendLine("    $k: $v") }
            }
            if (status.alerts.isNotEmpty()) {
                appendLine("⚠️ Alerts:")
                status.alerts.forEach { appendLine("  ${it.component}: ${it.message}") }
            }
        }
    }

    // ─── Phase 3: Real memory tools ──────────────────────────────────────────

    private fun memoryStore(args: Map<String, Any>): String {
        val content = args["content"]?.toString() ?: return "Error: content required"
        val key = args["key"]?.toString() ?: "mem_${System.currentTimeMillis()}"
        val tagsRaw = args["tags"]?.toString() ?: ""
        val tags = tagsRaw.split(",").map { it.trim() }.filter { it.isNotBlank() }
        memoryManager.store(key, content, tags)
        return "✅ Stored memory: '$key' (${content.length} chars)"
    }

    private fun memoryRecall(args: Map<String, Any>): String {
        val query = args["query"]?.toString() ?: return "Error: query required"
        val hits = memoryManager.recall(query, k = 6)
        if (hits.isEmpty()) return "No relevant memories found for: $query"
        return buildString {
            appendLine("Found ${hits.size} relevant memories for '$query':")
            hits.forEachIndexed { i, hit ->
                val tierLabel = when (hit.source) {
                    MemoryTier.LONGTERM -> "Fact"
                    MemoryTier.SKILL    -> "Skill"
                    MemoryTier.DAILY    -> "Log"
                }
                appendLine("${i + 1}. [$tierLabel] ${hit.key}: ${hit.content.take(200)}")
            }
        }
    }

    private fun memoryStoreSkill(args: Map<String, Any>): String {
        val name = args["name"]?.toString() ?: return "Error: name required"
        val description = args["description"]?.toString() ?: return "Error: description required"
        val code = args["code"]?.toString() ?: return "Error: code required"
        val tagsRaw = args["tags"]?.toString() ?: ""
        val tags = tagsRaw.split(",").map { it.trim() }.filter { it.isNotBlank() }
        memoryManager.storeSkill(name, description, code, tags)
        return "✅ Skill '$name' stored in memory (${code.length} chars)"
    }

    private fun memorySummary(): String = memoryManager.fullSummary()

    // ─── Phase 4: Cron tools ─────────────────────────────────────────────────

    private fun cronAdd(args: Map<String, Any>): String {
        val name = args["name"]?.toString() ?: return "Error: name required"
        val schedule = args["schedule"]?.toString() ?: return "Error: schedule required (e.g. 'every 30 minutes', 'daily at 09:00')"
        val payload = args["payload"]?.toString() ?: return "Error: payload required"
        val typeStr = args["task_type"]?.toString()?.uppercase() ?: "PYTHON"
        val taskType = runCatching { TaskType.valueOf(typeStr) }.getOrElse {
            return "Error: task_type must be PYTHON, SHELL, or PROMPT"
        }
        val tagsRaw = args["tags"]?.toString() ?: ""
        val tags = tagsRaw.split(",").map { it.trim() }.filter { it.isNotBlank() }

        return cronManager.addJob(name, taskType, payload, schedule, tags = tags).fold(
            onSuccess = { job ->
                "✅ Job '${job.name}' scheduled (${job.id})\n" +
                "   • Schedule: ${job.schedule.pretty()}\n" +
                "   • Next run: ${java.util.Date(job.nextRunAt)}\n" +
                "   • Type: ${job.taskType}"
            },
            onFailure = { "❌ ${it.message}" }
        )
    }

    private fun cronList(): String {
        val jobs = cronManager.listJobs()
        if (jobs.isEmpty()) return "No cron jobs scheduled. Use cron_add to create one."
        return buildString {
            appendLine("⏰ ${jobs.size} scheduled job(s):")
            jobs.forEachIndexed { i, j ->
                val status = if (j.enabled) "●" else "○"
                appendLine("${i + 1}. $status [${j.id}] ${j.name}")
                appendLine("   ${j.schedule.pretty()} • next ${java.util.Date(j.nextRunAt)}")
                appendLine("   runs=${j.runCount} failures=${j.failureCount} type=${j.taskType}")
            }
        }
    }

    private fun cronRemove(args: Map<String, Any>): String {
        val id = args["id"]?.toString() ?: return "Error: id required"
        return if (cronManager.removeJob(id)) "✅ Removed job $id" else "❌ Job not found: $id"
    }

    private suspend fun cronRunNow(args: Map<String, Any>): String {
        val id = args["id"]?.toString() ?: return "Error: id required"
        val job = cronManager.getJob(id) ?: return "❌ Job not found: $id"
        val exec = cronManager.runJob(job)
        return buildString {
            appendLine(if (exec.success) "✅ Job ran in ${exec.durationMs}ms" else "❌ Job failed in ${exec.durationMs}ms")
            appendLine("Output:")
            appendLine(exec.output.take(1500))
            exec.error?.let { appendLine("Error: $it") }
        }
    }

    // ─── Phase 6: Sub-agent delegation tools ─────────────────────────────────

    private suspend fun delegateTask(args: Map<String, Any>): String {
        val goal = args["goal"]?.toString() ?: return "Error: goal required"
        val context = args["context"]?.toString() ?: ""
        val tagsRaw = args["tags"]?.toString() ?: ""
        val tags = tagsRaw.split(",").map { it.trim() }.filter { it.isNotBlank() }
        val outcome = delegationManager.spawnAndAwait(goal, context, tags = tags)
        return outcome.summary
    }

    private suspend fun delegateBatch(args: Map<String, Any>): String {
        val goalsRaw = args["goals"]?.toString() ?: return "Error: goals (newline-separated) required"
        val goals = goalsRaw.split("\n").map { it.trim() }.filter { it.isNotBlank() }
        if (goals.isEmpty()) return "Error: no goals parsed"
        val strategy = AggregationStrategy.fromString(args["strategy"]?.toString())
        val context = args["context"]?.toString() ?: ""
        val outcomes = delegationManager.spawnBatch(goals, strategy, context)
        return buildString {
            appendLine("📦 Batch (${strategy.name.lowercase()}): ${outcomes.size} sub-agents")
            outcomes.forEachIndexed { i, o ->
                appendLine("─── ${i + 1}/${outcomes.size} ───")
                appendLine(o.summary)
            }
        }
    }

    private fun agentsList(): String {
        val all = delegationManager.listAll()
        if (all.isEmpty()) return "No sub-agents spawned yet."
        return buildString {
            appendLine(delegationManager.summary())
            appendLine()
            all.take(20).forEach { a ->
                appendLine("[${a.status}] ${a.id} d=${a.depth} tools=${a.toolCallCount}")
                appendLine("   goal: ${a.goal.take(120)}")
                a.durationMs?.let { appendLine("   duration: ${it}ms") }
            }
        }
    }

    private fun agentStatus(args: Map<String, Any>): String {
        val id = args["id"]?.toString() ?: return "Error: id required"
        val agent = delegationManager.get(id) ?: return "❌ Agent not found: $id"
        val transcript = delegationManager.transcript(id)
        return buildString {
            appendLine("🤖 ${agent.id} [${agent.status}] depth=${agent.depth}")
            appendLine("Goal: ${agent.goal}")
            agent.durationMs?.let { appendLine("Duration: ${it}ms") }
            appendLine("Tool calls: ${agent.toolCallCount}")
            agent.error?.let { appendLine("Error: $it") }
            if (transcript.isNotBlank()) {
                appendLine("--- transcript ---")
                appendLine(transcript.take(2000))
            }
            agent.result?.let {
                appendLine("--- result ---")
                appendLine(it.take(2000))
            }
        }
    }

    private fun agentCancel(args: Map<String, Any>): String {
        val id = args["id"]?.toString() ?: return "Error: id required"
        return if (delegationManager.cancel(id)) "✅ Cancelled $id" else "❌ Agent not found or already terminal: $id"
    }

    // ─── Phase 5: Plugin tools ───────────────────────────────────────────────

    private fun pluginList(): String {
        val plugins = pluginManager.listPlugins()
        if (plugins.isEmpty()) return "No plugins installed."
        return buildString {
            appendLine("🧩 ${plugins.size} plugin(s) installed:")
            plugins.forEach { p ->
                val mark = if (p.enabled) "●" else "○"
                appendLine("$mark [${p.id}] ${p.name} v${p.version} (${p.source}) — ${p.tools.size} tools")
                appendLine("   ${p.description}")
                if (p.permissions.isNotEmpty()) appendLine("   permissions: ${p.permissions.joinToString()}")
                p.tools.forEach { appendLine("   • ${it.name} — ${it.description}") }
            }
        }
    }

    private fun pluginInstall(args: Map<String, Any>): String {
        val manifest = args["manifest"]?.toString() ?: return "Error: manifest (JSON) required"
        val code = args["code"]?.toString() ?: return "Error: code (Python source) required"
        return pluginManager.install(manifest, code).fold(
            onSuccess = { "✅ Installed plugin '${it.name}' v${it.version} with ${it.tools.size} tool(s)" },
            onFailure = { "❌ ${it.message}" }
        )
    }

    private fun pluginUninstall(args: Map<String, Any>): String {
        val id = args["id"]?.toString() ?: return "Error: id required"
        return if (pluginManager.uninstall(id)) "✅ Uninstalled plugin $id" else "❌ Plugin not found or is built-in: $id"
    }

    private fun pluginExecute(args: Map<String, Any>): String {
        val toolName = args["tool"]?.toString() ?: return "Error: tool name required"
        val passthroughArgs = args.filterKeys { it != "tool" }
        val r = pluginManager.executeTool(toolName, passthroughArgs)
        return buildString {
            appendLine(if (r.success) "✅ ${r.pluginId}.${r.toolName} (${r.durationMs}ms)" else "❌ ${r.pluginId}.${r.toolName} failed (${r.durationMs}ms)")
            appendLine(r.output)
            r.error?.let { appendLine("error: $it") }
        }
    }

    private fun cronHistory(): String {
        val history = cronManager.recentHistory(limit = 15)
        if (history.isEmpty()) return "No cron executions recorded yet."
        return buildString {
            appendLine("📜 Recent cron executions (${history.size}):")
            history.forEach {
                val mark = if (it.success) "✓" else "✗"
                appendLine("$mark ${java.util.Date(it.startedAt)} ${it.jobName} (${it.durationMs}ms)")
            }
        }
    }

    private fun parseArgs(json: String): Map<String, Any> {
        return try {
            val obj = this.json.decodeFromString<JsonObject>(json)
            obj.entries.associate { (k, v) -> k to v.jsonPrimitive.content }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private val ALL_TOOLS = listOf(
        tool("file_read", "Read a file from the workspace",
            params("path" to "string:Path to file (relative to workspace root)")),
        tool("file_write", "Write content to a file in the workspace",
            params("path" to "string:Path to file", "content" to "string:Content to write"),
            required = listOf("path", "content")),
        tool("file_list", "List files in a workspace directory",
            params("path" to "string:Directory path (empty for root)")),
        tool("file_delete", "Delete a file from the workspace",
            params("path" to "string:Path to file to delete")),
        tool("shell_exec", "Execute a shell command in the sandbox",
            params("command" to "string:Shell command to execute")),
        tool("python_run", "Execute Python code in the Chaquopy sandbox",
            params("code" to "string:Python code to execute")),
        tool("workspace_info", "Get workspace storage statistics and directory listing", params()),
        tool("config_read", "Read the current agent configuration", params()),
        tool("config_write", "Modify agent configuration via natural language",
            params("request" to "string:Natural language config change request")),
        tool("config_rollback", "Roll back config to a previous version",
            params("version" to "string:Version string e.g. 1.0.2")),
        tool("heartbeat_check", "Run a full system health check and return status", params()),
        tool("memory_store", "Store a fact or note in long-term memory (Tier 2)",
            params(
                "key" to "string:Unique key for this memory (snake_case)",
                "content" to "string:Content to remember",
                "tags" to "string:Comma-separated tags for grouping"
            ), required = listOf("key", "content")),
        tool("memory_recall", "Semantic search across all memory tiers using TF-IDF",
            params("query" to "string:Natural language search query"),
            required = listOf("query")),
        tool("memory_store_skill", "Store a reusable Python skill snippet in Tier 3 skill memory",
            params(
                "name" to "string:Unique skill name (snake_case)",
                "description" to "string:What this skill does",
                "code" to "string:Python code for this skill",
                "tags" to "string:Comma-separated tags"
            ), required = listOf("name", "description", "code")),
        tool("memory_summary", "Get a summary of all memory tiers and counts", params()),
        tool("cron_add", "Schedule a recurring or one-shot job (Python, shell, or prompt)",
            params(
                "name" to "string:Human-friendly job name",
                "schedule" to "string:Schedule expression e.g. 'every 30 minutes', 'daily at 09:00'",
                "payload" to "string:Python code, shell command, or agent prompt to execute",
                "task_type" to "string:One of PYTHON, SHELL, PROMPT (default PYTHON)",
                "tags" to "string:Comma-separated tags for grouping"
            ), required = listOf("name", "schedule", "payload")),
        tool("cron_list", "List all scheduled cron jobs and their next run times", params()),
        tool("cron_remove", "Remove a scheduled cron job by id",
            params("id" to "string:Job id (e.g. cron_a1b2c3d4)")),
        tool("cron_run_now", "Execute a cron job immediately, ignoring its schedule",
            params("id" to "string:Job id to run now")),
        tool("cron_history", "Show the most recent cron job execution history", params()),
        tool("plugin_list", "List all installed plugins and their declared tools", params()),
        tool("plugin_install", "Install a plugin from a manifest (JSON) and Python entrypoint code",
            params(
                "manifest" to "string:Plugin manifest as a JSON string",
                "code" to "string:Plugin Python entrypoint source code"
            ), required = listOf("manifest", "code")),
        tool("plugin_uninstall", "Uninstall a user plugin by id (built-ins protected)",
            params("id" to "string:Plugin id to uninstall")),
        tool("plugin_execute", "Manually invoke a plugin tool by name (auto-routes work too)",
            params(
                "tool" to "string:Plugin tool name to invoke",
                "text" to "string:Optional text argument forwarded to the plugin"
            ), required = listOf("tool")),
        tool("delegate_task", "Spawn a sub-agent to handle a focused task and return its result",
            params(
                "goal" to "string:Concrete goal for the sub-agent (one task)",
                "context" to "string:Optional extra context to pass along",
                "tags" to "string:Comma-separated tags for grouping"
            ), required = listOf("goal")),
        tool("delegate_batch", "Spawn multiple sub-agents at once with an aggregation strategy",
            params(
                "goals" to "string:Newline-separated list of goals (one per sub-agent)",
                "strategy" to "string:sequential | parallel | best_of (default sequential)",
                "context" to "string:Shared context string passed to every sub-agent"
            ), required = listOf("goals")),
        tool("agents_list", "List all spawned sub-agents and their statuses", params()),
        tool("agent_status", "Inspect a single sub-agent (status, transcript, result)",
            params("id" to "string:Sub-agent id (e.g. agent_a1b2c3d4)")),
        tool("agent_cancel", "Cancel a running sub-agent",
            params("id" to "string:Sub-agent id"))
    )

    private fun tool(
        name: String,
        description: String,
        properties: Map<String, ParameterProperty>,
        required: List<String> = if (properties.isNotEmpty()) listOf(properties.keys.first()) else emptyList()
    ) = ToolDefinition(
        function = FunctionDefinition(
            name = name,
            description = description,
            parameters = FunctionParameters(properties = properties, required = required)
        )
    )

    private fun params(vararg entries: Pair<String, String>): Map<String, ParameterProperty> {
        return entries.associate { (name, spec) ->
            val parts = spec.split(":", limit = 2)
            name to ParameterProperty(type = parts[0], description = parts.getOrElse(1) { "" })
        }
    }
}
