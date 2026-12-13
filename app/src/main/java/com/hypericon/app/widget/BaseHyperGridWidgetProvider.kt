package com.hypericon.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.hypericon.app.data.GridWidgetBinding
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.data.IconVaultStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Base static AppWidgetProvider (`updatePeriodMillis="0"`, zero background service).
 * Responds only to explicit launcher lifecycle callbacks (pin confirm, resize, update, delete).
 */
abstract class BaseHyperGridWidgetProvider(
    private val defaultSpan: HyperIconProtocol.IconSpan,
) : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_PIN_CONFIRMED) {
            val pending = goAsync()
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    val appWidgetId = intent.getIntExtra(
                        AppWidgetManager.EXTRA_APPWIDGET_ID,
                        AppWidgetManager.INVALID_APPWIDGET_ID,
                    )
                    val packageName = intent.getStringExtra(EXTRA_PIN_PACKAGE).orEmpty()
                    val spanCode = intent.getStringExtra(EXTRA_PIN_SPAN) ?: defaultSpan.code
                    val showLabel = intent.getBooleanExtra(EXTRA_PIN_SHOW_LABEL, false)
                    val span = HyperIconProtocol.IconSpan.fromCodeOrDefault(spanCode)

                    if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID &&
                        HyperIconProtocol.isValidPackageName(packageName)
                    ) {
                        val vaultStore = IconVaultStore(context)
                        val config = vaultStore.readConfigSync()
                        val updatedConfig = config.copy(
                            widgets = config.widgets + (
                                appWidgetId.toString() to GridWidgetBinding(
                                    packageName = packageName,
                                    preferredSpan = span.code,
                                    showLabel = showLabel,
                                    updatedAt = System.currentTimeMillis(),
                                )
                                ),
                        )
                        vaultStore.writeConfigSync(updatedConfig)
                        HyperGridWidgetUpdater.updateWidget(context, appWidgetId, span)
                    }
                } finally {
                    pending.finish()
                }
            }
            return
        }
        super.onReceive(context, intent)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                for (widgetId in appWidgetIds) {
                    HyperGridWidgetUpdater.updateWidget(context, widgetId, defaultSpan)
                }
            } finally {
                pending.finish()
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val liveSpan = WidgetSpanResolver.resolveFromOptions(newOptions, defaultSpan)
                val vaultStore = IconVaultStore(context)
                val config = vaultStore.readConfigSync()
                val existing = config.widgets[appWidgetId.toString()]
                if (existing != null && existing.preferredSpan != liveSpan.code) {
                    vaultStore.writeConfigSync(
                        config.copy(
                            widgets = config.widgets + (
                                appWidgetId.toString() to existing.copy(
                                    preferredSpan = liveSpan.code,
                                    updatedAt = System.currentTimeMillis(),
                                )
                                ),
                        ),
                    )
                }
                HyperGridWidgetUpdater.updateWidget(context, appWidgetId, liveSpan)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val deletedKeys = appWidgetIds.map { it.toString() }.toSet()
                val vaultStore = IconVaultStore(context)
                val config = vaultStore.readConfigSync()
                if (deletedKeys.any { it in config.widgets }) {
                    vaultStore.writeConfigSync(
                        config.copy(widgets = config.widgets - deletedKeys),
                    )
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_PIN_CONFIRMED = "com.hypericon.app.action.PIN_WIDGET_CONFIRMED"
        const val EXTRA_PIN_PACKAGE = "extra_pin_package"
        const val EXTRA_PIN_SPAN = "extra_pin_span"
        const val EXTRA_PIN_SHOW_LABEL = "extra_pin_show_label"
    }
}

class HyperGridWidget1x1Provider : BaseHyperGridWidgetProvider(HyperIconProtocol.IconSpan.SPAN_1X1)
class HyperGridWidget2x1Provider : BaseHyperGridWidgetProvider(HyperIconProtocol.IconSpan.SPAN_2X1)
class HyperGridWidget1x2Provider : BaseHyperGridWidgetProvider(HyperIconProtocol.IconSpan.SPAN_1X2)
class HyperGridWidget2x2Provider : BaseHyperGridWidgetProvider(HyperIconProtocol.IconSpan.SPAN_2X2)
