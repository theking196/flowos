package com.forge.os.presentation.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.forge.os.data.api.ApiMessage
import com.forge.os.domain.agent.AgentEvent
import com.forge.os.domain.agent.ReActAgent
import com.forge.os.domain.agents.DelegationManager
import com.forge.os.domain.config.ConfigMutationEngine
import com.forge.os.domain.config.ConfigMutationResult
import com.forge.os.domain.config.ConfigRepository
import com.forge.os.domain.cron.CronManager
import com.forge.os.domain.memory.MemoryManager
import com.forge.os.domain.plugins.PluginManager
import com.forge.os.domain.security.PermissionManager
import com.forge.os.domain.security.SecureKeyStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ChatMessage(
    val id: String = System.currentTimeMillis().toString(),
    val role: String,           // user | assistant | tool_call | tool_result | system
    val content: String,
    val toolName: String? = null,
    val isError: Boolean = false,
    val isStreaming: Boolean = false
)

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val reActAgent: ReActAgent,
    private val configRepository: ConfigRepository,
    private val configMutationEngine: ConfigMutationEngine,
    private val permissionManager: PermissionManager,
    private val secureKeyStore: SecureKeyStore,
    private val memoryManager: MemoryManager,
    private val cronManager: CronManager,
    private val pluginManager: PluginManager,
    private val delegationManager: DelegationManager
) : ViewModel() {

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading

    private val apiHistory = mutableListOf<ApiMessage>()

    init {
        val identity = configRepository.get().agentIdentity
        val hasKey = secureKeyStore.getActiveProvider() != null
        val keyNote = if (!hasKey) "\n\n⚠️ No API key found. Go to **Settings** to add one." else ""
        val memorySummary = try {
            "\n\n" + memoryManager.fullSummary().lines().take(3).joinToString("\n")
        } catch (_: Exception) { "" }
        addMsg(ChatMessage(
            role = "system",
            content = "${identity.defaultGreeting}\n\nKernel v${configRepository.get().version} online.$keyNote$memorySummary"
        ))
    }

    fun send(userText: String) {
        if (userText.isBlank() || _isLoading.value) return
        val input = userText.trim()
        addMsg(ChatMessage(role = "user", content = input))

        if (handleLocalCommand(input)) return

        viewModelScope.launch {
            _isLoading.value = true
            val streamId = System.currentTimeMillis().toString()
            var streamBuffer = ""

            reActAgent.run(input, apiHistory.toList()).collect { event ->
                when (event) {
                    is AgentEvent.Thinking -> {
                        streamBuffer = event.text
                        upsertMsg(ChatMessage(
                            id = streamId, role = "assistant",
                            content = streamBuffer, isStreaming = true
                        ))
                    }
                    is AgentEvent.ToolCall -> {
                        if (streamBuffer.isNotBlank()) {
                            upsertMsg(ChatMessage(id = streamId, role = "assistant", content = streamBuffer))
                            streamBuffer = ""
                        }
                        addMsg(ChatMessage(role = "tool_call", content = event.args, toolName = event.name))
                    }
                    is AgentEvent.ToolResult -> {
                        addMsg(ChatMessage(
                            role = "tool_result", content = event.result,
                            toolName = event.name, isError = event.isError
                        ))
                    }
                    is AgentEvent.Response -> {
                        upsertMsg(ChatMessage(id = streamId, role = "assistant", content = event.text, isStreaming = false))
                        apiHistory.add(ApiMessage(role = "user", content = input))
                        apiHistory.add(ApiMessage(role = "assistant", content = event.text))
                        while (apiHistory.size > 40) apiHistory.removeAt(0)
                    }
                    is AgentEvent.Error -> {
                        addMsg(ChatMessage(role = "assistant", content = "❌ ${event.message}", isError = true))
                    }
                    is AgentEvent.Done -> {
                        _isLoading.value = false
                    }
                }
            }
            _isLoading.value = false
        }
    }

    private fun handleLocalCommand(input: String): Boolean {
        val lower = input.lowercase()
        return when {
            lower == "help" || lower == "?" -> {
                addMsg(ChatMessage(role = "assistant", content = buildHelpText()))
                true
            }
            lower.contains("show config") || lower.contains("current config") -> {
                val c = configRepository.get()
                addMsg(ChatMessage(role = "assistant", content = """
⚙️ Config v${c.version}
• Agent: ${c.agentIdentity.name}
• Provider: ${c.modelRouting.defaultProvider} / ${c.modelRouting.defaultModel}
• Fallback: ${c.modelRouting.fallbackProvider} / ${c.modelRouting.fallbackModel}
• Auto-confirm: ${c.behaviorRules.autoConfirmToolCalls}
• Max iterations: ${c.behaviorRules.maxIterations}
• Enabled tools: ${c.toolRegistry.enabledTools.size}
                """.trimIndent()))
                true
            }
            lower.contains("memory status") || lower.contains("memory summary") -> {
                addMsg(ChatMessage(role = "assistant", content = memoryManager.fullSummary()))
                true
            }
            lower == "cron status" || lower == "cron summary" || lower == "list jobs" -> {
                val jobs = cronManager.listJobs()
                val text = if (jobs.isEmpty()) {
                    "${cronManager.summary()}\n\nNo jobs scheduled. Ask the agent: \"schedule a backup every day at 9am\"."
                } else {
                    cronManager.summary() + "\n\n" + jobs.joinToString("\n") { j ->
                        "${if (j.enabled) "●" else "○"} ${j.name} — ${j.schedule.pretty()} (next ${java.util.Date(j.nextRunAt)})"
                    }
                }
                addMsg(ChatMessage(role = "assistant", content = text))
                true
            }
            lower == "agents" || lower == "agents list" || lower == "list agents" -> {
                val all = delegationManager.listAll()
                val text = if (all.isEmpty()) "${delegationManager.summary()}\n\nNo sub-agents spawned yet."
                else delegationManager.summary() + "\n\n" + all.take(15).joinToString("\n") { a ->
                    "[${a.status}] ${a.id} d=${a.depth} — ${a.goal.take(80)}"
                }
                addMsg(ChatMessage(role = "assistant", content = text))
                true
            }
            lower == "plugin list" || lower == "plugins" || lower == "list plugins" -> {
                val plugins = pluginManager.listPlugins()
                val text = if (plugins.isEmpty()) "${pluginManager.summary()}\n\nNo plugins installed."
                else pluginManager.summary() + "\n\n" + plugins.joinToString("\n") { p ->
                    "${if (p.enabled) "●" else "○"} ${p.name} v${p.version} (${p.source}) — ${p.tools.size} tools"
                }
                addMsg(ChatMessage(role = "assistant", content = text))
                true
            }
            lower == "cron history" -> {
                val history = cronManager.recentHistory(limit = 10)
                val text = if (history.isEmpty()) "No cron executions recorded yet."
                else history.joinToString("\n") {
                    "${if (it.success) "✓" else "✗"} ${java.util.Date(it.startedAt)} ${it.jobName} (${it.durationMs}ms)"
                }
                addMsg(ChatMessage(role = "assistant", content = text))
                true
            }
            lower.contains("what can") || lower.contains("permission") -> {
                addMsg(ChatMessage(role = "assistant", content = permissionManager.getPermissionSummary()))
                true
            }
            lower.startsWith("rollback config to") -> {
                val version = lower.removePrefix("rollback config to").trim()
                viewModelScope.launch {
                    val result = try {
                        configMutationEngine.rollbackToVersion(version)
                        "✅ Config rolled back to v$version"
                    } catch (e: Exception) { "❌ ${e.message}" }
                    addMsg(ChatMessage(role = "assistant", content = result))
                }
                true
            }
            lower == "clear" -> {
                clearMessages()
                true
            }
            isConfigCommand(lower) -> {
                viewModelScope.launch {
                    val result = when (val r = configMutationEngine.processConfigRequest(input)) {
                        is ConfigMutationResult.Success -> r.message + "\n\n_${r.rollbackCommand}_"
                        is ConfigMutationResult.Error -> "❌ ${r.reason}"
                    }
                    addMsg(ChatMessage(role = "assistant", content = result))
                }
                true
            }
            else -> false
        }
    }

    private fun isConfigCommand(input: String) =
        input.contains("disable tool") || input.contains("enable tool") ||
        input.contains("agent name") || input.contains("auto confirm") ||
        input.contains("route code") || input.contains("max iterations") ||
        (input.contains("change") && input.contains("name"))

    private fun buildHelpText() = """
🛠 Forge OS — Phase 6

AGENT (uses your API key):
  Just type any task — the agent will reason, remember, schedule, delegate, and act.
  Examples:
  • "remember that I prefer Python for scripts"
  • "schedule a backup script to run every day at 9am"
  • "use the hello_world plugin to greet me"
  • "delegate to a sub-agent: research and summarize the python json module"
  • "spawn three sub-agents in parallel to write hello world in Python, Kotlin, and JS"
  • "list my sub-agents"

INSTANT COMMANDS (no API):
  memory status       — show all memory tier counts
  cron status         — list all scheduled jobs
  cron history        — show recent job executions
  plugin list         — show all installed plugins and tools
  agents list         — show all spawned sub-agents

LOCAL COMMANDS (instant, no API):
  show config         — current config dump
  what can I do       — permission profile
  change agent name to X
  disable/enable tool X
  rollback config to 1.0.2
  clear               — clear chat

SETTINGS: tap ⚙️ to add API keys (OpenAI, Anthropic, Groq)
    """.trimIndent()

    private fun addMsg(msg: ChatMessage) {
        _messages.value = _messages.value + msg
    }

    private fun upsertMsg(msg: ChatMessage) {
        val current = _messages.value.toMutableList()
        val idx = current.indexOfLast { it.id == msg.id }
        if (idx >= 0) current[idx] = msg else current.add(msg)
        _messages.value = current
    }

    fun clearMessages() {
        _messages.value = emptyList()
        apiHistory.clear()
        val identity = configRepository.get().agentIdentity
        addMsg(ChatMessage(role = "system", content = identity.defaultGreeting))
    }
}
