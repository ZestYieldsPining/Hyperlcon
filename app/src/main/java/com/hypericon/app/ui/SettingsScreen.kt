package com.hypericon.app.ui

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.widget.HyperOsPinPermissionHelper

@Composable
fun SettingsScreen(
    uiState: HyperIconUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onReapplyAll: () -> Unit,
    onExportZipClick: () -> Unit,
    onImportZipClick: () -> Unit,
    onRefreshNow: () -> Unit,
    onFallbackForceStopLauncher: () -> Unit,
    onToggleVerboseLog: (Boolean) -> Unit,
    onRefreshLog: () -> Unit,
    onClearLog: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    var showRestartConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        onRefreshLog()
    }

    if (showRestartConfirm) {
        AlertDialog(
            onDismissRequest = { showRestartConfirm = false },
            containerColor = MaterialTheme.colorScheme.background,
            title = { Text("强行重启桌面（兜底）", fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    "将执行 am force-stop com.miui.home 使系统重新拉起桌面，不会重置桌面布局或数据库。",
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
            Column(modifier = Modifier.safeDrawingPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Text(
                        text = "设置、备份与排错",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard(title = "环境体检") {
                HealthRow(
                    label = "KernelSU Root 授权",
                    value = if (uiState.health.isRootGranted) "已授权" else "未授权",
                    valueColor = if (uiState.health.isRootGranted) Color(0xFF1E7E34) else Color(0xFFB3261E),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                HealthRow(
                    label = "系统桌面版本",
                    value = if (uiState.health.miuiHomeVersionCode > 0L) {
                        "${uiState.health.miuiHomeVersionCode}"
                    } else {
                        "未检测到"
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                HealthRow(
                    label = "原生覆写目录",
                    value = if (uiState.health.activeDirExists) {
                        "就绪（生效中 ${uiState.health.activeOverrideCount} 个）"
                    } else {
                        "未初始化（首次换标自动建立）"
                    },
                    valueColor = if (uiState.health.activeDirExists) Color(0xFF1E7E34) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (uiState.health.activeDirContext.isNotBlank()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                    HealthRow(
                        label = "SELinux 上下文",
                        value = uiState.health.activeDirContext,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                HealthRow(
                    label = "本地图标仓库",
                    value = "已保存 ${uiState.config.icons.size} 个应用",
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                HealthRow(
                    label = "华容网格组件",
                    value = "已部署 ${uiState.health.deployedWidgetCount} 个（零后台静态模式）",
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                val shortcutAllowed = uiState.health.isDesktopShortcutAllowed
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (shortcutAllowed == false) {
                                Modifier.clickable {
                                    runCatching {
                                        context.startActivity(
                                            HyperOsPinPermissionHelper.createOpenPermissionSettingsIntent(context),
                                        )
                                    }
                                }
                            } else {
                                Modifier
                            },
                        ),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "桌面快捷方式权限",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = when (shortcutAllowed) {
                            true -> "已允许"
                            false -> "未允许（点击去开启）"
                            null -> "未检测"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = when (shortcutAllowed) {
                            true -> Color(0xFF1E7E34)
                            false -> Color(0xFFB3261E)
                            null -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }

            SectionCard(title = "切主题后一键恢复") {
                Text(
                    text = "切换小米主题可能清空 ${HyperIconProtocol.ACTIVE_ICONS_DIR}；HyperIcon 在私有仓库保留全部裁剪图，可一键重新同步生效。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onReapplyAll,
                    enabled = !uiState.isBusy && uiState.health.isRootGranted && uiState.config.icons.isNotEmpty(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("重新应用全部图标 (${uiState.config.icons.size})")
                }
            }

            SectionCard(title = "一键 ZIP 备份与还原") {
                Text(
                    text = "从私有仓库导出全部自定义 PNG 与 config.json 为 .zip；还原后自动校验文件安全性并在全局启用时同步至桌面。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onExportZipClick,
                        enabled = !uiState.isBusy,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("导出 ZIP 备份")
                    }
                    OutlinedButton(
                        onClick = onImportZipClick,
                        enabled = !uiState.isBusy && uiState.health.isRootGranted,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("从 ZIP 还原")
                    }
                }
            }

            SectionCard(title = "桌面刷新与兜底") {
                Text(
                    text = "常规修改已自动发送 ACTION_THEME_CHANGED 刷新桌面；如未即时生效可手动补发广播或强行重启桌面。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onRefreshNow,
                        enabled = !uiState.isBusy && uiState.health.isRootGranted,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("刷新桌面生效")
                    }
                    OutlinedButton(
                        onClick = { showRestartConfirm = true },
                        enabled = !uiState.isBusy && uiState.health.isRootGranted,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("强行重启桌面")
                    }
                }
            }

            SectionCard(title = "诊断日志") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "详细诊断日志",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "默认关闭；日常操作保持零日志写盘以保障极低功耗",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = uiState.config.verboseDiagnosticLog,
                        onCheckedChange = onToggleVerboseLog,
                        enabled = !uiState.isBusy,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onRefreshLog,
                        enabled = !uiState.isBusy,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("刷新")
                    }
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText("HyperIcon Log", uiState.diagnosticLog))
                            onShowMessage("已复制诊断日志到剪贴板")
                        },
                        enabled = uiState.diagnosticLog.isNotEmpty(),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("一键复制")
                    }
                    OutlinedButton(
                        onClick = onClearLog,
                        enabled = !uiState.isBusy && uiState.diagnosticLog.isNotEmpty(),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("清空")
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 240.dp)
                        .background(MaterialTheme.colorScheme.background, RoundedCornerShape(12.dp))
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = uiState.diagnosticLog.ifBlank { "暂无诊断日志记录" },
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = if (uiState.diagnosticLog.isBlank()) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onBackground
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        content()
    }
}

@Composable
private fun HealthRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = valueColor,
        )
    }
}
