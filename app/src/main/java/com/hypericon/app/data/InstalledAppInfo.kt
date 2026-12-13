package com.hypericon.app.data

data class InstalledAppInfo(
    val packageName: String,
    val userId: Int,
    val label: String,
    val isSystemApp: Boolean,
    val isDualApp: Boolean,
    val isDynamicIconApp: Boolean,
) {
    val key: String
        get() = HyperIconProtocol.iconKey(packageName, userId)
}

object DynamicIconPackages {
    private val KNOWN_DYNAMIC_PACKAGES = setOf(
        "com.android.calendar",
        "com.xiaomi.calendar",
        "com.android.deskclock",
        "com.miui.weather2",
        "com.miui.clock",
        "com.miui.securitycenter",
    )

    fun isDynamic(packageName: String): Boolean = packageName in KNOWN_DYNAMIC_PACKAGES
}

data class DualChannelLoadResult(
    val apps: List<InstalledAppInfo>,
    val dualChannelSucceeded: Boolean,
    val dualPackageCount: Int,
)
