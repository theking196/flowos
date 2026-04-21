package com.forge.os.domain.plugins

import com.forge.os.data.sandbox.SandboxManager
import com.forge.os.domain.config.ConfigRepository
import com.forge.os.domain.memory.MemoryManager
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Façade for plugin discovery, install/uninstall, and execution.
 *
 * Plugin tools are exposed under a flat namespace; if multiple plugins declare
 * the same tool name (which the validator forbids for built-ins, but not for
 * cross-plugin collisions), the first one loaded wins and others are skipped
 * with a warning.
 */
@Singleton
class PluginManager @Inject constructor(
    private val repository: PluginRepository,
    private val validator: PluginValidator,
    private val sandboxManager: SandboxManager,
    private val configRepository: ConfigRepository,
    private val memoryManager: MemoryManager
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // toolName -> (pluginId, toolDef) — rebuilt every list/install/uninstall
    @Volatile private var toolIndex: Map<String, Pair<String, PluginTool>> = emptyMap()

    init { rebuildIndex() }

    // ─── Discovery ───────────────────────────────────────────────────────────

    fun listPlugins(): List<PluginManifest> = repository.listManifests()

    fun getPlugin(id: String): PluginManifest? = repository.loadManifest(id)

    /** All tools exposed by all enabled plugins. */
    fun listAllTools(): List<Pair<String, PluginTool>> =
        toolIndex.values.toList()

    fun resolveTool(toolName: String): Pair<String, PluginTool>? = toolIndex[toolName]

    // ─── Install / uninstall ─────────────────────────────────────────────────

    /**
     * Install a plugin from a raw manifest JSON string + entrypoint Python code.
     * Returns the saved manifest on success.
     */
    fun install(manifestJson: String, entrypointCode: String, source: String = "user"): Result<PluginManifest> {
        val manifest = runCatching {
            json.decodeFromString<PluginManifest>(manifestJson).copy(source = source)
        }.getOrElse { return Result.failure(IllegalArgumentException("Invalid manifest JSON: ${it.message}")) }

        return when (val v = validator.validate(manifest, entrypointCode)) {
            is ValidationResult.Rejected -> Result.failure(SecurityException(v.reason))
            is ValidationResult.Ok -> {
                repository.save(manifest, entrypointCode)
                rebuildIndex()
                memoryManager.logEvent(
                    role = "system",
                    content = "Installed plugin '${manifest.name}' v${manifest.version} (${manifest.tools.size} tools)",
                    tags = listOf("plugin", "install", manifest.id)
                )
                Result.success(manifest)
            }
        }
    }

    fun uninstall(id: String): Boolean {
        val manifest = repository.loadManifest(id) ?: return false
        if (manifest.source == "builtin") {
            Timber.w("PluginManager: refusing to uninstall builtin plugin $id")
            return false
        }
        val ok = repository.delete(id)
        if (ok) {
            rebuildIndex()
            memoryManager.logEvent(
                role = "system",
                content = "Uninstalled plugin '${manifest.name}'",
                tags = listOf("plugin", "uninstall", id)
            )
        }
        return ok
    }

    fun setEnabled(id: String, enabled: Boolean): Boolean {
        val manifest = repository.loadManifest(id) ?: return false
        repository.updateManifest(manifest.copy(enabled = enabled))
        rebuildIndex()
        return true
    }

    // ─── Execution ───────────────────────────────────────────────────────────

    /**
     * Invoke a plugin tool by name. The plugin's entrypoint is dynamically
     * loaded into the Chaquopy interpreter, the named function is called with
     * the supplied args (as a dict), and its return value is captured as a
     * string.
     */
    fun executeTool(toolName: String, args: Map<String, Any?>): PluginExecutionResult {
        val started = System.currentTimeMillis()
        val resolved = toolIndex[toolName] ?: return PluginExecutionResult(
            pluginId = "?", toolName = toolName, success = false,
            output = "Unknown plugin tool: $toolName", durationMs = 0, error = "not_found"
        )
        val (pluginId, _) = resolved
        val manifest = repository.loadManifest(pluginId) ?: return PluginExecutionResult(
            pluginId = pluginId, toolName = toolName, success = false,
            output = "Plugin manifest missing for $pluginId", durationMs = 0, error = "missing_manifest"
        )
        if (!manifest.enabled) {
            return PluginExecutionResult(
                pluginId, toolName, false,
                "Plugin '$pluginId' is disabled", System.currentTimeMillis() - started, "disabled"
            )
        }

        val entrypointPath = repository.entrypointFile(pluginId, manifest.entrypoint).absolutePath
        val argsJson = json.encodeToString(args.mapValues { it.value?.toString() ?: "" })

        val wrapper = """
            |import json, runpy, sys, traceback
            |__forge_args__ = json.loads(${pyQuote(argsJson)})
            |__forge_globals__ = runpy.run_path(${pyQuote(entrypointPath)})
            |__forge_fn__ = __forge_globals__.get(${pyQuote(toolName)})
            |if __forge_fn__ is None:
            |    print("PLUGIN_ERROR: tool function '$toolName' not defined in entrypoint")
            |else:
            |    try:
            |        __forge_result__ = __forge_fn__(**__forge_args__)
            |        print(__forge_result__ if isinstance(__forge_result__, str) else json.dumps(__forge_result__))
            |    except Exception as e:
            |        print("PLUGIN_ERROR: " + type(e).__name__ + ": " + str(e))
            |        traceback.print_exc()
        """.trimMargin()

        val timeout = configRepository.get().toolRegistry.toolTimeouts["python_run"] ?: 30
        val result = sandboxManager.executePython(wrapper, timeoutSeconds = timeout)
        val finished = System.currentTimeMillis()

        return result.fold(
            onSuccess = { output ->
                val isErr = output.contains("PLUGIN_ERROR:")
                PluginExecutionResult(
                    pluginId = pluginId, toolName = toolName,
                    success = !isErr, output = output.take(8000),
                    durationMs = finished - started,
                    error = if (isErr) "plugin_runtime_error" else null
                )
            },
            onFailure = { e ->
                PluginExecutionResult(
                    pluginId = pluginId, toolName = toolName, success = false,
                    output = "Sandbox error: ${e.message}",
                    durationMs = finished - started, error = e.message
                )
            }
        )
    }

    fun summary(): String {
        val plugins = listPlugins()
        val enabled = plugins.count { it.enabled }
        val toolCount = toolIndex.size
        return "🧩 Plugins: ${plugins.size} installed ($enabled enabled, $toolCount tools)"
    }

    // ─── Internals ───────────────────────────────────────────────────────────

    @Synchronized
    private fun rebuildIndex() {
        val map = LinkedHashMap<String, Pair<String, PluginTool>>()
        listPlugins().filter { it.enabled }.forEach { manifest ->
            manifest.tools.forEach { tool ->
                if (tool.name in map) {
                    Timber.w("PluginManager: tool '${tool.name}' already registered by ${map[tool.name]!!.first}; skipping ${manifest.id}")
                } else {
                    map[tool.name] = manifest.id to tool
                }
            }
        }
        toolIndex = map
    }

    private fun pyQuote(s: String): String {
        // Triple-quoted Python literal with escaped backslashes/triple-quotes
        val safe = s.replace("\\", "\\\\").replace("\"\"\"", "\\\"\\\"\\\"")
        return "\"\"\"$safe\"\"\""
    }
}
