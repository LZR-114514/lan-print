package com.lanprint.manager.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lanprint.manager.data.DitherMode
import com.lanprint.manager.data.DriverMode
import com.lanprint.manager.data.PaperSize
import com.lanprint.manager.data.PrinterConfig
import com.lanprint.manager.data.TransportProtocol
import com.lanprint.manager.engine.DiscoveredPrinter
import com.lanprint.manager.engine.PrinterProbe
import kotlinx.coroutines.launch

@Composable
fun PrinterEditDialog(
    initial: PrinterConfig?,
    onDismiss: () -> Unit,
    onSave: (PrinterConfig) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberMochiHaptics()
    val scope = rememberCoroutineScope()

    var name by remember { mutableStateOf(initial?.name ?: "HP LaserJet Pro M202n") }
    var host by remember { mutableStateOf(initial?.host ?: "") }
    var protocol by remember { mutableStateOf(initial?.protocol ?: TransportProtocol.RAW_9100) }
    var portText by remember { mutableStateOf((initial?.port ?: protocol.defaultPort).toString()) }
    var driver by remember { mutableStateOf(initial?.driver ?: DriverMode.PCL5E_RASTER) }
    var ippPath by remember { mutableStateOf(initial?.ippPath ?: "ipp/print") }
    var lpdQueue by remember { mutableStateOf(initial?.lpdQueue ?: "lp") }
    var dpi by remember { mutableStateOf(initial?.dpi ?: 300) }
    var defaultPaper by remember { mutableStateOf(initial?.defaultPaper ?: PaperSize.A4) }
    var ditherMode by remember { mutableStateOf(initial?.ditherMode ?: DitherMode.CLUSTERED_HALFTONE) }
    var isDefault by remember { mutableStateOf(initial?.isDefault ?: (initial == null)) }

    var probing by remember { mutableStateOf(false) }
    var probeMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = {
            Text(
                text = if (initial == null) "添加 IP 打印机" else "编辑打印机",
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it.trim() },
                        label = { Text("打印机 IP / 主机") },
                        placeholder = { Text("如 192.168.1.100") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(16.dp),
                    )
                    FilledTonalButton(
                        onClick = {
                            if (host.isBlank() || probing) return@FilledTonalButton
                            haptics.confirm()
                            probing = true
                            probeMsg = null
                            scope.launch {
                                val res = PrinterProbe.probeHostQuick(host)
                                probing = false
                                if (res != null) {
                                    haptics.confirm()
                                    val recProto = res.recommendedProtocol()
                                    protocol = recProto
                                    portText = recProto.defaultPort.toString()
                                    if (!res.modelName.isNullOrBlank()) {
                                        name = res.modelName
                                    }
                                    probeMsg = "探测成功 (${res.latencyMs}ms)，开放端口: ${res.openPorts.joinToString("/")}" +
                                        (res.modelName?.let { "\n型号: $it" } ?: "")
                                } else {
                                    haptics.reject()
                                    probeMsg = "未探测到 9100/631/515 端口，请检查 IP 或打印机电源"
                                }
                            }
                        },
                        enabled = host.isNotBlank() && !probing,
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        if (probing) {
                            ExpressiveLoadingIndicator(size = 18.dp, color = cs.onSecondaryContainer)
                        } else {
                            Text("探测", fontSize = 13.sp)
                        }
                    }
                }

                AnimatedVisibility(visible = probeMsg != null) {
                    Surface(
                        color = cs.surfaceContainerHigh,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = probeMsg.orEmpty(),
                            fontSize = 12.sp,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("显示名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                )

                Text("传输协议", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TransportProtocol.entries.forEach { p ->
                        FilterChip(
                            selected = protocol == p,
                            onClick = {
                                haptics.tick()
                                protocol = p
                                portText = p.defaultPort.toString()
                            },
                            label = { Text(p.label, fontSize = 12.sp) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { portText = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("端口") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(104.dp),
                        shape = RoundedCornerShape(16.dp),
                    )
                    if (protocol == TransportProtocol.IPP) {
                        OutlinedTextField(
                            value = ippPath,
                            onValueChange = { ippPath = it },
                            label = { Text("IPP 路径") },
                            placeholder = { Text("ipp/print") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp),
                        )
                    } else if (protocol == TransportProtocol.LPD) {
                        OutlinedTextField(
                            value = lpdQueue,
                            onValueChange = { lpdQueue = it },
                            label = { Text("LPD 队列名") },
                            placeholder = { Text("lp / RAW") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(16.dp),
                        )
                    }
                }

                Text("通用驱动引擎", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DriverMode.entries.forEach { mode ->
                        val selected = driver == mode
                        Surface(
                            color = if (selected) cs.primaryContainer else cs.surfaceContainerLow,
                            shape = RoundedCornerShape(16.dp),
                            border = if (selected) BorderStroke(1.2.dp, cs.primary) else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    haptics.tick()
                                    driver = mode
                                },
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = mode.label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) cs.onPrimaryContainer else cs.onSurface,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = mode.desc,
                                    fontSize = 11.sp,
                                    color = if (selected) cs.onPrimaryContainer.copy(alpha = 0.8f) else cs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                Text("默认纸张与分辨率", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurfaceVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PaperSize.entries.forEach { paper ->
                        FilterChip(
                            selected = defaultPaper == paper,
                            onClick = {
                                haptics.tick()
                                defaultPaper = paper
                            },
                            label = { Text(paper.id, fontSize = 12.sp) },
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = dpi == 300,
                        onClick = { haptics.tick(); dpi = 300 },
                        label = { Text("300 DPI (推荐)", fontSize = 12.sp) },
                    )
                    FilterChip(
                        selected = dpi == 600,
                        onClick = { haptics.tick(); dpi = 600 },
                        label = { Text("600 DPI (高清)", fontSize = 12.sp) },
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DitherMode.entries.forEach { m ->
                        FilterChip(
                            selected = ditherMode == m,
                            onClick = { haptics.tick(); ditherMode = m },
                            label = { Text(m.shortLabel, fontSize = 12.sp) },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("设为默认打印机", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Switch(
                        checked = isDefault,
                        onCheckedChange = {
                            haptics.toggle()
                            isDefault = it
                        },
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanHost = host.trim()
                    if (cleanHost.isEmpty()) {
                        haptics.reject()
                        return@Button
                    }
                    haptics.confirm()
                    val parsedPort = portText.toIntOrNull()?.coerceIn(1, 65535) ?: protocol.defaultPort
                    val cfg = (initial ?: PrinterConfig()).copy(
                        name = name.trim().ifBlank { "局域网打印机 ($cleanHost)" },
                        host = cleanHost,
                        port = parsedPort,
                        protocol = protocol,
                        driver = driver,
                        ippPath = ippPath.trim().ifBlank { "ipp/print" },
                        lpdQueue = lpdQueue.trim().ifBlank { "lp" },
                        dpi = dpi,
                        defaultPaper = defaultPaper,
                        ditherMode = ditherMode,
                        isDefault = isDefault,
                    )
                    onSave(cfg)
                },
                enabled = host.isNotBlank(),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@Composable
fun LanScanDialog(
    onDismiss: () -> Unit,
    onSelect: (DiscoveredPrinter) -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val haptics = rememberMochiHaptics()

    var scanning by remember { mutableStateOf(true) }
    var progress by remember { mutableFloatStateOf(0f) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val found = remember { mutableStateListOf<DiscoveredPrinter>() }

    LaunchedEffect(Unit) {
        scanning = true
        progress = 0.02f
        errorMsg = null
        found.clear()
        runCatching {
            PrinterProbe.scanLanSubnet(
                context = context,
                onProgress = { progress = it },
                onFound = { item ->
                    if (found.none { it.host == item.host }) {
                        found.add(item)
                    }
                },
            )
        }.onFailure {
            errorMsg = it.message ?: "扫描失败"
        }
        scanning = false
        progress = 1f
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("扫描局域网打印机", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (scanning) {
                    ExpressiveLoadingIndicator(size = 24.dp, color = cs.primary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (scanning) {
                    WavyLinearProgressIndicator(progress = progress)
                    Text(
                        text = "正在扫描当前 Wi-Fi 网段 9100 / 631 端口 (${(progress * 100).toInt()}%)...",
                        fontSize = 12.sp,
                        color = cs.onSurfaceVariant,
                    )
                }
                errorMsg?.let { err ->
                    Surface(color = cs.errorContainer, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Text(err, color = cs.onErrorContainer, fontSize = 12.sp, modifier = Modifier.padding(10.dp))
                    }
                }
                if (!scanning && found.isEmpty() && errorMsg == null) {
                    Text(
                        "未扫描到开放 9100/631 端口的设备，可关闭后手动输入 IP 添加。",
                        fontSize = 13.sp,
                        color = cs.onSurfaceVariant,
                    )
                }
                found.forEach { item ->
                    Surface(
                        color = cs.surfaceContainerLow,
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                haptics.confirm()
                                onSelect(item)
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(AppIcons.Print, contentDescription = null, tint = cs.primary, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.modelName ?: "网络打印机",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                )
                                Text(
                                    text = "${item.host} · 端口 ${item.openPorts.joinToString("/")} · ${item.latencyMs}ms",
                                    fontSize = 12.sp,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            Text("添加", color = cs.primary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
fun TextPrintDialog(
    onDismiss: () -> Unit,
    onContinue: (title: String, body: String) -> Unit,
) {
    val haptics = rememberMochiHaptics()
    var title by remember { mutableStateOf("快速文本打印") }
    var body by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text("输入文本打印", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("文档标题") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("正文内容") },
                    placeholder = { Text("粘贴或输入需要打印的文字内容...") },
                    minLines = 5,
                    maxLines = 9,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (body.isBlank()) {
                        haptics.reject()
                        return@Button
                    }
                    haptics.confirm()
                    onContinue(title.ifBlank { "文本打印" }, body)
                },
                enabled = body.isNotBlank(),
                shape = RoundedCornerShape(16.dp),
            ) {
                Text("下一步预览")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(16.dp)) { Text("取消") }
        },
    )
}
