package com.hypericon.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hypericon.app.data.CustomIconEntry
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.data.InstalledAppInfo
import java.io.File

@Composable
fun AppListScreen(
    uiState: HyperIconUiState,
    iconLoader: AppIconLoader,
    snackbarHostState: SnackbarHostState,
    onSearchQueryChange: (String) -> Unit,
    onSelectFilter: (AppFilter) -> Unit,
    onToggleGlobalEnabled: (Boolean) -> Unit,
    onSelectAppForCustomIcon: (InstalledAppInfo) -> Unit,
    onSwitchSpan: (InstalledAppInfo, HyperIconProtocol.IconSpan) -> Unit,
    onRestoreApp: (InstalledAppInfo) -> Unit,
    onReapplyAll: () -> Unit,
    onRefreshNow: () -> Unit,
    onOpenSettings: () -> Unit,
    onFallbackForceStopLauncher: () -> Unit,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var showRestartConfirm by remember { mutableStateOf(false) }

    val filteredApps = remember(
        uiState.apps,
        uiState.config.icons,
        uiState.searchQuery,
        uiState.selectedFilter,
    ) {
        val query = uiState.searchQuery.trim().lowercase()
        uiState.apps.filter { app ->
            val matchesFilter = when (uiState.selectedFilter) {
                AppFilter.ALL -> true
                AppFilter.REPLACED -> app.packageName in uiState.config.icons
                AppFilter.DUAL -> app.hasDualApp
                AppFilter.SYSTEM -> app.isSystemApp
            }
            if (!matchesFilter) return@filter false
            if (query.isEmpty()) return@filter true
            app.label.lowercase().contains(query) || app.packageName.lowercase().contains(query)
        }
    }

    val counts = remember(uiState.apps, uiState.config.icons) {
        mapOf(
            AppFilter.ALL to uiState.apps.size,
            AppFilter.REPLACED to uiState.apps.count { it.packageName in uiState.config.icons },
            AppFilter.DUAL to uiState.apps.count { it.hasDualApp },
            AppFilter.SYSTEM to uiState.apps.count { it.isSystemApp },
        )
    }

    if (showRestartConfirm) {
        AlertDialog(
            onDismissRequest = { showRestartConfirm = false },
            containerColor = MaterialTheme.colorScheme.background,
            title = { Text("强行重启桌面（兜底）", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "将执行 am force-stop com.miui.home 使系统重新拉起桌面，不会重置桌面布局或清理数据库。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRestartConfirm = false
                        onFallbackForceStopLauncher()
                    },
                ) {
                    Text("确认重启")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestartConfirm = false }) {
                    Text("取消")
                }
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.background)
                    .safeDrawingPadding(),
            ) {
                // Header row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "HyperIcon",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = if (uiState.config.globalEnabled) {
                                "已启用（覆盖生效中 ${uiState.config.icons.size} 个）"
                            } else {
                                "已暂停（仓库已保留 ${uiState.config.icons.size} 个图标）"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = uiState.config.globalEnabled,
                        onCheckedChange = onToggleGlobalEnabled,
                        enabled = !uiState.isBusy && uiState.health.isRootGranted,
                    )
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "更多",
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = MaterialTheme.colorScheme.background,
                        ) {
                            DropdownMenuItem(
                                text = { Text("重新应用全部图标（切主题后恢复）") },
                                onClick = {
                                    menuExpanded = false
                                    onReapplyAll()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("刷新桌面生效") },
                                onClick = {
                                    menuExpanded = false
                                    onRefreshNow()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("设置、备份与排错") },
                                onClick = {
                                    menuExpanded = false
                                    onOpenSettings()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("强行重启桌面（兜底）") },
                                onClick = {
                                    menuExpanded = false
                                    showRestartConfirm = true
                                },
                            )
                        }
                    }
                }

                // Root notice if not granted
                if (!uiState.isLoading && !uiState.health.isRootGranted) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 6.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = "尚未获取 KernelSU Root 权限：无法写入主题覆写目录或刷新桌面，请在 KernelSU 中授权后重新打开。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
                        if (uiState.searchQuery.isEmpty()) {
                            Text(
                                text = "搜索应用名称或包名",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        BasicTextField(
                            value = uiState.searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onBackground,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (uiState.searchQuery.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "清除搜索",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { onSearchQueryChange("") },
                        )
                    }
                }

                // Filter chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppFilter.entries.forEach { filter ->
                        val selected = uiState.selectedFilter == filter
                        val count = counts[filter] ?: 0
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(18.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                )
                                .clickable { onSelectFilter(filter) }
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                        ) {
                            Text(
                                text = "${filter.label} ($count)",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
            }
        },
    ) { innerPadding ->
        when {
            uiState.isLoading -> {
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
            }
            filteredApps.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(32.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "没有匹配的应用",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    items(
                        items = filteredApps,
                        key = { it.packageName },
                    ) { app ->
                        val entry = uiState.config.icons[app.packageName]
                        val previewFile = uiState.previewFiles[app.packageName]
                        val availableSpans = uiState.availableSpansByPkg[app.packageName].orEmpty()
                        AppListRow(
                            app = app,
                            customEntry = entry,
                            availableSpans = availableSpans,
                            previewFile = previewFile,
                            iconLoader = iconLoader,
                            isBusy = uiState.isBusy,
                            onClick = { onSelectAppForCustomIcon(app) },
                            onSwitchSpan = { targetSpan -> onSwitchSpan(app, targetSpan) },
                            onRestore = { onRestoreApp(app) },
                        )
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppListRow(
    app: InstalledAppInfo,
    customEntry: CustomIconEntry?,
    availableSpans: Set<HyperIconProtocol.IconSpan>,
    previewFile: File?,
    iconLoader: AppIconLoader,
    isBusy: Boolean,
    onClick: () -> Unit,
    onSwitchSpan: (HyperIconProtocol.IconSpan) -> Unit,
    onRestore: () -> Unit,
) {
    val originalBitmap by produceState<ImageBitmap?>(initialValue = null, app.packageName) {
        value = iconLoader.loadOriginalIcon(app.packageName)
    }
    val customImageSpans = customEntry?.customImageSpans.orEmpty()
    val hasCustomImage = customEntry != null && customImageSpans.isNotEmpty()
    val customBitmap by produceState<ImageBitmap?>(
        initialValue = null,
        previewFile?.absolutePath,
        customEntry?.updatedAt,
        hasCustomImage,
    ) {
        value = if (hasCustomImage) {
            iconLoader.loadCustomPreview(previewFile, customEntry!!.updatedAt)
        } else {
            null
        }
    }
    val activeSpanCode = customEntry?.activeSpan ?: HyperIconProtocol.IconSpan.SPAN_1X1.code

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = !isBusy, onClick = onClick),
        ) {
            if (hasCustomImage) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconThumbnail(bitmap = originalBitmap, size = 24.dp, cornerRadius = 6.dp)
                    Text(
                        text = "→",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    IconThumbnail(bitmap = customBitmap ?: originalBitmap, size = 42.dp, cornerRadius = 10.dp)
                }
            } else {
                IconThumbnail(bitmap = originalBitmap, size = 44.dp, cornerRadius = 11.dp)
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (app.hasDualApp) {
                    Text(
                        text = "含双开",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = app.packageName,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(top = 3.dp),
            ) {
                HyperIconProtocol.IconSpan.entries.forEach { span ->
                    val isActive = activeSpanCode == span.code
                    val hasCustomForSpan = span.code in customImageSpans
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(
                                if (isActive) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                            )
                            .then(
                                if (!isActive) {
                                    Modifier
                                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(7.dp))
                                        .clickable(enabled = !isBusy) { onSwitchSpan(span) }
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = "${span.spanX}×${span.spanY}",
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isActive) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        if (hasCustomForSpan) {
                            Box(
                                modifier = Modifier
                                    .size(4.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isActive) Color(0xFF4CD964) else Color(0xFF1E7E34),
                                    ),
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.width(8.dp))
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OutlinedButton(
                onClick = onClick,
                enabled = !isBusy,
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(30.dp),
            ) {
                Text(
                    text = "换图",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (customEntry != null) {
                TextButton(
                    onClick = onRestore,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(26.dp),
                ) {
                    Text(
                        text = "还原",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun IconThumbnail(
    bitmap: ImageBitmap?,
    size: Dp,
    cornerRadius: Dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
