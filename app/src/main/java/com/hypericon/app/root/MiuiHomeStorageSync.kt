package com.hypericon.app.root

import android.content.Context
import android.os.Process
import com.hypericon.app.data.CircuitBreakerState
import com.hypericon.app.data.DexKitCacheSummary
import com.hypericon.app.data.HyperIconConfig
import com.hypericon.app.data.HyperIconJson
import com.hypericon.app.data.HyperIconProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Synchronizes custom icon PNGs and config.json directly into
 * /data/user/0/com.miui.home/files/custom_icons via KernelSU Root,
 * followed by atomic chown + chmod + restorecon -R.
 */
class MiuiHomeStorageSync(
    private val stagingDir: File,
    private val previewCacheDir: File,
    private val appUid: Int,
    private val miuiHomeUidProvider: () -> Int?,
    private val shell: RootShellClient,
) {
    constructor(
        context: Context,
        shell: RootShellClient = LibsuRootShellClient(),
    ) : this(
        stagingDir = File(context.cacheDir, "staging"),
        previewCacheDir = File(context.cacheDir, "icon_previews"),
        appUid = Process.myUid(),
        miuiHomeUidProvider = {
            try {
                context.packageManager.getApplicationInfo(HyperIconProtocol.MIUI_HOME_PACKAGE, 0).uid
            } catch (_: Throwable) {
                null
            }
        },
        shell = shell,
    )

    suspend fun isRootGranted(): Boolean = shell.isRootGranted()

    suspend fun resolveMiuiHomeUidGid(): Result<String> = runCatching {
        val pmUid = miuiHomeUidProvider()
        if (pmUid != null && pmUid > 0) {
            return@runCatching "$pmUid:$pmUid"
        }
        val probe = shell.exec(
            "stat -c '%u:%g' ${shellQuote("/data/user/0/${HyperIconProtocol.MIUI_HOME_PACKAGE}/files")}",
        )
        if (!probe.isSuccess) {
            throw IOException("Failed to resolve com.miui.home UID:GID: ${probe.stderrText}")
        }
        val uidGid = probe.stdout.firstOrNull()?.trim().orEmpty()
        if (!UID_GID_REGEX.matches(uidGid)) {
            throw IOException("Invalid UID:GID output for com.miui.home: '$uidGid'")
        }
        uidGid
    }

    suspend fun readConfig(): Result<HyperIconConfig> = runCatching {
        val result = shell.exec(
            "if [ -f ${shellQuote(HyperIconProtocol.CONFIG_PATH)} ]; then cat ${shellQuote(HyperIconProtocol.CONFIG_PATH)}; fi",
        )
        if (!result.isSuccess) {
            throw IOException("Failed to read config.json: ${result.stderrText}")
        }
        HyperIconJson.decodeConfigOrDefault(result.stdoutText)
    }

    suspend fun writeConfig(config: HyperIconConfig): Result<Unit> = runCatching {
        val uidGid = resolveMiuiHomeUidGid().getOrThrow()
        val stagedConfig = writeStagingTextFile("config", HyperIconJson.encodeConfig(config))
        try {
            val tmpTarget = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/.${HyperIconProtocol.CONFIG_FILE_NAME}.tmp"
            val commands = buildList {
                add("mkdir -p ${shellQuote(HyperIconProtocol.CUSTOM_ICONS_DIR)}")
                add("cp ${shellQuote(stagedConfig.absolutePath)} ${shellQuote(tmpTarget)}")
                add("mv -f ${shellQuote(tmpTarget)} ${shellQuote(HyperIconProtocol.CONFIG_PATH)}")
                addAll(buildPermissionRepairCommands(uidGid))
            }
            execOrThrow(*commands.toTypedArray())
        } finally {
            stagedConfig.delete()
        }
    }

    suspend fun saveIconAndConfig(
        packageName: String,
        userId: Int,
        span: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
        pngBytes: ByteArray,
        updatedConfig: HyperIconConfig,
        skipAndroidDecodeCheck: Boolean = false,
    ): Result<Unit> = runCatching {
        require(HyperIconProtocol.isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        require(userId >= 0) { "Invalid userId: $userId" }

        val validation = if (skipAndroidDecodeCheck) {
            PngValidator.validateBytes(pngBytes, expectedSpan = span)
        } else {
            PngValidator.validateWithAndroidDecoder(pngBytes, expectedSpan = span)
        }
        if (validation is PngValidationResult.Invalid) {
            throw IllegalArgumentException("PNG validation failed: ${validation.reason}")
        }

        val uidGid = resolveMiuiHomeUidGid().getOrThrow()
        val targetFileName = HyperIconProtocol.iconFileName(packageName, userId, span)
        val targetIconPath = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/$targetFileName"
        val tmpIconPath = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/.$targetFileName.tmp"
        val tmpConfigPath = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/.${HyperIconProtocol.CONFIG_FILE_NAME}.tmp"

        val stagedPng = writeStagingBytesFile(targetFileName, pngBytes)
        val stagedConfig = writeStagingTextFile("config", HyperIconJson.encodeConfig(updatedConfig))
        try {
            val commands = buildList {
                add("mkdir -p ${shellQuote(HyperIconProtocol.CUSTOM_ICONS_DIR)}")
                add("cp ${shellQuote(stagedPng.absolutePath)} ${shellQuote(tmpIconPath)}")
                add("mv -f ${shellQuote(tmpIconPath)} ${shellQuote(targetIconPath)}")
                add("cp ${shellQuote(stagedConfig.absolutePath)} ${shellQuote(tmpConfigPath)}")
                add("mv -f ${shellQuote(tmpConfigPath)} ${shellQuote(HyperIconProtocol.CONFIG_PATH)}")
                addAll(buildPermissionRepairCommands(uidGid))
            }
            execOrThrow(*commands.toTypedArray())
        } finally {
            stagedPng.delete()
            stagedConfig.delete()
        }
    }

    suspend fun deleteIconAndUpdateConfig(
        packageName: String,
        userId: Int,
        updatedConfig: HyperIconConfig,
    ): Result<Unit> = runCatching {
        require(HyperIconProtocol.isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        require(userId >= 0) { "Invalid userId: $userId" }

        val uidGid = resolveMiuiHomeUidGid().getOrThrow()
        val stagedConfig = writeStagingTextFile("config", HyperIconJson.encodeConfig(updatedConfig))
        try {
            val tmpConfigPath = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/.${HyperIconProtocol.CONFIG_FILE_NAME}.tmp"
            val commands = buildList {
                add("mkdir -p ${shellQuote(HyperIconProtocol.CUSTOM_ICONS_DIR)}")
                HyperIconProtocol.IconSpan.entries.forEach { span ->
                    val targetPath = HyperIconProtocol.iconFilePath(packageName, userId, span)
                    add("rm -f ${shellQuote(targetPath)}")
                }
                add("cp ${shellQuote(stagedConfig.absolutePath)} ${shellQuote(tmpConfigPath)}")
                add("mv -f ${shellQuote(tmpConfigPath)} ${shellQuote(HyperIconProtocol.CONFIG_PATH)}")
                addAll(buildPermissionRepairCommands(uidGid))
            }
            execOrThrow(*commands.toTypedArray())
        } finally {
            stagedConfig.delete()
        }
    }

    suspend fun listExistingIconFiles(): Result<List<String>> = runCatching {
        val dirQuoted = shellQuote(HyperIconProtocol.CUSTOM_ICONS_DIR)
        val result = shell.exec(
            "if [ -d $dirQuoted ]; then ls -1 $dirQuoted | grep '\\.png\$' || true; fi",
        )
        if (!result.isSuccess) {
            throw IOException("Failed to list custom icon files: ${result.stderrText}")
        }
        result.stdout
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.endsWith(".png") }
    }

    suspend fun deleteOrphanFilesAndSaveConfig(
        orphanFileNames: List<String>,
        updatedConfig: HyperIconConfig,
    ): Result<Int> = runCatching {
        val validatedFiles = orphanFileNames.distinct().filter { fileName ->
            HyperIconProtocol.parseIconFileName(fileName) != null
        }
        if (validatedFiles.size != orphanFileNames.distinct().size) {
            throw IllegalArgumentException("Refusing to delete invalid icon filename")
        }

        val uidGid = resolveMiuiHomeUidGid().getOrThrow()
        val stagedConfig = writeStagingTextFile("config", HyperIconJson.encodeConfig(updatedConfig))
        try {
            val tmpConfigPath = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/.${HyperIconProtocol.CONFIG_FILE_NAME}.tmp"
            val commands = buildList {
                add("mkdir -p ${shellQuote(HyperIconProtocol.CUSTOM_ICONS_DIR)}")
                validatedFiles.forEach { fileName ->
                    add("rm -f ${shellQuote("${HyperIconProtocol.CUSTOM_ICONS_DIR}/$fileName")}")
                }
                add("cp ${shellQuote(stagedConfig.absolutePath)} ${shellQuote(tmpConfigPath)}")
                add("mv -f ${shellQuote(tmpConfigPath)} ${shellQuote(HyperIconProtocol.CONFIG_PATH)}")
                addAll(buildPermissionRepairCommands(uidGid))
            }
            execOrThrow(*commands.toTypedArray())
            validatedFiles.size
        } finally {
            stagedConfig.delete()
        }
    }

    /**
     * Copies a replaced PNG into HyperIcon's own cache directory in binary-safe mode
     * so the UI can render original-vs-custom icon comparisons without IPC.
     */
    suspend fun syncIconToPreviewCache(
        packageName: String,
        userId: Int,
        span: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
    ): Result<File?> = runCatching {
        require(HyperIconProtocol.isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        require(userId >= 0) { "Invalid userId: $userId" }

        withContext(Dispatchers.IO) {
            if (!previewCacheDir.exists()) {
                previewCacheDir.mkdirs()
            }
        }
        val fileName = HyperIconProtocol.iconFileName(packageName, userId, span)
        val srcPath = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/$fileName"
        val dstFile = File(previewCacheDir, fileName)
        val srcQuoted = shellQuote(srcPath)
        val dstQuoted = shellQuote(dstFile.absolutePath)

        val result = shell.exec(
            "if [ -f $srcQuoted ]; then cp $srcQuoted $dstQuoted && chown $appUid:$appUid $dstQuoted && chmod 600 $dstQuoted && echo PRESENT; else echo MISSING; fi",
        )
        if (!result.isSuccess) {
            throw IOException("Failed to sync preview icon $fileName: ${result.stderrText}")
        }
        if (result.stdout.any { it.trim() == "PRESENT" }) dstFile else null
    }

    suspend fun readCircuitBreakerState(): Result<CircuitBreakerState> = runCatching {
        val path = shellQuote(HyperIconProtocol.CIRCUIT_BREAKER_PATH)
        val result = shell.exec("if [ -f $path ]; then cat $path; fi")
        if (!result.isSuccess) {
            throw IOException("Failed to read circuit_breaker.json: ${result.stderrText}")
        }
        HyperIconJson.decodeCircuitBreakerOrDefault(result.stdoutText)
    }

    suspend fun resetCircuitBreaker(): Result<Unit> = runCatching {
        val uidGid = resolveMiuiHomeUidGid().getOrThrow()
        val resetJson = HyperIconJson.encodeCircuitBreaker(CircuitBreakerState())
        val stagedFile = writeStagingTextFile("circuit_breaker", resetJson)
        try {
            val tmpPath = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/.${HyperIconProtocol.CIRCUIT_BREAKER_FILE_NAME}.tmp"
            val commands = buildList {
                add("mkdir -p ${shellQuote(HyperIconProtocol.CUSTOM_ICONS_DIR)}")
                add("cp ${shellQuote(stagedFile.absolutePath)} ${shellQuote(tmpPath)}")
                add("mv -f ${shellQuote(tmpPath)} ${shellQuote(HyperIconProtocol.CIRCUIT_BREAKER_PATH)}")
                addAll(buildPermissionRepairCommands(uidGid))
            }
            execOrThrow(*commands.toTypedArray())
        } finally {
            stagedFile.delete()
        }
    }

    suspend fun readDexKitCacheSummary(): Result<DexKitCacheSummary?> = runCatching {
        val path = shellQuote(HyperIconProtocol.DEXKIT_CACHE_PATH)
        val result = shell.exec("if [ -f $path ]; then cat $path; fi")
        if (!result.isSuccess) {
            throw IOException("Failed to read dexkit_cache.json: ${result.stderrText}")
        }
        HyperIconJson.decodeDexKitSummaryOrNull(result.stdoutText)
    }

    suspend fun readModuleLog(maxTailLines: Int = 200): Result<String> = runCatching {
        val safeLines = maxTailLines.coerceIn(1, 2000)
        val path = shellQuote(HyperIconProtocol.MODULE_LOG_PATH)
        val result = shell.exec("if [ -f $path ]; then tail -n $safeLines $path; fi")
        if (!result.isSuccess) {
            throw IOException("Failed to read module.log: ${result.stderrText}")
        }
        result.stdoutText
    }

    suspend fun clearModuleLog(): Result<Unit> = runCatching {
        execOrThrow("rm -f ${shellQuote(HyperIconProtocol.MODULE_LOG_PATH)}")
    }

    /**
     * Copies config.json and all custom PNGs from com.miui.home into [exportDir]
     * with ownership fixed to the app UID so they can be archived into a SAF ZIP stream.
     */
    suspend fun exportAllToStagingDir(exportDir: File): Result<Int> = runCatching {
        withContext(Dispatchers.IO) {
            if (!exportDir.exists() && !exportDir.mkdirs()) {
                throw IOException("Cannot create export staging directory: ${exportDir.absolutePath}")
            }
        }
        val srcDirQuoted = shellQuote(HyperIconProtocol.CUSTOM_ICONS_DIR)
        val dstDirQuoted = shellQuote(exportDir.absolutePath)
        val cfgQuoted = shellQuote(HyperIconProtocol.CONFIG_PATH)
        val dstCfgQuoted = shellQuote(File(exportDir, HyperIconProtocol.CONFIG_FILE_NAME).absolutePath)

        execOrThrow(
            "if [ -d $srcDirQuoted ]; then " +
                "if [ -f $cfgQuoted ]; then cp $cfgQuoted $dstCfgQuoted; fi; " +
                "for f in $srcDirQuoted/*.png; do [ -f \"\$f\" ] && cp \"\$f\" $dstDirQuoted/; done; " +
                "chown -R $appUid:$appUid $dstDirQuoted; " +
                "find $dstDirQuoted -maxdepth 1 -type f -exec chmod 600 {} +; " +
                "fi",
        )
        withContext(Dispatchers.IO) {
            exportDir.listFiles()?.count { it.isFile } ?: 0
        }
    }

    /**
     * Atomically restores validated PNGs and optional config.json from [importDir]
     * into com.miui.home's custom_icons directory and repairs ownership/permissions/SELinux.
     */
    suspend fun restoreFromStagingDir(
        importDir: File,
        hasConfig: Boolean,
        iconFileNames: List<String>,
    ): Result<Int> = runCatching {
        val validatedIcons = iconFileNames.distinct().filter { fileName ->
            HyperIconProtocol.parseIconFileName(fileName) != null
        }
        if (validatedIcons.size != iconFileNames.distinct().size) {
            throw IllegalArgumentException("Refusing to restore invalid icon filename")
        }

        val uidGid = resolveMiuiHomeUidGid().getOrThrow()
        val commands = buildList {
            add("mkdir -p ${shellQuote(HyperIconProtocol.CUSTOM_ICONS_DIR)}")
            validatedIcons.forEach { fileName ->
                val srcPath = File(importDir, fileName).absolutePath
                val tmpPath = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/.$fileName.tmp"
                val dstPath = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/$fileName"
                add("cp ${shellQuote(srcPath)} ${shellQuote(tmpPath)}")
                add("mv -f ${shellQuote(tmpPath)} ${shellQuote(dstPath)}")
            }
            if (hasConfig) {
                val srcCfg = File(importDir, HyperIconProtocol.CONFIG_FILE_NAME).absolutePath
                val tmpCfg = "${HyperIconProtocol.CUSTOM_ICONS_DIR}/.${HyperIconProtocol.CONFIG_FILE_NAME}.tmp"
                add("cp ${shellQuote(srcCfg)} ${shellQuote(tmpCfg)}")
                add("mv -f ${shellQuote(tmpCfg)} ${shellQuote(HyperIconProtocol.CONFIG_PATH)}")
            }
            addAll(buildPermissionRepairCommands(uidGid))
        }
        execOrThrow(*commands.toTypedArray())
        validatedIcons.size
    }

    fun buildPermissionRepairCommands(uidGid: String): List<String> {
        require(UID_GID_REGEX.matches(uidGid)) { "Invalid UID:GID '$uidGid'" }
        val dirQuoted = shellQuote(HyperIconProtocol.CUSTOM_ICONS_DIR)
        return listOf(
            "chown -R $uidGid $dirQuoted",
            "chmod 755 $dirQuoted",
            "find $dirQuoted -maxdepth 1 -type f -exec chmod 644 {} +",
            "restorecon -R $dirQuoted",
        )
    }

    private suspend fun execOrThrow(vararg commands: String) {
        val result = shell.exec(*commands)
        if (!result.isSuccess) {
            throw IOException("Root command failed (exit=${result.exitCode}): ${result.stderrText}")
        }
    }

    private suspend fun writeStagingTextFile(prefix: String, text: String): File =
        withContext(Dispatchers.IO) {
            if (!stagingDir.exists()) {
                stagingDir.mkdirs()
            }
            File.createTempFile("${prefix}_", ".tmp", stagingDir).apply {
                writeText(text, Charsets.UTF_8)
            }
        }

    private suspend fun writeStagingBytesFile(prefix: String, bytes: ByteArray): File =
        withContext(Dispatchers.IO) {
            if (!stagingDir.exists()) {
                stagingDir.mkdirs()
            }
            val safePrefix = prefix.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            File.createTempFile("${safePrefix}_", ".tmp", stagingDir).apply {
                writeBytes(bytes)
            }
        }

    companion object {
        private val UID_GID_REGEX = Regex("^\\d+:\\d+$")

        internal fun shellQuote(value: String): String =
            "'" + value.replace("'", "'\\''") + "'"
    }
}
