package com.forge.os.presentation.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.forge.os.domain.security.ApiKeyProvider
import com.forge.os.domain.security.KeyStatus
import com.forge.os.domain.security.SecureKeyStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val secureKeyStore: SecureKeyStore
) : ViewModel() {

    private val _keyStatuses = MutableStateFlow<List<KeyStatus>>(emptyList())
    val keyStatuses: StateFlow<List<KeyStatus>> = _keyStatuses

    private val _saveMessage = MutableStateFlow<String?>(null)
    val saveMessage: StateFlow<String?> = _saveMessage

    init {
        loadStatuses()
    }

    fun saveKey(provider: ApiKeyProvider, key: String) {
        viewModelScope.launch {
            secureKeyStore.saveKey(provider, key)
            loadStatuses()
            _saveMessage.value = if (key.isBlank()) "🗑 Key removed for ${provider.displayName}"
                                  else "✅ Key saved for ${provider.displayName}"
        }
    }

    fun deleteKey(provider: ApiKeyProvider) {
        viewModelScope.launch {
            secureKeyStore.deleteKey(provider)
            loadStatuses()
            _saveMessage.value = "🗑 Key removed for ${provider.displayName}"
        }
    }

    fun clearSaveMessage() {
        _saveMessage.value = null
    }

    private fun loadStatuses() {
        _keyStatuses.value = secureKeyStore.getAllKeyStatuses()
    }
}
