package com.forge.os.domain.config

import com.forge.os.domain.model.UserRole
import kotlinx.serialization.Serializable
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class ParsedMutation(
    val path: String,
    val operation: String,       // set | add | remove | toggle
    val value: String,
    val reason: String = ""
)

sealed class ConfigMutationResult {
    data class Success(
        val change: ParsedMutation,
        val backupVersion: String,
        val message: String,
        val rollbackCommand: String
    ) : ConfigMutationResult()

    data class Error(val reason: String) : ConfigMutationResult()
}

@Singleton
class ConfigMutationEngine @Inject constructor(
    private val configRepository: ConfigRepository
) {
    /**
     * Parses natural language config requests without LLM (rule-based for Phase 1).
     * Phase 2 will replace this with actual LLM parsing once API is wired up.
     *
     * Supported patterns:
     *  "change agent name to X"
     *  "disable tool X"
     *  "enable tool X"
     *  "set max iterations to N"
     *  "route code tasks to claude/anthropic"
     *  "set auto confirm on/off"
     *  "rollback config to vX.Y.Z"
     */
    suspend fun processConfigRequest(
        userRequest: String,
        userRole: UserRole = UserRole.ADMIN
    ): ConfigMutationResult {
        val input = userRequest.lowercase().trim()
        Timber.d("Config request: $input")

        val snapshot = configRepository.createSnapshot(note = "pre-user-change")

        return try {
            when {
                // Agent name
                input.matches(Regex(".*(?:change|set|rename).*(?:agent|my).*name.*to (.+)")) -> {
                    val name = extractLast(input, "to")
                    configRepository.update { it.copy(agentIdentity = it.agentIdentity.copy(name = name)) }
                    success("agentIdentity.name", "set", name, snapshot.version)
                }

                // Disable tool
                input.matches(Regex(".*disable.*tool[s]? (.+)")) -> {
                    val tools = extractToolNames(input)
                    configRepository.update { config ->
                        config.copy(
                            toolRegistry = config.toolRegistry.copy(
                                disabledTools = (config.toolRegistry.disabledTools + tools).distinct(),
                                enabledTools = config.toolRegistry.enabledTools - tools.toSet()
                            )
                        )
                    }
                    success("toolRegistry.disabledTools", "add", tools.joinToString(), snapshot.version)
                }

                // Enable tool
                input.matches(Regex(".*enable.*tool[s]? (.+)")) -> {
                    val tools = extractToolNames(input)
                    configRepository.update { config ->
                        config.copy(
                            toolRegistry = config.toolRegistry.copy(
                                disabledTools = config.toolRegistry.disabledTools - tools.toSet(),
                                enabledTools = (config.toolRegistry.enabledTools + tools).distinct()
                            )
                        )
                    }
                    success("toolRegistry.enabledTools", "add", tools.joinToString(), snapshot.version)
                }

                // Auto-confirm on/off
                input.contains("auto.?confirm") -> {
                    val enable = input.contains("on") || input.contains("true") || input.contains("enable")
                    configRepository.update { it.copy(behaviorRules = it.behaviorRules.copy(autoConfirmToolCalls = enable)) }
                    success("behaviorRules.autoConfirmToolCalls", "set", enable.toString(), snapshot.version)
                }

                // Max iterations
                input.matches(Regex(".*max.*iterations?.*?(\\d+).*")) -> {
                    val n = Regex("(\\d+)").find(input)?.value?.toIntOrNull() ?: 15
                    configRepository.update { it.copy(behaviorRules = it.behaviorRules.copy(maxIterations = n)) }
                    success("behaviorRules.maxIterations", "set", n.toString(), snapshot.version)
                }

                // Route code to Claude/Anthropic
                input.matches(Regex(".*route.*code.*(?:claude|anthropic).*")) -> {
                    val rules = configRepository.get().modelRouting.routingRules.map {
                        if (it.taskType == "code_generation") it.copy(provider = "ANTHROPIC", model = "claude-sonnet-4-20250514")
                        else it
                    }
                    configRepository.update { it.copy(modelRouting = it.modelRouting.copy(routingRules = rules)) }
                    success("modelRouting.routingRules[code_generation]", "set", "ANTHROPIC/claude-sonnet-4-20250514", snapshot.version)
                }

                // Heartbeat interval
                input.matches(Regex(".*heartbeat.*?(\\d+).*(?:second|sec|s).*")) -> {
                    val n = Regex("(\\d+)").find(input)?.value?.toIntOrNull() ?: 60
                    configRepository.update { it.copy(heartbeatSettings = it.heartbeatSettings.copy(intervalSeconds = n)) }
                    success("heartbeatSettings.intervalSeconds", "set", n.toString(), snapshot.version)
                }

                // Verbose logging
                input.contains("verbose") -> {
                    val enable = !input.contains("off") && !input.contains("disable")
                    configRepository.update { it.copy(behaviorRules = it.behaviorRules.copy(verboseLogging = enable)) }
                    success("behaviorRules.verboseLogging", "set", enable.toString(), snapshot.version)
                }

                else -> ConfigMutationResult.Error(
                    "I couldn't parse that config request. Try:\n" +
                    "• \"change agent name to X\"\n" +
                    "• \"disable tool shell_exec\"\n" +
                    "• \"set auto confirm on\"\n" +
                    "• \"route code tasks to claude\"\n" +
                    "• \"set max iterations to 20\""
                )
            }
        } catch (e: Exception) {
            Timber.e(e, "Config mutation failed")
            ConfigMutationResult.Error("Config change failed: ${e.message}")
        }
    }

    private fun success(path: String, op: String, value: String, backupVersion: String): ConfigMutationResult.Success {
        val current = configRepository.get()
        return ConfigMutationResult.Success(
            change = ParsedMutation(path, op, value),
            backupVersion = backupVersion,
            message = "✅ Config updated: $path = $value\nVersion: ${current.version}",
            rollbackCommand = "rollback config to $backupVersion"
        )
    }

    private fun extractLast(input: String, afterWord: String): String {
        return input.substringAfterLast(afterWord).trim().trimEnd('.')
    }

    private fun extractToolNames(input: String): List<String> {
        val known = listOf(
            "file_read", "file_write", "file_list", "file_delete",
            "shell_exec", "python_run", "workspace_info", "git_init",
            "git_commit", "git_status", "memory_store", "memory_recall",
            "cron_add", "cron_list", "cron_remove", "config_read",
            "config_write", "delegate_task", "heartbeat_check"
        )
        return known.filter { input.contains(it) }
            .ifEmpty {
                // Extract last word as tool name fallback
                listOf(input.split(" ").last().trim())
            }
    }

    fun rollbackToVersion(version: String): ForgeConfig {
        return configRepository.restoreSnapshot(version)
    }

    fun listVersions() = configRepository.listSnapshots()
}
