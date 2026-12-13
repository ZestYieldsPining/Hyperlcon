package com.hypericon.app.ui

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.data.InstalledAppInfo
import com.hypericon.app.ui.crop.IconCropScreen
import com.hypericon.app.ui.theme.HyperIconTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface HyperIconRoute {
    data object AppList : HyperIconRoute
    data class Cropper(val app: InstalledAppInfo, val imageUri: Uri) : HyperIconRoute
    data object Settings : HyperIconRoute
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            HyperIconTheme {
                HyperIconRoot()
            }
        }
    }
}

@Composable
private fun HyperIconRoot(
    viewModel: HyperIconViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    var currentRoute by remember { mutableStateOf<HyperIconRoute>(HyperIconRoute.AppList) }
    var pendingCropApp by remember { mutableStateOf<InstalledAppInfo?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val targetApp = pendingCropApp
        pendingCropApp = null
        if (uri != null && targetApp != null) {
            currentRoute = HyperIconRoute.Cropper(targetApp, uri)
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackup(uri)
        }
    }

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            viewModel.importBackup(uri)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeSnackbar()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshWidgetHealth()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = currentRoute !is HyperIconRoute.AppList && !uiState.isBusy) {
        currentRoute = HyperIconRoute.AppList
    }

    when (val route = currentRoute) {
        HyperIconRoute.AppList -> {
            AppListScreen(
                uiState = uiState,
                iconLoader = viewModel.iconLoader,
                snackbarHostState = snackbarHostState,
                onSearchQueryChange = viewModel::updateSearchQuery,
                onSelectFilter = viewModel::selectFilter,
                onToggleGlobalEnabled = viewModel::toggleGlobalEnabled,
                onSelectAppForCustomIcon = { app ->
                    pendingCropApp = app
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
                onRestoreApp = viewModel::restoreDefaultIcon,
                onPinWidget = viewModel::pinWidgetToDesktop,
                onDismissPinPrompt = viewModel::dismissPinPrompt,
                onReapplyAll = viewModel::reapplyAllIcons,
                onRefreshNow = viewModel::refreshLauncherNow,
                onOpenSettings = { currentRoute = HyperIconRoute.Settings },
                onFallbackForceStopLauncher = viewModel::fallbackForceStopLauncher,
            )
        }
        is HyperIconRoute.Cropper -> {
            val existingEntry = uiState.config.icons[route.app.packageName]
            val existingSpans = uiState.availableSpansByPkg[route.app.packageName].orEmpty()
            val initialSpan = existingEntry?.activeSpan
                ?.let { HyperIconProtocol.IconSpan.fromCodeOrNull(it) }
                ?: HyperIconProtocol.IconSpan.SPAN_1X1
            IconCropScreen(
                app = route.app,
                imageUri = route.imageUri,
                existingEntry = existingEntry,
                existingSpans = existingSpans,
                initialSpan = initialSpan,
                defaultCurvature = uiState.config.defaultCurvature,
                isSaving = uiState.isBusy,
                onBack = { currentRoute = HyperIconRoute.AppList },
                onSave = { span, pngBytes, bgHex, curvature ->
                    viewModel.saveCustomIcon(
                        app = route.app,
                        span = span,
                        pngBytes = pngBytes,
                        backgroundColorHex = bgHex,
                        curvature = curvature,
                        onSaved = { currentRoute = HyperIconRoute.AppList },
                    )
                },
            )
        }
        HyperIconRoute.Settings -> {
            SettingsScreen(
                uiState = uiState,
                snackbarHostState = snackbarHostState,
                onBack = { currentRoute = HyperIconRoute.AppList },
                onReapplyAll = viewModel::reapplyAllIcons,
                onExportZipClick = {
                    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    exportZipLauncher.launch("HyperIcon_Backup_$timestamp.zip")
                },
                onImportZipClick = {
                    importZipLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                },
                onRefreshNow = viewModel::refreshLauncherNow,
                onFallbackForceStopLauncher = viewModel::fallbackForceStopLauncher,
                onToggleVerboseLog = viewModel::toggleVerboseLog,
                onRefreshLog = viewModel::refreshDiagnosticLog,
                onClearLog = viewModel::clearDiagnosticLog,
                onShowMessage = viewModel::showMessage,
            )
        }
    }
}
