package com.hypericon.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hypericon.app.backup.IconBackupManager
import com.hypericon.app.data.AppListRepository
import com.hypericon.app.data.CustomIconEntry
import com.hypericon.app.data.EnvironmentHealth
import com.hypericon.app.data.HyperIconConfig
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.data.IconVaultStore
import com.hypericon.app.data.InstalledAppInfo
import com.hypericon.app.data.OrphanCleanupManager
import com.hypericon.app.root.LauncherRefreshController
import com.hypericon.app.root.LibsuRootShellClient
import com.hypericon.app.root.PngValidationResult
import com.hypericon.app.root.PngValidator
import com.hypericon.app.root.ThemeIconSync
import com.hypericon.app.widget.HyperGridWidgetUpdater
import com.hypericon.app.widget.HyperOsPinPermissionHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class AppFilter(val label: String) {
    ALL("全部"),
    REPLACED("已替换"),
    DUAL("含双开"),
    SYSTEM("系统"),
}

data class PendingPinPrompt(
    val app: InstalledAppInfo,
    val span: HyperIconProtocol.IconSpan,
)

data class HyperIconUiState(
    val isLoading: Boolean = true,
    val isBusy: Boolean = false,
    val apps: List<InstalledAppInfo> = emptyList(),
    val config: HyperIconConfig = HyperIconConfig(),
    val health: EnvironmentHealth = EnvironmentHealth(),
    val diagnosticLog: String = "",
    val searchQuery: String = "",
    val selectedFilter: AppFilter = AppFilter.ALL,
    val previewFiles: Map<String, File> = emptyMap(),
    val availableSpansByPkg: Map<String, Set<HyperIconProtocol.IconSpan>> = emptyMap(),
    val pendingPinPrompt: PendingPinPrompt? = null,
    val snackbarMessage: String? = null,
)

class HyperIconViewModel(application: Application) : AndroidViewModel(application) {

    private val shell = LibsuRootShellClient()
    private val vaultStore = IconVaultStore(application)
    private val themeIconSync = ThemeIconSync(shell)
    private val appListRepository = AppListRepository(application, shell)
    private val backupManager = IconBackupManager(
        cacheDir = File(application.cacheDir, "backup"),
        vaultStore = vaultStore,
        themeIconSync = themeIconSync,
    )
    val iconLoader = AppIconLoader(application)

    private var orphanCleanupDone = false

    private val _uiState = MutableStateFlow(HyperIconUiState())
    val uiState: StateFlow<HyperIconUiState> = _uiState.asStateFlow()

    init {
        loadInitialData()
    }

    fun loadInitialData() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }

            val appContext = getApplication<Application>()
            val rootGranted = themeIconSync.isRootGranted()
            val loadResult = appListRepository.loadAllApps(queryDualSpace = rootGranted)
            val activeWidgetIds = withContext(Dispatchers.IO) {
                HyperGridWidgetUpdater.getAllActiveWidgetIds(appContext)
            }

            if (!orphanCleanupDone) {
                orphanCleanupDone = true
                OrphanCleanupManager.cleanupIfNeeded(
                    apps = loadResult.apps,
                    vaultStore = vaultStore,
                    themeIconSync = if (rootGranted) themeIconSync else null,
                    activeWidgetIds = activeWidgetIds,
                )
            }

            val config = vaultStore.readConfig()
            val previews = vaultStore.resolveActiveVaultFiles(config)
            val spansMap = vaultStore.listAllAvailableSpans()
            val health = collectEnvironmentHealth(rootGranted)
            val logText = vaultStore.readDiagnosticLog()

            _uiState.update {
                it.copy(
                    isLoading = false,
                    apps = loadResult.apps,
                    config = config,
                    health = health,
                    diagnosticLog = logText,
                    previewFiles = previews,
                    availableSpansByPkg = spansMap,
                )
            }
        }
    }

    fun refreshWidgetHealth() {
        viewModelScope.launch {
            val appCtx = getApplication<Application>()
            val config = vaultStore.readConfig()
            val count = withContext(Dispatchers.IO) {
                HyperGridWidgetUpdater.getAllActiveWidgetIds(appCtx).size
            }
            val shortcutAllowed = withContext(Dispatchers.IO) {
                val root = if (_uiState.value.health.isRootGranted) shell else null
                HyperOsPinPermissionHelper.checkDesktopShortcutPermission(appCtx, root)
            }
            _uiState.update { state ->
                state.copy(
                    config = config,
                    health = state.health.copy(
                        deployedWidgetCount = count,
                        isDesktopShortcutAllowed = shortcutAllowed,
                    ),
                )
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun selectFilter(filter: AppFilter) {
        _uiState.update { it.copy(selectedFilter = filter) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun toggleGlobalEnabled(enabled: Boolean) {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }

            val current = _uiState.value.config
            val updated = current.copy(globalEnabled = enabled)
            val result = runCatching {
                if (enabled) {
                    val active1x1Files = vaultStore.resolveActive1x1ThemeFiles(updated)
                    themeIconSync.applyAllFromVault(active1x1Files).getOrThrow()
                } else {
                    themeIconSync.removeIcons(updated.icons.keys).getOrThrow()
                }
                vaultStore.writeConfig(updated)
                withContext(Dispatchers.IO) {
                    HyperGridWidgetUpdater.refreshAllWidgets(getApplication())
                }
                LauncherRefreshController.triggerThemeReload(shell).getOrThrow()
            }

            result.onSuccess {
                vaultStore.appendDiagnosticLog(
                    tag = "GlobalToggle",
                    message = "globalEnabled=$enabled, count=${updated.icons.size}",
                    isError = false,
                    verboseEnabled = updated.verboseDiagnosticLog,
                )
                refreshHealthOnly()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        config = updated,
                        snackbarMessage = if (enabled) "已启用自定义图标并刷新桌面" else "已暂停自定义图标（私有仓库已保留全部图片）",
                    )
                }
            }.onFailure { err ->
                vaultStore.appendDiagnosticLog(
                    tag = "GlobalToggle",
                    message = err.stackTraceToString(),
                    isError = true,
                    verboseEnabled = true,
                )
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "切换失败：${err.message}")
                }
            }
        }
    }

    fun reapplyAllIcons() {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }

            val current = _uiState.value.config
            val updated = if (current.globalEnabled) current else current.copy(globalEnabled = true)
            val result = runCatching {
                val active1x1Files = vaultStore.resolveActive1x1ThemeFiles(updated)
                val applied = themeIconSync.applyAllFromVault(active1x1Files).getOrThrow()
                if (updated !== current) {
                    vaultStore.writeConfig(updated)
                }
                withContext(Dispatchers.IO) {
                    HyperGridWidgetUpdater.refreshAllWidgets(getApplication())
                }
                LauncherRefreshController.triggerThemeReload(shell).getOrThrow()
                applied
            }

            result.onSuccess { count ->
                vaultStore.appendDiagnosticLog(
                    tag = "ReapplyAll",
                    message = "reapplied $count icons to active theme directory",
                    isError = false,
                    verboseEnabled = updated.verboseDiagnosticLog,
                )
                refreshHealthOnly()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        config = updated,
                        snackbarMessage = if (count > 0) "已重新应用 $count 个图标并刷新桌面" else "当前无已替换图标",
                    )
                }
            }.onFailure { err ->
                vaultStore.appendDiagnosticLog(
                    tag = "ReapplyAll",
                    message = err.stackTraceToString(),
                    isError = true,
                    verboseEnabled = true,
                )
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "重新应用失败：${err.message}")
                }
            }
        }
    }

    fun saveCustomIcon(
        app: InstalledAppInfo,
        span: HyperIconProtocol.IconSpan,
        pngBytes: ByteArray,
        backgroundColorHex: String,
        curvature: Float,
        onSaved: () -> Unit,
    ) {
        viewModelScope.launch {
            if (span == HyperIconProtocol.IconSpan.SPAN_1X1 && !ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }

            val currentConfig = _uiState.value.config
            val result = runCatching {
                val validation = PngValidator.validateWithAndroidDecoder(
                    pngBytes,
                    expectedSpan = span,
                )
                if (validation is PngValidationResult.Invalid) {
                    error("PNG 校验失败：${validation.reason}")
                }

                val savedFile = vaultStore.saveVaultIcon(
                    packageName = app.packageName,
                    span = span,
                    pngBytes = pngBytes,
                )
                val availableSpans = vaultStore.listAvailableSpans(app.packageName)
                val newEntry = CustomIconEntry(
                    packageName = app.packageName,
                    backgroundColorHex = backgroundColorHex,
                    cornerCurvature = curvature,
                    activeSpan = span.code,
                    updatedAt = System.currentTimeMillis(),
                    availableSpans = availableSpans.map { it.code },
                )
                val updatedConfig = currentConfig.copy(
                    defaultCurvature = curvature,
                    icons = currentConfig.icons + (app.packageName to newEntry),
                )
                vaultStore.writeConfig(updatedConfig)

                if (span == HyperIconProtocol.IconSpan.SPAN_1X1 && updatedConfig.globalEnabled) {
                    themeIconSync.applyIcon(app.packageName, savedFile).getOrThrow()
                    LauncherRefreshController.triggerThemeReload(shell).getOrThrow()
                }
                withContext(Dispatchers.IO) {
                    HyperGridWidgetUpdater.refreshWidgetsForPackage(getApplication(), app.packageName)
                }
                Triple(updatedConfig, savedFile, availableSpans.toSet())
            }

            result.onSuccess { (updatedConfig, savedFile, spanSet) ->
                vaultStore.appendDiagnosticLog(
                    tag = "SaveIcon",
                    message = "saved ${app.packageName} span=${span.code}, active=${updatedConfig.globalEnabled}",
                    isError = false,
                    verboseEnabled = updatedConfig.verboseDiagnosticLog,
                )
                refreshHealthOnly()
                val prompt = if (span != HyperIconProtocol.IconSpan.SPAN_1X1) {
                    PendingPinPrompt(app = app, span = span)
                } else {
                    null
                }
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        config = updatedConfig,
                        previewFiles = state.previewFiles + (app.packageName to savedFile),
                        availableSpansByPkg = state.availableSpansByPkg + (app.packageName to spanSet),
                        pendingPinPrompt = prompt,
                        snackbarMessage = when {
                            span != HyperIconProtocol.IconSpan.SPAN_1X1 ->
                                "已保存 ${app.label}（${span.spanX}×${span.spanY}），可添加到桌面"
                            updatedConfig.globalEnabled ->
                                "已替换 ${app.label} 图标并刷新桌面"
                            else ->
                                "已保存 ${app.label} 至仓库（当前全局已暂停）"
                        },
                    )
                }
                onSaved()
            }.onFailure { err ->
                vaultStore.appendDiagnosticLog(
                    tag = "SaveIcon",
                    message = err.stackTraceToString(),
                    isError = true,
                    verboseEnabled = true,
                )
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "保存失败：${err.message}")
                }
            }
        }
    }

    fun pinWidgetToDesktop(
        app: InstalledAppInfo,
        span: HyperIconProtocol.IconSpan,
        showLabel: Boolean,
    ) {
        viewModelScope.launch {
            val appCtx = getApplication<Application>()
            val shortcutAllowed = withContext(Dispatchers.IO) {
                val root = if (_uiState.value.health.isRootGranted) shell else null
                HyperOsPinPermissionHelper.checkDesktopShortcutPermission(appCtx, root)
            }
            if (shortcutAllowed == false) {
                _uiState.update { state ->
                    state.copy(
                        health = state.health.copy(isDesktopShortcutAllowed = false),
                        snackbarMessage = "请先开启「桌面快捷方式」权限，或在桌面长按 → 添加小部件 → 搜索 HyperIcon",
                    )
                }
                return@launch
            }

            _uiState.update { it.copy(pendingPinPrompt = null) }
            val result = withContext(Dispatchers.IO) {
                HyperGridWidgetUpdater.requestPinWidget(
                    context = appCtx,
                    packageName = app.packageName,
                    span = span,
                    showLabel = showLabel,
                )
            }
            result.onSuccess { supported ->
                _uiState.update {
                    it.copy(
                        health = it.health.copy(isDesktopShortcutAllowed = shortcutAllowed),
                        snackbarMessage = if (supported) {
                            "已请求添加 ${app.label}（${span.spanX}×${span.spanY}），若未弹窗请检查「桌面快捷方式」权限"
                        } else {
                            "当前桌面不支持快捷添加，请长按桌面→添加小部件→搜索 HyperIcon"
                        },
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(snackbarMessage = "添加组件失败：${err.message}")
                }
            }
        }
    }

    fun dismissPinPrompt() {
        _uiState.update { it.copy(pendingPinPrompt = null) }
    }

    fun restoreDefaultIcon(app: InstalledAppInfo) {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }

            val currentConfig = _uiState.value.config
            val updatedConfig = currentConfig.copy(
                icons = currentConfig.icons - app.packageName,
            )

            val result = runCatching {
                themeIconSync.removeIcon(app.packageName).getOrThrow()
                vaultStore.deleteVaultIcons(app.packageName)
                vaultStore.writeConfig(updatedConfig)
                withContext(Dispatchers.IO) {
                    HyperGridWidgetUpdater.refreshWidgetsForPackage(getApplication(), app.packageName)
                }
                if (updatedConfig.globalEnabled) {
                    LauncherRefreshController.triggerThemeReload(shell).getOrThrow()
                }
            }

            result.onSuccess {
                vaultStore.appendDiagnosticLog(
                    tag = "RestoreIcon",
                    message = "restored ${app.packageName}",
                    isError = false,
                    verboseEnabled = updatedConfig.verboseDiagnosticLog,
                )
                refreshHealthOnly()
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        config = updatedConfig,
                        previewFiles = state.previewFiles - app.packageName,
                        availableSpansByPkg = state.availableSpansByPkg - app.packageName,
                        snackbarMessage = "已恢复 ${app.label} 默认图标",
                    )
                }
            }.onFailure { err ->
                vaultStore.appendDiagnosticLog(
                    tag = "RestoreIcon",
                    message = err.stackTraceToString(),
                    isError = true,
                    verboseEnabled = true,
                )
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "恢复失败：${err.message}")
                }
            }
        }
    }

    fun toggleVerboseLog(enabled: Boolean) {
        viewModelScope.launch {
            val updated = _uiState.value.config.copy(verboseDiagnosticLog = enabled)
            vaultStore.writeConfig(updated)
            _uiState.update {
                it.copy(
                    config = updated,
                    snackbarMessage = if (enabled) "已开启详细诊断日志（排错后请关闭）" else "已关闭详细诊断日志",
                )
            }
        }
    }

    fun refreshDiagnosticLog() {
        viewModelScope.launch {
            val text = vaultStore.readDiagnosticLog()
            _uiState.update { it.copy(diagnosticLog = text) }
        }
    }

    fun clearDiagnosticLog() {
        viewModelScope.launch {
            vaultStore.clearDiagnosticLog()
            _uiState.update {
                it.copy(diagnosticLog = "", snackbarMessage = "已清空诊断日志")
            }
        }
    }

    fun exportBackup(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true) }
            val resolver = getApplication<Application>().contentResolver
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    resolver.openOutputStream(uri)?.use { stream ->
                        backupManager.exportBackupToStream(stream).getOrThrow()
                    } ?: error("无法打开导出文件")
                }
            }
            result.onSuccess { report ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        snackbarMessage = "备份导出成功（共打包 ${report.exportedFileCount} 个文件）",
                    )
                }
            }.onFailure { err ->
                vaultStore.appendDiagnosticLog("BackupExport", err.stackTraceToString(), isError = true, verboseEnabled = true)
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "备份导出失败：${err.message}")
                }
            }
        }
    }

    fun importBackup(uri: Uri) {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }
            val resolver = getApplication<Application>().contentResolver
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    resolver.openInputStream(uri)?.use { stream ->
                        backupManager.importBackupFromStream(stream).getOrThrow()
                    } ?: error("无法读取备份文件")
                }
            }
            result.onSuccess { report ->
                val newConfig = vaultStore.readConfig()
                val previews = vaultStore.resolveActiveVaultFiles(newConfig)
                val spansMap = vaultStore.listAllAvailableSpans()
                withContext(Dispatchers.IO) {
                    HyperGridWidgetUpdater.refreshAllWidgets(getApplication())
                }
                if (newConfig.globalEnabled && report.syncedToThemeDir > 0) {
                    LauncherRefreshController.triggerThemeReload(shell)
                }
                refreshHealthOnly()
                val skipNote = if (report.skippedEntries > 0) "，跳过无效项 ${report.skippedEntries}" else ""
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        config = newConfig,
                        previewFiles = previews,
                        availableSpansByPkg = spansMap,
                        snackbarMessage = "还原成功：${report.restoredIconCount} 个图标$skipNote",
                    )
                }
            }.onFailure { err ->
                vaultStore.appendDiagnosticLog("BackupImport", err.stackTraceToString(), isError = true, verboseEnabled = true)
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "还原失败：${err.message}")
                }
            }
        }
    }

    fun refreshLauncherNow() {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }
            LauncherRefreshController.triggerThemeReload(shell).onSuccess {
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "已发送桌面刷新广播")
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "刷新失败：${err.message}")
                }
            }
        }
    }

    fun fallbackForceStopLauncher() {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }
            LauncherRefreshController.fallbackForceStopLauncher(shell).onSuccess {
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "已重启系统桌面进程")
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "重启失败：${err.message}")
                }
            }
        }
    }

    private suspend fun collectEnvironmentHealth(rootGranted: Boolean): EnvironmentHealth {
        val pkgInfo = runCatching {
            getApplication<Application>().packageManager.getPackageInfo(
                HyperIconProtocol.MIUI_HOME_PACKAGE,
                0,
            )
        }.getOrNull()

        val dirStatus = if (rootGranted) {
            themeIconSync.probeActiveDirectory().getOrNull()
        } else {
            null
        }
        val widgetCount = withContext(Dispatchers.IO) {
            HyperGridWidgetUpdater.getAllActiveWidgetIds(getApplication()).size
        }
        val shortcutAllowed = withContext(Dispatchers.IO) {
            HyperOsPinPermissionHelper.checkDesktopShortcutPermission(
                context = getApplication(),
                shell = if (rootGranted) shell else null,
            )
        }

        return EnvironmentHealth(
            isRootGranted = rootGranted,
            miuiHomeVersionName = pkgInfo?.versionName.orEmpty(),
            miuiHomeVersionCode = pkgInfo?.longVersionCode ?: 0L,
            activeDirExists = dirStatus?.exists ?: false,
            activeDirContext = dirStatus?.selinuxContext.orEmpty(),
            activeOverrideCount = dirStatus?.pngCount ?: 0,
            deployedWidgetCount = widgetCount,
            isDesktopShortcutAllowed = shortcutAllowed,
        )
    }

    private suspend fun refreshHealthOnly() {
        val currentRoot = _uiState.value.health.isRootGranted
        val health = collectEnvironmentHealth(currentRoot)
        _uiState.update { it.copy(health = health) }
    }

    private fun ensureRootForMutation(): Boolean {
        if (_uiState.value.health.isRootGranted) return true
        _uiState.update {
            it.copy(snackbarMessage = "未获取 KernelSU Root 权限，请在管理器中授权后重启应用")
        }
        return false
    }
}
