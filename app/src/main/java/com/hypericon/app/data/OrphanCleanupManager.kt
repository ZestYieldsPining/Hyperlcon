package com.hypericon.app.data

import com.hypericon.app.root.ThemeIconSync
import java.io.File

data class OrphanCleanupPlan(
    val orphanPackages: Set<String>,
    val orphanVaultFiles: List<File>,
    val orphanWidgetIds: Set<String> = emptySet(),
    val skippedReason: String? = null,
) {
    val hasOrphans: Boolean
        get() = orphanPackages.isNotEmpty() || orphanVaultFiles.isNotEmpty() || orphanWidgetIds.isNotEmpty()
}

data class OrphanCleanupReport(
    val removedConfigEntries: Int,
    val removedVaultFiles: Int,
    val removedActiveIcons: Int,
    val removedWidgetBindings: Int = 0,
    val skippedReason: String? = null,
)

/**
 * Cold-start lazy orphan cleanup: compares installed packages against the local Vault
 * and removes uninstalled app artifacts from Vault, stale widget bindings, and
 * `/data/system/theme_magic/customized_icons`. Performs ZERO Root calls when no orphans exist.
 */
object OrphanCleanupManager {

    fun computePlan(
        apps: List<InstalledAppInfo>,
        config: HyperIconConfig,
        vaultFiles: List<File>,
        activeWidgetIds: Set<Int>? = null,
    ): OrphanCleanupPlan {
        if (apps.isEmpty()) {
            return OrphanCleanupPlan(
                orphanPackages = emptySet(),
                orphanVaultFiles = emptyList(),
                orphanWidgetIds = emptySet(),
                skippedReason = "app_list_empty",
            )
        }

        val installedPackages = apps.mapTo(HashSet(apps.size)) { it.packageName }
        val orphanPackages = LinkedHashSet<String>()

        for (pkg in config.icons.keys) {
            if (HyperIconProtocol.isValidPackageName(pkg) && pkg !in installedPackages) {
                orphanPackages.add(pkg)
            }
        }

        val orphanFiles = ArrayList<File>()
        for (file in vaultFiles) {
            val parsed = HyperIconProtocol.parseVaultIconFileName(file.name) ?: continue
            if (parsed.packageName !in installedPackages) {
                orphanFiles.add(file)
                orphanPackages.add(parsed.packageName)
            }
        }

        val orphanWidgets = LinkedHashSet<String>()
        for ((widgetKey, binding) in config.widgets) {
            val widgetId = widgetKey.toIntOrNull()
            val uninstalledTarget = binding.packageName !in installedPackages
            val deletedOnLauncher = activeWidgetIds != null && (widgetId == null || widgetId !in activeWidgetIds)
            if (uninstalledTarget || deletedOnLauncher) {
                orphanWidgets.add(widgetKey)
            }
        }

        return OrphanCleanupPlan(
            orphanPackages = orphanPackages,
            orphanVaultFiles = orphanFiles,
            orphanWidgetIds = orphanWidgets,
        )
    }

    suspend fun cleanupIfNeeded(
        apps: List<InstalledAppInfo>,
        vaultStore: IconVaultStore,
        themeIconSync: ThemeIconSync?,
        activeWidgetIds: Set<Int>? = null,
    ): Result<OrphanCleanupReport> = runCatching {
        val config = vaultStore.readConfig()
        val vaultFiles = vaultStore.listVaultIconFiles()
        val plan = computePlan(apps, config, vaultFiles, activeWidgetIds)
        if (plan.skippedReason != null || !plan.hasOrphans) {
            return@runCatching OrphanCleanupReport(
                removedConfigEntries = 0,
                removedVaultFiles = 0,
                removedActiveIcons = 0,
                removedWidgetBindings = 0,
                skippedReason = plan.skippedReason,
            )
        }

        var deletedVaultCount = 0
        for (file in plan.orphanVaultFiles) {
            if (file.delete()) {
                deletedVaultCount++
            }
        }

        val removedKeysCount = plan.orphanPackages.count { it in config.icons }
        val removedWidgetsCount = plan.orphanWidgetIds.count { it in config.widgets }
        if (removedKeysCount > 0 || removedWidgetsCount > 0) {
            val updatedConfig = config.copy(
                icons = config.icons - plan.orphanPackages,
                widgets = config.widgets - plan.orphanWidgetIds,
            )
            vaultStore.writeConfig(updatedConfig)
        }

        val removedActive = if (themeIconSync != null && plan.orphanPackages.isNotEmpty()) {
            themeIconSync.removeIcons(plan.orphanPackages).getOrDefault(0)
        } else {
            0
        }

        OrphanCleanupReport(
            removedConfigEntries = removedKeysCount,
            removedVaultFiles = deletedVaultCount,
            removedActiveIcons = removedActive,
            removedWidgetBindings = removedWidgetsCount,
        )
    }
}
