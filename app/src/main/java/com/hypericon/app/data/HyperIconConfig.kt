package com.hypericon.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class HyperIconConfig(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val globalEnabled: Boolean = true,
    val verboseDiagnosticLog: Boolean = false,
    val defaultCurvature: Float = 0.24f,
    val icons: Map<String, CustomIconEntry> = emptyMap(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 4
    }
}

@Serializable
data class CustomIconEntry(
    val packageName: String,
    val backgroundColorHex: String = "#FFFFFF",
    val cornerCurvature: Float = 0.24f,
    val activeSpan: String = HyperIconProtocol.IconSpan.SPAN_1X1.code,
    val updatedAt: Long = 0L,
    val availableSpans: List<String> = emptyList(),
    val customImageSpans: List<String> = emptyList(),
)

data class EnvironmentHealth(
    val isRootGranted: Boolean = false,
    val miuiHomeVersionName: String = "",
    val miuiHomeVersionCode: Long = 0L,
    val activeDirExists: Boolean = false,
    val activeDirContext: String = "",
    val activeOverrideCount: Int = 0,
    val supportsNativeLargeIcon: Boolean = false,
    val launcherMode: String = HyperIconProtocol.DEFAULT_LAUNCHER_MODE,
    val activeLargeIconCount: Int = 0,
)

object HyperIconJson {

    val json: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun encodeConfig(config: HyperIconConfig): String =
        json.encodeToString(HyperIconConfig.serializer(), config)

    fun decodeConfigOrDefault(raw: String?): HyperIconConfig {
        if (raw.isNullOrBlank()) return HyperIconConfig()
        return runCatching {
            val parsed = json.decodeFromString(HyperIconConfig.serializer(), raw)
            normalizeConfig(parsed)
        }.getOrDefault(HyperIconConfig())
    }

    /**
     * Normalizes v1 (`{pkg}_{userId}`), v2, and v3 configs into schema v4 with validated icons,
     * sorted `availableSpans` lists, and migrated `customImageSpans` lists.
     */
    fun normalizeConfig(config: HyperIconConfig): HyperIconConfig {
        val isAlreadyNormalizedV4 =
            config.schemaVersion >= HyperIconConfig.CURRENT_SCHEMA_VERSION &&
                config.icons.all { (k, v) ->
                    k == v.packageName &&
                        HyperIconProtocol.isValidPackageName(k) &&
                        v.availableSpans.isNotEmpty() &&
                        v.availableSpans.all { HyperIconProtocol.IconSpan.fromCodeOrNull(it) != null } &&
                        v.customImageSpans.all { HyperIconProtocol.IconSpan.fromCodeOrNull(it) != null }
                }
        if (isAlreadyNormalizedV4) {
            return config
        }

        val normalizedIcons = LinkedHashMap<String, CustomIconEntry>(config.icons.size)
        val migrateFromLegacySchema = config.schemaVersion < HyperIconConfig.CURRENT_SCHEMA_VERSION
        for ((_, entry) in config.icons) {
            if (!HyperIconProtocol.isValidPackageName(entry.packageName)) continue
            val normalizedActiveSpan = HyperIconProtocol.IconSpan.fromCodeOrDefault(entry.activeSpan).code
            val validSpans = entry.availableSpans
                .mapNotNull { HyperIconProtocol.IconSpan.fromCodeOrNull(it) }
                .distinct()
                .sortedBy { it.ordinal }
                .map { it.code }
                .ifEmpty { listOf(normalizedActiveSpan) }
            val validCustomSpans = if (migrateFromLegacySchema) {
                validSpans
            } else {
                entry.customImageSpans
                    .mapNotNull { HyperIconProtocol.IconSpan.fromCodeOrNull(it) }
                    .distinct()
                    .sortedBy { it.ordinal }
                    .map { it.code }
            }
            val cleanEntry = entry.copy(
                activeSpan = normalizedActiveSpan,
                availableSpans = validSpans,
                customImageSpans = validCustomSpans,
            )
            val existing = normalizedIcons[entry.packageName]
            if (existing == null || cleanEntry.updatedAt >= existing.updatedAt) {
                normalizedIcons[entry.packageName] = cleanEntry
            }
        }

        return config.copy(
            schemaVersion = HyperIconConfig.CURRENT_SCHEMA_VERSION,
            icons = normalizedIcons,
        )
    }
}
