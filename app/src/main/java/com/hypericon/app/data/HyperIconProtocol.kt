package com.hypericon.app.data

/**
 * Shared protocol constants, file naming rules, and strict identifier validation
 * for HyperIcon's Route A architecture (local persistent vault + /data/system/theme_magic/customized_icons).
 */
object HyperIconProtocol {

    const val MIUI_HOME_PACKAGE = "com.miui.home"
    const val ACTIVE_ICONS_DIR = "/data/system/theme_magic/customized_icons"
    const val LARGE_ICONS_BASE_DIR = "/data/system/theme/large_icons"
    const val LARGE_ICON_CONFIG_FILE_NAME = "runtime_largeicon.config"
    const val TRANSFORM_CONFIG_FILE_NAME = "transform_config.xml"
    const val LARGE_ICON_DENSITY_DIR = "drawable-xxhdpi"
    const val AUTHORITY_ICON_SIZE = "com.miui.home.launcher.bigicon.iconsize"
    const val AUTHORITY_MAML_PROVIDER = "com.miui.home.maml_provider"
    const val DEFAULT_LAUNCHER_MODE = "desktop"

    const val THEME_SELINUX_CONTEXT = "u:object_r:theme_data_file:s0"
    const val ACTION_THEME_CHANGED = "miui.intent.action.ACTION_THEME_CHANGED"

    const val VAULT_DIR_NAME = "hypericon_vault"
    const val CONFIG_FILE_NAME = "config.json"
    const val DIAGNOSTIC_LOG_FILE_NAME = "diagnostic.log"

    const val USER_ID_MAIN = 0
    const val USER_ID_DUAL = 999

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")
    private val LAUNCHER_MODE_REGEX = Regex("^[a-z0-9_]{1,32}$")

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

    fun isValidLauncherMode(mode: String): Boolean = LAUNCHER_MODE_REGEX.matches(mode)

    fun sanitizeLauncherMode(mode: String?): String =
        if (mode != null && isValidLauncherMode(mode)) mode else DEFAULT_LAUNCHER_MODE

    fun largeIconModeDir(mode: String = DEFAULT_LAUNCHER_MODE): String {
        val cleanMode = sanitizeLauncherMode(mode)
        return "$LARGE_ICONS_BASE_DIR/$USER_ID_MAIN/apps/$cleanMode"
    }

    fun largeIconConfigPath(mode: String = DEFAULT_LAUNCHER_MODE): String =
        "${largeIconModeDir(mode)}/$LARGE_ICON_CONFIG_FILE_NAME"

    fun largeIconAppDir(mode: String, packageName: String): String {
        require(isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        return "${largeIconModeDir(mode)}/$packageName"
    }

    fun largeIconTransformConfigPath(mode: String, packageName: String): String =
        "${largeIconAppDir(mode, packageName)}/$TRANSFORM_CONFIG_FILE_NAME"

    fun largeIconDrawableDir(mode: String, packageName: String, span: IconSpan): String {
        require(span != IconSpan.SPAN_1X1) { "1x1 icons use ACTIVE_ICONS_DIR, not large_icons" }
        return "${largeIconAppDir(mode, packageName)}/${span.code}/res/$LARGE_ICON_DENSITY_DIR"
    }

    fun largeIconPngPath(mode: String, packageName: String, span: IconSpan): String =
        "${largeIconDrawableDir(mode, packageName, span)}/${activeIconFileName(packageName)}"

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
