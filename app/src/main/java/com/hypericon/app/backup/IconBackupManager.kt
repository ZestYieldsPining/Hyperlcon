package com.hypericon.app.backup

import com.hypericon.app.data.HyperIconConfig
import com.hypericon.app.data.HyperIconJson
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.data.IconVaultStore
import com.hypericon.app.root.PngValidationResult
import com.hypericon.app.root.PngValidator
import com.hypericon.app.root.ThemeIconSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object ZipBackupCodec {

    const val MAX_CONFIG_BYTES = 1 * 1024 * 1024 // 1 MiB
    const val MAX_TOTAL_UNCOMPRESSED_BYTES = 128L * 1024L * 1024L // 128 MiB
    const val MAX_ENTRY_COUNT = 1000

    data class ZipUnpackResult(
        val config: HyperIconConfig?,
        val iconFileNames: List<String>,
        val skippedEntries: Int,
    )

    fun packDirectoryToZip(sourceDir: File, outputStream: OutputStream): Int {
        val candidates = sourceDir.listFiles()
            ?.filter { file ->
                file.isFile && (
                    file.name == HyperIconProtocol.CONFIG_FILE_NAME ||
                        HyperIconProtocol.parseVaultIconFileName(file.name) != null
                    )
            }
            ?.sortedBy { it.name }
            .orEmpty()

        var packedCount = 0
        ZipOutputStream(outputStream.buffered()).use { zos ->
            for (file in candidates) {
                val entry = ZipEntry(file.name).apply {
                    time = file.lastModified()
                }
                zos.putNextEntry(entry)
                file.inputStream().use { input ->
                    input.copyTo(zos)
                }
                zos.closeEntry()
                packedCount++
            }
        }
        return packedCount
    }

    fun unpackZipToDirectory(inputStream: InputStream, targetDir: File): ZipUnpackResult {
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw IOException("Cannot create unpack directory: ${targetDir.absolutePath}")
        }

        var normalizedConfig: HyperIconConfig? = null
        val iconFileNames = LinkedHashSet<String>()
        var skippedEntries = 0
        var entryCount = 0
        var totalBytesRead = 0L

        ZipInputStream(inputStream.buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ENTRY_COUNT) {
                    throw IllegalArgumentException("Backup ZIP exceeds maximum entry limit ($MAX_ENTRY_COUNT)")
                }

                try {
                    val name = entry.name
                    if (entry.isDirectory || isUnsafeEntryName(name)) {
                        skippedEntries++
                        continue
                    }

                    if (name == HyperIconProtocol.CONFIG_FILE_NAME) {
                        val bytes = readBoundedEntry(zis, MAX_CONFIG_BYTES, totalBytesRead)
                        if (bytes == null) {
                            skippedEntries++
                            continue
                        }
                        totalBytesRead += bytes.size
                        val raw = String(bytes, StandardCharsets.UTF_8)
                        val parsedConfig = runCatching {
                            HyperIconJson.json.decodeFromString(HyperIconConfig.serializer(), raw)
                        }.getOrNull()
                        if (parsedConfig == null) {
                            skippedEntries++
                            continue
                        }
                        normalizedConfig = HyperIconJson.normalizeConfig(parsedConfig)
                        File(targetDir, HyperIconProtocol.CONFIG_FILE_NAME)
                            .writeText(HyperIconJson.encodeConfig(normalizedConfig), Charsets.UTF_8)
                    } else {
                        val parsedName = HyperIconProtocol.parseVaultIconFileName(name)
                        if (parsedName == null) {
                            skippedEntries++
                            continue
                        }
                        val bytes = readBoundedEntry(zis, PngValidator.MAX_PNG_BYTES, totalBytesRead)
                        if (bytes == null) {
                            skippedEntries++
                            continue
                        }
                        totalBytesRead += bytes.size
                        val validation = PngValidator.validateBytes(bytes, expectedSpan = parsedName.span)
                        if (validation is PngValidationResult.Invalid) {
                            skippedEntries++
                            continue
                        }
                        val normalizedName = HyperIconProtocol.vaultIconFileName(
                            parsedName.packageName,
                            parsedName.span,
                        )
                        val outFile = File(targetDir, normalizedName)
                        // If a legacy backup contains both userId=0 and userId=999, keep main user (0) over dual (999)
                        if (parsedName.legacyUserId == HyperIconProtocol.USER_ID_DUAL && outFile.exists()) {
                            continue
                        }
                        outFile.writeBytes(bytes)
                        iconFileNames.add(normalizedName)
                    }
                } finally {
                    zis.closeEntry()
                }
            }
        }

        return ZipUnpackResult(
            config = normalizedConfig,
            iconFileNames = iconFileNames.toList(),
            skippedEntries = skippedEntries,
        )
    }

    private fun isUnsafeEntryName(name: String): Boolean {
        if (name.isBlank()) return true
        return name.contains('/') || name.contains('\\') || name.contains("..")
    }

    private fun readBoundedEntry(
        zis: ZipInputStream,
        maxEntryBytes: Int,
        totalBytesSoFar: Long,
    ): ByteArray? {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var entryBytes = 0
        while (true) {
            val read = zis.read(buffer)
            if (read <= 0) break
            if (totalBytesSoFar + entryBytes + read > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                throw IllegalArgumentException(
                    "Backup ZIP exceeds total uncompressed size limit ($MAX_TOTAL_UNCOMPRESSED_BYTES bytes)",
                )
            }
            entryBytes += read
            if (entryBytes > maxEntryBytes) {
                return null
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}

class IconBackupManager(
    private val cacheDir: File,
    private val vaultStore: IconVaultStore,
    private val themeIconSync: ThemeIconSync,
) {
    data class BackupExportReport(
        val exportedFileCount: Int,
    )

    data class BackupImportReport(
        val restoredConfig: Boolean,
        val restoredIconCount: Int,
        val syncedToThemeDir: Int,
        val skippedEntries: Int,
    )

    suspend fun exportBackupToStream(outputStream: OutputStream): Result<BackupExportReport> =
        runCatching {
            val packed = withContext(Dispatchers.IO) {
                if (!vaultStore.vaultDir.exists()) {
                    vaultStore.vaultDir.mkdirs()
                }
                ZipBackupCodec.packDirectoryToZip(vaultStore.vaultDir, outputStream)
            }
            BackupExportReport(exportedFileCount = packed)
        }

    suspend fun importBackupFromStream(inputStream: InputStream): Result<BackupImportReport> =
        runCatching {
            val tempDir = createTempDirectory("backup_import_")
            try {
                val unpacked = withContext(Dispatchers.IO) {
                    ZipBackupCodec.unpackZipToDirectory(inputStream, tempDir)
                }
                if (unpacked.config == null && unpacked.iconFileNames.isEmpty()) {
                    throw IllegalArgumentException("备份包内未找到有效的 config.json 或自定义图标 PNG")
                }

                withContext(Dispatchers.IO) {
                    if (!vaultStore.vaultDir.exists()) {
                        vaultStore.vaultDir.mkdirs()
                    }
                    for (fileName in unpacked.iconFileNames) {
                        val src = File(tempDir, fileName)
                        val dst = File(vaultStore.vaultDir, fileName)
                        src.copyTo(dst, overwrite = true)
                    }
                }

                val existingConfig = vaultStore.readConfig()
                val baseConfig = unpacked.config ?: existingConfig
                // Preserve this device's live AppWidget bindings; never import foreign widgetIds.
                val availableSpansMap = vaultStore.listAllAvailableSpans()
                val refreshedIcons = baseConfig.icons.mapValues { (pkg, entry) ->
                    val diskSpans = availableSpansMap[pkg].orEmpty().map { it.code }
                    val mergedSpans = (entry.availableSpans + diskSpans)
                        .mapNotNull { HyperIconProtocol.IconSpan.fromCodeOrNull(it) }
                        .distinct()
                        .sortedBy { it.ordinal }
                        .map { it.code }
                    entry.copy(availableSpans = mergedSpans)
                }
                val effectiveConfig = HyperIconJson.normalizeConfig(
                    baseConfig.copy(
                        icons = refreshedIcons,
                        widgets = existingConfig.widgets,
                    ),
                )
                if (unpacked.config != null || effectiveConfig != existingConfig) {
                    vaultStore.writeConfig(effectiveConfig)
                }

                val syncedCount = if (effectiveConfig.globalEnabled && themeIconSync.isRootGranted()) {
                    val active1x1Files = vaultStore.resolveActive1x1ThemeFiles(effectiveConfig)
                    themeIconSync.applyAllFromVault(active1x1Files).getOrThrow()
                } else {
                    0
                }

                BackupImportReport(
                    restoredConfig = unpacked.config != null,
                    restoredIconCount = unpacked.iconFileNames.size,
                    syncedToThemeDir = syncedCount,
                    skippedEntries = unpacked.skippedEntries,
                )
            } finally {
                tempDir.deleteRecursively()
            }
        }

    private suspend fun createTempDirectory(prefix: String): File = withContext(Dispatchers.IO) {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        File(cacheDir, "${prefix}${System.nanoTime()}").apply {
            if (!mkdirs()) {
                throw IOException("Cannot create temp directory: $absolutePath")
            }
        }
    }
}
