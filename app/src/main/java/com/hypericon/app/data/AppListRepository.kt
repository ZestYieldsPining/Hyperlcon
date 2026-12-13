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
 * Dual-channel application loader:
 * - Main space (userId = 0) via standard LauncherApps API.
 * - Dual space (userId = 999) via Root `pm list packages --user 999`, reusing main-space labels/icons.
 */
class AppListRepository(
    private val context: Context,
    private val shell: RootShellClient = LibsuRootShellClient(),
) {

    suspend fun loadAllApps(): DualChannelLoadResult {
        val mainApps = loadMainApps()
        val dualResult = shell.exec("pm list packages --user ${HyperIconProtocol.USER_ID_DUAL}")
        val dualChannelSucceeded = dualResult.isSuccess
        val dualPackages = if (dualChannelSucceeded) {
            parsePmListPackagesOutput(dualResult.stdout)
        } else {
            emptySet()
        }
        val mergedApps = mergeDualApps(mainApps, dualPackages)
        val dualCount = mergedApps.count { it.isDualApp }
        return DualChannelLoadResult(
            apps = mergedApps,
            dualChannelSucceeded = dualChannelSucceeded,
            dualPackageCount = dualCount,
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
                    userId = HyperIconProtocol.USER_ID_MAIN,
                    label = label,
                    isSystemApp = isSystem,
                    isDualApp = false,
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

        fun mergeDualApps(
            mainApps: List<InstalledAppInfo>,
            dualPackages: Set<String>,
        ): List<InstalledAppInfo> {
            if (dualPackages.isEmpty()) return mainApps
            val mainByPackage = mainApps.associateBy { it.packageName }
            val combined = ArrayList<InstalledAppInfo>(mainApps.size + dualPackages.size)
            combined.addAll(mainApps)

            for (pkg in dualPackages) {
                val mainEntry = mainByPackage[pkg] ?: continue
                combined.add(
                    mainEntry.copy(
                        userId = HyperIconProtocol.USER_ID_DUAL,
                        isDualApp = true,
                    ),
                )
            }

            combined.sortWith(
                compareBy<InstalledAppInfo> { it.label.lowercase() }
                    .thenBy { it.packageName }
                    .thenBy { it.userId },
            )
            return combined
        }
    }
}
