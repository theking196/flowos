package com.forge.os.domain.config

import com.forge.os.domain.model.RoutingRule
import kotlinx.serialization.Serializable

@Serializable
data class ForgeConfig(
    val version: String = "1.0.0",
    val agentIdentity: AgentIdentity = AgentIdentity(),
    val behaviorRules: BehaviorRules = BehaviorRules(),
    val toolRegistry: ToolRegistryConfig = ToolRegistryConfig(),
    val modelRouting: ModelRoutingConfig = ModelRoutingConfig(),
    val sandboxLimits: SandboxLimits = SandboxLimits(),
    val cronSettings: CronSettings = CronSettings(),
    val pluginSettings: PluginSettings = PluginSettings(),
    val memorySettings: MemorySettings = MemorySettings(),
    val heartbeatSettings: HeartbeatSettings = HeartbeatSettings(),
    val delegationRules: DelegationRules = DelegationRules()
)

@Serializable
data class AgentIdentity(
    val name: String = "Forge",
    val personality: String = "precise, helpful, security-conscious",
    val defaultGreeting: String = "Ready to build. What's the mission?",
    val language: String = "en",
    val timezone: String = "UTC"
)

@Serializable
data class BehaviorRules(
    val autoConfirmToolCalls: Boolean = false,
    val confirmDestructive: List<String> = listOf("file_delete", "shell_exec", "git_push"),
    val maxIterations: Int = 15,
    val replanThreshold: Double = 0.7,
    val autoSaveInterval: Int = 300,
    val verboseLogging: Boolean = true,
    val notifyOnLongTask: Boolean = true,
    val longTaskThreshold: Int = 60
)

@Serializable
data class ToolRegistryConfig(
    val enabledTools: List<String> = listOf(
        "file_read", "file_write", "file_list", "file_delete",
        "shell_exec", "python_run", "workspace_info",
        "git_init", "git_commit", "git_status",
        "memory_store", "memory_recall", "memory_store_skill", "memory_summary",
        "cron_add", "cron_list", "cron_remove", "cron_run_now", "cron_history",
        "plugin_list", "plugin_install", "plugin_uninstall", "plugin_execute",
        "config_read", "config_write", "config_rollback",
        "delegate_task", "delegate_batch", "agents_list", "agent_status", "agent_cancel",
        "heartbeat_check"
    ),
    val disabledTools: List<String> = emptyList(),
    val toolTimeouts: Map<String, Int> = mapOf(
        "shell_exec" to 30,
        "python_run" to 30,
        "file_write" to 10
    )
)

@Serializable
data class ModelRoutingConfig(
    val defaultProvider: String = "OPENAI",
    val defaultModel: String = "gpt-4o",
    val fallbackProvider: String = "GROQ",
    val fallbackModel: String = "llama-3.3-70b-versatile",
    val routingRules: List<RoutingRule> = listOf(
        RoutingRule("code_generation", "ANTHROPIC", "claude-sonnet-4-20250514"),
        RoutingRule("quick_chat", "GROQ", "llama-3.3-70b-versatile"),
        RoutingRule("memory_embedding", "OPENAI", "text-embedding-3-small")
    )
)

@Serializable
data class SandboxLimits(
    val maxFileSizeMb: Int = 10,
    val maxWorkspaceSizeMb: Int = 500,
    val maxOutputLength: Int = 10000,
    val allowedExtensions: List<String> = listOf(
        "txt", "md", "py", "js", "ts", "html", "css", "json", "yaml", "xml",
        "kt", "java", "c", "cpp", "h", "rs", "go", "rb", "php", "sh"
    ),
    val blockedPaths: List<String> = listOf(
        "../", "/etc/", "/system/", "/data/data/", "AndroidManifest.xml"
    )
)

@Serializable
data class CronSettings(
    val maxJobs: Int = 50,
    val maxFrequencyMinutes: Int = 5,
    val defaultTimezone: String = "UTC",
    val retentionDays: Int = 30,
    val notifyOnFailure: Boolean = true
)

@Serializable
data class PluginSettings(
    val allowUserPlugins: Boolean = true,
    val allowNetworkPlugins: Boolean = false,
    val pluginSandbox: Boolean = true,
    val maxPluginSizeMb: Int = 50
)

@Serializable
data class MemorySettings(
    val dailyRetentionDays: Int = 7,
    val embeddingModel: String = "text-embedding-3-small",
    val maxContextFacts: Int = 20,
    val compressionThreshold: Int = 1000,
    val autoArchive: Boolean = true
)

@Serializable
data class HeartbeatSettings(
    val intervalSeconds: Int = 60,
    val checkStorage: Boolean = true,
    val checkMemory: Boolean = true,
    val checkApiHealth: Boolean = true,
    val alertChannels: List<String> = listOf("ui", "log")
)

@Serializable
data class DelegationRules(
    val maxSubAgents: Int = 5,
    val autoDelegateThreshold: Int = 3,
    val subAgentTimeout: Int = 300,
    val allowRecursiveDelegation: Boolean = false,
    val resultAggregation: String = "sequential"
)
