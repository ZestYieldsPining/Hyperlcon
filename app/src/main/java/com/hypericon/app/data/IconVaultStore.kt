package com.hypericon.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local persistent vault inside HyperIcon's private filesDir (`files/hypericon_vault/`).
 * Stores config.json and all user-cropped PNGs (1x1, 2x1, 1x2, 2x2) so icons survive
 * Xiaomi theme switches and power both Route A 1x1 overrides and Route W Huaron Grid widgets.
 */
class IconVaultStore(val vaultDir: File) {

    constructor(context: Context) : this(File(context.filesDir, HyperIconProtocol.VAULT_DIR_NAME))

    private val configLock = Any()

    private val configFile: File
        get() = File(vaultDir, HyperIconProtocol.CONFIG_FILE_NAME)

    private val logFile: File
        get() = File(vaultDir, HyperIconProtocol.DIAGNOSTIC_LOG_FILE_NAME)

    fun readConfigSync(): HyperIconConfig = synchronized(configLock) {
        if (!configFile.exists()) return@synchronized HyperIconConfig()
        val raw = runCatching { configFile.readText(Charsets.UTF_8) }.getOrNull()
        HyperIconJson.decodeConfigOrDefault(raw)
    }

    fun writeConfigSync(config: HyperIconConfig) = synchronized(configLock) {
        ensureDir()
        val normalized = HyperIconJson.normalizeConfig(config)
        val tmpFile = File(vaultDir, ".${HyperIconProtocol.CONFIG_FILE_NAME}.tmp")
        tmpFile.writeText(HyperIconJson.encodeConfig(normalized), Charsets.UTF_8)
        if (!tmpFile.renameTo(configFile)) {
            tmpFile.copyTo(configFile, overwrite = true)
            tmpFile.delete()
        }
    }

    suspend fun readConfig(): HyperIconConfig = withContext(Dispatchers.IO) {
        readConfigSync()
    }

    suspend fun writeConfig(config: HyperIconConfig) = withContext(Dispatchers.IO) {
        writeConfigSync(config)
    }

    suspend fun saveVaultIcon(
        packageName: String,
        span: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
        pngBytes: ByteArray,
    ): File = withContext(Dispatchers.IO) {
        ensureDir()
        val targetFile = File(vaultDir, HyperIconProtocol.vaultIconFileName(packageName, span))
        val tmpFile = File(vaultDir, ".${targetFile.name}.tmp")
        tmpFile.writeBytes(pngBytes)
        if (!tmpFile.renameTo(targetFile)) {
            tmpFile.copyTo(targetFile, overwrite = true)
            tmpFile.delete()
        }
        targetFile
    }

    fun getVaultIconFile(
        packageName: String,
        span: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
    ): File? {
        if (!HyperIconProtocol.isValidPackageName(packageName)) return null
        val file = File(vaultDir, HyperIconProtocol.vaultIconFileName(packageName, span))
        return file.takeIf { it.isFile }
    }

    /**
     * Resolves the best vault PNG for a given [targetSpan], falling back to [fallbackSpan],
     * then `1x1`, then any available span for [packageName].
     */
    fun resolveBestVaultFileForSpan(
        packageName: String,
        targetSpan: HyperIconProtocol.IconSpan,
        fallbackSpan: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
    ): File? {
        if (!HyperIconProtocol.isValidPackageName(packageName)) return null
        getVaultIconFile(packageName, targetSpan)?.let { return it }
        if (fallbackSpan != targetSpan) {
            getVaultIconFile(packageName, fallbackSpan)?.let { return it }
        }
        if (targetSpan != HyperIconProtocol.IconSpan.SPAN_1X1 &&
            fallbackSpan != HyperIconProtocol.IconSpan.SPAN_1X1
        ) {
            getVaultIconFile(packageName, HyperIconProtocol.IconSpan.SPAN_1X1)?.let { return it }
        }
        for (span in HyperIconProtocol.IconSpan.entries) {
            getVaultIconFile(packageName, span)?.let { return it }
        }
        return null
    }

    fun listAvailableSpans(packageName: String): List<HyperIconProtocol.IconSpan> {
        if (!HyperIconProtocol.isValidPackageName(packageName)) return emptyList()
        return HyperIconProtocol.IconSpan.entries.filter { getVaultIconFile(packageName, it) != null }
    }

    suspend fun listAllAvailableSpans(): Map<String, Set<HyperIconProtocol.IconSpan>> =
        withContext(Dispatchers.IO) {
            if (!vaultDir.isDirectory) return@withContext emptyMap()
            val result = LinkedHashMap<String, LinkedHashSet<HyperIconProtocol.IconSpan>>()
            vaultDir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                val parsed = HyperIconProtocol.parseVaultIconFileName(file.name) ?: return@forEach
                result.getOrPut(parsed.packageName) { LinkedHashSet() }.add(parsed.span)
            }
            result
        }

    suspend fun deleteVaultIcon(
        packageName: String,
        span: HyperIconProtocol.IconSpan,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!HyperIconProtocol.isValidPackageName(packageName)) return@withContext false
        val file = File(vaultDir, HyperIconProtocol.vaultIconFileName(packageName, span))
        if (file.exists()) file.delete() else false
    }

    suspend fun deleteVaultIcons(packageName: String): Unit = withContext(Dispatchers.IO) {
        if (!HyperIconProtocol.isValidPackageName(packageName)) return@withContext
        HyperIconProtocol.IconSpan.entries.forEach { span ->
            val file = File(vaultDir, HyperIconProtocol.vaultIconFileName(packageName, span))
            if (file.exists()) {
                file.delete()
            }
        }
    }

    suspend fun listVaultIconFiles(): List<File> = withContext(Dispatchers.IO) {
        if (!vaultDir.isDirectory) return@withContext emptyList()
        vaultDir.listFiles()
            ?.filter { it.isFile && HyperIconProtocol.parseVaultIconFileName(it.name) != null }
            ?.sortedBy { it.name }
            .orEmpty()
    }

    /**
     * Resolves representative preview PNGs for UI thumbnails (`activeSpan`, else `1x1`, else any span).
     */
    suspend fun resolveActiveVaultFiles(config: HyperIconConfig): Map<String, File> =
        withContext(Dispatchers.IO) {
            val map = LinkedHashMap<String, File>(config.icons.size)
            for ((pkg, entry) in config.icons) {
                if (!HyperIconProtocol.isValidPackageName(pkg)) continue
                val span = HyperIconProtocol.IconSpan.fromCodeOrDefault(entry.activeSpan)
                val file = resolveBestVaultFileForSpan(pkg, targetSpan = span)
                if (file != null) {
                    map[pkg] = file
                }
            }
            map
        }

    /**
     * Strictly resolves ONLY `1x1` (`512x512`) PNGs for Root sync into HyperOS 4's
     * `/data/system/theme_magic/customized_icons/`. Never leaks `2x1`/`1x2`/`2x2` PNGs into track A.
     */
    suspend fun resolveActive1x1ThemeFiles(config: HyperIconConfig): Map<String, File> =
        withContext(Dispatchers.IO) {
            val map = LinkedHashMap<String, File>(config.icons.size)
            for ((pkg, entry) in config.icons) {
                if (!HyperIconProtocol.isValidPackageName(pkg)) continue
                if (HyperIconProtocol.IconSpan.SPAN_1X1.code !in entry.customImageSpans) continue
                val file1x1 = getVaultIconFile(pkg, HyperIconProtocol.IconSpan.SPAN_1X1)
                if (file1x1 != null) {
                    map[pkg] = file1x1
                }
            }
            map
        }

    /**
     * Resolves all enabled multi-span (`2x1`, `1x2`, `2x2`) vault PNGs for Track B
     * (`/data/system/theme/large_icons/`).
     */
    suspend fun resolveActiveLargeIconFiles(
        config: HyperIconConfig,
    ): List<Triple<String, HyperIconProtocol.IconSpan, File>> =
        withContext(Dispatchers.IO) {
            val list = ArrayList<Triple<String, HyperIconProtocol.IconSpan, File>>()
            for ((pkg, entry) in config.icons) {
                if (!HyperIconProtocol.isValidPackageName(pkg)) continue
                val span = HyperIconProtocol.IconSpan.fromCodeOrDefault(entry.activeSpan)
                if (span == HyperIconProtocol.IconSpan.SPAN_1X1) continue
                val file = getVaultIconFile(pkg, span) ?: continue
                list.add(Triple(pkg, span, file))
            }
            list
        }

    suspend fun appendDiagnosticLog(
        tag: String,
        message: String,
        isError: Boolean,
        verboseEnabled: Boolean,
    ) {
        if (!isError && !verboseEnabled) return
        withContext(Dispatchers.IO) {
            ensureDir()
            val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val level = if (isError) "E" else "D"
            val line = "$ts [$level/$tag] $message\n"
            if (logFile.exists() && logFile.length() > MAX_LOG_BYTES) {
                val tail = runCatching {
                    logFile.readLines(Charsets.UTF_8).takeLast(120).joinToString("\n", postfix = "\n")
                }.getOrDefault("")
                logFile.writeText(tail, Charsets.UTF_8)
            }
            logFile.appendText(line, Charsets.UTF_8)
        }
    }

    suspend fun readDiagnosticLog(): String = withContext(Dispatchers.IO) {
        if (!logFile.isFile) return@withContext ""
        runCatching { logFile.readText(Charsets.UTF_8) }.getOrDefault("")
    }

    suspend fun clearDiagnosticLog(): Unit = withContext(Dispatchers.IO) {
        if (logFile.exists()) {
            logFile.delete()
        }
    }

    private fun ensureDir() {
        if (!vaultDir.exists()) {
            vaultDir.mkdirs()
        }
    }

    private companion object {
        private const val MAX_LOG_BYTES = 256 * 1024L
    }
}
