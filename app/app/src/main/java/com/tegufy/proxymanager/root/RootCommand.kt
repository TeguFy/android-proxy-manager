package com.tegufy.proxymanager.root

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.*

private const val TAG = "RootCommand"

/**
 * Execute shell commands as root via `su`.
 * Requires Magisk to grant root access to this app.
 */
object RootCommand {

    data class Result(val exitCode: Int, val stdout: String, val stderr: String) {
        val success get() = exitCode == 0
    }

    suspend fun exec(vararg commands: String): Result = withContext(Dispatchers.IO) {
        try {
            val process = Runtime.getRuntime().exec("su")
            val stdin = DataOutputStream(process.outputStream)
            val stdout = BufferedReader(InputStreamReader(process.inputStream))
            val stderr = BufferedReader(InputStreamReader(process.errorStream))

            for (cmd in commands) {
                stdin.writeBytes("$cmd\n")
            }
            stdin.writeBytes("exit\n")
            stdin.flush()

            val out = stdout.readText()
            val err = stderr.readText()
            val code = process.waitFor()

            Log.d(TAG, "exec(${commands.joinToString("; ")}) → $code")
            Result(code, out.trim(), err.trim())
        } catch (e: Exception) {
            Log.e(TAG, "Root exec failed", e)
            Result(-1, "", e.message ?: "unknown error")
        }
    }

    suspend fun isRootAvailable(): Boolean {
        val result = exec("id")
        return result.success && result.stdout.contains("uid=0")
    }

    /**
     * Send command to Magisk service via named pipe.
     * Sanitizes input to prevent command injection.
     */
    suspend fun sendMagiskCommand(command: String, args: String = ""): String =
        withContext(Dispatchers.IO) {
            val pipe = "/data/local/proxy-manager/cmd.pipe"
            val responseFile = "/data/local/proxy-manager/cmd.response"

            val safeCommand = sanitize(command)
            val safeArgs = sanitize(args)
            val fullCmd = if (safeArgs.isNotEmpty()) "$safeCommand $safeArgs" else safeCommand

            // Write to pipe via printf to avoid shell interpolation issues
            val result = exec(
                "printf '%s\\n' '$fullCmd' > $pipe",
                "sleep 0.2",
                "cat $responseFile"
            )

            if (result.success) result.stdout else "ERROR: ${result.stderr}"
        }

    /** Strip characters outside safe set to prevent injection. */
    private fun sanitize(input: String): String =
        input.replace(Regex("[^a-zA-Z0-9 _\\-:./@]"), "")
}
