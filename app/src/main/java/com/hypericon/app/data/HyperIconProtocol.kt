package com.hypericon.app.data

/**
 * Shared protocol constants, file naming rules, and strict identifier validation
 * between the HyperIcon configurator app and the com.miui.home hook module.
 */
object HyperIconProtocol {

    const val MIUI_HOME_PACKAGE = "com.miui.home"
    const val CUSTOM_ICONS_DIR = "/data/user/0/com.miui.home/files/custom_icons"

    const val CONFIG_FILE_NAME = "config.json"
    const val CIRCUIT_BREAKER_FILE_NAME = "circuit_breaker.json"
    const val DEXKIT_CACHE_FILE_NAME = "dexkit_cache.json"
    const val MODULE_LOG_FILE_NAME = "module.log"

    const val CONFIG_PATH = "$CUSTOM_ICONS_DIR/$CONFIG_FILE_NAME"
    const val CIRCUIT_BREAKER_PATH = "$CUSTOM_ICONS_DIR/$CIRCUIT_BREAKER_FILE_NAME"
    const val DEXKIT_CACHE_PATH = "$CUSTOM_ICONS_DIR/$DEXKIT_CACHE_FILE_NAME"
    const val MODULE_LOG_PATH = "$CUSTOM_ICONS_DIR/$MODULE_LOG_FILE_NAME"

    const val USER_ID_MAIN = 0
    const val USER_ID_DUAL = 999

    const val ACTION_REFRESH_ICON = "com.hypericon.app.action.REFRESH_ICON"
    const val EXTRA_ACTION_TYPE = "action_type"
    const val EXTRA_PACKAGE_NAME = "package_name"
    const val EXTRA_USER_ID = "user_id"
    const val EXTRA_SPAN = "span"
    const val EXTRA_GLOBAL_ENABLED = "global_enabled"
    const val EXTRA_DEBUG_LOG_ENABLED = "debug_log_enabled"

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9._]+$")
    private val DIGITS_ONLY_REGEX = Regex("^\\d+$")

    enum class RefreshActionType {
        UPDATE,
        RESTORE,
        TOGGLE_GLOBAL,
        RELOAD_ALL,
    }

    /**
     * Forward-compatible icon grid dimensions. V1 uses [SPAN_1X1]; V2 extends to larger spans.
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

    data class ParsedIconFileName(
        val packageName: String,
        val userId: Int,
        val span: IconSpan,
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

    fun iconKey(packageName: String, userId: Int): String {
        require(isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        require(userId >= 0) { "Invalid userId: $userId" }
        return "${packageName}_${userId}"
    }

    fun iconFileName(
        packageName: String,
        userId: Int,
        span: IconSpan = IconSpan.SPAN_1X1,
    ): String = "${iconKey(packageName, userId)}_${span.code}.png"

    fun iconFilePath(
        packageName: String,
        userId: Int,
        span: IconSpan = IconSpan.SPAN_1X1,
    ): String = "$CUSTOM_ICONS_DIR/${iconFileName(packageName, userId, span)}"

    fun parseIconKey(key: String): Pair<String, Int>? {
        val lastUnderscore = key.lastIndexOf('_')
        if (lastUnderscore <= 0 || lastUnderscore == key.lastIndex) return null
        val pkg = key.substring(0, lastUnderscore)
        val userPart = key.substring(lastUnderscore + 1)
        if (!isValidPackageName(pkg) || !DIGITS_ONLY_REGEX.matches(userPart)) return null
        val userId = userPart.toIntOrNull() ?: return null
        return pkg to userId
    }

    /**
     * Parses `{packageName}_{userId}_{spanX}x{spanY}.png` from right to left so package names
     * containing underscores are handled accurately.
     */
    fun parseIconFileName(fileName: String): ParsedIconFileName? {
        if (fileName.contains('/') || fileName.contains('\\') || !fileName.endsWith(".png")) {
            return null
        }
        val stem = fileName.removeSuffix(".png")
        val spanUnderscore = stem.lastIndexOf('_')
        if (spanUnderscore <= 0 || spanUnderscore == stem.lastIndex) return null

        val spanCode = stem.substring(spanUnderscore + 1)
        val span = IconSpan.fromCodeOrNull(spanCode) ?: return null

        val keyPart = stem.substring(0, spanUnderscore)
        val (pkg, userId) = parseIconKey(keyPart) ?: return null
        return ParsedIconFileName(packageName = pkg, userId = userId, span = span)
    }
}
