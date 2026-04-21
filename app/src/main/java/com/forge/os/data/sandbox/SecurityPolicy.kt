package com.forge.os.data.sandbox

import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SecurityPolicy @Inject constructor() {

    private val blockedShellPatterns = listOf(
        Regex("""rm\s+-rf\s+/\s*""", RegexOption.IGNORE_CASE),
        Regex("""rm\s+-rf\s+/\.\.\s*""", RegexOption.IGNORE_CASE),
        Regex("""mkfs\.""", RegexOption.IGNORE_CASE),
        Regex("""dd\s+if=/dev/zero""", RegexOption.IGNORE_CASE),
        Regex("""curl\s+""", RegexOption.IGNORE_CASE),
        Regex("""wget\s+""", RegexOption.IGNORE_CASE),
        Regex("""nc\s+""", RegexOption.IGNORE_CASE),
        Regex("""netcat\s+""", RegexOption.IGNORE_CASE),
        Regex("""ssh\s+""", RegexOption.IGNORE_CASE),
        Regex("""su\s+""", RegexOption.IGNORE_CASE),
        Regex("""sudo\s+""", RegexOption.IGNORE_CASE),
        Regex("""chroot\s+""", RegexOption.IGNORE_CASE),
        Regex("""mknod\s+""", RegexOption.IGNORE_CASE),
        Regex(""">/dev/""", RegexOption.IGNORE_CASE),
        Regex("""\|\s*sh""", RegexOption.IGNORE_CASE),
        Regex("""\|\s*bash""", RegexOption.IGNORE_CASE),
        Regex("""base64\s+-d""", RegexOption.IGNORE_CASE),
        Regex("""eval\s*\(""", RegexOption.IGNORE_CASE),
        Regex(""":\(\)\{\s*:\|:\&\s*\};:""", RegexOption.IGNORE_CASE)
    )

    private val blockedPythonImports = setOf(
        "socket", "subprocess", "urllib.request", "http.client",
        "ftplib", "smtplib", "telnetlib", "ssl", "ctypes", "mmap",
        "multiprocessing", "concurrent.futures", "asyncio",
        "os.system", "os.popen", "platform", "sysconfig"
    )

    private val blockedFileNames = setOf(
        "AndroidManifest.xml", "build.gradle", "settings.gradle",
        "gradle.properties", "local.properties"
    )

    fun validateShellCommand(command: String) {
        for (pattern in blockedShellPatterns) {
            if (pattern.containsMatchIn(command)) {
                throw SecurityException("Blocked command pattern detected in: $command")
            }
        }
    }

    fun validateWrite(file: File, size: Long) {
        if (size > 10 * 1024 * 1024) {
            throw SecurityException("File size exceeds 10MB limit")
        }
        if (file.name in blockedFileNames) {
            throw SecurityException("Cannot modify protected file: ${file.name}")
        }
    }

    fun validateDelete(file: File) {
        if (!file.exists()) throw NoSuchFileException(file)
        val parent = file.parentFile
        if (parent == null || parent.parentFile == null) {
            throw SecurityException("Cannot delete protected directory")
        }
    }

    fun sanitizePythonCode(code: String): String {
        val lines = code.lines()
        val sanitized = mutableListOf<String>()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("import ") || trimmed.startsWith("from ")) {
                val module = trimmed.split(" ", ".")[1]
                if (module in blockedPythonImports || module.startsWith("_")) {
                    sanitized.add("# BLOCKED BY SECURITY POLICY: $line")
                    continue
                }
            }
            sanitized.add(line)
        }
        return sanitized.joinToString("\n")
    }
}
