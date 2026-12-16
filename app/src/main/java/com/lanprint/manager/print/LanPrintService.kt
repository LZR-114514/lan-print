package com.lanprint.manager.print

import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintJobId
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import com.lanprint.manager.data.PaperSize
import com.lanprint.manager.data.PrintOptions
import com.lanprint.manager.data.PrinterConfig
import com.lanprint.manager.data.PrinterStore
import com.lanprint.manager.engine.PrintEngine
import com.lanprint.manager.engine.PrintSource
import com.lanprint.manager.engine.PrinterProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

class LanPrintService : PrintService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val runningJobs = ConcurrentHashMap<PrintJobId, Job>()

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession {
        return LanPrinterDiscoverySession(this)
    }

    override fun onPrintJobQueued(printJob: PrintJob) {
        PrinterStore.reload(this)
        val localId = printJob.info.printerId?.localId
        val printer = PrinterStore.getPrintersSnapshot(this).firstOrNull { it.id == localId }
            ?: PrinterStore.getDefaultPrinter(this)

        if (printer == null) {
            printJob.fail("未找到对应的局域网打印机，请先在「局域网打印」中添加 IP")
            return
        }

        if (!printJob.start()) {
            return
        }

        val pfd = printJob.document.data
        if (pfd == null) {
            printJob.fail("系统未提供可打印的 PDF 数据")
            return
        }

        val dupPfd = runCatching { ParcelFileDescriptor.dup(pfd.fileDescriptor) }.getOrNull()
        runCatching { pfd.close() }
        if (dupPfd == null) {
            printJob.fail("无法读取系统打印文档流")
            return
        }

        val jobId = printJob.id
        val info = printJob.info
        val attrs = info.attributes
        val paper = PaperSize.fromMediaSize(attrs.mediaSize)
        val landscape = attrs.mediaSize?.let { !it.isPortrait } ?: false
        val reqDpi = attrs.resolution?.horizontalDpi?.takeIf { it in listOf(300, 600) } ?: printer.dpi
        val rangeExpr = formatPageRanges(info.pages)
        val options = PrintOptions(
            paperSize = paper,
            copies = info.copies.coerceIn(1, 99),
            landscape = landscape,
            dpi = reqDpi,
            ditherMode = printer.ditherMode,
            pageRange = rangeExpr,
        )
        val jobTitle = info.label.ifBlank { "系统打印任务" }

        val job = serviceScope.launch {
            val tempPdf = File.createTempFile("sys_print_", ".pdf", cacheDir)
            try {
                withContext(Dispatchers.IO) {
                    dupPfd.use { fd ->
                        FileInputStream(fd.fileDescriptor).use { inp ->
                            FileOutputStream(tempPdf).use { out -> inp.copyTo(out) }
                        }
                    }
                }

                val result = PrintEngine.executePrint(
                    context = this@LanPrintService,
                    printer = printer,
                    source = PrintSource.PdfFile(tempPdf, jobTitle),
                    options = options,
                    recordHistory = true,
                    onProgress = { prog ->
                        serviceScope.launch(Dispatchers.Main.immediate) {
                            if (printJob.isStarted) {
                                runCatching {
                                    printJob.setProgress(prog.progress.coerceIn(0f, 1f))
                                    printJob.setStatus(prog.stage)
                                }
                            }
                        }
                    },
                )

                result.onSuccess {
                    if (printJob.isStarted) printJob.complete()
                }.onFailure { err ->
                    if (printJob.isStarted) printJob.fail(err.message ?: "打印失败")
                }
            } catch (_: CancellationException) {
                if (printJob.isStarted || printJob.isQueued) {
                    runCatching { printJob.cancel() }
                }
            } catch (e: Exception) {
                if (printJob.isStarted) {
                    printJob.fail(e.message ?: "打印异常")
                }
            } finally {
                tempPdf.delete()
                runningJobs.remove(jobId)
            }
        }
        runningJobs[jobId] = job
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        runningJobs.remove(printJob.id)?.cancel()
        runCatching { printJob.cancel() }
    }

    override fun onDestroy() {
        runningJobs.values.forEach { it.cancel() }
        runningJobs.clear()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun formatPageRanges(ranges: Array<PageRange>?): String {
        if (ranges.isNullOrEmpty()) return ""
        if (ranges.any { it == PageRange.ALL_PAGES }) return ""
        return ranges.joinToString(",") { r ->
            val s = r.start + 1
            val e = r.end + 1
            if (s == e) "$s" else "$s-$e"
        }
    }

    private class LanPrinterDiscoverySession(
        private val service: LanPrintService,
    ) : PrinterDiscoverySession() {

        private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>) {
            PrinterStore.reload(service)
            val saved = PrinterStore.getPrintersSnapshot(service)
            val infos = saved.map { buildPrinterInfo(it, PrinterInfo.STATUS_IDLE, null) }
            if (infos.isNotEmpty()) {
                addPrinters(infos)
            }
        }

        override fun onStopPrinterDiscovery() = Unit

        override fun onValidatePrinters(printerIds: MutableList<PrinterId>) {
            PrinterStore.reload(service)
            val saved = PrinterStore.getPrintersSnapshot(service).associateBy { it.id }
            val updated = printerIds.mapNotNull { pid ->
                saved[pid.localId]?.let { buildPrinterInfo(it, PrinterInfo.STATUS_IDLE, null) }
            }
            if (updated.isNotEmpty()) addPrinters(updated)
        }

        override fun onStartPrinterStateTracking(printerId: PrinterId) {
            PrinterStore.reload(service)
            val cfg = PrinterStore.getPrintersSnapshot(service).firstOrNull { it.id == printerId.localId }
                ?: return
            addPrinters(listOf(buildPrinterInfo(cfg, PrinterInfo.STATUS_IDLE, null)))
            sessionScope.launch {
                val probe = PrinterProbe.probePrinter(cfg)
                PrinterStore.updateProbe(cfg.id, probe)
                val status = if (probe.online == true) PrinterInfo.STATUS_IDLE else PrinterInfo.STATUS_UNAVAILABLE
                val desc = if (probe.online == true) {
                    "${cfg.host}:${cfg.port} · ${cfg.driver.shortLabel} (${probe.latencyMs}ms)"
                } else {
                    "${cfg.host}:${cfg.port} · 离线或不可达"
                }
                addPrinters(listOf(buildPrinterInfo(cfg, status, desc)))
            }
        }

        override fun onStopPrinterStateTracking(printerId: PrinterId) = Unit

        override fun onDestroy() {
            sessionScope.cancel()
        }

        private fun buildPrinterInfo(
            cfg: PrinterConfig,
            status: Int,
            customDesc: String?,
        ): PrinterInfo {
            val pid = service.generatePrinterId(cfg.id)
            val caps = PrinterCapabilitiesInfo.Builder(pid).apply {
                for (paper in PaperSize.entries) {
                    addMediaSize(paper.mediaSize, paper == cfg.defaultPaper)
                }
                addResolution(
                    PrintAttributes.Resolution("dpi_300", "300 DPI (标准)", 300, 300),
                    cfg.dpi <= 300,
                )
                addResolution(
                    PrintAttributes.Resolution("dpi_600", "600 DPI (高清)", 600, 600),
                    cfg.dpi > 300,
                )
                setColorModes(
                    PrintAttributes.COLOR_MODE_MONOCHROME or PrintAttributes.COLOR_MODE_COLOR,
                    PrintAttributes.COLOR_MODE_MONOCHROME,
                )
                setMinMargins(PrintAttributes.Margins(167, 167, 167, 167))
            }.build()

            val description = customDesc ?: "${cfg.host}:${cfg.port} · ${cfg.driver.shortLabel}"
            return PrinterInfo.Builder(pid, cfg.name, status)
                .setDescription(description)
                .setCapabilities(caps)
                .build()
        }
    }
}
