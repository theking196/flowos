package com.forge.os.data.api

import com.forge.os.domain.config.ConfigRepository
import com.forge.os.domain.security.ApiKeyProvider
import com.forge.os.domain.security.SecureKeyStore
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiApiManager @Inject constructor(
    private val secureKeyStore: SecureKeyStore,
    private val configRepository: ConfigRepository
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
        isLenient = true
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val mediaType = "application/json; charset=utf-8".toMediaType()

    // ─── Main entry point ────────────────────────────────────────────────────

    suspend fun chat(
        messages: List<ApiMessage>,
        tools: List<ToolDefinition> = emptyList(),
        systemPrompt: String? = null,
        providerOverride: ApiKeyProvider? = null
    ): UnifiedResponse {
        val provider = providerOverride
            ?: resolveProvider()
            ?: throw IllegalStateException(
                "No API keys configured. Go to Settings and add a key."
            )
        val key = secureKeyStore.getKey(provider)
            ?: throw IllegalStateException("Key for ${provider.displayName} is missing.")

        Timber.d("Sending chat to ${provider.name}, messages=${messages.size}, tools=${tools.size}")

        return when (provider) {
            ApiKeyProvider.ANTHROPIC -> callAnthropic(key, messages, tools, systemPrompt)
            ApiKeyProvider.OPENAI -> callOpenAi(key, provider.baseUrl, messages, tools, systemPrompt)
            ApiKeyProvider.GROQ -> callOpenAi(key, provider.baseUrl, messages, tools, systemPrompt)
            ApiKeyProvider.OPENROUTER -> callOpenAi(key, provider.baseUrl, messages, tools, systemPrompt)
            ApiKeyProvider.OLLAMA -> callOpenAi(key, provider.baseUrl, messages, tools, systemPrompt)
        }
    }

    // ─── OpenAI / Groq / OpenRouter (same schema) ────────────────────────────

    private fun callOpenAi(
        apiKey: String,
        baseUrl: String,
        messages: List<ApiMessage>,
        tools: List<ToolDefinition>,
        systemPrompt: String?
    ): UnifiedResponse {
        val config = configRepository.get()
        val allMessages = if (systemPrompt != null) {
            listOf(ApiMessage(role = "system", content = systemPrompt)) + messages
        } else messages

        val model = resolveModel(config, "OPENAI")
        val reqBody = OpenAiRequest(
            model = model,
            messages = allMessages,
            tools = tools.takeIf { it.isNotEmpty() },
            toolChoice = if (tools.isNotEmpty()) "auto" else null
        )

        val body = json.encodeToString(reqBody).toRequestBody(mediaType)
        val request = Request.Builder()
            .url("${baseUrl}chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        val response = client.newCall(request).execute()
        val responseBody = response.body?.string()
            ?: throw Exception("Empty response from API")

        if (!response.isSuccessful) {
            Timber.e("OpenAI error ${response.code}: $responseBody")
            throw Exception("API error ${response.code}: ${extractError(responseBody)}")
        }

        val parsed = json.decodeFromString<OpenAiResponse>(responseBody)
        val choice = parsed.choices.firstOrNull()
            ?: throw Exception("No choices in response")

        return UnifiedResponse(
            content = choice.message.content,
            toolCalls = choice.message.toolCalls ?: emptyList(),
            finishReason = choice.finishReason,
            inputTokens = parsed.usage?.promptTokens ?: 0,
            outputTokens = parsed.usage?.completionTokens ?: 0,
            provider = "OPENAI",
            model = model
        )
    }

    // ─── Anthropic ───────────────────────────────────────────────────────────

    private fun callAnthropic(
        apiKey: String,
        messages: List<ApiMessage>,
        tools: List<ToolDefinition>,
        systemPrompt: String?
    ): UnifiedResponse {
        val config = configRepository.get()
        val model = resolveModel(config, "ANTHROPIC")

        // Convert ApiMessage list to Anthropic format
        val anthropicMessages = messages
            .filter { it.role != "system" }
            .map { msg ->
                when {
                    msg.toolCalls != null -> AnthropicMessage(
                        role = "assistant",
                        content = msg.toolCalls.map { tc ->
                            AnthropicContent(
                                type = "tool_use",
                                id = tc.id,
                                name = tc.function.name,
                                input = parseJsonToMap(tc.function.arguments)
                            )
                        }
                    )
                    msg.role == "tool" -> AnthropicMessage(
                        role = "user",
                        content = listOf(
                            AnthropicContent(
                                type = "tool_result",
                                toolUseId = msg.toolCallId,
                                content = msg.content
                            )
                        )
                    )
                    else -> AnthropicMessage(
                        role = msg.role,
                        content = listOf(AnthropicContent(type = "text", text = msg.content ?: ""))
                    )
                }
            }

        val anthropicTools = tools.map { t ->
            AnthropicTool(
                name = t.function.name,
                description = t.function.description,
                inputSchema = t.function.parameters
            )
        }

        val reqBody = AnthropicRequest(
            model = model,
            system = systemPrompt,
            messages = anthropicMessages,
            tools = anthropicTools.takeIf { it.isNotEmpty() }
        )

        val body = json.encodeToString(reqBody).toRequestBody(mediaType)
        val request = Request.Builder()
            .url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", apiKey)
            .header("anthropic-version", "2023-06-01")
            .header("Content-Type", "application/json")
            .post(body)
            .build()

        val response = client.newCall(request).execute()
        val responseBody = response.body?.string()
            ?: throw Exception("Empty response from Anthropic")

        if (!response.isSuccessful) {
            Timber.e("Anthropic error ${response.code}: $responseBody")
            throw Exception("Anthropic error ${response.code}: ${extractError(responseBody)}")
        }

        val parsed = json.decodeFromString<AnthropicResponse>(responseBody)

        // Extract text and tool_use blocks
        val textContent = parsed.content
            .filter { it.type == "text" }
            .mapNotNull { it.text }
            .joinToString("\n")
            .takeIf { it.isNotBlank() }

        val toolCalls = parsed.content
            .filter { it.type == "tool_use" }
            .map { block ->
                ToolCallResponse(
                    id = block.id ?: "tc_${System.currentTimeMillis()}",
                    function = FunctionCall(
                        name = block.name ?: "",
                        arguments = json.encodeToString(block.input ?: emptyMap<String, String>())
                    )
                )
            }

        return UnifiedResponse(
            content = textContent,
            toolCalls = toolCalls,
            finishReason = parsed.stopReason,
            inputTokens = parsed.usage?.inputTokens ?: 0,
            outputTokens = parsed.usage?.outputTokens ?: 0,
            provider = "ANTHROPIC",
            model = model
        )
    }

    // ─── Ping (for heartbeat) ────────────────────────────────────────────────

    fun ping(provider: ApiKeyProvider): Boolean {
        val key = secureKeyStore.getKey(provider) ?: return false
        return try {
            val request = Request.Builder()
                .url(provider.baseUrl)
                .header("Authorization", "Bearer $key")
                .head()
                .build()
            val resp = client.newCall(request).execute()
            resp.close()
            resp.code < 500
        } catch (e: Exception) {
            false
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────────

    private fun resolveProvider(): ApiKeyProvider? {
        val config = configRepository.get()
        val preferred = try {
            ApiKeyProvider.valueOf(config.modelRouting.defaultProvider)
        } catch (e: Exception) { null }

        return when {
            preferred != null && secureKeyStore.hasKey(preferred) -> preferred
            else -> secureKeyStore.getActiveProvider()
        }
    }

    private fun resolveModel(
        config: com.forge.os.domain.config.ForgeConfig,
        providerName: String
    ): String {
        return if (config.modelRouting.defaultProvider == providerName) {
            config.modelRouting.defaultModel
        } else {
            // Check routing rules
            config.modelRouting.routingRules
                .firstOrNull { it.provider == providerName }
                ?.model ?: config.modelRouting.defaultModel
        }
    }

    private fun extractError(body: String): String {
        return try {
            val obj = json.decodeFromString<JsonObject>(body)
            obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
                ?: body.take(200)
        } catch (e: Exception) {
            body.take(200)
        }
    }

    private fun parseJsonToMap(jsonStr: String): Map<String, String> {
        return try {
            val obj = json.decodeFromString<JsonObject>(jsonStr)
            obj.entries.associate { (k, v) -> k to v.jsonPrimitive.content }
        } catch (e: Exception) {
            emptyMap()
        }
    }
}
