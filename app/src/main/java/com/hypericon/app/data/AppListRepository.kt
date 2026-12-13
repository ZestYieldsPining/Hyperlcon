package com.hypericon.app.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.os.Process
import com.hypericon.app.root.LibsuRootShellClient
import com.hypericon.app.root.RootShellClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Loads launchable apps via LauncherApps and annotates packages that also have a
 * HyperOS Dual App clone (userId = 999) when Root is available.
 */
class AppListRepository(
    private val context: Context,
    private val shell: RootShellClient = LibsuRootShellClient(),
) {

    suspend fun loadAllApps(queryDualSpace: Boolean = true): DualChannelLoadResult {
        val mainApps = loadMainApps()
        if (!queryDualSpace) {
            return DualChannelLoadResult(
                apps = mainApps,
                dualQuerySucceeded = false,
                dualAppCount = 0,
            )
        }

        val dualResult = shell.exec("pm list packages --user ${HyperIconProtocol.USER_ID_DUAL}")
        val dualSucceeded = dualResult.isSuccess
        val dualPackages = if (dualSucceeded) {
            parsePmListPackagesOutput(dualResult.stdout)
        } else {
            emptySet()
        }
        val annotated = annotateDualApps(mainApps, dualPackages)
        return DualChannelLoadResult(
            apps = annotated,
            dualQuerySucceeded = dualSucceeded,
            dualAppCount = annotated.count { it.hasDualApp },
        )
    }

    suspend fun loadMainApps(): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val launcherApps = context.getSystemService(LauncherApps::class.java)
            ?: return@withContext emptyList()
        val activities = launcherApps.getActivityList(null, Process.myUserHandle())
        val seenPackages = HashSet<String>(activities.size)
        val result = ArrayList<InstalledAppInfo>(activities.size)

        for (activity in activities) {
            val appInfo = activity.applicationInfo
            val pkg = appInfo.packageName
            if (!HyperIconProtocol.isValidPackageName(pkg) || !seenPackages.add(pkg)) {
                continue
            }
            val label = activity.label?.toString()?.trim().orEmpty().ifEmpty { pkg }
            val isSystem = (appInfo.flags and
                (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
            result.add(
                InstalledAppInfo(
                    packageName = pkg,
                    label = label,
                    isSystemApp = isSystem,
                    hasDualApp = false,
                    isDynamicIconApp = DynamicIconPackages.isDynamic(pkg),
                ),
            )
        }

        result.sortWith(
            compareBy<InstalledAppInfo> { it.label.lowercase() }
                .thenBy { it.packageName },
        )
        result
    }

    companion object {
        fun parsePmListPackagesOutput(lines: List<String>): Set<String> {
            val packages = LinkedHashSet<String>()
            for (line in lines) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("package:")) continue
                val pkg = trimmed.removePrefix("package:").trim()
                if (HyperIconProtocol.isValidPackageName(pkg)) {
                    packages.add(pkg)
                }
            }
            return packages
        }

        fun annotateDualApps(
            mainApps: List<InstalledAppInfo>,
            dualPackages: Set<String>,
        ): List<InstalledAppInfo> {
            if (dualPackages.isEmpty()) return mainApps
            return mainApps.map { app ->
                if (app.packageName in dualPackages) app.copy(hasDualApp = true) else app
            }
        }
    }
}
