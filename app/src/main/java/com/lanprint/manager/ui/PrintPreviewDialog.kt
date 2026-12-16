package com.lanprint.manager.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lanprint.manager.data.DitherMode
import com.lanprint.manager.data.PaperSize
import com.lanprint.manager.data.PrintOptions
import com.lanprint.manager.data.PrinterConfig
import com.lanprint.manager.engine.PrintEngine
import com.lanprint.manager.engine.PrintSource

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
    val haptics = rememberMochiHaptics()

    var selectedPrinter by remember { mutableStateOf(initialPrinter ?: printers.firstOrNull()) }
    var paperSize by remember { mutableStateOf(selectedPrinter?.defaultPaper ?: PaperSize.A4) }
    var copies by remember { mutableIntStateOf(1) }
    var landscape by remember { mutableStateOf(false) }
    var dpi by remember { mutableIntStateOf(selectedPrinter?.dpi ?: 300) }
    var ditherMode by remember { mutableStateOf(selectedPrinter?.ditherMode ?: DitherMode.FLOYD_STEINBERG) }
    var pageRange by remember { mutableStateOf("") }

    var totalPages by remember { mutableIntStateOf(1) }
    var currentPage by remember { mutableIntStateOf(0) }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var loadingPreview by remember { mutableStateOf(true) }

    LaunchedEffect(source) {
        totalPages = PrintEngine.getPageCount(context, source).coerceAtLeast(1)
        currentPage = 0
    }

    LaunchedEffect(source, currentPage, paperSize, landscape) {
        loadingPreview = true
        val old = previewBitmap
        val rendered = PrintEngine.renderPreview(
            context = context,
            source = source,
            pageIndex = currentPage,
            options = PrintOptions(paperSize = paperSize, landscape = landscape, dpi = dpi),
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
                .padding(horizontal = 14.dp, vertical = 22.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("打印预览与参数", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(
                            text = source.title,
                            fontSize = 12.sp,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(AppIcons.Close, contentDescription = "关闭")
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Page preview container
                    Surface(
                        color = cs.surfaceContainerHigh,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(0.68f)
                                    .aspectRatio(
                                        if (landscape) paperSize.heightMm / paperSize.widthMm
                                        else paperSize.widthMm / paperSize.heightMm,
                                    )
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White),
                                contentAlignment = Alignment.Center,
                            ) {
                                val bmp = previewBitmap
                                if (bmp != null && !bmp.isRecycled) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "打印预览",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                if (loadingPreview) {
                                    ContainedExpressiveLoadingIndicator(containerSize = 44.dp, indicatorSize = 26.dp)
                                }
                            }

                            if (totalPages > 1) {
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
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
                                        text = "第 ${currentPage + 1} / $totalPages 页",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    IconButton(
                                        onClick = {
                                            haptics.tick()
                                            currentPage = (currentPage + 1).coerceAtMost(totalPages - 1)
                                        },
                                        enabled = currentPage < totalPages - 1,
                                    ) {
                                        Icon(AppIcons.ChevronRight, contentDescription = "下一页")
                                    }
                                }
                            }
                        }
                    }

                    // Target printer selector
                    Text("目标打印机", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
                    if (printers.isEmpty()) {
                        Surface(color = cs.errorContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Text("请先在「打印机」页添加 IP 打印机", color = cs.onErrorContainer, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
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

                        if (totalPages > 1) {
                            OutlinedTextField(
                                value = pageRange,
                                onValueChange = { pageRange = it },
                                label = { Text("页码范围") },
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
                        FilterChip(
                            selected = ditherMode == DitherMode.FLOYD_STEINBERG,
                            onClick = { haptics.tick(); ditherMode = DitherMode.FLOYD_STEINBERG },
                            label = { Text("抖动灰度", fontSize = 12.sp) },
                        )
                        FilterChip(
                            selected = ditherMode == DitherMode.THRESHOLD,
                            onClick = { haptics.tick(); ditherMode = DitherMode.THRESHOLD },
                            label = { Text("锐利黑白", fontSize = 12.sp) },
                        )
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
                        enabled = selectedPrinter != null,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.weight(1.4f),
                    ) {
                        Icon(AppIcons.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("立即打印")
                    }
                }
            }
        }
    }
}
