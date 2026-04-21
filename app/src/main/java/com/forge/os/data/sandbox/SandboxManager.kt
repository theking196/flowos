package com.forge.os.data.sandbox

import android.content.Context
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SandboxManager @Inject constructor(
    private val context: Context,
    private val securityPolicy: SecurityPolicy,
    private val shellExecutor: ShellExecutor,
    private val pythonRunner: PythonRunner
) {
    private val workspaceDir: File = File(context.filesDir, "workspace")
    private val maxFileSize = 10 * 1024 * 1024L
    private val maxWorkspaceSize = 500 * 1024 * 1024L

    init {
        workspaceDir.mkdirs()
        listOf("projects", "memory", "cron", "plugins", "skills", "heartbeat", "agents", "system")
            .forEach { File(workspaceDir, it).mkdirs() }
        Timber.i("Sandbox initialized at: ${workspaceDir.absolutePath}")
    }

    fun getWorkspacePath(): String = workspaceDir.absolutePath

    fun readFile(path: String): Result<String> = runCatching {
        val file = resolvePath(path)
        if (!file.exists()) throw NoSuchFileException(file, reason = "File not found")
        if (file.length() > maxFileSize) throw SecurityException("File exceeds 10MB limit")
        file.readText(Charsets.UTF_8)
    }

    fun writeFile(path: String, content: String): Result<String> = runCatching {
        val file = resolvePath(path)
        securityPolicy.validateWrite(file, content.length.toLong())
        val currentSize = calculateWorkspaceSize()
        val newSize = currentSize + content.toByteArray(Charsets.UTF_8).size
        if (newSize > maxWorkspaceSize) {
            throw SecurityException("Workspace quota exceeded (500MB)")
        }
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
        "Wrote ${content.length} characters to $path"
    }

    fun listFiles(path: String = "."): Result<List<FileInfo>> = runCatching {
        val dir = resolvePath(path)
        if (!dir.isDirectory) throw IllegalArgumentException("Not a directory: $path")
        dir.listFiles()?.map { file ->
            FileInfo(
                name = file.name,
                path = file.toRelativeString(workspaceDir),
                isDirectory = file.isDirectory,
                size = if (file.isFile) file.length() else 0L,
                lastModified = file.lastModified()
            )
        }?.sortedWith(compareBy({ !it.isDirectory }, { it.name })) ?: emptyList()
    }

    fun deleteFile(path: String): Result<String> = runCatching {
        val file = resolvePath(path)
        securityPolicy.validateDelete(file)
        if (file.isDirectory && file.listFiles()?.isNotEmpty() == true) {
            throw IllegalArgumentException("Directory not empty: $path")
        }
        file.delete()
        "Deleted $path"
    }

    fun executeShell(command: String, timeoutSeconds: Int = 30): Result<String> = runCatching {
        securityPolicy.validateShellCommand(command)
        shellExecutor.execute(command, workspaceDir, timeoutSeconds.coerceAtMost(60))
    }

    fun executePython(code: String, timeoutSeconds: Int = 30): Result<String> = runCatching {
        pythonRunner.run(code, workspaceDir, timeoutSeconds.coerceAtMost(60))
    }

    fun getWorkspaceInfo(): WorkspaceInfo {
        val allFiles = workspaceDir.walkTopDown().filter { it.isFile }
        val totalSize = allFiles.sumOf { it.length() }
        val fileCount = allFiles.count()
        val dirCount = workspaceDir.walkTopDown().filter { it.isDirectory }.count() - 1
        return WorkspaceInfo(
            totalFiles = fileCount,
            totalDirs = dirCount,
            totalSize = totalSize,
            maxSize = maxWorkspaceSize,
            usagePercent = if (maxWorkspaceSize > 0) (totalSize * 100.0 / maxWorkspaceSize).toFloat() else 0f
        )
    }

    private fun resolvePath(path: String): File {
        val normalized = File(path).normalize()
        val resolved = File(workspaceDir, normalized.path).canonicalFile
        if (!resolved.absolutePath.startsWith(workspaceDir.canonicalFile.absolutePath)) {
            throw SecurityException("Path escapes workspace: $path")
        }
        return resolved
    }

    private fun calculateWorkspaceSize(): Long {
        return workspaceDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    data class FileInfo(
        val name: String,
        val path: String,
        val isDirectory: Boolean,
        val size: Long,
        val lastModified: Long
    )

    data class WorkspaceInfo(
        val totalFiles: Int,
        val totalDirs: Int,
        val totalSize: Long,
        val maxSize: Long,
        val usagePercent: Float
    )
}
