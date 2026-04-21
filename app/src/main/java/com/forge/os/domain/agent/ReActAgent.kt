package com.forge.os.domain.agent

import com.forge.os.data.api.AiApiManager
import com.forge.os.data.api.ApiMessage
import com.forge.os.domain.config.ConfigRepository
import com.forge.os.domain.memory.MemoryManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

sealed class AgentEvent {
    data class Thinking(val text: String) : AgentEvent()
    data class ToolCall(val name: String, val args: String) : AgentEvent()
    data class ToolResult(val name: String, val result: String, val isError: Boolean = false) : AgentEvent()
    data class Response(val text: String) : AgentEvent()
    data class Error(val message: String) : AgentEvent()
    object Done : AgentEvent()
}

@Singleton
class ReActAgent @Inject constructor(
    private val apiManager: AiApiManager,
    private val toolRegistry: ToolRegistry,
    private val configRepository: ConfigRepository,
    private val memoryManager: MemoryManager
) {
    private val baseSystemPrompt = """
You are Forge, a precise, security-conscious AI agent running on Android.
You have access to a sandboxed workspace where you can read/write files, run Python code, execute shell commands, and manage system configuration.

AGENT BEHAVIOR:
- Think step-by-step before acting
- Use tools to accomplish tasks, don't just describe what you would do
- After each tool call, evaluate the result and decide next action
- Be concise in your responses — the user sees them on a small screen
- When a task is complete, summarize what was done
- If you're unsure about a destructive action, ask before proceeding

MEMORY SYSTEM (Phase 3):
- Use memory_store to save important facts, preferences, and outcomes
- Use memory_recall to search your memory before tackling familiar tasks
- Use memory_store_skill to save useful Python patterns you develop
- Memory persists across sessions — leverage it

WORKSPACE:
- All file operations are sandboxed to the workspace directory
- Python runs via Chaquopy (Python 3.11)
- Shell commands are filtered by SecurityPolicy

CURRENT STATE:
Config version: {config_version}
Agent name: {agent_name}
""".trimIndent()

    fun run(
        userMessage: String,
        history: List<ApiMessage> = emptyList()
    ): Flow<AgentEvent> = flow {
        val config = configRepository.get()
        val maxIterations = config.behaviorRules.maxIterations
        val tools = toolRegistry.getDefinitions()

        // Build memory context and inject into system prompt
        val memoryContext = try {
            memoryManager.buildContext(userMessage)
        } catch (e: Exception) {
            Timber.w(e, "MemoryManager: buildContext failed")
            ""
        }

        val sysPrompt = buildString {
            append(
                baseSystemPrompt
                    .replace("{config_version}", config.version)
                    .replace("{agent_name}", config.agentIdentity.name)
            )
            if (memoryContext.isNotBlank()) {
                appendLine()
                appendLine()
                append(memoryContext)
            }
        }

        val messages = history.toMutableList()
        messages.add(ApiMessage(role = "user", content = userMessage))

        // Log the user message to daily memory
        try {
            memoryManager.logEvent("user", userMessage)
        } catch (e: Exception) {
            Timber.w(e, "MemoryManager: logEvent failed")
        }

        var iterations = 0

        while (iterations < maxIterations) {
            iterations++
            Timber.d("ReAct iteration $iterations/$maxIterations")

            val response = try {
                apiManager.chat(
                    messages = messages,
                    tools = tools,
                    systemPrompt = sysPrompt
                )
            } catch (e: Exception) {
                Timber.e(e, "API call failed")
                emit(AgentEvent.Error(e.message ?: "API call failed"))
                emit(AgentEvent.Done)
                return@flow
            }

            response.content?.takeIf { it.isNotBlank() }?.let { text ->
                emit(AgentEvent.Thinking(text))
            }

            if (response.toolCalls.isEmpty()) {
                val finalText = response.content ?: "(no response)"
                // Log the final assistant response to daily memory
                try { memoryManager.logEvent("assistant", finalText) } catch (_: Exception) {}
                emit(AgentEvent.Response(finalText))
                emit(AgentEvent.Done)
                return@flow
            }

            messages.add(ApiMessage(
                role = "assistant",
                content = response.content,
                toolCalls = response.toolCalls
            ))

            for (toolCall in response.toolCalls) {
                val name = toolCall.function.name
                val args = toolCall.function.arguments

                emit(AgentEvent.ToolCall(name, args))

                // Log tool calls to daily memory
                try { memoryManager.logEvent("tool_call", "$name: ${args.take(100)}") } catch (_: Exception) {}

                val result = toolRegistry.dispatch(name, args, toolCall.id)

                emit(AgentEvent.ToolResult(result.toolName, result.output, result.isError))

                messages.add(ApiMessage(
                    role = "tool",
                    content = result.output,
                    toolCallId = toolCall.id,
                    name = name
                ))
            }

            if (response.finishReason == "stop" || response.finishReason == "end_turn") {
                emit(AgentEvent.Done)
                return@flow
            }
        }

        emit(AgentEvent.Response("⚠️ Reached max iterations ($maxIterations). Task may be incomplete."))
        emit(AgentEvent.Done)
    }
}
