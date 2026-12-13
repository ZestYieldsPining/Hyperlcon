package com.hypericon.app.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.highcapable.yukihookapi.YukiHookAPI
import com.hypericon.app.backup.IconBackupManager
import com.hypericon.app.data.AppListRepository
import com.hypericon.app.data.CircuitBreakerState
import com.hypericon.app.data.CustomIconEntry
import com.hypericon.app.data.DexKitCacheSummary
import com.hypericon.app.data.HyperIconConfig
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.data.InstalledAppInfo
import com.hypericon.app.data.OrphanCleanupManager
import com.hypericon.app.root.LauncherRefreshController
import com.hypericon.app.root.LibsuRootShellClient
import com.hypericon.app.root.MiuiHomeStorageSync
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
    DUAL("双开"),
    SYSTEM("系统"),
}

data class HyperIconUiState(
    val isLoading: Boolean = true,
    val isBusy: Boolean = false,
    val apps: List<InstalledAppInfo> = emptyList(),
    val config: HyperIconConfig = HyperIconConfig(),
    val circuitBreaker: CircuitBreakerState = CircuitBreakerState(),
    val dexKitSummary: DexKitCacheSummary? = null,
    val isRootGranted: Boolean = false,
    val isModuleActive: Boolean = false,
    val dualChannelSucceeded: Boolean = false,
    val moduleLog: String = "",
    val searchQuery: String = "",
    val selectedFilter: AppFilter = AppFilter.ALL,
    val previewFiles: Map<String, File> = emptyMap(),
    val snackbarMessage: String? = null,
)

class HyperIconViewModel(application: Application) : AndroidViewModel(application) {

    private val shell = LibsuRootShellClient()
    private val storageSync = MiuiHomeStorageSync(application, shell)
    private val appListRepository = AppListRepository(application, shell)
    private val backupManager = IconBackupManager(File(application.cacheDir, "backup"), storageSync)
    val iconLoader = AppIconLoader(application)

    private var orphanCleanupDone = false

    private val _uiState = MutableStateFlow(
        HyperIconUiState(isModuleActive = YukiHookAPI.Status.isModuleActive),
    )
    val uiState: StateFlow<HyperIconUiState> = _uiState.asStateFlow()

    init {
        loadInitialData()
    }

    fun loadInitialData() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val rootGranted = shell.isRootGranted()
            val moduleActive = YukiHookAPI.Status.isModuleActive
            val loadResult = appListRepository.loadAllApps()

            if (!rootGranted) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        apps = loadResult.apps,
                        isRootGranted = false,
                        isModuleActive = moduleActive,
                        dualChannelSucceeded = loadResult.dualChannelSucceeded,
                    )
                }
                return@launch
            }

            if (!orphanCleanupDone) {
                orphanCleanupDone = true
                OrphanCleanupManager.cleanupIfNeeded(loadResult, storageSync)
            }

            val config = storageSync.readConfig().getOrDefault(HyperIconConfig())
            val breaker = storageSync.readCircuitBreakerState().getOrDefault(CircuitBreakerState())
            val dexKit = storageSync.readDexKitCacheSummary().getOrNull()
            val previews = syncAllPreviews(config)

            _uiState.update {
                it.copy(
                    isLoading = false,
                    apps = loadResult.apps,
                    config = config,
                    circuitBreaker = breaker,
                    dexKitSummary = dexKit,
                    isRootGranted = true,
                    isModuleActive = moduleActive,
                    dualChannelSucceeded = loadResult.dualChannelSucceeded,
                    previewFiles = previews,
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
            val result = storageSync.writeConfig(updated)
            result.onSuccess {
                LauncherRefreshController.sendRefreshBroadcast(
                    context = getApplication(),
                    actionType = HyperIconProtocol.RefreshActionType.TOGGLE_GLOBAL,
                    globalEnabled = enabled,
                )
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        config = updated,
                        snackbarMessage = if (enabled) "已恢复自定义图标" else "已暂停自定义图标（保留所有图片与配置）",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "切换失败：${err.message}")
                }
            }
        }
    }

    fun saveCustomIcon(
        app: InstalledAppInfo,
        pngBytes: ByteArray,
        backgroundColorHex: String,
        hideDualBadge: Boolean,
        onSaved: () -> Unit,
    ) {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }

            val currentConfig = _uiState.value.config
            val newEntry = CustomIconEntry(
                packageName = app.packageName,
                userId = app.userId,
                hideDualBadge = if (app.isDualApp) hideDualBadge else true,
                backgroundColorHex = backgroundColorHex,
                activeSpan = HyperIconProtocol.IconSpan.SPAN_1X1.code,
                updatedAt = System.currentTimeMillis(),
            )
            val updatedConfig = currentConfig.copy(
                icons = currentConfig.icons + (app.key to newEntry),
            )

            val saveResult = storageSync.saveIconAndConfig(
                packageName = app.packageName,
                userId = app.userId,
                span = HyperIconProtocol.IconSpan.SPAN_1X1,
                pngBytes = pngBytes,
                updatedConfig = updatedConfig,
            )

            saveResult.onSuccess {
                val previewFile = storageSync.syncIconToPreviewCache(
                    packageName = app.packageName,
                    userId = app.userId,
                    span = HyperIconProtocol.IconSpan.SPAN_1X1,
                ).getOrNull()

                LauncherRefreshController.sendRefreshBroadcast(
                    context = getApplication(),
                    actionType = HyperIconProtocol.RefreshActionType.UPDATE,
                    packageName = app.packageName,
                    userId = app.userId,
                    span = HyperIconProtocol.IconSpan.SPAN_1X1,
                )

                _uiState.update { state ->
                    val nextPreviews = if (previewFile != null) {
                        state.previewFiles + (app.key to previewFile)
                    } else {
                        state.previewFiles
                    }
                    state.copy(
                        isBusy = false,
                        config = updatedConfig,
                        previewFiles = nextPreviews,
                        snackbarMessage = "已更新 ${app.label} 图标",
                    )
                }
                onSaved()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "保存失败：${err.message}")
                }
            }
        }
    }

    fun restoreDefaultIcon(app: InstalledAppInfo) {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }

            val currentConfig = _uiState.value.config
            val updatedConfig = currentConfig.copy(
                icons = currentConfig.icons - app.key,
            )

            val deleteResult = storageSync.deleteIconAndUpdateConfig(
                packageName = app.packageName,
                userId = app.userId,
                updatedConfig = updatedConfig,
            )

            deleteResult.onSuccess {
                _uiState.value.previewFiles[app.key]?.delete()
                LauncherRefreshController.sendRefreshBroadcast(
                    context = getApplication(),
                    actionType = HyperIconProtocol.RefreshActionType.RESTORE,
                    packageName = app.packageName,
                    userId = app.userId,
                    span = HyperIconProtocol.IconSpan.SPAN_1X1,
                )
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        config = updatedConfig,
                        previewFiles = state.previewFiles - app.key,
                        snackbarMessage = "已恢复 ${app.label} 默认图标",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "恢复失败：${err.message}")
                }
            }
        }
    }

    fun resetCircuitBreaker() {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }
            storageSync.resetCircuitBreaker().onSuccess {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        circuitBreaker = CircuitBreakerState(),
                        snackbarMessage = "已重置熔断状态，重启桌面后生效",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "重置失败：${err.message}")
                }
            }
        }
    }

    fun toggleDebugLog(enabled: Boolean) {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }
            val updated = _uiState.value.config.copy(debugLogEnabled = enabled)
            storageSync.writeConfig(updated).onSuccess {
                LauncherRefreshController.sendRefreshBroadcast(
                    context = getApplication(),
                    actionType = HyperIconProtocol.RefreshActionType.RELOAD_ALL,
                    debugLogEnabled = enabled,
                )
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        config = updated,
                        snackbarMessage = if (enabled) "已开启详细调试日志（排错后请关闭以保持零写盘）" else "已关闭详细调试日志",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "设置失败：${err.message}")
                }
            }
        }
    }

    fun refreshModuleLog() {
        viewModelScope.launch {
            if (!_uiState.value.isRootGranted) return@launch
            val text = storageSync.readModuleLog().getOrDefault("")
            _uiState.update { it.copy(moduleLog = text) }
        }
    }

    fun clearModuleLog() {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            storageSync.clearModuleLog().onSuccess {
                _uiState.update {
                    it.copy(moduleLog = "", snackbarMessage = "已清空模块日志")
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(snackbarMessage = "清空日志失败：${err.message}")
                }
            }
        }
    }

    fun exportBackup(uri: Uri) {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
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
                val newConfig = storageSync.readConfig().getOrDefault(HyperIconConfig())
                val previews = syncAllPreviews(newConfig)
                LauncherRefreshController.sendRefreshBroadcast(
                    context = getApplication(),
                    actionType = HyperIconProtocol.RefreshActionType.RELOAD_ALL,
                )
                val skipNote = if (report.skippedEntries > 0) "，跳过无效项 ${report.skippedEntries}" else ""
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        config = newConfig,
                        previewFiles = previews,
                        snackbarMessage = "还原成功：${report.restoredIconCount} 个图标$skipNote",
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "还原失败：${err.message}")
                }
            }
        }
    }

    fun fallbackRestartLauncher() {
        viewModelScope.launch {
            if (!ensureRootForMutation()) return@launch
            _uiState.update { it.copy(isBusy = true) }
            LauncherRefreshController.fallbackRestartLauncher(shell).onSuccess {
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "已清理图标缓存并重启桌面")
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isBusy = false, snackbarMessage = "重启桌面失败：${err.message}")
                }
            }
        }
    }

    private suspend fun syncAllPreviews(config: HyperIconConfig): Map<String, File> {
        if (config.icons.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, File>(config.icons.size)
        for ((key, entry) in config.icons) {
            val span = HyperIconProtocol.IconSpan.fromCodeOrDefault(entry.activeSpan)
            val file = storageSync.syncIconToPreviewCache(entry.packageName, entry.userId, span)
                .getOrNull()
            if (file != null) {
                result[key] = file
            }
        }
        return result
    }

    private fun ensureRootForMutation(): Boolean {
        if (_uiState.value.isRootGranted) return true
        _uiState.update {
            it.copy(snackbarMessage = "未获取 KernelSU Root 权限，请在管理器中授权后重试")
        }
        return false
    }
}
