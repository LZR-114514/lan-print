package com.lanprint.manager.ui

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lanprint.manager.data.DitherMode
import com.lanprint.manager.data.DriverMode
import com.lanprint.manager.data.Formatters
import com.lanprint.manager.data.PaperSize
import com.lanprint.manager.data.PrintOptions
import com.lanprint.manager.data.PrinterConfig
import com.lanprint.manager.engine.PreviewMode
import com.lanprint.manager.engine.PrintEngine
import com.lanprint.manager.engine.PrintSource
import kotlin.math.roundToInt

@Composable
fun PrintPreviewDialog(
    source: PrintSource,
    printers: List<PrinterConfig>,
    initialPrinter: PrinterConfig?,
    onDismiss: () -> Unit,
    onStartPrint: (PrinterConfig, PrintOptions) -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val haptics = rememberMochiHaptics()

    var selectedPrinter by remember { mutableStateOf(initialPrinter ?: printers.firstOrNull()) }
    var paperSize by remember { mutableStateOf(selectedPrinter?.defaultPaper ?: PaperSize.A4) }
    var copies by remember { mutableIntStateOf(1) }
    var landscape by remember { mutableStateOf(false) }
    var dpi by remember { mutableIntStateOf(selectedPrinter?.dpi ?: 300) }
    var ditherMode by remember { mutableStateOf(selectedPrinter?.ditherMode ?: DitherMode.CLUSTERED_HALFTONE) }
    var pageRange by remember { mutableStateOf("") }

    var previewMode by remember { mutableStateOf(PreviewMode.LASER_MONO) }
    var showMargins by remember { mutableStateOf(true) }
    var fullscreenPreview by remember { mutableStateOf(false) }

    var totalPages by remember { mutableIntStateOf(0) }
    var countingPages by remember { mutableStateOf(true) }
    var currentPage by remember { mutableIntStateOf(0) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loadingPreview by remember { mutableStateOf(true) }

    val activeDriver = selectedPrinter?.driver ?: DriverMode.PCL5E_RASTER

    // Auto-match initial paper orientation to document natural orientation (e.g. wide image -> landscape)
    LaunchedEffect(source) {
        landscape = PrintEngine.suggestLandscape(context, source)
    }

    // Recalculate document page count whenever source, paper size, or orientation changes
    LaunchedEffect(source, paperSize, landscape) {
        countingPages = true
        val count = PrintEngine.getPageCount(context, source, paperSize, landscape).coerceAtLeast(1)
        totalPages = count
        if (currentPage >= count) {
            currentPage = (count - 1).coerceAtLeast(0)
        }
        countingPages = false
    }

    val safeTotalPages = totalPages.coerceAtLeast(1)
    val selectedPageIndices = remember(pageRange, safeTotalPages) {
        Formatters.parsePageRange(pageRange, safeTotalPages)
    }
    val selectedPageSet = remember(selectedPageIndices) { selectedPageIndices.toHashSet() }
    val currentPageIncluded = currentPage in selectedPageSet
    val totalSheets = selectedPageIndices.size * copies

    LaunchedEffect(
        source,
        currentPage,
        paperSize,
        landscape,
        dpi,
        ditherMode,
        activeDriver,
        previewMode,
        showMargins,
    ) {
        loadingPreview = true
        val old = previewBitmap
        val rendered = PrintEngine.renderPreview(
            context = context,
            source = source,
            pageIndex = currentPage,
            options = PrintOptions(
                paperSize = paperSize,
                landscape = landscape,
                dpi = dpi,
                ditherMode = ditherMode,
            ),
            driver = activeDriver,
            previewMode = previewMode,
            showMargins = showMargins,
            maxDimension = if (dpi >= 600) 1120 else 960,
        )
        previewBitmap = rendered
        old?.recycle()
        loadingPreview = false
    }

    DisposableEffect(Unit) {
        onDispose {
            previewBitmap?.recycle()
            previewBitmap = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = cs.surface,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
                .padding(horizontal = 12.dp, vertical = 14.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Header with document title & total page count badge
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("打印预览与效果", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                color = cs.primaryContainer,
                                shape = RoundedCornerShape(50),
                            ) {
                                Text(
                                    text = if (countingPages) "统计页数..." else "共 $safeTotalPages 页",
                                    color = cs.onPrimaryContainer,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = source.title,
                            fontSize = 12.sp,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (countingPages) {
                                "正在解析文档页数与排版..."
                            } else {
                                "将打印 ${selectedPageIndices.size} / $safeTotalPages 页 × $copies 份 = 共 $totalSheets 张纸"
                            },
                            fontSize = 11.sp,
                            color = cs.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(AppIcons.Close, contentDescription = "关闭")
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Page preview stage
                    Surface(
                        color = cs.surfaceContainerHigh,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // Top status badges inside preview stage
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    color = cs.surface.copy(alpha = 0.88f),
                                    shape = RoundedCornerShape(50),
                                ) {
                                    Text(
                                        text = "第 ${currentPage + 1} / $safeTotalPages 页",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = cs.onSurface,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }

                                val badgeBg = when {
                                    pageRange.isNotBlank() && !currentPageIncluded ->
                                        if (dark) StatusAmberContainerDark else StatusAmberContainerLight
                                    previewMode == PreviewMode.LASER_MONO ->
                                        if (dark) StatusGreenContainerDark else StatusGreenContainerLight
                                    else -> cs.secondaryContainer
                                }
                                val badgeFg = when {
                                    pageRange.isNotBlank() && !currentPageIncluded ->
                                        if (dark) StatusAmberDark else StatusAmberLight
                                    previewMode == PreviewMode.LASER_MONO ->
                                        if (dark) StatusGreenDark else StatusGreenLight
                                    else -> cs.onSecondaryContainer
                                }
                                val badgeText = when {
                                    pageRange.isNotBlank() && !currentPageIncluded -> "本页不在打印范围"
                                    pageRange.isNotBlank() -> "本页将打印 · ${previewMode.label}"
                                    else -> previewMode.label
                                }
                                Surface(color = badgeBg, shape = RoundedCornerShape(50)) {
                                    Text(
                                        text = badgeText,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = badgeFg,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    )
                                }
                            }

                            // Paper sheet preview box (tap for fullscreen zoom)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White,
                                shadowElevation = 4.dp,
                                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .fillMaxWidth(if (landscape) 0.94f else 0.78f)
                                    .aspectRatio(
                                        if (landscape) paperSize.heightMm / paperSize.widthMm
                                        else paperSize.widthMm / paperSize.heightMm,
                                    )
                                    .clickable {
                                        haptics.confirm()
                                        fullscreenPreview = true
                                    },
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val bmp = previewBitmap
                                    if (bmp != null && !bmp.isRecycled) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "打印效果预览",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                    if (loadingPreview) {
                                        ContainedExpressiveLoadingIndicator(containerSize = 44.dp, indicatorSize = 26.dp)
                                    }
                                    Surface(
                                        color = Color.Black.copy(alpha = 0.56f),
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(8.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                AppIcons.ZoomIn,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(13.dp),
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text("点击放大", color = Color.White, fontSize = 10.sp)
                                        }
                                    }
                                }
                            }

                            // Preview effect mode & margin toggle row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                FilterChip(
                                    selected = previewMode == PreviewMode.LASER_MONO,
                                    onClick = {
                                        haptics.tick()
                                        previewMode = PreviewMode.LASER_MONO
                                    },
                                    label = { Text("激光黑白效果", fontSize = 12.sp) },
                                )
                                FilterChip(
                                    selected = previewMode == PreviewMode.ORIGINAL,
                                    onClick = {
                                        haptics.tick()
                                        previewMode = PreviewMode.ORIGINAL
                                    },
                                    label = { Text("文档原貌", fontSize = 12.sp) },
                                )
                                FilterChip(
                                    selected = showMargins,
                                    onClick = {
                                        haptics.tick()
                                        showMargins = !showMargins
                                    },
                                    label = { Text("纸边距线", fontSize = 12.sp) },
                                )
                            }

                            val effectHint = if (previewMode == PreviewMode.LASER_MONO) {
                                val modeDesc = when {
                                    activeDriver == DriverMode.PWG_RASTER -> "8-bit PWG 灰度（打印机硬件挂网）"
                                    activeDriver == DriverMode.PDF_DIRECT -> "PDF 原生渲染（打印机硬件挂网）"
                                    activeDriver == DriverMode.POSTSCRIPT_L2 && ditherMode != DitherMode.THRESHOLD ->
                                        "PostScript 8-bit 灰度（硬件挂网）"
                                    else -> ditherMode.label
                                }
                                "所见即所得：$modeDesc · ${paperSize.id} ${if (landscape) "横向" else "纵向"} · $dpi DPI（与实纸同向）"
                            } else {
                                "原貌视图：${paperSize.id} ${if (landscape) "横向" else "纵向"}（实际出纸将严格按此方向黑白打印）"
                            }
                            Text(
                                text = effectHint,
                                fontSize = 11.sp,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                            )

                            // Always-visible page stepper + multi-page quick jump strip
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(
                                    onClick = {
                                        haptics.tick()
                                        currentPage = (currentPage - 1).coerceAtLeast(0)
                                    },
                                    enabled = currentPage > 0,
                                ) {
                                    Icon(AppIcons.ChevronLeft, contentDescription = "上一页")
                                }
                                Text(
                                    text = "文档共 $safeTotalPages 页 · 当前第 ${currentPage + 1} 页",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                )
                                IconButton(
                                    onClick = {
                                        haptics.tick()
                                        currentPage = (currentPage + 1).coerceAtMost(safeTotalPages - 1)
                                    },
                                    enabled = currentPage < safeTotalPages - 1,
                                ) {
                                    Icon(AppIcons.ChevronRight, contentDescription = "下一页")
                                }
                            }

                            if (safeTotalPages > 1) {
                                val rowState = rememberLazyListState()
                                LaunchedEffect(currentPage) {
                                    rowState.animateScrollToItem((currentPage - 2).coerceAtLeast(0))
                                }
                                LazyRow(
                                    state = rowState,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    contentPadding = PaddingValues(horizontal = 2.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    items(safeTotalPages) { idx ->
                                        val isCurrent = idx == currentPage
                                        val isSelected = idx in selectedPageSet
                                        Surface(
                                            onClick = {
                                                haptics.tick()
                                                currentPage = idx
                                            },
                                            color = when {
                                                isCurrent -> cs.primary
                                                isSelected -> cs.primaryContainer.copy(alpha = 0.65f)
                                                else -> cs.surface.copy(alpha = 0.65f)
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            border = if (!isCurrent && !isSelected) {
                                                BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f))
                                            } else {
                                                null
                                            },
                                        ) {
                                            Text(
                                                text = "${idx + 1}",
                                                fontSize = 12.sp,
                                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                                color = when {
                                                    isCurrent -> cs.onPrimary
                                                    isSelected -> cs.onPrimaryContainer
                                                    else -> cs.onSurfaceVariant.copy(alpha = 0.55f)
                                                },
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Target printer selector
                    Text("目标打印机", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
                    if (printers.isEmpty()) {
                        Surface(color = cs.errorContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Text("请先在「打印机」页添加 IP 打印机（当前可自由预览文档与页数）", color = cs.onErrorContainer, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            printers.forEach { p ->
                                FilterChip(
                                    selected = selectedPrinter?.id == p.id,
                                    onClick = {
                                        haptics.tick()
                                        selectedPrinter = p
                                        paperSize = p.defaultPaper
                                        dpi = p.dpi
                                        ditherMode = p.ditherMode
                                    },
                                    label = { Text("${p.name} (${p.host})", fontSize = 12.sp) },
                                )
                            }
                        }
                    }

                    // Copies & Page Range
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            color = cs.surfaceContainerLow,
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                IconButton(
                                    onClick = { haptics.tick(); copies = (copies - 1).coerceAtLeast(1) },
                                    modifier = Modifier.size(34.dp),
                                ) { Text("−", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                                Text("$copies 份", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp))
                                IconButton(
                                    onClick = { haptics.tick(); copies = (copies + 1).coerceAtMost(99) },
                                    modifier = Modifier.size(34.dp),
                                ) { Text("+", fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                            }
                        }

                        if (safeTotalPages > 1) {
                            OutlinedTextField(
                                value = pageRange,
                                onValueChange = { pageRange = it },
                                label = { Text("页码范围 (已选 ${selectedPageIndices.size}/$safeTotalPages 页)") },
                                placeholder = { Text("留空=全部 如 1-3,5") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(16.dp),
                            )
                        }
                    }

                    // Paper size & orientation
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PaperSize.entries.forEach { p ->
                            FilterChip(
                                selected = paperSize == p,
                                onClick = { haptics.tick(); paperSize = p },
                                label = { Text(p.id, fontSize = 12.sp) },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = !landscape,
                            onClick = { haptics.tick(); landscape = false },
                            label = { Text("纵向", fontSize = 12.sp) },
                        )
                        FilterChip(
                            selected = landscape,
                            onClick = { haptics.tick(); landscape = true },
                            label = { Text("横向", fontSize = 12.sp) },
                        )
                        FilterChip(
                            selected = dpi == 300,
                            onClick = { haptics.tick(); dpi = 300 },
                            label = { Text("300 DPI", fontSize = 12.sp) },
                        )
                        FilterChip(
                            selected = dpi == 600,
                            onClick = { haptics.tick(); dpi = 600 },
                            label = { Text("600 DPI", fontSize = 12.sp) },
                        )
                        DitherMode.entries.forEach { m ->
                            FilterChip(
                                selected = ditherMode == m,
                                onClick = { haptics.tick(); ditherMode = m },
                                label = { Text(m.shortLabel, fontSize = 12.sp) },
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1f),
                    ) { Text("取消") }
                    Button(
                        onClick = {
                            val target = selectedPrinter
                            if (target == null) {
                                haptics.reject()
                                return@Button
                            }
                            haptics.confirm()
                            onStartPrint(
                                target,
                                PrintOptions(
                                    paperSize = paperSize,
                                    copies = copies,
                                    landscape = landscape,
                                    dpi = dpi,
                                    ditherMode = ditherMode,
                                    pageRange = pageRange,
                                ),
                            )
                        },
                        enabled = selectedPrinter != null && !countingPages,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1.45f),
                    ) {
                        Icon(AppIcons.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("立即打印 ($totalSheets 张)")
                    }
                }
            }
        }
    }

    if (fullscreenPreview) {
        FullscreenZoomPreviewDialog(
            source = source,
            currentPage = currentPage,
            totalPages = safeTotalPages,
            paperSize = paperSize,
            landscape = landscape,
            dpi = dpi,
            ditherMode = ditherMode,
            driver = activeDriver,
            previewMode = previewMode,
            showMargins = showMargins,
            onPageChange = { next -> currentPage = next },
            onPreviewModeChange = { next -> previewMode = next },
            onDismiss = { fullscreenPreview = false },
        )
    }
}

@Composable
private fun FullscreenZoomPreviewDialog(
    source: PrintSource,
    currentPage: Int,
    totalPages: Int,
    paperSize: PaperSize,
    landscape: Boolean,
    dpi: Int,
    ditherMode: DitherMode,
    driver: DriverMode,
    previewMode: PreviewMode,
    showMargins: Boolean,
    onPageChange: (Int) -> Unit,
    onPreviewModeChange: (PreviewMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val haptics = rememberMochiHaptics()

    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var hiResBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(currentPage, previewMode, paperSize, landscape, dpi, ditherMode, driver, showMargins) {
        loading = true
        scale = 1f
        offset = Offset.Zero
        val old = hiResBitmap
        val rendered = PrintEngine.renderPreview(
            context = context,
            source = source,
            pageIndex = currentPage,
            options = PrintOptions(
                paperSize = paperSize,
                landscape = landscape,
                dpi = dpi,
                ditherMode = ditherMode,
            ),
            driver = driver,
            previewMode = previewMode,
            showMargins = showMargins,
            maxDimension = 1480,
        )
        hiResBitmap = rendered
        old?.recycle()
        loading = false
    }

    DisposableEffect(Unit) {
        onDispose {
            hiResBitmap?.recycle()
            hiResBitmap = null
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = Color(0xFF0E1014),
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp, vertical = 18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "第 ${currentPage + 1} / $totalPages 页 · ${(scale * 100f).roundToInt()}%",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "${previewMode.label} · 双指缩放 / 双击放大",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 12.sp,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(AppIcons.Close, contentDescription = "退出全屏预览", tint = Color.White)
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF1A1D24))
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    haptics.tick()
                                    if (scale > 1.2f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.4f
                                    }
                                },
                            )
                        }
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 4f)
                                scale = nextScale
                                if (nextScale <= 1.02f) {
                                    offset = Offset.Zero
                                } else {
                                    val maxOffset = 420f * (nextScale - 1f)
                                    offset = Offset(
                                        x = (offset.x + pan.x).coerceIn(-maxOffset, maxOffset),
                                        y = (offset.y + pan.y).coerceIn(-maxOffset, maxOffset),
                                    )
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    val bmp = hiResBitmap
                    if (bmp != null && !bmp.isRecycled) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "全屏放大预览",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp)
                                .graphicsLayer(
                                    scaleX = scale,
                                    scaleY = scale,
                                    translationX = offset.x,
                                    translationY = offset.y,
                                ),
                        )
                    }
                    if (loading) {
                        ContainedExpressiveLoadingIndicator(containerSize = 50.dp, indicatorSize = 30.dp)
                    }
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = previewMode == PreviewMode.LASER_MONO,
                            onClick = {
                                haptics.tick()
                                onPreviewModeChange(PreviewMode.LASER_MONO)
                            },
                            label = { Text("激光黑白", fontSize = 12.sp) },
                        )
                        FilterChip(
                            selected = previewMode == PreviewMode.ORIGINAL,
                            onClick = {
                                haptics.tick()
                                onPreviewModeChange(PreviewMode.ORIGINAL)
                            },
                            label = { Text("原貌", fontSize = 12.sp) },
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (scale > 1.05f) {
                            OutlinedButton(
                                onClick = {
                                    haptics.tick()
                                    scale = 1f
                                    offset = Offset.Zero
                                },
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("100%", color = cs.primary, fontSize = 12.sp)
                            }
                            Spacer(Modifier.width(4.dp))
                        }
                        IconButton(
                            onClick = {
                                haptics.tick()
                                onPageChange((currentPage - 1).coerceAtLeast(0))
                            },
                            enabled = currentPage > 0,
                        ) {
                            Icon(
                                AppIcons.ChevronLeft,
                                contentDescription = "上一页",
                                tint = if (currentPage > 0) Color.White else Color.White.copy(alpha = 0.3f),
                            )
                        }
                        IconButton(
                            onClick = {
                                haptics.tick()
                                onPageChange((currentPage + 1).coerceAtMost(totalPages - 1))
                            },
                            enabled = currentPage < totalPages - 1,
                        ) {
                            Icon(
                                AppIcons.ChevronRight,
                                contentDescription = "下一页",
                                tint = if (currentPage < totalPages - 1) Color.White else Color.White.copy(alpha = 0.3f),
                            )
                        }
                    }
                }
            }
        }
    }
}
