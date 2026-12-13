package com.hypericon.app.data

/**
 * Shared protocol constants, file naming rules, and strict identifier validation
 * for HyperIcon's Route A architecture (local persistent vault + /data/system/theme_magic/customized_icons).
 */
object HyperIconProtocol {

    const val MIUI_HOME_PACKAGE = "com.miui.home"
    const val ACTIVE_ICONS_DIR = "/data/system/theme_magic/customized_icons"
    const val THEME_SELINUX_CONTEXT = "u:object_r:theme_data_file:s0"
    const val ACTION_THEME_CHANGED = "miui.intent.action.ACTION_THEME_CHANGED"

    const val VAULT_DIR_NAME = "hypericon_vault"
    const val CONFIG_FILE_NAME = "config.json"
    const val DIAGNOSTIC_LOG_FILE_NAME = "diagnostic.log"

    const val USER_ID_MAIN = 0
    const val USER_ID_DUAL = 999

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")

    /**
     * Forward-compatible icon grid dimensions. V1 uses [SPAN_1X1]; V2 may extend to larger spans.
     */
    enum class IconSpan(
        val code: String,
        val spanX: Int,
        val spanY: Int,
        val exportWidth: Int,
        val exportHeight: Int,
    ) {
        SPAN_1X1("1x1", 1, 1, 512, 512),
        SPAN_2X1("2x1", 2, 1, 1024, 512),
        SPAN_1X2("1x2", 1, 2, 512, 1024),
        SPAN_2X2("2x2", 2, 2, 1024, 1024);

        companion object {
            fun fromCodeOrNull(code: String): IconSpan? = entries.firstOrNull { it.code == code }

            fun fromCodeOrDefault(code: String): IconSpan = fromCodeOrNull(code) ?: SPAN_1X1
        }
    }

    data class ParsedVaultIconFileName(
        val packageName: String,
        val span: IconSpan,
        val legacyUserId: Int? = null,
    )

    /**
     * Validates Android package names strictly to reject path traversal and shell meta-characters.
     */
    fun isValidPackageName(packageName: String): Boolean {
        if (packageName.isBlank() || packageName.length > 255) return false
        if (packageName.contains("..")) return false
        if (!PACKAGE_NAME_REGEX.matches(packageName)) return false
        return !packageName.startsWith('.') && !packageName.endsWith('.')
    }

    fun vaultIconFileName(
        packageName: String,
        span: IconSpan = IconSpan.SPAN_1X1,
    ): String {
        require(isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        return "${packageName}_${span.code}.png"
    }

    fun activeIconFileName(packageName: String): String {
        require(isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        return "${packageName}.png"
    }

    fun activeIconPath(packageName: String): String =
        "$ACTIVE_ICONS_DIR/${activeIconFileName(packageName)}"

    /**
     * Parses `{packageName}_{spanX}x{spanY}.png` as well as legacy Stage 1/2
     * `{packageName}_{userId}_{spanX}x{spanY}.png` (userId 0 or 999) for backward-compatible backup import.
     */
    fun parseVaultIconFileName(fileName: String): ParsedVaultIconFileName? {
        if (fileName.contains('/') || fileName.contains('\\') || !fileName.endsWith(".png")) {
            return null
        }
        val stem = fileName.removeSuffix(".png")
        val spanUnderscore = stem.lastIndexOf('_')
        if (spanUnderscore <= 0 || spanUnderscore == stem.lastIndex) return null

        val spanCode = stem.substring(spanUnderscore + 1)
        val span = IconSpan.fromCodeOrNull(spanCode) ?: return null

        val prefix = stem.substring(0, spanUnderscore)
        val userUnderscore = prefix.lastIndexOf('_')
        if (userUnderscore > 0 && userUnderscore < prefix.lastIndex) {
            val maybeUser = prefix.substring(userUnderscore + 1)
            val maybePkg = prefix.substring(0, userUnderscore)
            if ((maybeUser == "0" || maybeUser == "999") && isValidPackageName(maybePkg)) {
                return ParsedVaultIconFileName(
                    packageName = maybePkg,
                    span = span,
                    legacyUserId = maybeUser.toInt(),
                )
            }
        }

        if (!isValidPackageName(prefix)) return null
        return ParsedVaultIconFileName(packageName = prefix, span = span)
    }
}
