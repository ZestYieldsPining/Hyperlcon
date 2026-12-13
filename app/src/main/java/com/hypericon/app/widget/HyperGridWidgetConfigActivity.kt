package com.hypericon.app.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypericon.app.data.AppListRepository
import com.hypericon.app.data.GridWidgetBinding
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.data.IconVaultStore
import com.hypericon.app.data.InstalledAppInfo
import com.hypericon.app.ui.AppIconLoader
import com.hypericon.app.ui.theme.HyperIconTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Apple-minimalist white-gray configuration screen invoked when placing a widget
 * from the system drawer or long-pressing an existing Huaron Grid widget to reconfigure it.
 */
class HyperGridWidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        enableEdgeToEdge()

        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val manager = AppWidgetManager.getInstance(this)
        val providerClass = runCatching {
            val info = manager.getAppWidgetInfo(appWidgetId)
            val clsName = info?.provider?.className
            HyperGridWidgetUpdater.ALL_PROVIDERS.firstOrNull { it.name == clsName }
        }.getOrNull()
        val fallbackSpan = providerClass?.let { HyperGridWidgetUpdater.defaultSpanForProvider(it) }
            ?: HyperIconProtocol.IconSpan.SPAN_1X1
        val liveSpan = WidgetSpanResolver.resolveFromOptions(
            options = manager.getAppWidgetOptions(appWidgetId),
            fallback = fallbackSpan,
        )

        setContent {
            HyperIconTheme {
                WidgetConfigScreen(
                    appWidgetId = appWidgetId,
                    liveSpan = liveSpan,
                    onCancel = {
                        setResult(RESULT_CANCELED)
                        finish()
                    },
                    onComplete = {
                        val resultValue = Intent().apply {
                            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        }
                        setResult(RESULT_OK, resultValue)
                        finish()
                    },
                )
            }
        }
    }
}

@Composable
private fun WidgetConfigScreen(
    appWidgetId: Int,
    liveSpan: HyperIconProtocol.IconSpan,
    onCancel: () -> Unit,
    onComplete: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vaultStore = remember(context) { IconVaultStore(context) }
    val iconLoader = remember(context) { AppIconLoader(context) }

    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var showLabel by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<InstalledAppInfo>>(emptyList()) }
    var previewFiles by remember { mutableStateOf<Map<String, File>>(emptyMap()) }
    var spansByPkg by remember { mutableStateOf<Map<String, Set<HyperIconProtocol.IconSpan>>>(emptyMap()) }
    var currentBoundPkg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(appWidgetId) {
        val (loadedApps, config, previews, spansMap) = withContext(Dispatchers.IO) {
            val repo = AppListRepository(context)
            val mainApps = repo.loadMainApps()
            val cfg = vaultStore.readConfigSync()
            val allSpans = vaultStore.listAllAvailableSpans()
            val prev = vaultStore.resolveActiveVaultFiles(cfg)
            val sortedApps = mainApps.sortedWith(
                compareByDescending<InstalledAppInfo> { it.packageName in cfg.icons }
                    .thenBy { it.label.lowercase() },
            )
            Quadruple(sortedApps, cfg, prev, allSpans)
        }
        val existingBinding = config.widgets[appWidgetId.toString()]
        showLabel = existingBinding?.showLabel ?: false
        currentBoundPkg = existingBinding?.packageName
        apps = loadedApps
        previewFiles = previews
        spansByPkg = spansMap
        isLoading = false
    }

    val filteredApps = remember(apps, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) apps
        else apps.filter { it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.background)
                    .safeDrawingPadding(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onCancel, enabled = !isSaving) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "取消",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "配置华容网格组件",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "主空间应用直启 · 零后台静态模式",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = liveSpan.code.replace("x", "×"),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .padding(end = 12.dp)
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }

                // Show application name switch card
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "显示应用名称",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "关闭为纯图标无字模式，开启后在底部显示应用名称",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = showLabel,
                        onCheckedChange = { showLabel = it },
                        enabled = !isSaving,
                    )
                }

                // Minimalist search bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "搜索要绑定的主空间应用",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onBackground,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
            }
        },
    ) { innerPadding ->
        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.5.dp,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                items(filteredApps, key = { it.packageName }) { app ->
                    val availableSpans = spansByPkg[app.packageName].orEmpty()
                    val previewFile = previewFiles[app.packageName]
                    val isCurrent = app.packageName == currentBoundPkg
                    WidgetAppPickRow(
                        app = app,
                        previewFile = previewFile,
                        availableSpans = availableSpans,
                        isCurrent = isCurrent,
                        iconLoader = iconLoader,
                        enabled = !isSaving,
                        onSelect = {
                            if (isSaving) return@WidgetAppPickRow
                            isSaving = true
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    val cfg = vaultStore.readConfigSync()
                                    val updated = cfg.copy(
                                        widgets = cfg.widgets + (
                                            appWidgetId.toString() to GridWidgetBinding(
                                                packageName = app.packageName,
                                                preferredSpan = liveSpan.code,
                                                showLabel = showLabel,
                                                updatedAt = System.currentTimeMillis(),
                                            )
                                            ),
                                    )
                                    vaultStore.writeConfigSync(updated)
                                    HyperGridWidgetUpdater.updateWidget(context, appWidgetId, liveSpan)
                                }
                                onComplete()
                            }
                        },
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        thickness = 0.5.dp,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun WidgetAppPickRow(
    app: InstalledAppInfo,
    previewFile: File?,
    availableSpans: Set<HyperIconProtocol.IconSpan>,
    isCurrent: Boolean,
    iconLoader: AppIconLoader,
    enabled: Boolean,
    onSelect: () -> Unit,
) {
    val origBmp by produceState<ImageBitmap?>(initialValue = null, app.packageName) {
        value = iconLoader.loadOriginalIcon(app.packageName)
    }
    val customBmp by produceState<ImageBitmap?>(initialValue = null, previewFile?.absolutePath) {
        value = iconLoader.loadCustomPreview(previewFile, previewFile?.lastModified() ?: 0L)
    }
    val shownBitmap = customBmp ?: origBmp

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onSelect)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (shownBitmap != null) {
                Image(
                    bitmap = shownBitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isCurrent) {
                    Text(
                        text = "当前",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (availableSpans.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    availableSpans.sortedBy { it.ordinal }.forEach { span ->
                        Text(
                            text = span.code.replace("x", "×"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(5.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
            } else {
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
)
