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
 * Stores config.json and all user-cropped 512x512 PNGs so icons survive Xiaomi theme switches
 * and can be previewed or ZIP-backed-up with zero Root overhead.
 */
class IconVaultStore(val vaultDir: File) {

    constructor(context: Context) : this(File(context.filesDir, HyperIconProtocol.VAULT_DIR_NAME))

    private val configFile: File
        get() = File(vaultDir, HyperIconProtocol.CONFIG_FILE_NAME)

    private val logFile: File
        get() = File(vaultDir, HyperIconProtocol.DIAGNOSTIC_LOG_FILE_NAME)

    suspend fun readConfig(): HyperIconConfig = withContext(Dispatchers.IO) {
        if (!configFile.exists()) return@withContext HyperIconConfig()
        val raw = runCatching { configFile.readText(Charsets.UTF_8) }.getOrNull()
        HyperIconJson.decodeConfigOrDefault(raw)
    }

    suspend fun writeConfig(config: HyperIconConfig) = withContext(Dispatchers.IO) {
        ensureDir()
        val tmpFile = File(vaultDir, ".${HyperIconProtocol.CONFIG_FILE_NAME}.tmp")
        tmpFile.writeText(HyperIconJson.encodeConfig(config), Charsets.UTF_8)
        if (!tmpFile.renameTo(configFile)) {
            tmpFile.copyTo(configFile, overwrite = true)
            tmpFile.delete()
        }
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

    suspend fun resolveActiveVaultFiles(config: HyperIconConfig): Map<String, File> =
        withContext(Dispatchers.IO) {
            val map = LinkedHashMap<String, File>(config.icons.size)
            for ((pkg, entry) in config.icons) {
                if (!HyperIconProtocol.isValidPackageName(pkg)) continue
                val span = HyperIconProtocol.IconSpan.fromCodeOrDefault(entry.activeSpan)
                val file = getVaultIconFile(pkg, span) ?: getVaultIconFile(pkg)
                if (file != null) {
                    map[pkg] = file
                }
            }
            map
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
