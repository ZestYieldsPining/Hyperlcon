package com.hypericon.app.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class HyperIconConfig(
    val schemaVersion: Int = 1,
    val globalEnabled: Boolean = true,
    val debugLogEnabled: Boolean = false,
    val icons: Map<String, CustomIconEntry> = emptyMap(),
)

@Serializable
data class CustomIconEntry(
    val packageName: String,
    val userId: Int = HyperIconProtocol.USER_ID_MAIN,
    val hideDualBadge: Boolean = true,
    val backgroundColorHex: String = "#FFFFFF",
    val activeSpan: String = HyperIconProtocol.IconSpan.SPAN_1X1.code,
    val updatedAt: Long = 0L,
)

@Serializable
data class CircuitBreakerState(
    val tripped: Boolean = false,
    val recentCrashTimestamps: List<Long> = emptyList(),
    val trippedAt: Long = 0L,
    val lastReason: String = "",
)

@Serializable
data class DexKitCacheSummary(
    val miuiHomeVersionCode: Long = 0L,
    val miuiHomeVersionName: String = "",
    val updatedAt: Long = 0L,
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
            json.decodeFromString(HyperIconConfig.serializer(), raw)
        }.getOrDefault(HyperIconConfig())
    }

    fun encodeCircuitBreaker(state: CircuitBreakerState): String =
        json.encodeToString(CircuitBreakerState.serializer(), state)

    fun decodeCircuitBreakerOrDefault(raw: String?): CircuitBreakerState {
        if (raw.isNullOrBlank()) return CircuitBreakerState()
        return runCatching {
            json.decodeFromString(CircuitBreakerState.serializer(), raw)
        }.getOrDefault(CircuitBreakerState())
    }

    fun decodeDexKitSummaryOrNull(raw: String?): DexKitCacheSummary? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            json.decodeFromString(DexKitCacheSummary.serializer(), raw)
        }.getOrNull()
    }
}
