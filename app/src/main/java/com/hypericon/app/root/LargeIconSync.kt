package com.hypericon.app.root

import android.content.Context
import android.net.Uri
import com.hypericon.app.data.HyperIconProtocol
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

@Serializable
data class LargeIconRuntimeEntry(
    val packageName: String,
    val isPairApp: Boolean = false,
    val path: String,
    val version: Int = 1,
    val updateTime: Long = 0L,
    val localId: String = "",
    val isOfficialResource: Boolean = false,
    val uuid: String = "",
    val size: String = "2x1",
    val resourceName: String = "HyperIcon",
)

data class LargeIconApplyResult(
    val conversionSucceeded: Boolean,
    val iconLocationFlags: Int? = null,
    val detailMessage: String = "",
)

data class LargeIconEnvStatus(
    val supported: Boolean = false,
    val launcherMode: String = HyperIconProtocol.DEFAULT_LAUNCHER_MODE,
    val activeCount: Int = 0,
)

/**
 * Root + Binder bridge controller for HyperOS 4's native BigIcon (`超级图标`) pipeline:
 * writes high-res `2x1` / `1x2` / `2x2` PNGs and `runtime_largeicon.config` into
 * `/data/system/theme/large_icons/0/apps/{mode}/`, preserves any existing non-HyperIcon entries,
 * and triggers in-place desktop icon resizing via [LargeIconBridgeCli].
 */
class LargeIconSync(
    private val shell: RootShellClient = LibsuRootShellClient(),
    private val stageDir: File? = null,
) {

    suspend fun probeEnvironment(context: Context): LargeIconEnvStatus {
        val supportBundle = runCatching {
            context.contentResolver.call(
                Uri.parse("content://${HyperIconProtocol.AUTHORITY_ICON_SIZE}"),
                "supportLargeIcon",
                null,
                null,
            )
        }.getOrNull()

        val supported = supportBundle?.getBoolean("supportLargeIcon", false) ?: false
        val mode = HyperIconProtocol.sanitizeLauncherMode(supportBundle?.getString("launcherMode"))
        val activeCount = if (supported && shell.isRootGranted()) {
            val raw = readRemoteConfigRaw(mode)
            parseRuntimeConfigMap(raw).size
        } else {
            0
        }
        return LargeIconEnvStatus(
            supported = supported,
            launcherMode = mode,
            activeCount = activeCount,
        )
    }

    suspend fun applyLargeIcon(
        apkPath: String,
        mode: String,
        packageName: String,
        span: HyperIconProtocol.IconSpan,
        vaultPngFile: File,
        updatedAt: Long = System.currentTimeMillis(),
    ): Result<LargeIconApplyResult> = runCatching {
        require(HyperIconProtocol.isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        require(span != HyperIconProtocol.IconSpan.SPAN_1X1) { "1x1 icons use ThemeIconSync" }
        require(vaultPngFile.isFile) { "Vault PNG does not exist: ${vaultPngFile.absolutePath}" }
        val cleanMode = HyperIconProtocol.sanitizeLauncherMode(mode)

        val uuid = "hypericon_${packageName}_${span.code}_$updatedAt"
        val entry = LargeIconRuntimeEntry(
            packageName = packageName,
            isPairApp = false,
            path = HyperIconProtocol.largeIconAppDir(cleanMode, packageName),
            version = 1,
            updateTime = updatedAt,
            localId = uuid,
            isOfficialResource = false,
            uuid = uuid,
            size = span.code,
            resourceName = "HyperIcon",
        )

        val existingRaw = readRemoteConfigRaw(cleanMode)
        val mergedJson = mergeRuntimeConfigJson(existingRaw, entry)
        val localStage = ensureStageDir()
        val stagedConfig = File(localStage, "runtime_largeicon_${System.nanoTime()}.config").apply {
            writeText(mergedJson, Charsets.UTF_8)
        }
        val stagedTransform = File(localStage, "transform_config_${System.nanoTime()}.xml").apply {
            writeText(TRANSFORM_CONFIG_XML, Charsets.UTF_8)
        }

        try {
            val modeDirQuoted = shellQuote(HyperIconProtocol.largeIconModeDir(cleanMode))
            val appDirQuoted = shellQuote(HyperIconProtocol.largeIconAppDir(cleanMode, packageName))
            val drawableDirQuoted = shellQuote(HyperIconProtocol.largeIconDrawableDir(cleanMode, packageName, span))
            val dstPngPath = HyperIconProtocol.largeIconPngPath(cleanMode, packageName, span)
            val tmpPngQuoted = shellQuote("$dstPngPath.tmp")
            val dstPngQuoted = shellQuote(dstPngPath)
            val dstTransformPath = HyperIconProtocol.largeIconTransformConfigPath(cleanMode, packageName)
            val dstTransformQuoted = shellQuote(dstTransformPath)
            val dstConfigPath = HyperIconProtocol.largeIconConfigPath(cleanMode)
            val tmpConfigQuoted = shellQuote("$dstConfigPath.tmp")
            val dstConfigQuoted = shellQuote(dstConfigPath)
            val baseDirQuoted = shellQuote(HyperIconProtocol.LARGE_ICONS_BASE_DIR)
            val ctxQuoted = shellQuote(HyperIconProtocol.THEME_SELINUX_CONTEXT)

            val cmds = arrayOf(
                "mkdir -p $drawableDirQuoted",
                "cp ${shellQuote(vaultPngFile.absolutePath)} $tmpPngQuoted",
                "mv -f $tmpPngQuoted $dstPngQuoted",
                "cp ${shellQuote(stagedTransform.absolutePath)} $dstTransformQuoted",
                "mkdir -p $modeDirQuoted",
                "cp ${shellQuote(stagedConfig.absolutePath)} $tmpConfigQuoted",
                "mv -f $tmpConfigQuoted $dstConfigQuoted",
                "find $baseDirQuoted -type d -exec chmod 755 {} +",
                "find $appDirQuoted -type f -exec chmod 644 {} +",
                "chmod 644 $dstConfigQuoted",
                "chcon -R $ctxQuoted $baseDirQuoted",
            )
            execOrThrow(*cmds)

            val bridgeCmd =
                "CLASSPATH=${shellQuote(apkPath)} app_process /system/bin ${LargeIconBridgeCli::class.java.name} " +
                    "apply ${shellQuote(cleanMode)} ${shellQuote(packageName)} ${shellQuote(span.code)} ${shellQuote(uuid)}"
            val bridgeResult = shell.exec(bridgeCmd)
            if (!bridgeResult.isSuccess) {
                throw IOException("LargeIconBridgeCli failed (exit=${bridgeResult.exitCode}): ${bridgeResult.stderrText}")
            }
            parseBridgeOutput(bridgeResult.stdout)
        } finally {
            stagedConfig.delete()
            stagedTransform.delete()
        }
    }

    suspend fun removeLargeIconAndShrinkTo1x1(
        apkPath: String,
        mode: String,
        packageName: String,
    ): Result<Boolean> = runCatching {
        require(HyperIconProtocol.isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        val cleanMode = HyperIconProtocol.sanitizeLauncherMode(mode)

        val existingRaw = readRemoteConfigRaw(cleanMode)
        val remainingJson = removeFromRuntimeConfigJson(existingRaw, listOf(packageName))
        val appDirQuoted = shellQuote(HyperIconProtocol.largeIconAppDir(cleanMode, packageName))
        val dstConfigPath = HyperIconProtocol.largeIconConfigPath(cleanMode)
        val dstConfigQuoted = shellQuote(dstConfigPath)

        var stagedConfig: File? = null
        try {
            val cmds = buildList {
                if (remainingJson == null) {
                    add("rm -f $dstConfigQuoted")
                } else {
                    val stageFile = File(ensureStageDir(), "runtime_largeicon_${System.nanoTime()}.config").apply {
                        writeText(remainingJson, Charsets.UTF_8)
                    }
                    stagedConfig = stageFile
                    val tmpConfigQuoted = shellQuote("$dstConfigPath.tmp")
                    add("cp ${shellQuote(stageFile.absolutePath)} $tmpConfigQuoted")
                    add("mv -f $tmpConfigQuoted $dstConfigQuoted")
                    add("chmod 644 $dstConfigQuoted")
                    add("chcon ${shellQuote(HyperIconProtocol.THEME_SELINUX_CONTEXT)} $dstConfigQuoted")
                }
                add("rm -rf $appDirQuoted")
            }
            execOrThrow(*cmds.toTypedArray())

            val bridgeCmd =
                "CLASSPATH=${shellQuote(apkPath)} app_process /system/bin ${LargeIconBridgeCli::class.java.name} " +
                    "restore ${shellQuote(cleanMode)} ${shellQuote(packageName)}"
            val bridgeResult = shell.exec(bridgeCmd)
            if (!bridgeResult.isSuccess) {
                throw IOException("LargeIconBridgeCli restore failed: ${bridgeResult.stderrText}")
            }
            parseBridgeOutput(bridgeResult.stdout).conversionSucceeded
        } finally {
            stagedConfig?.delete()
        }
    }

    suspend fun applyBatchFromVault(
        apkPath: String,
        mode: String,
        largeIcons: List<Triple<String, HyperIconProtocol.IconSpan, File>>,
    ): Result<Int> = runCatching {
        var applied = 0
        for ((pkg, span, file) in largeIcons) {
            if (!HyperIconProtocol.isValidPackageName(pkg) || span == HyperIconProtocol.IconSpan.SPAN_1X1 || !file.isFile) {
                continue
            }
            val res = applyLargeIcon(apkPath, mode, pkg, span, file).getOrThrow()
            if (res.conversionSucceeded) {
                applied++
            }
        }
        applied
    }

    suspend fun removeBatchAndShrink(
        apkPath: String,
        mode: String,
        packageNames: Collection<String>,
    ): Result<Int> = runCatching {
        val cleanMode = HyperIconProtocol.sanitizeLauncherMode(mode)
        val validPkgs = packageNames.distinct().filter { HyperIconProtocol.isValidPackageName(it) }
        if (validPkgs.isEmpty()) return@runCatching 0

        val existingRaw = readRemoteConfigRaw(cleanMode)
        val remainingJson = removeFromRuntimeConfigJson(existingRaw, validPkgs)
        val dstConfigPath = HyperIconProtocol.largeIconConfigPath(cleanMode)
        val dstConfigQuoted = shellQuote(dstConfigPath)

        var stagedConfig: File? = null
        try {
            val cmds = buildList {
                if (remainingJson == null) {
                    add("rm -f $dstConfigQuoted")
                } else {
                    val stageFile = File(ensureStageDir(), "runtime_largeicon_${System.nanoTime()}.config").apply {
                        writeText(remainingJson, Charsets.UTF_8)
                    }
                    stagedConfig = stageFile
                    val tmpConfigQuoted = shellQuote("$dstConfigPath.tmp")
                    add("cp ${shellQuote(stageFile.absolutePath)} $tmpConfigQuoted")
                    add("mv -f $tmpConfigQuoted $dstConfigQuoted")
                    add("chmod 644 $dstConfigQuoted")
                    add("chcon ${shellQuote(HyperIconProtocol.THEME_SELINUX_CONTEXT)} $dstConfigQuoted")
                }
                for (pkg in validPkgs) {
                    add("rm -rf ${shellQuote(HyperIconProtocol.largeIconAppDir(cleanMode, pkg))}")
                }
            }
            execOrThrow(*cmds.toTypedArray())

            var restored = 0
            for (pkg in validPkgs) {
                val bridgeCmd =
                    "CLASSPATH=${shellQuote(apkPath)} app_process /system/bin ${LargeIconBridgeCli::class.java.name} " +
                        "restore ${shellQuote(cleanMode)} ${shellQuote(pkg)}"
                val bridgeResult = shell.exec(bridgeCmd)
                if (bridgeResult.isSuccess) {
                    restored++
                }
            }
            restored
        } finally {
            stagedConfig?.delete()
        }
    }

    private suspend fun readRemoteConfigRaw(mode: String): String? {
        val configQuoted = shellQuote(HyperIconProtocol.largeIconConfigPath(mode))
        val res = shell.exec("if [ -f $configQuoted ]; then cat $configQuoted; fi")
        if (!res.isSuccess) return null
        val text = res.stdout.joinToString("\n").trim()
        return text.ifEmpty { null }
    }

    private fun ensureStageDir(): File {
        val dir = stageDir ?: File(System.getProperty("java.io.tmpdir"), "hypericon_large_stage")
        if (!dir.exists() && !dir.mkdirs()) {
            throw IOException("Cannot create staging directory: ${dir.absolutePath}")
        }
        return dir
    }

    private suspend fun execOrThrow(vararg commands: String) {
        val result = shell.exec(*commands)
        if (!result.isSuccess) {
            throw IOException("Root command failed (exit=${result.exitCode}): ${result.stderrText}")
        }
    }

    companion object {
        const val ENABLE_SYSTEM_ICON_MASK = true
        const val TRANSFORM_CONFIG_XML =
            "<TransformConfig><Config name=\"enableIconMask\" value=\"$ENABLE_SYSTEM_ICON_MASK\" /></TransformConfig>\n"

        private val compactJson = Json {
            prettyPrint = false
            encodeDefaults = true
            ignoreUnknownKeys = true
        }

        private val mapSerializer = MapSerializer(
            String.serializer(),
            LargeIconRuntimeEntry.serializer(),
        )

        fun parseRuntimeConfigMap(raw: String?): MutableMap<String, LargeIconRuntimeEntry> {
            if (raw.isNullOrBlank()) return LinkedHashMap()
            return runCatching {
                LinkedHashMap(compactJson.decodeFromString(mapSerializer, raw))
            }.getOrDefault(LinkedHashMap())
        }

        fun mergeRuntimeConfigJson(
            existingRaw: String?,
            entry: LargeIconRuntimeEntry,
        ): String {
            val map = parseRuntimeConfigMap(existingRaw)
            map[entry.packageName] = entry
            return compactJson.encodeToString(mapSerializer, map)
        }

        fun removeFromRuntimeConfigJson(
            existingRaw: String?,
            packagesToRemove: Collection<String>,
        ): String? {
            val map = parseRuntimeConfigMap(existingRaw)
            for (pkg in packagesToRemove) {
                map.remove(pkg)
            }
            if (map.isEmpty()) return null
            return compactJson.encodeToString(mapSerializer, map)
        }

        fun parseBridgeOutput(stdout: List<String>): LargeIconApplyResult {
            var locationFlags: Int? = null
            var convertOk = false
            for (line in stdout) {
                val trimmed = line.trim()
                if (trimmed.startsWith("LOCATION=")) {
                    locationFlags = trimmed.removePrefix("LOCATION=").toIntOrNull()
                } else if (trimmed.startsWith("CONVERT_OK=")) {
                    convertOk = trimmed.removePrefix("CONVERT_OK=").equals("true", ignoreCase = true)
                }
            }
            val detail = when {
                convertOk -> "ok"
                locationFlags != null && (locationFlags and 2) != 0 -> "target_in_folder_or_hotseat"
                locationFlags != null && (locationFlags and 1) == 0 -> "no_workspace_space_or_not_found"
                else -> "conversion_returned_false"
            }
            return LargeIconApplyResult(
                conversionSucceeded = convertOk,
                iconLocationFlags = locationFlags,
                detailMessage = detail,
            )
        }

        internal fun shellQuote(value: String): String =
            "'" + value.replace("'", "'\\''") + "'"
    }
}
