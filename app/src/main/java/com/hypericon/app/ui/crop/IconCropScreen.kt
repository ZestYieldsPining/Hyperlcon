package com.hypericon.app.ui.crop

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hypericon.app.data.CustomIconEntry
import com.hypericon.app.data.HyperIconProtocol
import com.hypericon.app.data.InstalledAppInfo
import com.hypericon.app.root.LargeIconSync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.min

private data class SwatchOption(
    val label: String,
    val colorArgb: Int,
)

@Composable
fun IconCropScreen(
    app: InstalledAppInfo,
    imageUri: Uri,
    existingEntry: CustomIconEntry?,
    existingSpans: Set<HyperIconProtocol.IconSpan> = emptySet(),
    initialSpan: HyperIconProtocol.IconSpan = HyperIconProtocol.IconSpan.SPAN_1X1,
    defaultCurvature: Float,
    isSaving: Boolean,
    onBack: () -> Unit,
    onSave: (
        span: HyperIconProtocol.IconSpan,
        pngBytes: ByteArray,
        backgroundColorHex: String,
        curvature: Float,
    ) -> Unit,
) {
    val context = LocalContext.current

    var selectedSpan by remember(imageUri, initialSpan) { mutableStateOf(initialSpan) }
    var decodedBitmap by remember(imageUri) { mutableStateOf<Bitmap?>(null) }
    var decodeError by remember(imageUri) { mutableStateOf<String?>(null) }
    var autoEdgeArgb by remember(imageUri) { mutableIntStateOf(0xFFFFFFFF.toInt()) }

    var transform by remember(imageUri) { mutableStateOf(CropTransformState(scale = 1f)) }
    var curvature by remember(imageUri, existingEntry, defaultCurvature) {
        mutableFloatStateOf(
            (existingEntry?.cornerCurvature ?: defaultCurvature)
                .coerceIn(SquirclePath.MIN_CURVATURE, SquirclePath.MAX_CURVATURE),
        )
    }
    var selectedBgArgb by remember(imageUri, existingEntry) {
        mutableIntStateOf(
            EdgeColorExtractor.parseHexOrDefault(
                existingEntry?.backgroundColorHex ?: "#FFFFFF",
            ),
        )
    }

    LaunchedEffect(imageUri) {
        decodedBitmap = null
        decodeError = null
        val loaded = withContext(Dispatchers.IO) {
            runCatching { IconCropRenderer.decodePickedImageSoftware(context, imageUri) }
        }
        loaded.onSuccess { bmp ->
            decodedBitmap = bmp
            val edge = withContext(Dispatchers.Default) {
                EdgeColorExtractor.extractEdgeDominantColor(bmp)
            }
            autoEdgeArgb = edge
            transform = IconCropRenderer.computePresetTransform(
                sourceWidth = bmp.width,
                sourceHeight = bmp.height,
                canvasWidth = selectedSpan.exportWidth.toFloat(),
                canvasHeight = selectedSpan.exportHeight.toFloat(),
                preset = CropPreset.FILL,
            )
        }.onFailure { err ->
            decodeError = err.message ?: "无法读取所选图片"
        }
    }

    DisposableEffect(decodedBitmap) {
        val current = decodedBitmap
        onDispose {
            if (current != null && !current.isRecycled) {
                current.recycle()
            }
        }
    }

    val swatches = remember(autoEdgeArgb) {
        listOf(
            SwatchOption("纯白", 0xFFFFFFFF.toInt()),
            SwatchOption("浅灰", 0xFFF5F5F7.toInt()),
            SwatchOption("深灰", 0xFF2C2C2E.toInt()),
            SwatchOption("深黑", 0xFF111111.toInt()),
            SwatchOption("自动", autoEdgeArgb),
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(modifier = Modifier.safeDrawingPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack, enabled = !isSaving) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (app.hasDualApp) {
                                Text(
                                    text = "含双开",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier
                                        .background(
                                            MaterialTheme.colorScheme.surfaceVariant,
                                            RoundedCornerShape(6.dp),
                                        )
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                        Text(
                            text = "${app.packageName} · ${selectedSpan.exportWidth}×${selectedSpan.exportHeight} PNG",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val bmp = decodedBitmap ?: return@Button
                            val applyMask =
                                selectedSpan == HyperIconProtocol.IconSpan.SPAN_1X1 ||
                                    !LargeIconSync.ENABLE_SYSTEM_ICON_MASK
                            val pngBytes = IconCropRenderer.bakeToPngBytes(
                                source = bmp,
                                transform = transform,
                                backgroundColorArgb = selectedBgArgb,
                                curvature = curvature,
                                span = selectedSpan,
                                applySquircleMask = applyMask,
                            )
                            onSave(
                                selectedSpan,
                                pngBytes,
                                EdgeColorExtractor.argbToHex(selectedBgArgb),
                                curvature,
                            )
                        },
                        enabled = decodedBitmap != null && !isSaving,
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        } else {
                            Text("保存", fontWeight = FontWeight.Medium)
                        }
                    }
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
            if (app.isDynamicIconApp && selectedSpan == HyperIconProtocol.IconSpan.SPAN_1X1) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "原生动态图标提示：替换 1×1 后将显示为静态图标，恢复默认即可恢复动态效果。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            // 4-span segmented aspect-ratio switcher
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(14.dp))
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                HyperIconProtocol.IconSpan.entries.forEach { span ->
                    val isSelected = selectedSpan == span
                    val isAlreadySaved = span in existingSpans
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.background else Color.Transparent,
                            )
                            .then(
                                if (isSelected) {
                                    Modifier.border(
                                        0.5.dp,
                                        MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(10.dp),
                                    )
                                } else {
                                    Modifier
                                },
                            )
                            .clickable(enabled = !isSaving) {
                                if (selectedSpan != span) {
                                    selectedSpan = span
                                    decodedBitmap?.let { bmp ->
                                        transform = IconCropRenderer.computePresetTransform(
                                            sourceWidth = bmp.width,
                                            sourceHeight = bmp.height,
                                            canvasWidth = span.exportWidth.toFloat(),
                                            canvasHeight = span.exportHeight.toFloat(),
                                            preset = CropPreset.FILL,
                                        )
                                    }
                                }
                            }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${span.spanX}:${span.spanY}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.onBackground
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        if (isAlreadySaved) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) Color(0xFF1E7E34) else MaterialTheme.colorScheme.secondary,
                                    ),
                            )
                        }
                    }
                }
            }

            // Bounded interactive multi-aspect crop canvas
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(296.dp),
                contentAlignment = Alignment.Center,
            ) {
                val targetRatio = selectedSpan.exportWidth.toFloat() / selectedSpan.exportHeight.toFloat()
                val containerRatio = maxWidth / maxHeight
                val canvasWidthDp = if (containerRatio > targetRatio) maxHeight * targetRatio else maxWidth
                val canvasHeightDp = if (containerRatio > targetRatio) maxHeight else maxWidth / targetRatio

                Box(
                    modifier = Modifier
                        .size(canvasWidthDp, canvasHeightDp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = decodedBitmap
                    when {
                        decodeError != null -> {
                            Text(
                                text = decodeError.orEmpty(),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                        bmp == null -> {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.primary,
                                strokeWidth = 2.5.dp,
                            )
                        }
                        else -> {
                            val nativePaint = remember {
                                android.graphics.Paint(
                                    android.graphics.Paint.ANTI_ALIAS_FLAG or
                                        android.graphics.Paint.FILTER_BITMAP_FLAG or
                                        android.graphics.Paint.DITHER_FLAG,
                                )
                            }
                            Canvas(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(imageUri, selectedSpan) {
                                        detectTransformGestures { _, pan, zoom, _ ->
                                            val canvasW = size.width.toFloat().coerceAtLeast(1f)
                                            val canvasH = size.height.toFloat().coerceAtLeast(1f)
                                            transform = transform.copy(
                                                scale = (transform.scale * zoom).coerceIn(0.4f, 6.0f),
                                                offsetXFraction = (transform.offsetXFraction + pan.x / canvasW)
                                                    .coerceIn(-1.5f, 1.5f),
                                                offsetYFraction = (transform.offsetYFraction + pan.y / canvasH)
                                                    .coerceIn(-1.5f, 1.5f),
                                            )
                                        }
                                    },
                            ) {
                                val w = size.width
                                val h = size.height
                                val cell = min(w, h) / 14f
                                val rows = ceil(h / cell).toInt()
                                val cols = ceil(w / cell).toInt()
                                for (row in 0 until rows) {
                                    for (col in 0 until cols) {
                                        val isDark = (row + col) % 2 == 1
                                        drawRect(
                                            color = if (isDark) Color(0xFFE5E5EA) else Color(0xFFF5F5F7),
                                            topLeft = Offset(col * cell, row * cell),
                                            size = Size(cell, cell),
                                        )
                                    }
                                }

                                val unitSide = SquirclePath.cornerUnitSideForSpan(w, h, selectedSpan)
                                val squircleCompose = SquirclePath
                                    .buildAndroidSquirclePath(w, h, curvature, unitSide)
                                    .asComposePath()

                                drawPath(
                                    path = squircleCompose,
                                    color = Color(selectedBgArgb),
                                )

                                drawIntoCanvas { canvas ->
                                    canvas.save()
                                    canvas.clipPath(squircleCompose)
                                    val matrix = IconCropRenderer.computeDrawMatrix(
                                        sourceWidth = bmp.width,
                                        sourceHeight = bmp.height,
                                        canvasWidth = w,
                                        canvasHeight = h,
                                        transform = transform,
                                    )
                                    canvas.nativeCanvas.drawBitmap(bmp, matrix, nativePaint)
                                    canvas.restore()
                                }

                                val fullRect = Path().apply {
                                    addRect(Rect(0f, 0f, w, h))
                                }
                                val outerScrim = Path.combine(PathOperation.Difference, fullRect, squircleCompose)
                                drawPath(
                                    path = outerScrim,
                                    color = Color.Black.copy(alpha = 0.14f),
                                )

                                drawPath(
                                    path = squircleCompose,
                                    color = Color(0xFFD2D2D7),
                                    style = Stroke(width = 2f),
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val bmp = decodedBitmap ?: return@OutlinedButton
                        transform = IconCropRenderer.computePresetTransform(
                            sourceWidth = bmp.width,
                            sourceHeight = bmp.height,
                            canvasWidth = selectedSpan.exportWidth.toFloat(),
                            canvasHeight = selectedSpan.exportHeight.toFloat(),
                            preset = CropPreset.FILL,
                        )
                    },
                    enabled = decodedBitmap != null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("铺满画布")
                }
                OutlinedButton(
                    onClick = {
                        val bmp = decodedBitmap ?: return@OutlinedButton
                        transform = IconCropRenderer.computePresetTransform(
                            sourceWidth = bmp.width,
                            sourceHeight = bmp.height,
                            canvasWidth = selectedSpan.exportWidth.toFloat(),
                            canvasHeight = selectedSpan.exportHeight.toFloat(),
                            preset = CropPreset.SAFE_85,
                        )
                    },
                    enabled = decodedBitmap != null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("85% 安全留白")
                }
            }

            val usesNativeSystemMask =
                selectedSpan != HyperIconProtocol.IconSpan.SPAN_1X1 &&
                    LargeIconSync.ENABLE_SYSTEM_ICON_MASK
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                if (usesNativeSystemMask) {
                    Text(
                        text = "圆角由澎湃桌面原生大图标遮罩自动裁剪",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "圆角曲率微调",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = String.format(Locale.US, "%.2f（点击重置）", curvature),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clickable { curvature = SquirclePath.DEFAULT_CURVATURE },
                        )
                    }
                    Slider(
                        value = curvature,
                        onValueChange = { curvature = it },
                        valueRange = SquirclePath.MIN_CURVATURE..SquirclePath.MAX_CURVATURE,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant,
                        ),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "透明底填色策略",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    swatches.forEach { swatch ->
                        val isSelected = selectedBgArgb == swatch.colorArgb
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.clickable { selectedBgArgb = swatch.colorArgb },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Color(swatch.colorArgb))
                                    .border(
                                        width = if (isSelected) 2.5.dp else 1.dp,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.outline
                                        },
                                        shape = CircleShape,
                                    ),
                            )
                            Text(
                                text = swatch.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
            }

            if (app.hasDualApp) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = if (selectedSpan == HyperIconProtocol.IconSpan.SPAN_1X1) {
                            "检测到该应用存在双开分身，更换 1×1 后主空间与双开将同步使用此图标。"
                        } else {
                            "双开分身继续同步 1×1 图标；2:1 / 1:2 / 2:2 原生大图标应用于桌面主空间本体图标。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
