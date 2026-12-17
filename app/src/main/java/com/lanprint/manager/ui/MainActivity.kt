package com.lanprint.manager.ui

import android.content.Context
import android.graphics.Bitmap
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanprint.manager.data.AppPrefs
import com.lanprint.manager.data.Formatters
import com.lanprint.manager.data.PrintOptions
import com.lanprint.manager.data.PrintProgress
import com.lanprint.manager.data.PrintRecord
import com.lanprint.manager.data.PrinterConfig
import com.lanprint.manager.data.PrinterProbeState
import com.lanprint.manager.data.PrinterStore
import com.lanprint.manager.engine.PreviewMode
import com.lanprint.manager.engine.PrintEngine
import com.lanprint.manager.engine.PrintSource
import com.lanprint.manager.engine.PrinterProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private var incomingSource by mutableStateOf<PrintSource?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        PrinterStore.ensureLoaded(this)
        handleIncomingIntent(intent)

        setContent {
            var dynamicColor by remember { mutableStateOf(AppPrefs.isDynamicColorEnabled(this)) }
            LanPrintTheme(useDynamicColor = dynamicColor) {
                MainScreen(
                    dynamicColor = dynamicColor,
                    onDynamicColorChange = { enabled ->
                        dynamicColor = enabled
                        AppPrefs.setDynamicColorEnabled(this, enabled)
                    },
                    incomingSource = incomingSource,
                    onConsumeIncomingSource = { incomingSource = null },
                    onOpenSystemPrintSettings = { openSystemPrintSettings() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        val mime = intent.type.orEmpty()

        when (action) {
            Intent.ACTION_SEND -> {
                if (mime.startsWith("text/plain")) {
                    val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                    if (!text.isNullOrBlank()) {
                        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().ifBlank { "共享文本" }
                        incomingSource = PrintSource.PlainText(text, subject)
                        return
                    }
                }
                val uri = getStreamUriExtra(intent) ?: return
                incomingSource = buildSourceFromUri(this, uri, mime)
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = getStreamUriListExtra(intent)
                if (uris.isNotEmpty()) {
                    val title = if (uris.size == 1) {
                        queryDisplayName(this, uris[0]) ?: "共享图片"
                    } else {
                        "多图打印 (${uris.size} 张)"
                    }
                    incomingSource = PrintSource.Images(uris, title)
                }
            }

            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                incomingSource = buildSourceFromUri(this, uri, mime)
            }
        }
    }

    private fun openSystemPrintSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_PRINT_SETTINGS))
        }.onFailure {
            Toast.makeText(this, "请在系统设置中搜索「打印」并启用「局域网打印服务」", Toast.LENGTH_LONG).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun getStreamUriExtra(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    @Suppress("DEPRECATION")
    private fun getStreamUriListExtra(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        } else {
            intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        }
}

private fun buildSourceFromUri(context: Context, uri: Uri, declaredMime: String): PrintSource {
    val resolvedMime = declaredMime.ifBlank { context.contentResolver.getType(uri).orEmpty() }
    val displayName = queryDisplayName(context, uri)
    return if (resolvedMime.contains("pdf", ignoreCase = true) ||
        displayName?.endsWith(".pdf", ignoreCase = true) == true
    ) {
        PrintSource.PdfUri(uri, displayName ?: "PDF 文档")
    } else {
        PrintSource.Images(listOf(uri), displayName ?: "图片打印")
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
    }
}.getOrNull()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(
    dynamicColor: Boolean,
    onDynamicColorChange: (Boolean) -> Unit,
    incomingSource: PrintSource?,
    onConsumeIncomingSource: () -> Unit,
    onOpenSystemPrintSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberMochiHaptics()
    val cs = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    val printers by PrinterStore.printers.collectAsState()
    val history by PrinterStore.history.collectAsState()
    val probes by PrinterStore.probes.collectAsState()
    val defaultPrinter = remember(printers) { printers.firstOrNull { it.isDefault } ?: printers.firstOrNull() }

    var selectedTab by remember { mutableIntStateOf(0) }
    var printProgress by remember { mutableStateOf(PrintProgress()) }
    var activePrintJob by remember { mutableStateOf<Job?>(null) }

    var previewSource by remember { mutableStateOf<PrintSource?>(null) }
    var lastDocument by remember { mutableStateOf<PrintSource?>(null) }
    var lastDocPageCount by remember { mutableIntStateOf(0) }
    var lastDocThumb by remember { mutableStateOf<Bitmap?>(null) }
    var loadingLastDoc by remember { mutableStateOf(false) }
    var showTextDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }
    var showScanDialog by remember { mutableStateOf(false) }
    var showNewPrinterDialog by remember { mutableStateOf(false) }
    var editingPrinter by remember { mutableStateOf<PrinterConfig?>(null) }
    var testingPrinterId by remember { mutableStateOf<String?>(null) }
    var refreshingAll by remember { mutableStateOf(false) }

    val toast: (String) -> Unit = { msg ->
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    // Consume external VIEW / SEND share intent
    LaunchedEffect(incomingSource) {
        if (incomingSource != null) {
            lastDocument = incomingSource
            previewSource = incomingSource
            selectedTab = 0
            onConsumeIncomingSource()
        }
    }

    LaunchedEffect(lastDocument, defaultPrinter?.id, defaultPrinter?.defaultPaper, defaultPrinter?.ditherMode) {
        val doc = lastDocument
        if (doc == null) {
            lastDocPageCount = 0
            lastDocThumb?.recycle()
            lastDocThumb = null
            return@LaunchedEffect
        }
        loadingLastDoc = true
        val paper = defaultPrinter?.defaultPaper ?: com.lanprint.manager.data.PaperSize.A4
        val dither = defaultPrinter?.ditherMode ?: com.lanprint.manager.data.DitherMode.CLUSTERED_HALFTONE
        val autoLandscape = PrintEngine.suggestLandscape(context, doc)
        lastDocPageCount = PrintEngine.getPageCount(context, doc, paper, landscape = autoLandscape).coerceAtLeast(1)
        val oldThumb = lastDocThumb
        lastDocThumb = PrintEngine.renderPreview(
            context = context,
            source = doc,
            pageIndex = 0,
            options = PrintOptions(paperSize = paper, landscape = autoLandscape, ditherMode = dither),
            driver = defaultPrinter?.driver ?: com.lanprint.manager.data.DriverMode.PCL5E_RASTER,
            previewMode = PreviewMode.LASER_MONO,
            showMargins = false,
            maxDimension = 320,
        )
        oldThumb?.recycle()
        loadingLastDoc = false
    }

    DisposableEffect(Unit) {
        onDispose {
            lastDocThumb?.recycle()
            lastDocThumb = null
        }
    }

    // Initial load and probe default printer once
    LaunchedEffect(Unit) {
        PrinterStore.ensureLoaded(context)
        val def = PrinterStore.getDefaultPrinter(context)
        if (def != null) {
            PrinterStore.updateProbe(def.id, PrinterProbeState(checking = true))
            val res = PrinterProbe.probePrinter(def)
            PrinterStore.updateProbe(def.id, res)
        }
    }

    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = queryDisplayName(context, uri) ?: "PDF 文档"
            val doc = PrintSource.PdfUri(uri, name)
            lastDocument = doc
            previewSource = doc
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            val title = if (uris.size == 1) {
                queryDisplayName(context, uris[0]) ?: "图片打印"
            } else {
                "多图打印 (${uris.size} 张)"
            }
            val doc = PrintSource.Images(uris, title)
            lastDocument = doc
            previewSource = doc
        }
    }

    fun probeSinglePrinter(cfg: PrinterConfig, notify: Boolean) {
        if (testingPrinterId != null) return
        testingPrinterId = cfg.id
        PrinterStore.updateProbe(cfg.id, PrinterProbeState(checking = true))
        scope.launch {
            val res = PrinterProbe.probePrinter(cfg)
            PrinterStore.updateProbe(cfg.id, res)
            testingPrinterId = null
            if (notify) {
                if (res.online == true) {
                    haptics.confirm()
                    toast("${cfg.name} 在线 (${res.latencyMs}ms)")
                } else {
                    haptics.reject()
                    toast("${cfg.name} 连接失败: ${res.error ?: "不可达"}")
                }
            }
        }
    }

    fun launchPrintJob(printer: PrinterConfig, source: PrintSource, options: PrintOptions) {
        if (activePrintJob?.isActive == true) {
            haptics.reject()
            toast("当前有任务正在发送，请稍候或先取消")
            return
        }
        selectedTab = 0
        activePrintJob = scope.launch {
            try {
                val res = PrintEngine.executePrint(
                    context = context,
                    printer = printer,
                    source = source,
                    options = options,
                    recordHistory = true,
                    onProgress = { prog -> printProgress = prog },
                )
                res.onSuccess { rec ->
                    haptics.confirm()
                    toast(rec.message)
                }.onFailure { err ->
                    haptics.reject()
                    toast("打印失败: ${err.message ?: "未知错误"}")
                }
            } catch (_: CancellationException) {
                haptics.tick()
                printProgress = PrintProgress()
                toast("已取消打印任务")
            } finally {
                activePrintJob = null
            }
        }
    }

    val defaultProbe = defaultPrinter?.let { probes[it.id] }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = cs.surface,
        topBar = {
            LargeTopAppBar(
                title = {
                    val tabTitle = when (selectedTab) {
                        0 -> "局域网打印"
                        1 -> "打印机管理"
                        2 -> "打印记录"
                        else -> "偏好与服务"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tabTitle, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(10.dp))
                        val pillBg by animateColorAsState(
                            targetValue = when {
                                printProgress.active -> cs.primaryContainer
                                defaultPrinter == null -> cs.surfaceContainerHigh
                                defaultProbe?.online == true -> if (dark) StatusGreenContainerDark else StatusGreenContainerLight
                                defaultProbe?.online == false -> cs.errorContainer
                                else -> cs.surfaceContainerHigh
                            },
                            animationSpec = ExpressiveMotion.effectsDefault(),
                            label = "top_pill_bg",
                        )
                        val pillFg by animateColorAsState(
                            targetValue = when {
                                printProgress.active -> cs.onPrimaryContainer
                                defaultPrinter == null -> cs.onSurfaceVariant
                                defaultProbe?.online == true -> if (dark) StatusGreenDark else StatusGreenLight
                                defaultProbe?.online == false -> cs.onErrorContainer
                                else -> cs.onSurfaceVariant
                            },
                            animationSpec = ExpressiveMotion.effectsDefault(),
                            label = "top_pill_fg",
                        )
                        val pillText = when {
                            printProgress.active -> "发送中"
                            defaultPrinter == null -> "未添加"
                            defaultProbe?.checking == true -> "探测中"
                            defaultProbe?.online == true -> "在线 · ${defaultProbe.latencyMs ?: 0}ms"
                            defaultProbe?.online == false -> "离线"
                            else -> "就绪"
                        }
                        Surface(
                            color = pillBg,
                            shape = RoundedCornerShape(50),
                        ) {
                            Text(
                                text = pillText,
                                color = pillFg,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = cs.surface,
                    scrolledContainerColor = cs.surfaceContainer,
                ),
                actions = {
                    IconButton(onClick = {
                        haptics.confirm()
                        showScanDialog = true
                    }) {
                        Icon(AppIcons.Search, contentDescription = "扫描局域网打印机")
                    }
                    IconButton(onClick = {
                        if (refreshingAll) return@IconButton
                        haptics.tick()
                        refreshingAll = true
                        scope.launch {
                            PrinterStore.reload(context)
                            val list = PrinterStore.getPrintersSnapshot(context)
                            for (p in list) {
                                PrinterStore.updateProbe(p.id, PrinterProbeState(checking = true))
                                val res = PrinterProbe.probePrinter(p)
                                PrinterStore.updateProbe(p.id, res)
                            }
                            refreshingAll = false
                            haptics.confirm()
                            toast(if (list.isEmpty()) "请先添加局域网打印机" else "已刷新 ${list.size} 台打印机状态")
                        }
                    }) {
                        if (refreshingAll) {
                            ExpressiveLoadingIndicator(size = 22.dp, color = cs.primary)
                        } else {
                            Icon(AppIcons.Refresh, contentDescription = "刷新状态")
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = selectedTab == 1 || (selectedTab == 0 && printers.isEmpty()),
                enter = fadeIn(ExpressiveMotion.effectsDefault()) + expandVertically(ExpressiveMotion.spatialFast()),
                exit = fadeOut(ExpressiveMotion.effectsDefault()) + shrinkVertically(ExpressiveMotion.spatialFast()),
            ) {
                ExtendedFloatingActionButton(
                    onClick = {
                        haptics.confirm()
                        showNewPrinterDialog = true
                    },
                    shape = RoundedCornerShape(22.dp),
                    containerColor = cs.primaryContainer,
                    contentColor = cs.onPrimaryContainer,
                    icon = { Icon(AppIcons.Add, contentDescription = null) },
                    text = { Text("添加打印机") },
                )
            }
        },
        bottomBar = {
            NavigationBar(containerColor = cs.surfaceContainerLow) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = {
                        if (selectedTab != 0) haptics.tick()
                        selectedTab = 0
                    },
                    icon = { Icon(AppIcons.Print, contentDescription = null) },
                    label = { Text("打印") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = {
                        if (selectedTab != 1) haptics.tick()
                        selectedTab = 1
                    },
                    icon = { Icon(AppIcons.Devices, contentDescription = null) },
                    label = { Text("打印机") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = {
                        if (selectedTab != 2) haptics.tick()
                        selectedTab = 2
                    },
                    icon = { Icon(AppIcons.History, contentDescription = null) },
                    label = { Text("记录") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = {
                        if (selectedTab != 3) haptics.tick()
                        selectedTab = 3
                    },
                    icon = { Icon(AppIcons.Settings, contentDescription = null) },
                    label = { Text("设置") },
                )
            }
        },
    ) { padding ->
        AnimatedContent(
            targetState = selectedTab,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            transitionSpec = {
                val forward = targetState > initialState
                (slideInHorizontally(ExpressiveMotion.offsetSpring) { w -> if (forward) w / 8 else -w / 8 } +
                    fadeIn(ExpressiveMotion.effectsDefault())) togetherWith
                    (slideOutHorizontally(ExpressiveMotion.offsetSpring) { w -> if (forward) -w / 10 else w / 10 } +
                        fadeOut(ExpressiveMotion.effectsDefault()))
            },
            label = "main_tabs",
        ) { tab ->
            when (tab) {
                0 -> PrintTab(
                    defaultPrinter = defaultPrinter,
                    defaultProbe = defaultProbe,
                    printerCount = printers.size,
                    progress = printProgress,
                    testingPrinterId = testingPrinterId,
                    lastDocument = lastDocument,
                    lastDocPageCount = lastDocPageCount,
                    lastDocThumb = lastDocThumb,
                    loadingLastDoc = loadingLastDoc,
                    onOpenLastDocPreview = {
                        lastDocument?.let {
                            haptics.confirm()
                            previewSource = it
                        }
                    },
                    onClearLastDoc = {
                        haptics.tick()
                        lastDocument = null
                    },
                    onPickPdf = {
                        haptics.confirm()
                        pdfPicker.launch(arrayOf("application/pdf"))
                    },
                    onPickImages = {
                        haptics.confirm()
                        imagePicker.launch(arrayOf("image/*"))
                    },
                    onOpenTextPrint = {
                        haptics.confirm()
                        showTextDialog = true
                    },
                    onTestDefault = { cfg ->
                        haptics.tick()
                        probeSinglePrinter(cfg, notify = true)
                    },
                    onPrintTestPage = { cfg ->
                        haptics.confirm()
                        previewSource = PrintSource.TestPage(cfg)
                    },
                    onCancelJob = {
                        haptics.reject()
                        activePrintJob?.cancel()
                    },
                    onOpenScan = {
                        haptics.confirm()
                        showScanDialog = true
                    },
                    onOpenAddPrinter = {
                        haptics.confirm()
                        showNewPrinterDialog = true
                    },
                    onSwitchPrinterTab = {
                        haptics.tick()
                        selectedTab = 1
                    },
                    onOpenSystemPrintSettings = {
                        haptics.confirm()
                        onOpenSystemPrintSettings()
                    },
                )

                1 -> PrintersTab(
                    printers = printers,
                    probes = probes,
                    testingPrinterId = testingPrinterId,
                    onOpenScan = {
                        haptics.confirm()
                        showScanDialog = true
                    },
                    onSetDefault = { cfg ->
                        haptics.toggle()
                        PrinterStore.setDefaultPrinter(context, cfg.id)
                        toast("已设「${cfg.name}」为默认打印机")
                    },
                    onTest = { cfg ->
                        haptics.tick()
                        probeSinglePrinter(cfg, notify = true)
                    },
                    onEdit = { cfg ->
                        haptics.tick()
                        editingPrinter = cfg
                    },
                    onDelete = { cfg ->
                        haptics.reject()
                        PrinterStore.deletePrinter(context, cfg.id)
                        toast("已删除 ${cfg.name}")
                    },
                )

                2 -> HistoryTab(
                    history = history,
                    onClear = {
                        haptics.reject()
                        PrinterStore.clearHistory(context)
                        toast("已清空打印记录")
                    },
                )

                else -> SettingsTab(
                    dynamicColor = dynamicColor,
                    onDynamicColorChange = onDynamicColorChange,
                    onOpenSystemPrintSettings = {
                        haptics.confirm()
                        onOpenSystemPrintSettings()
                    },
                    onOpenAbout = {
                        haptics.confirm()
                        showAboutDialog = true
                    },
                )
            }
        }
    }

    if (showNewPrinterDialog) {
        PrinterEditDialog(
            initial = null,
            onDismiss = { showNewPrinterDialog = false },
            onSave = { cfg ->
                PrinterStore.savePrinter(context, cfg)
                showNewPrinterDialog = false
                toast("已添加 ${cfg.name}")
                probeSinglePrinter(cfg, notify = false)
            },
        )
    }

    editingPrinter?.let { target ->
        PrinterEditDialog(
            initial = target,
            onDismiss = { editingPrinter = null },
            onSave = { cfg ->
                PrinterStore.savePrinter(context, cfg)
                editingPrinter = null
                toast("已保存 ${cfg.name}")
                probeSinglePrinter(cfg, notify = false)
            },
        )
    }

    if (showScanDialog) {
        LanScanDialog(
            onDismiss = { showScanDialog = false },
            onSelect = { found ->
                showScanDialog = false
                val proto = found.recommendedProtocol()
                editingPrinter = PrinterConfig(
                    name = found.modelName?.takeIf { it.isNotBlank() } ?: "HP LaserJet (${found.host})",
                    host = found.host,
                    port = proto.defaultPort,
                    protocol = proto,
                    isDefault = printers.isEmpty(),
                )
            },
        )
    }

    if (showTextDialog) {
        TextPrintDialog(
            onDismiss = { showTextDialog = false },
            onContinue = { title, body ->
                showTextDialog = false
                val doc = PrintSource.PlainText(body, title)
                lastDocument = doc
                previewSource = doc
            },
        )
    }

    if (showAboutDialog) {
        AboutDialog(
            onDismiss = { showAboutDialog = false },
        )
    }

    previewSource?.let { src ->
        PrintPreviewDialog(
            source = src,
            printers = printers,
            initialPrinter = defaultPrinter,
            onDismiss = { previewSource = null },
            onStartPrint = { printer, options ->
                previewSource = null
                launchPrintJob(printer, src, options)
            },
        )
    }
}

@Composable
private fun PrintTab(
    defaultPrinter: PrinterConfig?,
    defaultProbe: PrinterProbeState?,
    printerCount: Int,
    progress: PrintProgress,
    testingPrinterId: String?,
    lastDocument: PrintSource?,
    lastDocPageCount: Int,
    lastDocThumb: Bitmap?,
    loadingLastDoc: Boolean,
    onOpenLastDocPreview: () -> Unit,
    onClearLastDoc: () -> Unit,
    onPickPdf: () -> Unit,
    onPickImages: () -> Unit,
    onOpenTextPrint: () -> Unit,
    onTestDefault: (PrinterConfig) -> Unit,
    onPrintTestPage: (PrinterConfig) -> Unit,
    onCancelJob: () -> Unit,
    onOpenScan: () -> Unit,
    onOpenAddPrinter: () -> Unit,
    onSwitchPrinterTab: () -> Unit,
    onOpenSystemPrintSettings: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Hero default printer status card
        item {
            if (defaultPrinter == null) {
                Surface(
                    color = cs.primaryContainer.copy(alpha = 0.52f),
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("尚未配置局域网打印机", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                        Text(
                            text = "输入打印机局域网 IP（如 HP LaserJet Pro M202n），默认使用 TCP 9100 + 通用 PCL 5e/5c 光栅驱动直打，无需厂商闭源插件。",
                            fontSize = 13.sp,
                            color = cs.onSurfaceVariant,
                            lineHeight = 19.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onOpenAddPrinter,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(AppIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("手动输入 IP")
                            }
                            FilledTonalButton(
                                onClick = onOpenScan,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("扫描局域网")
                            }
                        }
                    }
                }
            } else {
                val online = defaultProbe?.online == true
                val offline = defaultProbe?.online == false
                val cardBg by animateColorAsState(
                    targetValue = when {
                        online -> if (dark) StatusGreenContainerDark.copy(alpha = 0.45f) else StatusGreenContainerLight.copy(alpha = 0.55f)
                        offline -> cs.errorContainer.copy(alpha = 0.45f)
                        else -> cs.surfaceContainerLow
                    },
                    animationSpec = ExpressiveMotion.effectsDefault(),
                    label = "hero_bg",
                )
                val statusFg = when {
                    online -> if (dark) StatusGreenDark else StatusGreenLight
                    offline -> cs.error
                    else -> cs.onSurfaceVariant
                }
                val statusLabel = when {
                    defaultProbe?.checking == true || testingPrinterId == defaultPrinter.id -> "正在探测端口..."
                    online -> "在线 · ${defaultProbe?.latencyMs ?: 0}ms"
                    offline -> "离线 (${defaultProbe?.error ?: "不可达"})"
                    else -> "点击测试连接"
                }

                Surface(
                    color = cardBg,
                    shape = RoundedCornerShape(28.dp),
                    border = if (online) BorderStroke(1.dp, statusFg.copy(alpha = 0.25f)) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(ExpressiveMotion.sizeSpring),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = defaultPrinter.name,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Surface(
                                        color = cs.primaryContainer,
                                        shape = RoundedCornerShape(50),
                                    ) {
                                        Text(
                                            text = "默认",
                                            color = cs.onPrimaryContainer,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = defaultPrinter.endpointSummary(),
                                    fontSize = 13.sp,
                                    color = cs.primary,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            if (printerCount > 1) {
                                FilledTonalButton(
                                    onClick = onSwitchPrinterTab,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    Text("切换 ($printerCount)", fontSize = 12.sp)
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(color = cs.surface.copy(alpha = 0.72f), shape = RoundedCornerShape(50)) {
                                Text(
                                    text = statusLabel,
                                    color = statusFg,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                            Surface(color = cs.surface.copy(alpha = 0.72f), shape = RoundedCornerShape(50)) {
                                Text(
                                    text = "${defaultPrinter.driver.shortLabel} · ${defaultPrinter.dpi} DPI · ${defaultPrinter.defaultPaper.id}",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }

                        if (!defaultProbe?.deviceInfo.isNullOrBlank()) {
                            Text(
                                text = "设备识别: ${defaultProbe?.deviceInfo}",
                                fontSize = 11.sp,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = { onTestDefault(defaultPrinter) },
                                enabled = testingPrinterId == null,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                if (testingPrinterId == defaultPrinter.id) {
                                    ExpressiveLoadingIndicator(size = 18.dp, color = cs.primary)
                                    Spacer(Modifier.width(6.dp))
                                    Text("检测中")
                                } else {
                                    Icon(AppIcons.NetworkCheck, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("测试连接")
                                }
                            }
                            Button(
                                onClick = { onPrintTestPage(defaultPrinter) },
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(AppIcons.TestPage, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("打印测试页")
                            }
                        }
                    }
                }
            }
        }

        // Active print job progress card
        item {
            AnimatedVisibility(
                visible = progress.active,
                enter = fadeIn(ExpressiveMotion.effectsDefault()) + expandVertically(ExpressiveMotion.spatialFast()),
                exit = fadeOut(ExpressiveMotion.effectsDefault()) + shrinkVertically(ExpressiveMotion.spatialFast()),
            ) {
                Surface(
                    color = cs.primaryContainer.copy(alpha = 0.62f),
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ExpressiveLoadingIndicator(size = 24.dp, color = cs.primary)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = progress.jobName.ifBlank { "正在打印" },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = progress.stage,
                                    fontSize = 12.sp,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = onCancelJob,
                                shape = RoundedCornerShape(14.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Text("取消", fontSize = 12.sp, color = cs.error)
                            }
                        }
                        WavyLinearProgressIndicator(progress = progress.progress, color = cs.primary)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            val pageTxt = if (progress.totalPages > 0) {
                                "进度: 第 ${progress.currentPage} / ${progress.totalPages} 页"
                            } else {
                                "准备数据中"
                            }
                            Text(pageTxt, fontSize = 11.sp, color = cs.onSurfaceVariant)
                            Text(
                                text = "已发送 ${Formatters.bytes(progress.bytesSent)}",
                                fontSize = 11.sp,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Loaded document quick preview & page count card
        if (lastDocument != null) {
            item {
                Surface(
                    color = cs.surfaceContainerLow,
                    shape = RoundedCornerShape(26.dp),
                    border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.22f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            color = Color.White,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .width(64.dp)
                                .height(88.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                val thumb = lastDocThumb
                                if (thumb != null && !thumb.isRecycled) {
                                    Image(
                                        bitmap = thumb.asImageBitmap(),
                                        contentDescription = "文档缩略图",
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else if (loadingLastDoc) {
                                    ExpressiveLoadingIndicator(size = 20.dp, color = cs.primary)
                                }
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "已加载文档",
                                    fontSize = 11.sp,
                                    color = cs.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                )
                                Spacer(Modifier.width(8.dp))
                                Surface(color = cs.primaryContainer, shape = RoundedCornerShape(50)) {
                                    Text(
                                        text = if (loadingLastDoc) "统计中..." else "共 $lastDocPageCount 页",
                                        color = cs.onPrimaryContainer,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                text = lastDocument.title,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onOpenLastDocPreview,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Icon(AppIcons.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text("预览效果 / 打印", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = onClearLastDoc,
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                ) {
                                    Text("清除", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Quick Print actions card
        item {
            Surface(
                color = cs.surfaceContainerLow,
                shape = RoundedCornerShape(26.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("选择文件预览与打印", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                    QuickPrintActionRow(
                        icon = AppIcons.Pdf,
                        title = "选择 PDF 文档",
                        subtitle = "实时显示文档页数、激光黑白预览、边距参考线与页码筛选",
                        onClick = onPickPdf,
                    )
                    QuickPrintActionRow(
                        icon = AppIcons.Photo,
                        title = "选择照片 / 多图",
                        subtitle = "支持相册多选、EXIF 方向纠偏与 Floyd-Steinberg 灰度抖动",
                        onClick = onPickImages,
                    )
                    QuickPrintActionRow(
                        icon = AppIcons.TextDoc,
                        title = "文本内容打印",
                        subtitle = "输入或粘贴纯文字，自动按纸张边距分页排版打印",
                        onClick = onOpenTextPrint,
                    )
                }
            }
        }

        // System PrintService integration shortcut card
        item {
            Surface(
                color = cs.surfaceContainerLow,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("替代系统自带打印服务", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                    Text(
                        text = "在系统「打印」设置中开启「局域网打印服务」后，在微信、浏览器、WPS 等任何应用点击打印或分享，都可直接调用本引擎发送至 HP M202n。",
                        fontSize = 12.sp,
                        color = cs.onSurfaceVariant,
                        lineHeight = 18.sp,
                    )
                    FilledTonalButton(
                        onClick = onOpenSystemPrintSettings,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(AppIcons.OpenSettings, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("打开 Android 系统打印设置")
                    }
                }
            }
        }

        item { Spacer(Modifier.height(76.dp)) }
    }
}

@Composable
private fun QuickPrintActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        color = cs.surfaceContainer,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = cs.primaryContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.size(42.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, contentDescription = null, tint = cs.onPrimaryContainer, modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                Spacer(Modifier.height(2.dp))
                Text(subtitle, fontSize = 12.sp, color = cs.onSurfaceVariant, lineHeight = 16.sp)
            }
            Icon(AppIcons.ChevronRight, contentDescription = null, tint = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun PrintersTab(
    printers: List<PrinterConfig>,
    probes: Map<String, PrinterProbeState>,
    testingPrinterId: String?,
    onOpenScan: () -> Unit,
    onSetDefault: (PrinterConfig) -> Unit,
    onTest: (PrinterConfig) -> Unit,
    onEdit: (PrinterConfig) -> Unit,
    onDelete: (PrinterConfig) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Surface(
                color = cs.secondaryContainer.copy(alpha = 0.58f),
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("自动发现局域网打印机", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = cs.onSecondaryContainer)
                        Text("扫描当前 Wi-Fi 网段 9100 / 631 / 515 端口", fontSize = 12.sp, color = cs.onSecondaryContainer.copy(alpha = 0.8f))
                    }
                    FilledTonalButton(onClick = onOpenScan, shape = RoundedCornerShape(16.dp)) {
                        Icon(AppIcons.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("扫描", fontSize = 13.sp)
                    }
                }
            }
        }

        if (printers.isEmpty()) {
            item {
                Text(
                    text = "暂无已保存打印机，点击右下角「添加打印机」输入 IP，或点击上方「扫描」自动发现。",
                    color = cs.onSurfaceVariant,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            items(printers, key = { it.id }) { cfg ->
                val probe = probes[cfg.id]
                val statusColor = when (probe?.online) {
                    true -> if (dark) StatusGreenDark else StatusGreenLight
                    false -> cs.error
                    null -> cs.onSurfaceVariant
                }
                Surface(
                    color = cs.surfaceContainerLow,
                    shape = RoundedCornerShape(24.dp),
                    border = if (cfg.isDefault) BorderStroke(1.dp, cs.primary.copy(alpha = 0.35f)) else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateContentSize(ExpressiveMotion.sizeSpring),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = cfg.name,
                                        color = cs.onSurface,
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (cfg.isDefault) {
                                        Spacer(Modifier.width(8.dp))
                                        Surface(color = cs.primaryContainer, shape = RoundedCornerShape(50)) {
                                            Text(
                                                text = "默认",
                                                color = cs.onPrimaryContainer,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    if (probe?.online != null) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = if (probe.online) "在线 ${probe.latencyMs ?: 0}ms" else "离线",
                                            color = statusColor,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(cfg.endpointSummary(), color = cs.primary, fontSize = 13.sp)
                                Text(
                                    text = "${cfg.driver.shortLabel} · ${cfg.dpi} DPI · ${cfg.defaultPaper.id} · ${cfg.ditherMode.label}",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { onSetDefault(cfg) },
                                enabled = !cfg.isDefault,
                            ) {
                                Icon(
                                    AppIcons.Star,
                                    contentDescription = "设为默认",
                                    tint = if (cfg.isDefault) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.55f),
                                )
                            }
                            IconButton(
                                enabled = testingPrinterId == null,
                                onClick = { onTest(cfg) },
                            ) {
                                if (testingPrinterId == cfg.id) {
                                    ExpressiveLoadingIndicator(size = 20.dp, color = cs.primary)
                                } else {
                                    Icon(AppIcons.NetworkCheck, contentDescription = "测试连接", tint = cs.primary)
                                }
                            }
                            IconButton(onClick = { onEdit(cfg) }) {
                                Icon(AppIcons.Edit, contentDescription = "编辑", tint = cs.onSurfaceVariant)
                            }
                            IconButton(onClick = { onDelete(cfg) }) {
                                Icon(AppIcons.Delete, contentDescription = "删除", tint = cs.error)
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(84.dp)) }
    }
}

@Composable
private fun HistoryTab(
    history: List<PrintRecord>,
    onClear: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dark = isSystemInDarkTheme()
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA) }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("最近打印 (${history.size})", color = cs.onSurface, fontWeight = FontWeight.Bold)
                if (history.isNotEmpty()) {
                    OutlinedButton(onClick = onClear, shape = RoundedCornerShape(16.dp)) {
                        Text("清空记录", fontSize = 12.sp)
                    }
                }
            }
        }
        if (history.isEmpty()) {
            item {
                Text(
                    text = "暂无打印记录。通过本应用或系统打印服务发起打印后，任务状态会自动保存在这里。",
                    color = cs.onSurfaceVariant,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(16.dp),
                )
            }
        } else {
            items(history, key = { it.id }) { rec ->
                val statusCol = if (rec.success) {
                    if (dark) StatusGreenDark else StatusGreenLight
                } else {
                    cs.error
                }
                Surface(
                    color = cs.surfaceContainerLow,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (rec.success) AppIcons.CheckCircle else AppIcons.ErrorOutline,
                                contentDescription = null,
                                tint = statusCol,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = rec.jobName,
                                color = cs.onSurface,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (rec.timestamp > 0L) fmt.format(Date(rec.timestamp)) else "",
                                color = cs.onSurfaceVariant,
                                fontSize = 11.sp,
                            )
                        }
                        Text(
                            text = "${rec.printerName} (${rec.printerHost}) · ${rec.driverLabel}",
                            color = cs.primary,
                            fontSize = 12.sp,
                        )
                        Text(
                            text = rec.message,
                            color = if (rec.success) cs.onSurfaceVariant else cs.error,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    dynamicColor: Boolean,
    onDynamicColorChange: (Boolean) -> Unit,
    onOpenSystemPrintSettings: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val context = LocalContext.current
    val haptics = rememberMochiHaptics()
    val cs = MaterialTheme.colorScheme
    var hapticsEnabled by remember { mutableStateOf(AppPrefs.isHapticsEnabled(context)) }

    LazyColumn(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Surface(
                color = cs.surfaceContainerLow,
                shape = RoundedCornerShape(26.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("界面、动效与马达触感", color = cs.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Icon(AppIcons.Palette, contentDescription = null, tint = cs.primary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Material You 壁纸动态取色", color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("跟随系统主题与壁纸自动配色 (Android 12+)", color = cs.onSurfaceVariant, fontSize = 11.sp)
                        }
                        Switch(
                            checked = dynamicColor,
                            onCheckedChange = { enabled ->
                                haptics.toggle()
                                onDynamicColorChange(enabled)
                            },
                        )
                    }
                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Icon(AppIcons.Vibration, contentDescription = null, tint = cs.primary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("线性马达触感反馈", color = cs.onSurface, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("调用系统线性马达原语 (CLICK / TICK) 提供清脆交互反馈", color = cs.onSurfaceVariant, fontSize = 11.sp)
                        }
                        Switch(
                            checked = hapticsEnabled,
                            onCheckedChange = { enabled ->
                                hapticsEnabled = enabled
                                AppPrefs.setHapticsEnabled(context, enabled)
                                if (enabled) haptics.confirm()
                            },
                        )
                    }
                }
            }
        }

        item {
            Surface(
                color = cs.surfaceContainerLow,
                shape = RoundedCornerShape(26.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Android 系统打印服务集成", color = cs.onSurface, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Text(
                        text = "本应用已内置标准 PrintService。若手机自带的「默认打印服务」找不到或无法驱动 HP LaserJet Pro M202n，可在系统打印设置中开启「局域网打印服务」（可同时关闭失效的系统默认服务）。",
                        color = cs.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    Button(
                        onClick = onOpenSystemPrintSettings,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(AppIcons.OpenSettings, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("打开系统「打印」设置")
                    }
                }
            }
        }

        item {
            Surface(
                color = cs.surfaceContainerLow,
                shape = RoundedCornerShape(26.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("通用驱动说明（HP LaserJet Pro M202n 推荐）", color = cs.onSurface, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        text = "• 默认组合：TCP 9100 (Raw JetDirect) + 通用 PCL 5e/5c 光栅（45° 激光聚簇网屏）+ 300 DPI\n" +
                            "• 高清文档：可在预览或打印机配置中切换至 600 DPI，采用 512px 分条带流式渲染与 PackBits 压缩，避免内存溢出\n" +
                            "• 备用引擎：同时支持 PostScript 8-bit 灰度（硬件挂网）、PDF 直打（PJL 封装）与 PWG 光栅（IPP 631 / LPD 515）",
                        color = cs.onSurfaceVariant,
                        fontSize = 12.sp,
                        lineHeight = 19.sp,
                    )
                }
            }
        }

        item {
            Surface(
                onClick = onOpenAbout,
                color = cs.surfaceContainerLow,
                shape = RoundedCornerShape(26.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .background(cs.primaryContainer, RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            AppIcons.Info,
                            contentDescription = null,
                            tint = cs.onPrimaryContainer,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("关于本软件", color = cs.onSurface, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "作者 LZR_114514 · PolyForm Noncommercial 1.0.0 · Vibe Code 声明",
                            color = cs.onSurfaceVariant,
                            fontSize = 12.sp,
                        )
                    }
                    Icon(
                        AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}
