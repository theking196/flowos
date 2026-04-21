package com.forge.os.domain.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

enum class ApiKeyProvider(val displayName: String, val prefKey: String, val baseUrl: String) {
    OPENAI("OpenAI", "key_openai", "https://api.openai.com/v1/"),
    ANTHROPIC("Anthropic", "key_anthropic", "https://api.anthropic.com/"),
    GROQ("Groq", "key_groq", "https://api.groq.com/openai/v1/"),
    OPENROUTER("OpenRouter", "key_openrouter", "https://openrouter.ai/api/v1/"),
    OLLAMA("Ollama (Local)", "key_ollama_url", "http://localhost:11434/v1/")
}

data class KeyStatus(
    val provider: ApiKeyProvider,
    val hasKey: Boolean,
    val maskedKey: String = "",
    val isValid: Boolean = false
)

@Singleton
class SecureKeyStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val masterKey: MasterKey by lazy {
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .setRequestStrongBoxBacked(false)
            .build()
    }

    private val prefs by lazy {
        try {
            EncryptedSharedPreferences.create(
                context,
                "forge_secure_keys",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (e: Exception) {
            Timber.e(e, "EncryptedSharedPreferences failed, falling back to regular prefs")
            // Fallback for emulators without StrongBox
            context.getSharedPreferences("forge_keys_fallback", Context.MODE_PRIVATE)
        }
    }

    fun saveKey(provider: ApiKeyProvider, key: String) {
        if (key.isBlank()) {
            deleteKey(provider)
            return
        }
        prefs.edit().putString(provider.prefKey, key.trim()).apply()
        Timber.i("Key saved for ${provider.displayName}")
    }

    fun getKey(provider: ApiKeyProvider): String? {
        return prefs.getString(provider.prefKey, null)?.takeIf { it.isNotBlank() }
    }

    fun deleteKey(provider: ApiKeyProvider) {
        prefs.edit().remove(provider.prefKey).apply()
        Timber.i("Key deleted for ${provider.displayName}")
    }

    fun hasKey(provider: ApiKeyProvider): Boolean = getKey(provider) != null

    fun getMaskedKey(provider: ApiKeyProvider): String {
        val key = getKey(provider) ?: return ""
        return if (key.length > 8) {
            "${key.take(4)}...${key.takeLast(4)}"
        } else "****"
    }

    fun getAllKeyStatuses(): List<KeyStatus> {
        return ApiKeyProvider.entries.map { provider ->
            val has = hasKey(provider)
            KeyStatus(
                provider = provider,
                hasKey = has,
                maskedKey = if (has) getMaskedKey(provider) else "",
                isValid = has // Validation happens on first API call
            )
        }
    }

    fun getActiveProvider(): ApiKeyProvider? {
        // Return first available provider in priority order
        return listOf(
            ApiKeyProvider.ANTHROPIC,
            ApiKeyProvider.OPENAI,
            ApiKeyProvider.GROQ,
            ApiKeyProvider.OPENROUTER,
            ApiKeyProvider.OLLAMA
        ).firstOrNull { hasKey(it) }
    }

    fun clearAll() {
        ApiKeyProvider.entries.forEach { deleteKey(it) }
        Timber.w("All API keys cleared")
    }
}
