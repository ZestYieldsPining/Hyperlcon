package com.hypericon.app.root

import android.content.Context
import android.content.Intent
import com.hypericon.app.data.HyperIconProtocol
import java.io.IOException

/**
 * Dispatches in-place refresh broadcasts to com.miui.home and provides the safe fallback
 * launcher restart (icon cache cleanup + force-stop only; never touches launcher DB or pm clear).
 */
object LauncherRefreshController {

    private const val MIUI_HOME_CACHE_PREFIX = "/data/user/0/${HyperIconProtocol.MIUI_HOME_PACKAGE}/cache/"

    val DEFAULT_ICON_CACHE_PATHS: List<String> = listOf(
        "${MIUI_HOME_CACHE_PREFIX}icon_cache",
        "${MIUI_HOME_CACHE_PREFIX}image_cache",
    )

    fun sendRefreshBroadcast(
        context: Context,
        actionType: HyperIconProtocol.RefreshActionType,
        packageName: String? = null,
        userId: Int = HyperIconProtocol.USER_ID_MAIN,
        span: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
        globalEnabled: Boolean? = null,
        debugLogEnabled: Boolean? = null,
    ) {
        val intent = Intent(HyperIconProtocol.ACTION_REFRESH_ICON).apply {
            setPackage(HyperIconProtocol.MIUI_HOME_PACKAGE)
            putExtra(HyperIconProtocol.EXTRA_ACTION_TYPE, actionType.name)
            if (packageName != null) {
                putExtra(HyperIconProtocol.EXTRA_PACKAGE_NAME, packageName)
            }
            putExtra(HyperIconProtocol.EXTRA_USER_ID, userId)
            putExtra(HyperIconProtocol.EXTRA_SPAN, span.code)
            if (globalEnabled != null) {
                putExtra(HyperIconProtocol.EXTRA_GLOBAL_ENABLED, globalEnabled)
            }
            if (debugLogEnabled != null) {
                putExtra(HyperIconProtocol.EXTRA_DEBUG_LOG_ENABLED, debugLogEnabled)
            }
        }
        context.sendBroadcast(intent)
    }

    suspend fun fallbackRestartLauncher(
        shell: RootShellClient,
        iconCachePaths: List<String> = DEFAULT_ICON_CACHE_PATHS,
    ): Result<Unit> = runCatching {
        val validatedPaths = iconCachePaths.map { path ->
            require(isSafeCachePath(path)) { "Unsafe cache path rejected: $path" }
            path
        }
        val commands = buildList {
            validatedPaths.forEach { cachePath ->
                add("rm -rf ${MiuiHomeStorageSync.shellQuote(cachePath)}")
            }
            add("am force-stop ${HyperIconProtocol.MIUI_HOME_PACKAGE}")
        }
        val result = shell.exec(*commands.toTypedArray())
        if (!result.isSuccess) {
            throw IOException("Fallback launcher restart failed: ${result.stderrText}")
        }
    }

    internal fun isSafeCachePath(path: String): Boolean {
        if (!path.startsWith(MIUI_HOME_CACHE_PREFIX)) return false
        if (path.contains("..") || path.contains(';') || path.contains('\n')) return false
        val subPath = path.removePrefix(MIUI_HOME_CACHE_PREFIX)
        if (subPath.isBlank()) return false
        val lower = path.lowercase()
        if (lower.contains("databases") || lower.contains("launcher") || lower.contains("custom_icons")) {
            return false
        }
        return true
    }
}
