package com.forge.os.presentation.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    onNavigateBack: () -> Unit,
    viewModel: WorkspaceViewModel = hiltViewModel()
) {
    val files by viewModel.files.collectAsState()
    val workspaceInfo by viewModel.workspaceInfo.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Workspace") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Default.ArrowBack, "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(Icons.Default.Refresh, "Refresh")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Workspace stats card
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Storage",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { workspaceInfo.usagePercent / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${workspaceInfo.totalSize / 1024}KB / ${workspaceInfo.maxSize / 1024 / 1024}MB (${"%.1f".format(workspaceInfo.usagePercent)}%)",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "${workspaceInfo.totalFiles} files, ${workspaceInfo.totalDirs} directories",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            // File list
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp)
            ) {
                items(files) { file ->
                    FileListItem(file = file)
                }
            }
        }
    }
}

@Composable
fun FileListItem(file: WorkspaceFileItem) {
    ListItem(
        headlineContent = { Text(file.name) },
        supportingContent = {
            Text(
                if (file.isDirectory) "Directory" else "${file.size} bytes",
                style = MaterialTheme.typography.bodySmall
            )
        },
        leadingContent = {
            Icon(
                imageVector = if (file.isDirectory) Icons.Default.Folder else Icons.Default.InsertDriveFile,
                contentDescription = null,
                tint = if (file.isDirectory) 
                    MaterialTheme.colorScheme.primary 
                else 
                    MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    )
}

// Placeholder data classes
data class WorkspaceFileItem(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long = 0
)

data class WorkspaceInfo(
    val totalFiles: Int = 0,
    val totalDirs: Int = 0,
    val totalSize: Long = 0,
    val maxSize: Long = 500 * 1024 * 1024,
    val usagePercent: Float = 0f
)
