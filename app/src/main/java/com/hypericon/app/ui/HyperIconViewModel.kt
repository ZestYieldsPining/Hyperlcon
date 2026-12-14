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
import com.hypericon.app.root.LargeIconSync
import com.hypericon.app.root.LauncherRefreshController
import com.hypericon.app.root.LibsuRootShellClient
import com.hypericon.app.root.PngValidationResult
import com.hypericon.app.root.PngValidator
import com.hypericon.app.root.ThemeIconSync
import com.hypericon.app.ui.crop.AdaptiveLargeIconGenerator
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
    REPLACED("已修改"),
    DUAL("含双开"),
    SYSTEM("系统"),
}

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
    val snackbarMessage: String? = null,
)

class HyperIconViewModel(application: Application) : AndroidViewModel(application) {

    private val shell = LibsuRootShellClient()
    private val vaultStore = IconVaultStore(application)
    private val themeIconSync = ThemeIconSync(shell)
    private val largeIconSync = LargeIconSync(
        shell = shell,
        stageDir = File(application.cacheDir, "large_icon_stage"),
    )
    private val appListRepository = AppListRepository(application, shell)
    private val backupManager = IconBackupManager(
        cacheDir = File(application.cacheDir, "backup"),
        vaultStore = vaultStore,
        themeIconSync = themeIconSync,
    )
    private val apkPath: String
        get() = getApplication<Application>().applicationInfo.sourceDir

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

            val rootGranted = themeIconSync.isRootGranted()
            val loadResult = appListRepository.loadAllApps(queryDualSpace = rootGranted)
            val health = collectEnvironmentHealth(rootGranted)

            if (!orphanCleanupDone) {
                orphanCleanupDone = true
                OrphanCleanupManager.cleanupIfNeeded(
                    apps = loadResult.apps,
                    vaultStore = vaultStore,
                    themeIconSync = if (rootGranted) themeIconSync else null,
                    largeIconSync = if (rootGranted) largeIconSync else null,
                    launcherMode = health.launcherMode,
                    apkPath = apkPath,
                )
            }

            val config = vaultStore.readConfig()
            val previews = vaultStore.resolveActiveVaultFiles(config)
            val spansMap = vaultStore.listAllAvailableSpans()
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
            val mode = currentLauncherMode()
            val updated = current.copy(globalEnabled = enabled)
            val result = runCatching {
                if (enabled) {
                    val active1x1Files = vaultStore.resolveActive1x1ThemeFiles(updated)
                    themeIconSync.applyAllFromVault(active1x1Files).getOrThrow()

                    regenerateAutoAdaptedLargeIconsIfNeeded(updated)
                    val activeLargeFiles = vaultStore.resolveActiveLargeIconFiles(updated)
                    if (activeLargeFiles.isNotEmpty()) {
                        largeIconSync.applyBatchFromVault(apkPath, mode, activeLargeFiles).getOrThrow()
                    }
                } else {
                    themeIconSync.removeIcons(updated.icons.keys).getOrThrow()
                    val largePkgs = updated.icons.values
                        .filter { it.activeSpan != HyperIconProtocol.IconSpan.SPAN_1X1.code }
                        .map { it.packageName }
                    if (largePkgs.isNotEmpty()) {
                        largeIconSync.removeBatchAndShrink(apkPath, mode, largePkgs).getOrThrow()
                    }
                }
                vaultStore.writeConfig(updated)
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
                        snackbarMessage = if (enabled) "已启用全部自定义图标" else "已暂停自定义图标（私有仓库已保留全部图片）",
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
            val mode = currentLauncherMode()
            val updated = if (current.globalEnabled) current else current.copy(globalEnabled = true)
            val result = runCatching {
                val active1x1Files = vaultStore.resolveActive1x1ThemeFiles(updated)
                val applied1x1 = themeIconSync.applyAllFromVault(active1x1Files).getOrThrow()

                regenerateAutoAdaptedLargeIconsIfNeeded(updated)
                val activeLargeFiles = vaultStore.resolveActiveLargeIconFiles(updated)
                val appliedLarge = if (activeLargeFiles.isNotEmpty()) {
                    largeIconSync.applyBatchFromVault(apkPath, mode, activeLargeFiles).getOrThrow()
                } else {
                    0
                }

                if (updated !== current) {
                    vaultStore.writeConfig(updated)
                }
                if (applied1x1 > 0 || appliedLarge > 0) {
                    LauncherRefreshController.triggerThemeReload(shell).getOrThrow()
                }
                applied1x1 + appliedLarge
            }

            result.onSuccess { totalApplied ->
                vaultStore.appendDiagnosticLog(
                    tag = "ReapplyAll",
                    message = "reapplied $totalApplied icon targets (1x1 + large)",
                    isError = false,
                    verboseEnabled = updated.verboseDiagnosticLog,
                )
                refreshHealthOnly()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        config = updated,
                        snackbarMessage = if (totalApplied > 0) {
                            "已重新应用全部自定义图标（含大图标）"
                        } else {
                            "当前无已替换图标"
                        },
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
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }

            val currentConfig = _uiState.value.config
            val existingEntry = currentConfig.icons[app.packageName]
            val previousSpan = existingEntry?.activeSpan
            val mode = currentLauncherMode()
            val updatedAt = System.currentTimeMillis()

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
                val updatedCustomSpans = (existingEntry?.customImageSpans.orEmpty() + span.code)
                    .mapNotNull { HyperIconProtocol.IconSpan.fromCodeOrNull(it) }
                    .distinct()
                    .sortedBy { it.ordinal }
                    .map { it.code }
                if (span == HyperIconProtocol.IconSpan.SPAN_1X1) {
                    // Remove stale auto-generated large icons so future auto-adaptation picks up the new 1x1 art.
                    HyperIconProtocol.IconSpan.entries
                        .filter { it != HyperIconProtocol.IconSpan.SPAN_1X1 && it.code !in updatedCustomSpans }
                        .forEach { autoSpan -> vaultStore.deleteVaultIcon(app.packageName, autoSpan) }
                }

                val availableSpans = vaultStore.listAvailableSpans(app.packageName)
                val newEntry = CustomIconEntry(
                    packageName = app.packageName,
                    backgroundColorHex = backgroundColorHex,
                    cornerCurvature = curvature,
                    activeSpan = span.code,
                    updatedAt = updatedAt,
                    availableSpans = availableSpans.map { it.code },
                    customImageSpans = updatedCustomSpans,
                )
                val updatedConfig = currentConfig.copy(
                    defaultCurvature = curvature,
                    icons = currentConfig.icons + (app.packageName to newEntry),
                )
                vaultStore.writeConfig(updatedConfig)

                var largeConvertOk: Boolean? = null
                if (updatedConfig.globalEnabled) {
                    if (span == HyperIconProtocol.IconSpan.SPAN_1X1) {
                        if (previousSpan != null && previousSpan != HyperIconProtocol.IconSpan.SPAN_1X1.code) {
                            largeIconSync.removeLargeIconAndShrinkTo1x1(apkPath, mode, app.packageName)
                        }
                        themeIconSync.applyIcon(app.packageName, savedFile).getOrThrow()
                        LauncherRefreshController.triggerThemeReload(shell).getOrThrow()
                    } else {
                        val applyRes = largeIconSync.applyLargeIcon(
                            apkPath = apkPath,
                            mode = mode,
                            packageName = app.packageName,
                            span = span,
                            vaultPngFile = savedFile,
                            updatedAt = updatedAt,
                        ).getOrThrow()
                        largeConvertOk = applyRes.conversionSucceeded
                    }
                }
                SaveOutcome(updatedConfig, savedFile, availableSpans.toSet(), largeConvertOk)
            }

            result.onSuccess { outcome ->
                vaultStore.appendDiagnosticLog(
                    tag = "SaveIcon",
                    message = "saved ${app.packageName} span=${span.code}, active=${outcome.config.globalEnabled}, convertOk=${outcome.largeConvertOk}",
                    isError = false,
                    verboseEnabled = outcome.config.verboseDiagnosticLog,
                )
                refreshHealthOnly()
                val msg = when {
                    !outcome.config.globalEnabled ->
                        "已保存 ${app.label}（${span.spanX}×${span.spanY}）至仓库（全局已暂停）"
                    span == HyperIconProtocol.IconSpan.SPAN_1X1 ->
                        "已替换 ${app.label}（1×1）并刷新桌面"
                    outcome.largeConvertOk == true ->
                        "已将 ${app.label} 原地变为 ${span.spanX}×${span.spanY} 大图标"
                    else ->
                        "已保存 ${app.label}（${span.spanX}×${span.spanY}），请将该应用放在桌面主屏且留出空位后点击尺寸标签切换"
                }
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        config = outcome.config,
                        previewFiles = state.previewFiles + (app.packageName to outcome.savedFile),
                        availableSpansByPkg = state.availableSpansByPkg + (app.packageName to outcome.spanSet),
                        snackbarMessage = msg,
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

    fun switchActiveSpan(app: InstalledAppInfo, targetSpan: HyperIconProtocol.IconSpan) {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            val currentConfig = _uiState.value.config
            val currentEntry = currentConfig.icons[app.packageName]
            val currentSpan = currentEntry?.activeSpan
                ?.let { HyperIconProtocol.IconSpan.fromCodeOrNull(it) }
                ?: HyperIconProtocol.IconSpan.SPAN_1X1
            if (currentSpan == targetSpan) return@launch

            _uiState.update { it.copy(isBusy = true) }
            val mode = currentLauncherMode()
            val updatedAt = System.currentTimeMillis()
            val customImageSpans = currentEntry?.customImageSpans.orEmpty()
                .mapNotNull { HyperIconProtocol.IconSpan.fromCodeOrNull(it) }
                .distinct()
                .sortedBy { it.ordinal }
                .map { it.code }

            val result = runCatching {
                if (targetSpan == HyperIconProtocol.IconSpan.SPAN_1X1) {
                    largeIconSync.removeLargeIconAndShrinkTo1x1(apkPath, mode, app.packageName)
                    val custom1x1File = if (HyperIconProtocol.IconSpan.SPAN_1X1.code in customImageSpans) {
                        vaultStore.getVaultIconFile(app.packageName, HyperIconProtocol.IconSpan.SPAN_1X1)
                    } else {
                        null
                    }
                    when {
                        custom1x1File != null -> {
                            val updatedEntry = (currentEntry ?: CustomIconEntry(packageName = app.packageName)).copy(
                                activeSpan = HyperIconProtocol.IconSpan.SPAN_1X1.code,
                                updatedAt = updatedAt,
                                customImageSpans = customImageSpans,
                            )
                            val updatedConfig = currentConfig.copy(
                                icons = currentConfig.icons + (app.packageName to updatedEntry),
                            )
                            vaultStore.writeConfig(updatedConfig)
                            if (updatedConfig.globalEnabled) {
                                themeIconSync.applyIcon(app.packageName, custom1x1File).getOrThrow()
                                LauncherRefreshController.triggerThemeReload(shell).getOrThrow()
                            }
                            SwitchOutcome(
                                config = updatedConfig,
                                previewFile = custom1x1File,
                                spanSet = vaultStore.listAvailableSpans(app.packageName).toSet(),
                                largeConvertOk = null,
                            )
                        }
                        customImageSpans.isEmpty() -> {
                            vaultStore.deleteVaultIcons(app.packageName)
                            themeIconSync.removeIcon(app.packageName)
                            val updatedConfig = currentConfig.copy(
                                icons = currentConfig.icons - app.packageName,
                            )
                            vaultStore.writeConfig(updatedConfig)
                            if (updatedConfig.globalEnabled) {
                                LauncherRefreshController.triggerThemeReload(shell).getOrThrow()
                            }
                            SwitchOutcome(
                                config = updatedConfig,
                                previewFile = null,
                                spanSet = emptySet(),
                                largeConvertOk = null,
                            )
                        }
                        else -> {
                            themeIconSync.removeIcon(app.packageName)
                            val updatedEntry = currentEntry!!.copy(
                                activeSpan = HyperIconProtocol.IconSpan.SPAN_1X1.code,
                                updatedAt = updatedAt,
                                customImageSpans = customImageSpans,
                            )
                            val updatedConfig = currentConfig.copy(
                                icons = currentConfig.icons + (app.packageName to updatedEntry),
                            )
                            vaultStore.writeConfig(updatedConfig)
                            if (updatedConfig.globalEnabled) {
                                LauncherRefreshController.triggerThemeReload(shell).getOrThrow()
                            }
                            SwitchOutcome(
                                config = updatedConfig,
                                previewFile = vaultStore.resolveBestVaultFileForSpan(
                                    app.packageName,
                                    HyperIconProtocol.IconSpan.SPAN_1X1,
                                ),
                                spanSet = vaultStore.listAvailableSpans(app.packageName).toSet(),
                                largeConvertOk = null,
                            )
                        }
                    }
                } else {
                    val hasCustomTarget = targetSpan.code in customImageSpans
                    val existingCustomFile = if (hasCustomTarget) {
                        vaultStore.getVaultIconFile(app.packageName, targetSpan)
                    } else {
                        null
                    }
                    val targetFile = existingCustomFile ?: generateAndSaveAutoLargeIcon(
                        packageName = app.packageName,
                        targetSpan = targetSpan,
                        customImageSpans = customImageSpans,
                        curvature = currentEntry?.cornerCurvature ?: currentConfig.defaultCurvature,
                    )

                    val availableSpans = vaultStore.listAvailableSpans(app.packageName)
                    val baseEntry = currentEntry ?: CustomIconEntry(
                        packageName = app.packageName,
                        cornerCurvature = currentConfig.defaultCurvature,
                    )
                    val updatedEntry = baseEntry.copy(
                        activeSpan = targetSpan.code,
                        updatedAt = updatedAt,
                        availableSpans = availableSpans.map { it.code },
                        customImageSpans = customImageSpans,
                    )
                    val updatedConfig = currentConfig.copy(
                        icons = currentConfig.icons + (app.packageName to updatedEntry),
                    )
                    vaultStore.writeConfig(updatedConfig)

                    var largeConvertOk: Boolean? = null
                    if (updatedConfig.globalEnabled) {
                        val res = largeIconSync.applyLargeIcon(
                            apkPath = apkPath,
                            mode = mode,
                            packageName = app.packageName,
                            span = targetSpan,
                            vaultPngFile = targetFile,
                            updatedAt = updatedAt,
                        ).getOrThrow()
                        largeConvertOk = res.conversionSucceeded
                    }
                    SwitchOutcome(
                        config = updatedConfig,
                        previewFile = targetFile,
                        spanSet = availableSpans.toSet(),
                        largeConvertOk = largeConvertOk,
                    )
                }
            }

            result.onSuccess { outcome ->
                refreshHealthOnly()
                val msg = when {
                    !outcome.config.globalEnabled ->
                        "已设为 ${targetSpan.spanX}×${targetSpan.spanY}（当前全局已暂停）"
                    targetSpan == HyperIconProtocol.IconSpan.SPAN_1X1 ->
                        "已将 ${app.label} 切回 1×1 并刷新桌面"
                    outcome.largeConvertOk == true ->
                        "已将 ${app.label} 设为 ${targetSpan.spanX}×${targetSpan.spanY}"
                    else ->
                        "未能原地切换，请确认 ${app.label} 位于桌面主屏（非文件夹/底栏）且周围有空位"
                }
                _uiState.update { state ->
                    val nextPreviews = if (outcome.previewFile != null) {
                        state.previewFiles + (app.packageName to outcome.previewFile)
                    } else {
                        state.previewFiles - app.packageName
                    }
                    val nextSpans = if (outcome.spanSet.isNotEmpty()) {
                        state.availableSpansByPkg + (app.packageName to outcome.spanSet)
                    } else {
                        state.availableSpansByPkg - app.packageName
                    }
                    state.copy(
                        isBusy = false,
                        config = outcome.config,
                        previewFiles = nextPreviews,
                        availableSpansByPkg = nextSpans,
                        snackbarMessage = msg,
                    )
                }
            }.onFailure { err ->
                vaultStore.appendDiagnosticLog("SwitchSpan", err.stackTraceToString(), isError = true, verboseEnabled = true)
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "切换尺寸失败：${err.message}")
                }
            }
        }
    }

    fun restoreDefaultIcon(app: InstalledAppInfo) {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }

            val currentConfig = _uiState.value.config
            val mode = currentLauncherMode()
            val updatedConfig = currentConfig.copy(
                icons = currentConfig.icons - app.packageName,
            )

            val result = runCatching {
                themeIconSync.removeIcon(app.packageName).getOrThrow()
                largeIconSync.removeLargeIconAndShrinkTo1x1(apkPath, mode, app.packageName)
                vaultStore.deleteVaultIcons(app.packageName)
                vaultStore.writeConfig(updatedConfig)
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
            val mode = currentLauncherMode()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val report = resolver.openInputStream(uri)?.use { stream ->
                        backupManager.importBackupFromStream(stream).getOrThrow()
                    } ?: error("无法读取备份文件")

                    val newConfig = vaultStore.readConfig()
                    if (newConfig.globalEnabled) {
                        val activeLargeFiles = vaultStore.resolveActiveLargeIconFiles(newConfig)
                        if (activeLargeFiles.isNotEmpty()) {
                            largeIconSync.applyBatchFromVault(apkPath, mode, activeLargeFiles)
                        }
                    }
                    report
                }
            }
            result.onSuccess { report ->
                val newConfig = vaultStore.readConfig()
                val previews = vaultStore.resolveActiveVaultFiles(newConfig)
                val spansMap = vaultStore.listAllAvailableSpans()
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
        val appCtx = getApplication<Application>()
        val pkgInfo = runCatching {
            appCtx.packageManager.getPackageInfo(
                HyperIconProtocol.MIUI_HOME_PACKAGE,
                0,
            )
        }.getOrNull()

        val dirStatus = if (rootGranted) {
            themeIconSync.probeActiveDirectory().getOrNull()
        } else {
            null
        }
        val largeStatus = largeIconSync.probeEnvironment(appCtx)

        return EnvironmentHealth(
            isRootGranted = rootGranted,
            miuiHomeVersionName = pkgInfo?.versionName.orEmpty(),
            miuiHomeVersionCode = pkgInfo?.longVersionCode ?: 0L,
            activeDirExists = dirStatus?.exists ?: false,
            activeDirContext = dirStatus?.selinuxContext.orEmpty(),
            activeOverrideCount = dirStatus?.pngCount ?: 0,
            supportsNativeLargeIcon = largeStatus.supported,
            launcherMode = largeStatus.launcherMode,
            activeLargeIconCount = largeStatus.activeCount,
        )
    }

    private suspend fun refreshHealthOnly() {
        val currentRoot = _uiState.value.health.isRootGranted
        val health = collectEnvironmentHealth(currentRoot)
        _uiState.update { it.copy(health = health) }
    }

    private fun currentLauncherMode(): String =
        HyperIconProtocol.sanitizeLauncherMode(_uiState.value.health.launcherMode)

    private suspend fun regenerateAutoAdaptedLargeIconsIfNeeded(config: HyperIconConfig) {
        for (entry in config.icons.values) {
            val activeSpan = HyperIconProtocol.IconSpan.fromCodeOrDefault(entry.activeSpan)
            if (activeSpan == HyperIconProtocol.IconSpan.SPAN_1X1) continue
            if (activeSpan.code in entry.customImageSpans) continue
            runCatching {
                generateAndSaveAutoLargeIcon(
                    packageName = entry.packageName,
                    targetSpan = activeSpan,
                    customImageSpans = entry.customImageSpans,
                    curvature = entry.cornerCurvature,
                )
            }
        }
    }

    private suspend fun generateAndSaveAutoLargeIcon(
        packageName: String,
        targetSpan: HyperIconProtocol.IconSpan,
        customImageSpans: Collection<String>,
        curvature: Float,
    ): File {
        val custom1x1File = if (HyperIconProtocol.IconSpan.SPAN_1X1.code in customImageSpans) {
            vaultStore.getVaultIconFile(packageName, HyperIconProtocol.IconSpan.SPAN_1X1)
        } else {
            null
        }
        val generatedBytes = withContext(Dispatchers.Default) {
            AdaptiveLargeIconGenerator.generateFromAppOrCustom1x1(
                context = getApplication(),
                packageName = packageName,
                custom1x1File = custom1x1File,
                span = targetSpan,
                applySquircleMask = !LargeIconSync.ENABLE_SYSTEM_ICON_MASK,
                curvature = curvature,
            )
        }
        val validation = PngValidator.validateWithAndroidDecoder(
            generatedBytes,
            expectedSpan = targetSpan,
        )
        if (validation is PngValidationResult.Invalid) {
            error("自适应大图标生成失败：${validation.reason}")
        }
        return vaultStore.saveVaultIcon(
            packageName = packageName,
            span = targetSpan,
            pngBytes = generatedBytes,
        )
    }

    private fun ensureRootForMutation(): Boolean {
        if (_uiState.value.health.isRootGranted) return true
        _uiState.update {
            it.copy(snackbarMessage = "未获取 KernelSU Root 权限，请在管理器中授权后重启应用")
        }
        return false
    }

    private data class SaveOutcome(
        val config: HyperIconConfig,
        val savedFile: File,
        val spanSet: Set<HyperIconProtocol.IconSpan>,
        val largeConvertOk: Boolean?,
    )

    private data class SwitchOutcome(
        val config: HyperIconConfig,
        val previewFile: File?,
        val spanSet: Set<HyperIconProtocol.IconSpan>,
        val largeConvertOk: Boolean?,
    )
}
