package com.forge.os.presentation.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.forge.os.domain.security.ApiKeyProvider

/**
 * First-launch onboarding wizard. Three pages:
 *   1. Welcome — explain Forge OS in one screen
 *   2. Capabilities — show what the agent can do, what permissions it asks for
 *   3. API key — pick provider + paste key (BYOK)
 *
 * On finish, persists hasOnboarded=true + saves the API key, then calls onDone().
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnboardingScreen(
    onDone: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    var page by remember { mutableIntStateOf(0) }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Welcome to Forge OS") })
        },
        bottomBar = {
            BottomAppBar {
                Spacer(Modifier.weight(1f))
                if (page > 0) {
                    TextButton(onClick = { page-- }) { Text("Back") }
                    Spacer(Modifier.width(8.dp))
                }
                if (page < 2) {
                    Button(onClick = { page++ }) { Text("Next") }
                } else {
                    Button(
                        enabled = state.canFinish && !state.busy,
                        onClick = {
                            viewModel.finish {
                                onDone()
                            }
                        }
                    ) { Text(if (state.busy) "Saving…" else "Get Started") }
                }
                Spacer(Modifier.width(16.dp))
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Page indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                repeat(3) { i ->
                    val color = if (i == page) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant
                    Surface(
                        modifier = Modifier.padding(4.dp).size(10.dp),
                        shape = MaterialTheme.shapes.small,
                        color = color
                    ) {}
                }
            }

            when (page) {
                0 -> WelcomePage()
                1 -> CapabilitiesPage()
                2 -> ApiKeyPage(
                    provider = state.provider,
                    apiKey = state.apiKey,
                    error = state.error,
                    onProviderChange = viewModel::selectProvider,
                    onKeyChange = viewModel::updateKey
                )
            }
        }
    }
}

@Composable
private fun WelcomePage() {
    Text(
        text = "🛠 Forge OS",
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth()
    )
    Text(
        "An on-device AI agent operating system. Forge runs locally, " +
        "uses your API key, and gives an LLM agent a sandboxed workspace " +
        "to read/write files, run scripts, schedule tasks, install plugins, " +
        "and delegate work to sub-agents — all on your phone.",
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center
    )
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Privacy first", fontWeight = FontWeight.SemiBold)
            Text(
                "• Your API key is stored encrypted on this device only.\n" +
                "• Conversations & files never leave your device except to your chosen LLM provider.\n" +
                "• Tools run in a sandbox under Forge's app data directory.",
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

@Composable
private fun CapabilitiesPage() {
    Text("What Forge can do", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    val items = listOf(
        "🧠 Memory" to "Three-tier memory (working, daily, long-term) the agent recalls across sessions.",
        "📁 Files" to "Read, write, list, and delete files inside the sandboxed workspace.",
        "🐍 Code" to "Run Python (Chaquopy) and shell commands, captured with timeouts.",
        "⏰ Cron" to "Schedule recurring jobs in human language: 'every 30m', 'daily at 9am'.",
        "🧩 Plugins" to "Install Python plugins that extend the tool surface at runtime.",
        "🤖 Sub-agents" to "Spawn focused sub-agents in parallel and aggregate results.",
        "🔐 Permissions" to "Per-tool permissions you control from Settings."
    )
    items.forEach { (k, v) ->
        Card {
            Column(Modifier.padding(12.dp)) {
                Text(k, fontWeight = FontWeight.SemiBold)
                Text(v, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApiKeyPage(
    provider: ApiKeyProvider,
    apiKey: String,
    error: String?,
    onProviderChange: (ApiKeyProvider) -> Unit,
    onKeyChange: (String) -> Unit
) {
    var showKey by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }

    Text("Connect your LLM", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    Text(
        "Forge uses your API key directly — bring your own key from any supported provider. " +
        "You can change this later in Settings.",
        style = MaterialTheme.typography.bodyMedium
    )

    ExposedDropdownMenuBox(expanded = menuOpen, onExpandedChange = { menuOpen = !menuOpen }) {
        OutlinedTextField(
            value = provider.displayName,
            onValueChange = {},
            readOnly = true,
            label = { Text("Provider") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuOpen) },
            modifier = Modifier.fillMaxWidth().menuAnchor()
        )
        ExposedDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            ApiKeyProvider.entries.forEach { p ->
                DropdownMenuItem(
                    text = { Text(p.displayName) },
                    onClick = { onProviderChange(p); menuOpen = false }
                )
            }
        }
    }

    OutlinedTextField(
        value = apiKey,
        onValueChange = onKeyChange,
        label = { Text("API key") },
        placeholder = { Text("sk-…") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            TextButton(onClick = { showKey = !showKey }) {
                Text(if (showKey) "Hide" else "Show")
            }
        },
        isError = error != null,
        supportingText = error?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
        modifier = Modifier.fillMaxWidth()
    )

    Text(
        "Don't have a key? You can also point Forge at a local Ollama server in Settings — " +
        "no key required.",
        style = MaterialTheme.typography.bodySmall
    )
}
