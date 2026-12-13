package com.hypericon.app.root

import com.hypericon.app.data.HyperIconProtocol
import java.io.IOException

/**
 * Triggers HyperOS 4 launcher icon reload via the verified native theme-changed broadcast,
 * plus an emergency force-stop fallback (never invokes pm clear or touches launcher*.db).
 */
object LauncherRefreshController {

    suspend fun triggerThemeReload(shell: RootShellClient): Result<Unit> = runCatching {
        val cmd = "am broadcast -a ${HyperIconProtocol.ACTION_THEME_CHANGED} -p ${HyperIconProtocol.MIUI_HOME_PACKAGE}"
        val result = shell.exec(cmd)
        if (!result.isSuccess) {
            throw IOException("Theme reload broadcast failed: ${result.stderrText}")
        }
    }

    suspend fun fallbackForceStopLauncher(shell: RootShellClient): Result<Unit> = runCatching {
        val result = shell.exec("am force-stop ${HyperIconProtocol.MIUI_HOME_PACKAGE}")
        if (!result.isSuccess) {
            throw IOException("Force-stop com.miui.home failed: ${result.stderrText}")
        }
    }
}
