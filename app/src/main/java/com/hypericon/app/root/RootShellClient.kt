package com.hypericon.app.root

import com.topjohnwu.superuser.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ShellCommandResult(
    val isSuccess: Boolean,
    val exitCode: Int,
    val stdout: List<String>,
    val stderr: List<String>,
) {
    val stdoutText: String
        get() = stdout.joinToString("\n")

    val stderrText: String
        get() = stderr.joinToString("\n")
}

interface RootShellClient {
    suspend fun isRootGranted(): Boolean
    suspend fun exec(vararg commands: String): ShellCommandResult
}

/**
 * Root shell backed by libsu. Lazily configures the default shell builder on first use
 * without holding background services or timers.
 */
class LibsuRootShellClient : RootShellClient {

    override suspend fun isRootGranted(): Boolean = withContext(Dispatchers.IO) {
        ensureShellBuilderConfigured()
        runCatching { Shell.getShell().isRoot }.getOrDefault(false)
    }

    override suspend fun exec(vararg commands: String): ShellCommandResult =
        withContext(Dispatchers.IO) {
            ensureShellBuilderConfigured()
            val result = Shell.cmd(*commands).exec()
            ShellCommandResult(
                isSuccess = result.isSuccess,
                exitCode = result.code,
                stdout = result.out,
                stderr = result.err,
            )
        }

    private companion object {
        @Volatile
        private var configured = false

        private fun ensureShellBuilderConfigured() {
            if (configured) return
            synchronized(this) {
                if (configured) return
                Shell.setDefaultBuilder(
                    Shell.Builder.create()
                        .setTimeout(10),
                )
                configured = true
            }
        }
    }
}
