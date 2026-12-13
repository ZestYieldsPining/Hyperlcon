package com.hypericon.app.root

import com.hypericon.app.data.HyperIconProtocol
import java.io.File
import java.io.IOException

data class ActiveDirStatus(
    val exists: Boolean,
    val selinuxContext: String,
    val pngCount: Int,
)

/**
 * Synchronizes validated 512x512 PNGs from HyperIcon's local vault into
 * HyperOS 4's native theme override directory `/data/system/theme_magic/customized_icons/`.
 *
 * Uses `chmod 644` + `chcon u:object_r:theme_data_file:s0` (verified on HyperOS 4 Enforcing);
 * intentionally avoids `chown` which is denied under KernelSU `u:r:ksu:s0` on `theme_data_file`.
 */
class ThemeIconSync(
    private val shell: RootShellClient = LibsuRootShellClient(),
) {

    suspend fun isRootGranted(): Boolean = shell.isRootGranted()

    suspend fun probeActiveDirectory(): Result<ActiveDirStatus> = runCatching {
        val dirQuoted = shellQuote(HyperIconProtocol.ACTIVE_ICONS_DIR)
        val result = shell.exec(
            "if [ -d $dirQuoted ]; then " +
                "CTX=\$(ls -Zd $dirQuoted 2>/dev/null | awk '{print \$1}'); " +
                "CNT=\$(ls -1 $dirQuoted 2>/dev/null | grep -c '\\.png\$' || true); " +
                "echo \"EXISTS|\$CTX|\$CNT\"; " +
                "else echo 'MISSING||0'; fi",
        )
        if (!result.isSuccess) {
            throw IOException("Failed to probe active theme directory: ${result.stderrText}")
        }
        val line = result.stdout.lastOrNull()?.trim().orEmpty()
        val parts = line.split('|')
        if (parts.size >= 3 && parts[0] == "EXISTS") {
            ActiveDirStatus(
                exists = true,
                selinuxContext = parts[1].ifBlank { "unknown" },
                pngCount = parts[2].toIntOrNull() ?: 0,
            )
        } else {
            ActiveDirStatus(exists = false, selinuxContext = "", pngCount = 0)
        }
    }

    suspend fun applyIcon(packageName: String, vaultPngFile: File): Result<Unit> = runCatching {
        require(HyperIconProtocol.isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        require(vaultPngFile.isFile) { "Vault PNG does not exist: ${vaultPngFile.absolutePath}" }

        val commands = buildList {
            addAll(ensureDirCommands())
            addAll(copyAtomicCommands(packageName, vaultPngFile))
        }
        execOrThrow(*commands.toTypedArray())
    }

    suspend fun applyAllFromVault(vaultIcons: Map<String, File>): Result<Int> = runCatching {
        val validEntries = vaultIcons.entries
            .filter { (pkg, file) -> HyperIconProtocol.isValidPackageName(pkg) && file.isFile }
        if (validEntries.isEmpty()) return@runCatching 0

        val commands = buildList {
            addAll(ensureDirCommands())
            for ((pkg, file) in validEntries) {
                addAll(copyAtomicCommands(pkg, file))
            }
        }
        execOrThrow(*commands.toTypedArray())
        validEntries.size
    }

    suspend fun removeIcon(packageName: String): Result<Unit> = runCatching {
        require(HyperIconProtocol.isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        val targetQuoted = shellQuote(HyperIconProtocol.activeIconPath(packageName))
        execOrThrow("rm -f $targetQuoted")
    }

    suspend fun removeIcons(packageNames: Collection<String>): Result<Int> = runCatching {
        val validated = packageNames.distinct().filter { HyperIconProtocol.isValidPackageName(it) }
        if (validated.isEmpty()) return@runCatching 0
        val commands = validated.map { pkg ->
            "rm -f ${shellQuote(HyperIconProtocol.activeIconPath(pkg))}"
        }
        execOrThrow(*commands.toTypedArray())
        validated.size
    }

    private fun ensureDirCommands(): List<String> {
        val dirQuoted = shellQuote(HyperIconProtocol.ACTIVE_ICONS_DIR)
        val ctxQuoted = shellQuote(HyperIconProtocol.THEME_SELINUX_CONTEXT)
        return listOf(
            "if [ ! -d $dirQuoted ]; then mkdir -p $dirQuoted && chmod 775 $dirQuoted && chcon $ctxQuoted $dirQuoted; fi",
        )
    }

    private fun copyAtomicCommands(packageName: String, srcFile: File): List<String> {
        val activeName = HyperIconProtocol.activeIconFileName(packageName)
        val tmpPath = "${HyperIconProtocol.ACTIVE_ICONS_DIR}/.$activeName.tmp"
        val dstPath = HyperIconProtocol.activeIconPath(packageName)
        val srcQuoted = shellQuote(srcFile.absolutePath)
        val tmpQuoted = shellQuote(tmpPath)
        val dstQuoted = shellQuote(dstPath)
        val ctxQuoted = shellQuote(HyperIconProtocol.THEME_SELINUX_CONTEXT)
        return listOf(
            "cp $srcQuoted $tmpQuoted",
            "mv -f $tmpQuoted $dstQuoted",
            "chmod 644 $dstQuoted",
            "chcon $ctxQuoted $dstQuoted",
        )
    }

    private suspend fun execOrThrow(vararg commands: String) {
        val result = shell.exec(*commands)
        if (!result.isSuccess) {
            throw IOException("Root command failed (exit=${result.exitCode}): ${result.stderrText}")
        }
    }

    companion object {
        internal fun shellQuote(value: String): String =
            "'" + value.replace("'", "'\\''") + "'"
    }
}
