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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.Switch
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
import com.hypericon.app.data.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

private data class SwatchOption(
    val label: String,
    val colorArgb: Int,
)

@Composable
fun IconCropScreen(
    app: InstalledAppInfo,
    imageUri: Uri,
    existingEntry: CustomIconEntry?,
    isSaving: Boolean,
    onBack: () -> Unit,
    onSave: (pngBytes: ByteArray, backgroundColorHex: String, hideDualBadge: Boolean) -> Unit,
) {
    val context = LocalContext.current

    var decodedBitmap by remember(imageUri) { mutableStateOf<Bitmap?>(null) }
    var decodeError by remember(imageUri) { mutableStateOf<String?>(null) }
    var autoEdgeArgb by remember(imageUri) { mutableIntStateOf(0xFFFFFFFF.toInt()) }

    var transform by remember(imageUri) { mutableStateOf(CropTransformState(scale = 1f)) }
    var curvature by remember(imageUri) { mutableFloatStateOf(SquirclePath.DEFAULT_CURVATURE) }
    var selectedBgArgb by remember(imageUri, existingEntry) {
        mutableIntStateOf(
            EdgeColorExtractor.parseHexOrDefault(
                existingEntry?.backgroundColorHex ?: "#FFFFFF",
            ),
        )
    }
    var hideDualBadge by remember(app.key, existingEntry) {
        mutableStateOf(existingEntry?.hideDualBadge ?: true)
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
            transform = IconCropRenderer.computePresetTransform(bmp.width, bmp.height, CropPreset.FILL)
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
                            if (app.isDualApp) {
                                Text(
                                    text = "双开",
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
                            text = "${app.packageName} · 512×512 PNG",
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
                            val pngBytes = IconCropRenderer.bakeToPngBytes(
                                source = bmp,
                                transform = transform,
                                backgroundColorArgb = selectedBgArgb,
                                curvature = curvature,
                            )
                            onSave(
                                pngBytes,
                                EdgeColorExtractor.argbToHex(selectedBgArgb),
                                hideDualBadge,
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
            if (app.isDynamicIconApp) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = "原生动态图标提示：替换后将显示为静态图标，恢复默认即可恢复动态效果。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            // Interactive crop canvas
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp)),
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
                        // Touch gesture canvas
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(imageUri) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        val canvasDim = size.width.toFloat().coerceAtLeast(1f)
                                        transform = transform.copy(
                                            scale = (transform.scale * zoom).coerceIn(0.4f, 6.0f),
                                            offsetXFraction = (transform.offsetXFraction + pan.x / canvasDim)
                                                .coerceIn(-1.5f, 1.5f),
                                            offsetYFraction = (transform.offsetYFraction + pan.y / canvasDim)
                                                .coerceIn(-1.5f, 1.5f),
                                        )
                                    }
                                },
                        ) {
                            val side = size.minDimension
                            // Subtle checkerboard for transparent corners outside the mask
                            val cell = side / 16f
                            for (row in 0 until 16) {
                                for (col in 0 until 16) {
                                    val isDark = (row + col) % 2 == 1
                                    drawRect(
                                        color = if (isDark) Color(0xFFE5E5EA) else Color(0xFFF5F5F7),
                                        topLeft = Offset(col * cell, row * cell),
                                        size = Size(cell, cell),
                                    )
                                }
                            }

                            val squircleCompose = SquirclePath
                                .buildAndroidSquirclePath(side, curvature)
                                .asComposePath()

                            // Fill background inside squircle
                            drawPath(
                                path = squircleCompose,
                                color = Color(selectedBgArgb),
                            )

                            // Draw transformed source bitmap clipped to squircle
                            drawIntoCanvas { canvas ->
                                canvas.save()
                                canvas.clipPath(squircleCompose)
                                val matrix = IconCropRenderer.computeDrawMatrix(
                                    sourceWidth = bmp.width,
                                    sourceHeight = bmp.height,
                                    canvasSize = side,
                                    transform = transform,
                                )
                                canvas.nativeCanvas.drawBitmap(bmp, matrix, nativePaint)
                                canvas.restore()
                            }

                            // Dim outer region slightly so the baked HyperOS 4 silhouette stands out clearly
                            val fullRect = Path().apply {
                                addRect(androidx.compose.ui.geometry.Rect(0f, 0f, side, side))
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

            // Preset buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        val bmp = decodedBitmap ?: return@OutlinedButton
                        transform = IconCropRenderer.computePresetTransform(
                            bmp.width,
                            bmp.height,
                            CropPreset.FILL,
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
                            bmp.width,
                            bmp.height,
                            CropPreset.SAFE_85,
                        )
                    },
                    enabled = decodedBitmap != null,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("85% 安全留白")
                }
            }

            // Curvature slider card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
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

            // Background fill swatches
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

            if (app.isDualApp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "隐藏双开右下角角标",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "默认开启，使双开图标保持完整视觉",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = hideDualBadge,
                        onCheckedChange = { hideDualBadge = it },
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
