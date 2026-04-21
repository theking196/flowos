package com.forge.os.presentation.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.forge.os.data.sandbox.SandboxManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class WorkspaceViewModel @Inject constructor(
    private val sandboxManager: SandboxManager
) : ViewModel() {

    private val _files = MutableStateFlow<List<WorkspaceFileItem>>(emptyList())
    val files: StateFlow<List<WorkspaceFileItem>> = _files.asStateFlow()

    private val _workspaceInfo = MutableStateFlow(WorkspaceInfo())
    val workspaceInfo: StateFlow<WorkspaceInfo> = _workspaceInfo.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val info = sandboxManager.getWorkspaceInfo()
            _workspaceInfo.value = WorkspaceInfo(
                totalFiles = info.totalFiles,
                totalDirs = info.totalDirs,
                totalSize = info.totalSize,
                maxSize = info.maxSize,
                usagePercent = info.usagePercent
            )

            val fileList = sandboxManager.listFiles(".").getOrDefault(emptyList())
            _files.value = fileList.map { 
                WorkspaceFileItem(
                    name = it.name,
                    path = it.path,
                    isDirectory = it.isDirectory,
                    size = it.size
                )
            }
        }
    }
}
