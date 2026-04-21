package com.forge.os.presentation.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.forge.os.domain.security.ApiKeyProvider
import com.forge.os.domain.security.KeyStatus
import kotlinx.coroutines.delay

private val Orange = Color(0xFFf97316)
private val Bg = Color(0xFF0a0a0a)
private val Surface = Color(0xFF111111)
private val TextPrimary = Color(0xFFe5e5e5)
private val TextMuted = Color(0xFF737373)

@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val keyStatuses by viewModel.keyStatuses.collectAsState()
    val saveMessage by viewModel.saveMessage.collectAsState()

    // Auto-clear save message
    LaunchedEffect(saveMessage) {
        if (saveMessage != null) {
            delay(3000)
            viewModel.clearSaveMessage()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .padding(16.dp)
    ) {
        // Header
        Text("⚙  SETTINGS", color = Orange, fontSize = 16.sp,
            fontFamily = FontFamily.Monospace, letterSpacing = 2.sp)
        Spacer(Modifier.height(4.dp))
        Text("Keys stored in Android Keystore (AES-256-GCM)", color = TextMuted,
            fontSize = 11.sp, fontFamily = FontFamily.Monospace)

        // Save toast
        AnimatedVisibility(visible = saveMessage != null) {
            saveMessage?.let {
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF052e16), RoundedCornerShape(6.dp))
                        .padding(10.dp, 8.dp)
                ) {
                    Text(it, color = Color(0xFF4ade80), fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace)
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Text("API KEYS (BYOK)", color = TextMuted, fontSize = 11.sp,
            fontFamily = FontFamily.Monospace, letterSpacing = 1.sp)
        Spacer(Modifier.height(8.dp))

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(keyStatuses) { status ->
                ApiKeyCard(
                    status = status,
                    onSave = { key -> viewModel.saveKey(status.provider, key) },
                    onDelete = { viewModel.deleteKey(status.provider) }
                )
            }

            item {
                Spacer(Modifier.height(16.dp))
                Text("PROVIDER PRIORITY", color = TextMuted, fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace, letterSpacing = 1.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Anthropic → OpenAI → Groq → OpenRouter → Ollama",
                    color = Color(0xFF525252), fontSize = 11.sp, fontFamily = FontFamily.Monospace
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "The first provider with a saved key is used.\nChange routing via chat: \"route code tasks to claude\"",
                    color = Color(0xFF404040), fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    lineHeight = 16.sp
                )
                Spacer(Modifier.height(16.dp))
                Text("OLLAMA NOTE", color = TextMuted, fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace, letterSpacing = 1.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "For local Ollama, enter the model URL instead of a key\ne.g. http://192.168.1.x:11434/v1/",
                    color = Color(0xFF404040), fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

@Composable
private fun ApiKeyCard(
    status: KeyStatus,
    onSave: (String) -> Unit,
    onDelete: () -> Unit
) {
    var inputKey by remember(status.provider) { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(!status.hasKey) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Surface),
        shape = RoundedCornerShape(8.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(status.provider.displayName, color = TextPrimary, fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace)
                    Text(status.provider.baseUrl, color = TextMuted, fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace)
                }
                if (status.hasKey) {
                    Box(
                        Modifier
                            .background(Color(0xFF052e16), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("● SET", color = Color(0xFF4ade80), fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace)
                    }
                    Spacer(Modifier.width(6.dp))
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete key",
                            tint = Color(0xFF737373), modifier = Modifier.size(16.dp))
                    }
                } else {
                    Box(
                        Modifier
                            .background(Color(0xFF1a0a0a), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("○ EMPTY", color = Color(0xFF737373), fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace)
                    }
                }
            }

            if (status.hasKey && !editing) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(status.maskedKey, color = TextMuted, fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { editing = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = Orange)) {
                        Text("Change", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }

            if (editing || !status.hasKey) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = inputKey,
                    onValueChange = { inputKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            if (status.provider == ApiKeyProvider.OLLAMA) "http://host:11434/v1/"
                            else "sk-...",
                            color = TextMuted, fontSize = 12.sp, fontFamily = FontFamily.Monospace
                        )
                    },
                    visualTransformation = if (showKey) VisualTransformation.None
                                          else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = null,
                                tint = TextMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Orange,
                        unfocusedBorderColor = Color(0xFF333333),
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = Orange
                    ),
                    textStyle = LocalTextStyle.current.copy(
                        fontFamily = FontFamily.Monospace, fontSize = 12.sp
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    singleLine = true,
                    shape = RoundedCornerShape(6.dp)
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (status.hasKey) {
                        OutlinedButton(
                            onClick = { editing = false; inputKey = "" },
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = TextMuted)
                        ) {
                            Text("Cancel", fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        }
                    }
                    Button(
                        onClick = {
                            onSave(inputKey)
                            editing = false
                            inputKey = ""
                        },
                        enabled = inputKey.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = Orange)
                    ) {
                        Text("Save Key", fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                            color = Color.White)
                    }
                }
            }
        }
    }
}
