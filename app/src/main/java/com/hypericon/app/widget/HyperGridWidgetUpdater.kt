package com.hypericon.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.hypericon.app.R
import com.hypericon.app.data.GridWidgetBinding
import com.hypericon.app.data.HyperIconConfig
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.data.IconVaultStore

/**
 * Coordinates rendering, resizing updates, and one-tap launcher pinning for all 4 static
 * Huaron Grid AppWidget providers (`1x1`, `2x1`, `1x2`, `2x2`).
 */
object HyperGridWidgetUpdater {

    val ALL_PROVIDERS: List<Class<out BaseHyperGridWidgetProvider>> = listOf(
        HyperGridWidget1x1Provider::class.java,
        HyperGridWidget2x1Provider::class.java,
        HyperGridWidget1x2Provider::class.java,
        HyperGridWidget2x2Provider::class.java,
    )

    fun providerClassForSpan(span: HyperIconProtocol.IconSpan): Class<out BaseHyperGridWidgetProvider> =
        when (span) {
            HyperIconProtocol.IconSpan.SPAN_1X1 -> HyperGridWidget1x1Provider::class.java
            HyperIconProtocol.IconSpan.SPAN_2X1 -> HyperGridWidget2x1Provider::class.java
            HyperIconProtocol.IconSpan.SPAN_1X2 -> HyperGridWidget1x2Provider::class.java
            HyperIconProtocol.IconSpan.SPAN_2X2 -> HyperGridWidget2x2Provider::class.java
        }

    fun defaultSpanForProvider(providerClass: Class<out BaseHyperGridWidgetProvider>): HyperIconProtocol.IconSpan =
        when (providerClass) {
            HyperGridWidget2x1Provider::class.java -> HyperIconProtocol.IconSpan.SPAN_2X1
            HyperGridWidget1x2Provider::class.java -> HyperIconProtocol.IconSpan.SPAN_1X2
            HyperGridWidget2x2Provider::class.java -> HyperIconProtocol.IconSpan.SPAN_2X2
            else -> HyperIconProtocol.IconSpan.SPAN_1X1
        }

    fun getAllActiveWidgetIds(context: Context): Set<Int> {
        val manager = AppWidgetManager.getInstance(context)
        val result = LinkedHashSet<Int>()
        for (provider in ALL_PROVIDERS) {
            val component = ComponentName(context, provider)
            manager.getAppWidgetIds(component).forEach { result.add(it) }
        }
        return result
    }

    fun getWidgetIdsByProvider(
        context: Context,
    ): List<Pair<Class<out BaseHyperGridWidgetProvider>, IntArray>> {
        val manager = AppWidgetManager.getInstance(context)
        return ALL_PROVIDERS.map { provider ->
            provider to manager.getAppWidgetIds(ComponentName(context, provider))
        }
    }

    fun updateWidget(
        context: Context,
        appWidgetId: Int,
        defaultSpan: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
    ) {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val manager = AppWidgetManager.getInstance(context)
        val vaultStore = IconVaultStore(context)
        val config = vaultStore.readConfigSync()
        val binding = config.widgets[appWidgetId.toString()]
        val fallbackSpan = binding?.preferredSpan
            ?.let { HyperIconProtocol.IconSpan.fromCodeOrDefault(it) }
            ?: defaultSpan
        val liveSpan = WidgetSpanResolver.resolveFromOptions(
            options = manager.getAppWidgetOptions(appWidgetId),
            fallback = fallbackSpan,
        )
        val remoteViews = buildRemoteViews(
            context = context,
            vaultStore = vaultStore,
            widgetId = appWidgetId,
            binding = binding,
            config = config,
            liveSpan = liveSpan,
        )
        manager.updateAppWidget(appWidgetId, remoteViews)
    }

    fun refreshWidgetsForPackage(context: Context, packageName: String) {
        val vaultStore = IconVaultStore(context)
        val config = vaultStore.readConfigSync()
        val manager = AppWidgetManager.getInstance(context)
        for ((provider, ids) in getWidgetIdsByProvider(context)) {
            val defaultSpan = defaultSpanForProvider(provider)
            for (widgetId in ids) {
                val binding = config.widgets[widgetId.toString()] ?: continue
                if (binding.packageName != packageName) continue
                val fallbackSpan = HyperIconProtocol.IconSpan.fromCodeOrDefault(binding.preferredSpan)
                val liveSpan = WidgetSpanResolver.resolveFromOptions(
                    options = manager.getAppWidgetOptions(widgetId),
                    fallback = if (fallbackSpan != HyperIconProtocol.IconSpan.SPAN_1X1) fallbackSpan else defaultSpan,
                )
                val rv = buildRemoteViews(
                    context = context,
                    vaultStore = vaultStore,
                    widgetId = widgetId,
                    binding = binding,
                    config = config,
                    liveSpan = liveSpan,
                )
                manager.updateAppWidget(widgetId, rv)
            }
        }
    }

    fun refreshAllWidgets(context: Context) {
        val vaultStore = IconVaultStore(context)
        val config = vaultStore.readConfigSync()
        val manager = AppWidgetManager.getInstance(context)
        for ((provider, ids) in getWidgetIdsByProvider(context)) {
            val defaultSpan = defaultSpanForProvider(provider)
            for (widgetId in ids) {
                val binding = config.widgets[widgetId.toString()]
                val fallbackSpan = binding?.preferredSpan
                    ?.let { HyperIconProtocol.IconSpan.fromCodeOrDefault(it) }
                    ?: defaultSpan
                val liveSpan = WidgetSpanResolver.resolveFromOptions(
                    options = manager.getAppWidgetOptions(widgetId),
                    fallback = fallbackSpan,
                )
                val rv = buildRemoteViews(
                    context = context,
                    vaultStore = vaultStore,
                    widgetId = widgetId,
                    binding = binding,
                    config = config,
                    liveSpan = liveSpan,
                )
                manager.updateAppWidget(widgetId, rv)
            }
        }
    }

    fun requestPinWidget(
        context: Context,
        packageName: String,
        span: HyperIconProtocol.IconSpan,
        showLabel: Boolean,
    ): Result<Boolean> = runCatching {
        require(HyperIconProtocol.isValidPackageName(packageName)) { "Invalid package name: $packageName" }
        val manager = AppWidgetManager.getInstance(context)
        if (!manager.isRequestPinAppWidgetSupported) {
            return@runCatching false
        }

        val providerClass = providerClassForSpan(span)
        val component = ComponentName(context, providerClass)

        val vaultStore = IconVaultStore(context)
        val config = vaultStore.readConfigSync()
        val previewBinding = GridWidgetBinding(
            packageName = packageName,
            preferredSpan = span.code,
            showLabel = showLabel,
            updatedAt = System.currentTimeMillis(),
        )
        val previewRemoteViews = buildRemoteViews(
            context = context,
            vaultStore = vaultStore,
            widgetId = 0,
            binding = previewBinding,
            config = config,
            liveSpan = span,
        )

        val callbackIntent = Intent(context, providerClass).apply {
            action = BaseHyperGridWidgetProvider.ACTION_PIN_CONFIRMED
            putExtra(BaseHyperGridWidgetProvider.EXTRA_PIN_PACKAGE, packageName)
            putExtra(BaseHyperGridWidgetProvider.EXTRA_PIN_SPAN, span.code)
            putExtra(BaseHyperGridWidgetProvider.EXTRA_PIN_SHOW_LABEL, showLabel)
        }
        // Explicit ComponentName + FLAG_MUTABLE so the system launcher can populate EXTRA_APPWIDGET_ID.
        val callbackPendingIntent = PendingIntent.getBroadcast(
            context,
            packageName.hashCode() xor span.ordinal,
            callbackIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

        val extras = Bundle().apply {
            putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, previewRemoteViews)
        }
        manager.requestPinAppWidget(component, extras, callbackPendingIntent)
    }

    fun buildRemoteViews(
        context: Context,
        vaultStore: IconVaultStore,
        widgetId: Int,
        binding: GridWidgetBinding?,
        config: HyperIconConfig,
        liveSpan: HyperIconProtocol.IconSpan,
    ): RemoteViews {
        val rv = RemoteViews(context.packageName, R.layout.widget_hyper_grid)
        if (binding == null) {
            rv.setViewVisibility(R.id.widget_content_container, View.GONE)
            rv.setViewVisibility(R.id.widget_placeholder_container, View.VISIBLE)
            val configIntent = Intent(context, HyperGridWidgetConfigActivity::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val configPending = PendingIntent.getActivity(
                context,
                widgetId + CONFIG_REQUEST_OFFSET,
                configIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            rv.setOnClickPendingIntent(R.id.widget_root, configPending)
            return rv
        }

        rv.setViewVisibility(R.id.widget_content_container, View.VISIBLE)
        rv.setViewVisibility(R.id.widget_placeholder_container, View.GONE)

        val preferredSpan = HyperIconProtocol.IconSpan.fromCodeOrDefault(binding.preferredSpan)
        val bytes = if (config.globalEnabled) {
            val customFile = vaultStore.resolveBestVaultFileForSpan(
                packageName = binding.packageName,
                targetSpan = liveSpan,
                fallbackSpan = preferredSpan,
            )
            customFile?.let { WidgetImageEncoder.encodeVaultPngForBinder(it) }
                ?: WidgetImageEncoder.renderFallbackOriginalIconBytes(
                    context = context,
                    packageName = binding.packageName,
                    span = liveSpan,
                    curvature = config.defaultCurvature,
                )
        } else {
            WidgetImageEncoder.renderFallbackOriginalIconBytes(
                context = context,
                packageName = binding.packageName,
                span = liveSpan,
                curvature = config.defaultCurvature,
            )
        }

        if (bytes != null) {
            rv.setImageViewIcon(R.id.widget_icon_image, Icon.createWithData(bytes, 0, bytes.size))
        } else {
            rv.setImageViewResource(R.id.widget_icon_image, R.mipmap.ic_launcher)
        }

        if (binding.showLabel) {
            val label = resolveAppLabel(context, binding.packageName)
            rv.setTextViewText(R.id.widget_icon_label, label)
            rv.setViewVisibility(R.id.widget_icon_label, View.VISIBLE)
        } else {
            rv.setViewVisibility(R.id.widget_icon_label, View.GONE)
        }

        if (widgetId > 0) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(binding.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            }
            if (launchIntent != null) {
                val launchPending = PendingIntent.getActivity(
                    context,
                    widgetId,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                rv.setOnClickPendingIntent(R.id.widget_root, launchPending)
            }
        }
        return rv
    }

    private fun resolveAppLabel(context: Context, packageName: String): String =
        runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info).toString()
        }.getOrDefault(packageName)

    private const val CONFIG_REQUEST_OFFSET = 100_000
}
