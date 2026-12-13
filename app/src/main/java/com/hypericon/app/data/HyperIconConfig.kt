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
    val widgets: Map<String, GridWidgetBinding> = emptyMap(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 3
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
)

@Serializable
data class GridWidgetBinding(
    val packageName: String,
    val preferredSpan: String = HyperIconProtocol.IconSpan.SPAN_1X1.code,
    val showLabel: Boolean = false,
    val updatedAt: Long = 0L,
)

data class EnvironmentHealth(
    val isRootGranted: Boolean = false,
    val miuiHomeVersionName: String = "",
    val miuiHomeVersionCode: Long = 0L,
    val activeDirExists: Boolean = false,
    val activeDirContext: String = "",
    val activeOverrideCount: Int = 0,
    val deployedWidgetCount: Int = 0,
    val isDesktopShortcutAllowed: Boolean? = null,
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
     * Normalizes v1 (`{pkg}_{userId}`) and v2 configs into schema v3 with validated icons,
     * available span lists, and Huaron Grid widget bindings.
     */
    fun normalizeConfig(config: HyperIconConfig): HyperIconConfig {
        val isAlreadyNormalizedV3 =
            config.schemaVersion >= HyperIconConfig.CURRENT_SCHEMA_VERSION &&
                config.icons.all { (k, v) ->
                    k == v.packageName &&
                        HyperIconProtocol.isValidPackageName(k) &&
                        v.availableSpans.isNotEmpty() &&
                        v.availableSpans.all { HyperIconProtocol.IconSpan.fromCodeOrNull(it) != null }
                } &&
                config.widgets.all { (widgetIdKey, binding) ->
                    val id = widgetIdKey.toIntOrNull()
                    id != null &&
                        id > 0 &&
                        widgetIdKey == id.toString() &&
                        HyperIconProtocol.isValidPackageName(binding.packageName) &&
                        HyperIconProtocol.IconSpan.fromCodeOrNull(binding.preferredSpan) != null
                }
        if (isAlreadyNormalizedV3) {
            return config
        }

        val normalizedIcons = LinkedHashMap<String, CustomIconEntry>(config.icons.size)
        for ((_, entry) in config.icons) {
            if (!HyperIconProtocol.isValidPackageName(entry.packageName)) continue
            val normalizedActiveSpan = HyperIconProtocol.IconSpan.fromCodeOrDefault(entry.activeSpan).code
            val validSpans = entry.availableSpans
                .mapNotNull { HyperIconProtocol.IconSpan.fromCodeOrNull(it)?.code }
                .distinct()
                .ifEmpty { listOf(normalizedActiveSpan) }
            val cleanEntry = entry.copy(
                activeSpan = normalizedActiveSpan,
                availableSpans = validSpans,
            )
            val existing = normalizedIcons[entry.packageName]
            if (existing == null || cleanEntry.updatedAt >= existing.updatedAt) {
                normalizedIcons[entry.packageName] = cleanEntry
            }
        }

        val normalizedWidgets = LinkedHashMap<String, GridWidgetBinding>(config.widgets.size)
        for ((widgetKey, binding) in config.widgets) {
            val id = widgetKey.toIntOrNull() ?: continue
            if (id <= 0 || !HyperIconProtocol.isValidPackageName(binding.packageName)) continue
            val cleanSpan = HyperIconProtocol.IconSpan.fromCodeOrDefault(binding.preferredSpan).code
            normalizedWidgets[id.toString()] = binding.copy(preferredSpan = cleanSpan)
        }

        return config.copy(
            schemaVersion = HyperIconConfig.CURRENT_SCHEMA_VERSION,
            icons = normalizedIcons,
            widgets = normalizedWidgets,
        )
    }
}
