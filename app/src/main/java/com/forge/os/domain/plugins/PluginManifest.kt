package com.forge.os.domain.plugins

import kotlinx.serialization.Serializable

/**
 * On-disk manifest describing an installed plugin.
 *
 *   workspace/plugins/<id>/manifest.json
 *   workspace/plugins/<id>/<entrypoint>     (Python file)
 *
 * Manifest spec:
 *   {
 *     "id": "weather_v1",
 *     "name": "Weather",
 *     "version": "1.0.0",
 *     "author": "Forge",
 *     "description": "Fetches local weather",
 *     "entrypoint": "main.py",
 *     "permissions": ["network", "memory_read"],
 *     "tools": [
 *       { "name": "weather_get", "description": "...", "params": {"city": "string"} }
 *     ]
 *   }
 */
@Serializable
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String = "1.0.0",
    val author: String = "unknown",
    val description: String = "",
    val entrypoint: String = "main.py",
    val permissions: List<String> = emptyList(),
    val tools: List<PluginTool> = emptyList(),
    val installedAt: Long = System.currentTimeMillis(),
    val enabled: Boolean = true,
    val source: String = "user"      // "builtin" | "user"
)

@Serializable
data class PluginTool(
    val name: String,
    val description: String = "",
    val params: Map<String, String> = emptyMap()    // paramName → "type:description"
)

/**
 * Result of executing a plugin tool.
 */
data class PluginExecutionResult(
    val pluginId: String,
    val toolName: String,
    val success: Boolean,
    val output: String,
    val durationMs: Long,
    val error: String? = null
)

/**
 * Permissions a plugin can request. Granted at install-time per the user's
 * permission profile and enforced before each tool dispatch.
 */
object PluginPermissions {
    const val NETWORK       = "network"        // outbound HTTP via python urllib/requests
    const val MEMORY_READ   = "memory_read"    // read-only access to long-term memory
    const val MEMORY_WRITE  = "memory_write"   // store new memories
    const val FILE_READ     = "file_read"      // read workspace files
    const val FILE_WRITE    = "file_write"     // write workspace files
    const val SHELL         = "shell"          // execute shell commands (dangerous)

    val ALL = setOf(NETWORK, MEMORY_READ, MEMORY_WRITE, FILE_READ, FILE_WRITE, SHELL)
    val DANGEROUS = setOf(SHELL, FILE_WRITE)
}
