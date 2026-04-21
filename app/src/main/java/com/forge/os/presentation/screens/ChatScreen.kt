package com.forge.os.presentation.screens

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.launch

private val Orange = Color(0xFFf97316)
private val Bg = Color(0xFF0a0a0a)
private val Surface = Color(0xFF111111)
private val Surface2 = Color(0xFF1a1a1a)
private val TextPrimary = Color(0xFFe5e5e5)
private val TextMuted = Color(0xFF737373)

@Composable
fun ChatScreen(viewModel: ChatViewModel = hiltViewModel()) {
    val messages by viewModel.messages.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var inputText by remember { mutableStateOf("") }

    // Auto-scroll on new messages
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            scope.launch { listState.animateScrollToItem(messages.size - 1) }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
    ) {
        // Header
        Row(
            Modifier
                .fillMaxWidth()
                .background(Surface)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("⚡", fontSize = 16.sp)
            Spacer(Modifier.width(8.dp))
            Text("FORGE", color = Orange, fontFamily = FontFamily.Monospace,
                fontSize = 15.sp, letterSpacing = 3.sp)
            Spacer(Modifier.weight(1f))
            AnimatedVisibility(visible = isLoading) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = Orange,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("thinking...", color = Orange, fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace)
                }
            }
        }

        // Messages
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(vertical = 12.dp)
        ) {
            items(messages, key = { it.id }) { msg ->
                AnimatedVisibility(
                    visible = true,
                    enter = fadeIn() + slideInVertically { it / 2 }
                ) {
                    MessageBubble(msg)
                }
            }
        }

        // Input bar
        Row(
            Modifier
                .fillMaxWidth()
                .background(Surface)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                modifier = Modifier.weight(1f),
                placeholder = {
                    Text("Message Forge...", color = TextMuted,
                        fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                },
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Orange,
                    unfocusedBorderColor = Color(0xFF333333),
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    cursorColor = Orange
                ),
                textStyle = LocalTextStyle.current.copy(
                    fontFamily = FontFamily.Monospace, fontSize = 13.sp
                ),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    if (inputText.isNotBlank() && !isLoading) {
                        viewModel.send(inputText)
                        inputText = ""
                    }
                }),
                shape = RoundedCornerShape(8.dp)
            )
            Spacer(Modifier.width(8.dp))
            IconButton(
                onClick = {
                    if (inputText.isNotBlank() && !isLoading) {
                        viewModel.send(inputText)
                        inputText = ""
                    }
                },
                enabled = inputText.isNotBlank() && !isLoading,
                modifier = Modifier
                    .background(if (inputText.isNotBlank() && !isLoading) Orange else Color(0xFF333333),
                        RoundedCornerShape(8.dp))
                    .size(48.dp)
            ) {
                Icon(Icons.Default.Send, contentDescription = "Send",
                    tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun MessageBubble(msg: ChatMessage) {
    when (msg.role) {
        "user" -> UserBubble(msg.content)
        "assistant" -> AssistantBubble(msg.content, msg.isStreaming)
        "system" -> SystemBubble(msg.content)
        "tool_call" -> ToolCallChip(msg.toolName ?: "tool", msg.content)
        "tool_result" -> ToolResultBubble(msg.toolName ?: "tool", msg.content, msg.isError)
    }
}

@Composable
private fun UserBubble(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Box(
            Modifier
                .widthIn(max = 280.dp)
                .background(Color(0xFF1c1917), RoundedCornerShape(12.dp, 2.dp, 12.dp, 12.dp))
                .padding(10.dp, 8.dp)
        ) {
            Text(text, color = TextPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun AssistantBubble(text: String, isStreaming: Boolean) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Column(Modifier.widthIn(max = 300.dp)) {
            Box(
                Modifier
                    .background(Surface2, RoundedCornerShape(2.dp, 12.dp, 12.dp, 12.dp))
                    .padding(10.dp, 8.dp)
            ) {
                Text(
                    text + if (isStreaming) "▋" else "",
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 18.sp
                )
            }
        }
    }
}

@Composable
private fun SystemBubble(text: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Color(0xFF0f172a), RoundedCornerShape(8.dp))
            .padding(10.dp, 8.dp)
    ) {
        Text(text, color = Color(0xFF94a3b8), fontSize = 12.sp,
            fontFamily = FontFamily.Monospace, lineHeight = 17.sp)
    }
}

@Composable
private fun ToolCallChip(toolName: String, args: String) {
    Row(
        Modifier
            .background(Color(0xFF0c0a1a), RoundedCornerShape(6.dp))
            .padding(8.dp, 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("⚙", color = Color(0xFF818cf8), fontSize = 12.sp)
        Spacer(Modifier.width(5.dp))
        Text(toolName, color = Color(0xFF818cf8), fontSize = 11.sp,
            fontFamily = FontFamily.Monospace)
        val preview = args.take(60).replace("\n", " ")
        if (preview.isNotBlank()) {
            Spacer(Modifier.width(5.dp))
            Text(preview + if (args.length > 60) "…" else "",
                color = Color(0xFF4c4f7a), fontSize = 10.sp,
                fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun ToolResultBubble(toolName: String, result: String, isError: Boolean) {
    val accent = if (isError) Color(0xFFef4444) else Color(0xFF22c55e)
    val bg = if (isError) Color(0xFF1a0a0a) else Color(0xFF0a1a0a)
    Box(
        Modifier
            .fillMaxWidth()
            .background(bg, RoundedCornerShape(6.dp))
            .padding(8.dp, 6.dp)
    ) {
        Column {
            Text(
                "${if (isError) "✗" else "✓"} $toolName",
                color = accent, fontSize = 10.sp, fontFamily = FontFamily.Monospace
            )
            val preview = result.take(300)
            Text(
                preview + if (result.length > 300) "\n…(${result.length} chars)" else "",
                color = Color(0xFF737373),
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 16.sp
            )
        }
    }
}
