package com.forge.os.data.sandbox

import com.chaquo.python.PyException
import com.chaquo.python.Python
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PythonRunner @Inject constructor(
    private val python: Python
) {

    fun run(code: String, workingDir: File, timeoutSeconds: Int): String {
        Timber.d("Executing Python in ${workingDir.absolutePath}")
        return try {
            val module = python.getModule("forge_sandbox.python_runner")
            val result = module.callAttr(
                "run_python",
                code,
                workingDir.absolutePath,
                timeoutSeconds
            )
            result.toString()
        } catch (e: PyException) {
            Timber.e(e, "Python execution failed")
            "Python Error: ${e.message}"
        }
    }
}
