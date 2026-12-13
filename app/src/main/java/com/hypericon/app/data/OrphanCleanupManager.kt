package com.hypericon.app.data

import com.hypericon.app.root.MiuiHomeStorageSync

data class OrphanCleanupPlan(
    val orphanConfigKeys: Set<String>,
    val orphanFileNames: List<String>,
    val skippedReason: String? = null,
) {
    val hasOrphans: Boolean
        get() = orphanConfigKeys.isNotEmpty() || orphanFileNames.isNotEmpty()
}

data class OrphanCleanupReport(
    val removedConfigEntries: Int,
    val removedFiles: Int,
    val skippedReason: String? = null,
)

/**
 * Cold-start lazy orphan cleanup: compares installed apps against config.json and PNGs in
 * com.miui.home's custom_icons directory, performing Root writes ONLY when orphans exist.
 */
object OrphanCleanupManager {

    fun computePlan(
        loadResult: DualChannelLoadResult,
        config: HyperIconConfig,
        existingPngFiles: List<String>,
    ): OrphanCleanupPlan {
        if (loadResult.apps.none { !it.isDualApp }) {
            return OrphanCleanupPlan(
                orphanConfigKeys = emptySet(),
                orphanFileNames = emptyList(),
                skippedReason = "main_app_list_empty",
            )
        }

        val installedKeys = loadResult.apps.mapTo(HashSet(loadResult.apps.size)) { it.key }
        val orphanKeys = LinkedHashSet<String>()

        for (key in config.icons.keys) {
            val (_, userId) = HyperIconProtocol.parseIconKey(key) ?: continue
            if (userId == HyperIconProtocol.USER_ID_DUAL && !loadResult.dualChannelSucceeded) {
                continue
            }
            if (key !in installedKeys) {
                orphanKeys.add(key)
            }
        }

        val orphanFiles = ArrayList<String>()
        for (fileName in existingPngFiles) {
            val parsed = HyperIconProtocol.parseIconFileName(fileName) ?: continue
            if (parsed.userId == HyperIconProtocol.USER_ID_DUAL && !loadResult.dualChannelSucceeded) {
                continue
            }
            val key = HyperIconProtocol.iconKey(parsed.packageName, parsed.userId)
            if (key !in installedKeys) {
                orphanFiles.add(fileName)
            }
        }

        return OrphanCleanupPlan(
            orphanConfigKeys = orphanKeys,
            orphanFileNames = orphanFiles,
        )
    }

    suspend fun cleanupIfNeeded(
        loadResult: DualChannelLoadResult,
        storageSync: MiuiHomeStorageSync,
    ): Result<OrphanCleanupReport> = runCatching {
        val config = storageSync.readConfig().getOrThrow()
        val existingFiles = storageSync.listExistingIconFiles().getOrThrow()
        val plan = computePlan(loadResult, config, existingFiles)
        if (plan.skippedReason != null || !plan.hasOrphans) {
            return@runCatching OrphanCleanupReport(
                removedConfigEntries = 0,
                removedFiles = 0,
                skippedReason = plan.skippedReason,
            )
        }

        val updatedConfig = config.copy(
            icons = config.icons - plan.orphanConfigKeys,
        )
        val deletedFiles = storageSync.deleteOrphanFilesAndSaveConfig(
            orphanFileNames = plan.orphanFileNames,
            updatedConfig = updatedConfig,
        ).getOrThrow()

        OrphanCleanupReport(
            removedConfigEntries = plan.orphanConfigKeys.size,
            removedFiles = deletedFiles,
        )
    }
}
