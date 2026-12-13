package com.hypericon.app.widget

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.Settings
import com.hypericon.app.root.RootShellClient

/**
 * Checks HyperOS 4's "桌面快捷方式" (MIUIOP 10017 / OP_INSTALL_SHORTCUT) permission required by
 * `com.miui.home`'s `AddItemActivity` when calling `AppWidgetManager.requestPinAppWidget`,
 * and builds the Intent to open MIUI's App Permission Editor directly.
 */
object HyperOsPinPermissionHelper {

    const val MIUI_OP_INSTALL_SHORTCUT = 10017
    private const val ACTION_MIUI_APP_PERM_EDITOR = "miui.intent.action.APP_PERM_EDITOR"

    suspend fun checkDesktopShortcutPermission(
        context: Context,
        shell: RootShellClient?,
    ): Boolean? {
        checkViaAppOpsReflection(context)?.let { return it }

        if (shell != null && shell.isRootGranted()) {
            val result = shell.exec("appops get ${context.packageName} $MIUI_OP_INSTALL_SHORTCUT")
            if (result.isSuccess) {
                parseAppOpsOutput(result.stdout)?.let { return it }
            }
            val fullResult = shell.exec("appops get ${context.packageName}")
            if (fullResult.isSuccess) {
                parseAppOpsOutput(fullResult.stdout)?.let { return it }
            }
        }
        return null
    }

    internal fun parseAppOpsOutput(lines: List<String>): Boolean? {
        val opMarker = "MIUIOP($MIUI_OP_INSTALL_SHORTCUT):"
        for (line in lines) {
            val trimmed = line.trim()
            if (!trimmed.contains(opMarker)) continue
            val valuePart = trimmed.substringAfter(opMarker).trim()
            val mode = valuePart.substringBefore(';').substringBefore(' ').lowercase()
            return when (mode) {
                "allow", "foreground" -> true
                "ignore", "deny", "errored", "default" -> false
                else -> null
            }
        }
        return null
    }

    fun createOpenPermissionSettingsIntent(context: Context): Intent {
        val miuiIntent = Intent(ACTION_MIUI_APP_PERM_EDITOR).apply {
            putExtra("extra_pkgname", context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val resolved = runCatching {
            context.packageManager.resolveActivity(miuiIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrNull()
        if (resolved != null) {
            return miuiIntent
        }

        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun checkViaAppOpsReflection(context: Context): Boolean? =
        runCatching {
            val appOps = context.getSystemService(AppOpsManager::class.java) ?: return@runCatching null
            val method = AppOpsManager::class.java.getMethod(
                "checkOpNoThrow",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java,
            )
            val mode = method.invoke(
                appOps,
                MIUI_OP_INSTALL_SHORTCUT,
                Process.myUid(),
                context.packageName,
            ) as? Int ?: return@runCatching null
            when (mode) {
                AppOpsManager.MODE_ALLOWED -> true
                AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED, AppOpsManager.MODE_DEFAULT -> false
                else -> null
            }
        }.getOrNull()
}
