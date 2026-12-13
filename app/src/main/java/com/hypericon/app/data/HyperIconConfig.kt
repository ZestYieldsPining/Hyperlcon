package com.hypericon.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class HyperIconConfig(
    val schemaVersion: Int = 2,
    val globalEnabled: Boolean = true,
    val verboseDiagnosticLog: Boolean = false,
    val defaultCurvature: Float = 0.24f,
    val icons: Map<String, CustomIconEntry> = emptyMap(),
)

@Serializable
data class CustomIconEntry(
    val packageName: String,
    val backgroundColorHex: String = "#FFFFFF",
    val cornerCurvature: Float = 0.24f,
    val activeSpan: String = HyperIconProtocol.IconSpan.SPAN_1X1.code,
    val updatedAt: Long = 0L,
)

data class EnvironmentHealth(
    val isRootGranted: Boolean = false,
    val miuiHomeVersionName: String = "",
    val miuiHomeVersionCode: Long = 0L,
    val activeDirExists: Boolean = false,
    val activeDirContext: String = "",
    val activeOverrideCount: Int = 0,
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
     * Normalizes legacy v1 config entries keyed by `{pkg}_{userId}` into v2 `packageName` keys.
     */
    fun normalizeConfig(config: HyperIconConfig): HyperIconConfig {
        if (config.schemaVersion >= 2 && config.icons.all { (k, v) -> k == v.packageName && HyperIconProtocol.isValidPackageName(k) }) {
            return config
        }
        val normalized = LinkedHashMap<String, CustomIconEntry>(config.icons.size)
        for ((_, entry) in config.icons) {
            if (!HyperIconProtocol.isValidPackageName(entry.packageName)) continue
            val existing = normalized[entry.packageName]
            if (existing == null || entry.updatedAt >= existing.updatedAt) {
                normalized[entry.packageName] = entry
            }
        }
        return config.copy(
            schemaVersion = 2,
            icons = normalized,
        )
    }
}
