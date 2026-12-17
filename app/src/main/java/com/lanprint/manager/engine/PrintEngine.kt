package com.lanprint.manager.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.lanprint.manager.data.DitherMode
import com.lanprint.manager.data.DriverMode
import com.lanprint.manager.data.Formatters
import com.lanprint.manager.data.PaperSize
import com.lanprint.manager.data.PrintOptions
import com.lanprint.manager.data.PrintProgress
import com.lanprint.manager.data.PrintRecord
import com.lanprint.manager.data.PrinterConfig
import com.lanprint.manager.data.PrinterStore
import com.lanprint.manager.data.TransportProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

sealed class PrintSource(open val title: String) {
    data class PdfFile(val file: File, override val title: String) : PrintSource(title)
    data class PdfUri(val uri: Uri, override val title: String) : PrintSource(title)
    data class Images(val uris: List<Uri>, override val title: String) : PrintSource(title)
    data class PlainText(val text: String, override val title: String) : PrintSource(title)
    data class TestPage(val printer: PrinterConfig) : PrintSource("打印测试页")
}

enum class PreviewMode(val label: String) {
    LASER_MONO("激光黑白效果"),
    ORIGINAL("文档原貌"),
}

object PrintEngine {
    private const val STRIP_HEIGHT = 512

    suspend fun getPageCount(
        context: Context,
        source: PrintSource,
        paperSize: PaperSize = PaperSize.A4,
        landscape: Boolean = false,
    ): Int = withContext(Dispatchers.IO) {
        when (source) {
            is PrintSource.PdfFile -> {
                ParcelFileDescriptor.open(source.file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                    PdfRenderer(pfd).use { it.pageCount }
                }
            }
            is PrintSource.PdfUri -> {
                context.contentResolver.openFileDescriptor(source.uri, "r")?.use { pfd ->
                    PdfRenderer(pfd).use { it.pageCount }
                } ?: 0
            }
            is PrintSource.Images -> source.uris.size
            is PrintSource.PlainText -> paginateText(source.text, paperSize, landscape).size.coerceAtLeast(1)
            is PrintSource.TestPage -> 1
        }
    }

    /**
     * Detects whether the first page/image of [source] is naturally landscape so the UI can
     * initialize the paper orientation toggle to match, keeping preview and physical print 100% synced.
     */
    suspend fun suggestLandscape(context: Context, source: PrintSource): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            when (source) {
                is PrintSource.PdfFile -> {
                    ParcelFileDescriptor.open(source.file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { r ->
                            if (r.pageCount <= 0) false else r.openPage(0).use { it.width > it.height * 1.05f }
                        }
                    }
                }
                is PrintSource.PdfUri -> {
                    context.contentResolver.openFileDescriptor(source.uri, "r")?.use { pfd ->
                        PdfRenderer(pfd).use { r ->
                            if (r.pageCount <= 0) false else r.openPage(0).use { it.width > it.height * 1.05f }
                        }
                    } ?: false
                }
                is PrintSource.Images -> {
                    val uri = source.uris.firstOrNull() ?: return@runCatching false
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    val rawW = opts.outWidth
                    val rawH = opts.outHeight
                    if (rawW <= 0 || rawH <= 0) return@runCatching false
                    val rotated90 = readExifRotationDegrees(context, uri).let { it == 90f || it == 270f }
                    val w = if (rotated90) rawH else rawW
                    val h = if (rotated90) rawW else rawH
                    w > h * 1.05f
                }
                is PrintSource.PlainText, is PrintSource.TestPage -> false
            }
        }.getOrDefault(false)
    }

    suspend fun renderPreview(
        context: Context,
        source: PrintSource,
        pageIndex: Int,
        options: PrintOptions,
        driver: DriverMode = DriverMode.PCL5E_RASTER,
        previewMode: PreviewMode = PreviewMode.LASER_MONO,
        showMargins: Boolean = true,
        maxDimension: Int = 960,
    ): Bitmap? = withContext(Dispatchers.IO) {
        val ratio = options.paperSize.widthMm / options.paperSize.heightMm
        val w = (if (options.landscape) maxDimension else (maxDimension * ratio).roundToInt()).coerceAtLeast(64)
        val h = (if (options.landscape) (maxDimension * ratio).roundToInt() else maxDimension).coerceAtLeast(64)
        val paperWidthMm = if (options.landscape) options.paperSize.heightMm else options.paperSize.widthMm
        val previewDpi = ((w.toFloat() / paperWidthMm) * 25.4f).roundToInt().coerceIn(72, 180)

        val geo = PageGeometry.forPaper(options.paperSize, 300)
        val hasMargins = driver != DriverMode.PWG_RASTER
        val padX = if (!hasMargins) {
            0
        } else if (options.landscape) {
            (w * (geo.topOffset.toFloat() / geo.physicalHeight)).roundToInt()
        } else {
            (w * (geo.leftOffset.toFloat() / geo.physicalWidth)).roundToInt()
        }
        val padY = if (!hasMargins) {
            0
        } else if (options.landscape) {
            (h * (geo.leftOffset.toFloat() / geo.physicalWidth)).roundToInt()
        } else {
            (h * (geo.topOffset.toFloat() / geo.physicalHeight)).roundToInt()
        }
        val innerW = (w - padX * 2).coerceAtLeast(32)
        val innerH = (h - padY * 2).coerceAtLeast(32)

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        try {
            when (source) {
                is PrintSource.PdfFile -> {
                    ParcelFileDescriptor.open(source.file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            val idx = pageIndex.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
                            renderer.openPage(idx).use { page ->
                                val m = computeFitMatrix(page.width.toFloat(), page.height.toFloat(), innerW.toFloat(), innerH.toFloat(), false)
                                m.postTranslate(padX.toFloat(), padY.toFloat())
                                page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            }
                        }
                    }
                }
                is PrintSource.PdfUri -> {
                    context.contentResolver.openFileDescriptor(source.uri, "r")?.use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            val idx = pageIndex.coerceIn(0, (renderer.pageCount - 1).coerceAtLeast(0))
                            renderer.openPage(idx).use { page ->
                                val m = computeFitMatrix(page.width.toFloat(), page.height.toFloat(), innerW.toFloat(), innerH.toFloat(), false)
                                m.postTranslate(padX.toFloat(), padY.toFloat())
                                page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            }
                        }
                    }
                }
                is PrintSource.Images -> {
                    val uri = source.uris.getOrNull(pageIndex) ?: return@withContext bmp
                    decodeSampledBitmap(context, uri, maxDimension * 2)?.let { img ->
                        try {
                            canvas.save()
                            canvas.translate(padX.toFloat(), padY.toFloat())
                            drawBitmapCentered(canvas, img, innerW, innerH, rotateForLandscape = false)
                            canvas.restore()
                        } finally {
                            img.recycle()
                        }
                    }
                }
                is PrintSource.PlainText -> {
                    val pages = paginateText(source.text, options.paperSize, options.landscape)
                    val idx = pageIndex.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                    canvas.save()
                    canvas.translate(padX.toFloat(), padY.toFloat())
                    drawTextPage(canvas, pages[idx], innerW, innerH, options.paperSize, options.landscape, idx + 1, pages.size)
                    canvas.restore()
                }
                is PrintSource.TestPage -> {
                    canvas.save()
                    canvas.translate(padX.toFloat(), padY.toFloat())
                    drawTestPage(canvas, source.printer, options, innerW, innerH, previewDpi)
                    canvas.restore()
                }
            }

            if (previewMode == PreviewMode.LASER_MONO) {
                applyLaserPreviewEffect(bmp, options.ditherMode, driver, options.dpi)
            }

            if (showMargins && hasMargins) {
                val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.argb(145, 100, 116, 139)
                    style = Paint.Style.STROKE
                    strokeWidth = max(1f, w / 480f)
                    pathEffect = DashPathEffect(floatArrayOf(max(6f, w / 110f), max(5f, w / 140f)), 0f)
                }
                canvas.drawRect(
                    padX.toFloat(),
                    padY.toFloat(),
                    (w - padX).toFloat(),
                    (h - padY).toFloat(),
                    guidePaint,
                )
            }
            bmp
        } catch (_: Exception) {
            bmp.recycle()
            null
        }
    }

    /**
     * Simulates actual monochrome laser output in-place using the same halftoner/grayscale logic
     * sent to HP LaserJet Pro M202n so users can inspect exact orientation, framing, contrast,
     * and screening before printing.
     */
    private fun applyLaserPreviewEffect(
        bmp: Bitmap,
        ditherMode: DitherMode,
        driver: DriverMode,
        targetDpi: Int,
    ) {
        val w = bmp.width
        val h = bmp.height
        val rowPixels = IntArray(w)
        val isHardwareGrayscale = driver == DriverMode.PWG_RASTER ||
            driver == DriverMode.PDF_DIRECT ||
            (driver == DriverMode.POSTSCRIPT_L2 && ditherMode != DitherMode.THRESHOLD)

        if (isHardwareGrayscale) {
            // Simulate hardware 45-deg fine laser screening on smooth grayscale
            val screen = LaserHalftoneTables.clusteredScreen8
            val lut = LaserHalftoneTables.grayscaleGammaLut
            for (y in 0 until h) {
                bmp.getPixels(rowPixels, 0, w, 0, y, w, 1)
                val rowOff = (y and 7) shl 3
                for (x in 0 until w) {
                    val px = rowPixels[x]
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    val baseLum = lut[(77 * r + 150 * g + 29 * b) ushr 8]
                    // Blend subtle 45-degree halftone micro-texture (15%) so preview stays clear on mobile displays
                    val dot = if (baseLum < screen[rowOff + (x and 7)]) 24 else 255
                    val outLum = ((baseLum * 85 + dot * 15) / 100).coerceIn(22, 255)
                    rowPixels[x] = (0xFF shl 24) or (outLum shl 16) or (outLum shl 8) or outLum
                }
                bmp.setPixels(rowPixels, 0, w, 0, y, w, 1)
            }
            return
        }

        if (ditherMode == DitherMode.THRESHOLD) {
            val tonerBlack = Color.rgb(22, 24, 28)
            val halftoner = StreamingHalftoner(w, DitherMode.THRESHOLD, dpi = targetDpi, blackIsOne = true)
            var y = 0
            halftoner.processStrip(bmp) { rowData, _ ->
                for (x in 0 until w) {
                    val isBlack = (rowData[x ushr 3].toInt() and (0x80 ushr (x and 7))) != 0
                    rowPixels[x] = if (isBlack) tonerBlack else Color.WHITE
                }
                bmp.setPixels(rowPixels, 0, w, 0, y, w, 1)
                y++
            }
            return
        }

        // For 1-bit PCL5 halftones, render using the exact same StreamingHalftoner algorithm
        // and gently blend with the dot-gain-compensated luminance to avoid mobile downscale moire
        // while keeping visible halftone dots and accurate print brightness.
        val lut = if (ditherMode == DitherMode.CLUSTERED_HALFTONE) {
            LaserHalftoneTables.clusteredGammaLut
        } else {
            LaserHalftoneTables.dispersedGammaLut
        }
        val origRow = IntArray(w)
        val tonerBlack = 24
        val halftoner = StreamingHalftoner(w, ditherMode, dpi = 300, blackIsOne = true)
        var y = 0
        halftoner.processStrip(bmp) { rowData, _ ->
            bmp.getPixels(origRow, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val isBlack = (rowData[x ushr 3].toInt() and (0x80 ushr (x and 7))) != 0
                val dotLum = if (isBlack) tonerBlack else 255
                val px = origRow[x]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                val rawLum = (77 * r + 150 * g + 29 * b) ushr 8
                val compLum = lut[rawLum]
                // Keep pure white clean and crisp black solid; show true halftone dot texture in midtones
                val v = when {
                    rawLum >= 250 -> 255
                    rawLum <= 8 -> tonerBlack
                    else -> ((dotLum * 72 + compLum * 28) / 100).coerceIn(tonerBlack, 255)
                }
                rowPixels[x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
            }
            bmp.setPixels(rowPixels, 0, w, 0, y, w, 1)
            y++
        }
    }

    /**
     * Executes a full print job, records history in [PrinterStore], and reports progress.
     */
    suspend fun executePrint(
        context: Context,
        printer: PrinterConfig,
        source: PrintSource,
        options: PrintOptions,
        recordHistory: Boolean = true,
        onProgress: (PrintProgress) -> Unit = {},
    ): Result<PrintRecord> = withContext(Dispatchers.IO) {
        val copies = options.copies.coerceIn(1, 99)
        val dpi = options.dpi.coerceIn(150, 600)
        var selectedPageCount = 0

        try {
            onProgress(PrintProgress(true, source.title, "正在准备文档...", 0, 0, 0.04f, 0L))
            val totalDocPages = getPageCount(context, source, options.paperSize, options.landscape)
            if (totalDocPages <= 0) {
                throw IOException("文档无可打印页面")
            }
            val pageIndices = Formatters.parsePageRange(options.pageRange, totalDocPages)
            selectedPageCount = pageIndices.size

            val bytesSent = if (printer.driver == DriverMode.PDF_DIRECT) {
                executePdfDirect(context, printer, source, options, pageIndices, copies, dpi, onProgress)
            } else {
                executeRasterDriver(context, printer, source, options, pageIndices, copies, dpi, onProgress)
            }

            val record = PrintRecord(
                printerName = printer.name,
                printerHost = "${printer.host}:${printer.port}",
                jobName = source.title,
                driverLabel = "${printer.driver.shortLabel} · ${printer.protocol.label}",
                pages = selectedPageCount,
                copies = copies,
                bytesSent = bytesSent,
                success = true,
                message = "打印发送成功（${selectedPageCount} 页 × $copies 份，${Formatters.bytes(bytesSent)}）",
            )
            if (recordHistory) {
                PrinterStore.addRecord(context, record)
            }
            onProgress(PrintProgress(false, source.title, "发送完成", selectedPageCount, selectedPageCount, 1f, bytesSent))
            Result.success(record)
        } catch (ce: CancellationException) {
            onProgress(PrintProgress(false, source.title, "已取消", 0, selectedPageCount, 0f, 0L))
            throw ce
        } catch (e: Exception) {
            val msg = e.message?.ifBlank { e.javaClass.simpleName } ?: "打印失败"
            val record = PrintRecord(
                printerName = printer.name,
                printerHost = "${printer.host}:${printer.port}",
                jobName = source.title,
                driverLabel = "${printer.driver.shortLabel} · ${printer.protocol.label}",
                pages = selectedPageCount,
                copies = copies,
                bytesSent = 0L,
                success = false,
                message = msg,
            )
            if (recordHistory) {
                PrinterStore.addRecord(context, record)
            }
            onProgress(PrintProgress(false, source.title, "失败: $msg", 0, selectedPageCount, 0f, 0L))
            Result.failure(IOException(msg, e))
        }
    }

    private suspend fun executePdfDirect(
        context: Context,
        printer: PrinterConfig,
        source: PrintSource,
        options: PrintOptions,
        pageIndices: List<Int>,
        copies: Int,
        dpi: Int,
        onProgress: (PrintProgress) -> Unit,
    ): Long {
        val tempBuiltPdf: File?
        val pdfFile: File = when (source) {
            is PrintSource.PdfFile -> {
                val allPages = pageIndices.size == getPageCount(context, source) &&
                    pageIndices == (0 until pageIndices.size).toList()
                if (allPages) {
                    tempBuiltPdf = null
                    source.file
                } else {
                    tempBuiltPdf = buildPdfFromSource(context, source, options, pageIndices, dpi)
                    tempBuiltPdf
                }
            }
            is PrintSource.PdfUri -> {
                val allPages = pageIndices.size == getPageCount(context, source) &&
                    pageIndices == (0 until pageIndices.size).toList()
                if (allPages) {
                    val copied = File.createTempFile("pdf_direct_", ".pdf", context.cacheDir)
                    context.contentResolver.openInputStream(source.uri)?.use { inp ->
                        FileOutputStream(copied).use { inp.copyTo(it) }
                    } ?: throw IOException("无法读取 PDF 文件")
                    tempBuiltPdf = copied
                    copied
                } else {
                    tempBuiltPdf = buildPdfFromSource(context, source, options, pageIndices, dpi)
                    tempBuiltPdf
                }
            }
            else -> {
                tempBuiltPdf = buildPdfFromSource(context, source, options, pageIndices, dpi)
                tempBuiltPdf
            }
        }

        try {
            val totalBytes = pdfFile.length().coerceAtLeast(1L)
            val wrapPjl = printer.protocol != TransportProtocol.IPP
            return PrinterTransport.sendJob(
                cacheDir = context.cacheDir,
                printer = printer,
                jobName = source.title,
                onBytesSent = { sent ->
                    val frac = (0.15f + 0.85f * (sent.toFloat() / (totalBytes * copies))).coerceIn(0.15f, 0.99f)
                    onProgress(
                        PrintProgress(
                            active = true,
                            jobName = source.title,
                            stage = "PDF 直打发送中 (${Formatters.bytes(sent)})...",
                            currentPage = pageIndices.size,
                            totalPages = pageIndices.size,
                            progress = frac,
                            bytesSent = sent,
                        ),
                    )
                },
            ) { out ->
                val safeName = source.title.replace(Regex("[^\\x20-\\x7E]"), "_").replace("\"", "").take(48)
                    .ifBlank { "LanPrint" }
                if (wrapPjl) {
                    out.write("\u001B%-12345X@PJL JOB NAME=\"$safeName\"\r\n".toByteArray(Charsets.US_ASCII))
                    out.write("@PJL SET PAPER=${options.paperSize.pjlName}\r\n".toByteArray(Charsets.US_ASCII))
                    if (copies > 1) {
                        out.write("@PJL SET COPIES=$copies\r\n".toByteArray(Charsets.US_ASCII))
                    }
                    out.write("@PJL ENTER LANGUAGE=PDF\r\n".toByteArray(Charsets.US_ASCII))
                }
                FileInputStream(pdfFile).use { fis ->
                    val buf = ByteArray(32768)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = fis.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
                if (wrapPjl) {
                    out.write("\u001B%-12345X@PJL EOJ\r\n\u001B%-12345X".toByteArray(Charsets.US_ASCII))
                }
                out.flush()
            }
        } finally {
            tempBuiltPdf?.delete()
        }
    }

    private suspend fun executeRasterDriver(
        context: Context,
        printer: PrinterConfig,
        source: PrintSource,
        options: PrintOptions,
        pageIndices: List<Int>,
        copies: Int,
        dpi: Int,
        onProgress: (PrintProgress) -> Unit,
    ): Long {
        val totalPasses = pageIndices.size * copies
        var lastBytes = 0L

        return PrinterTransport.sendJob(
            cacheDir = context.cacheDir,
            printer = printer,
            jobName = source.title,
            onBytesSent = { sent -> lastBytes = sent },
        ) { out ->
            when (printer.driver) {
                DriverMode.PCL5E_RASTER -> {
                    val useHardwareCopies = pageIndices.size == 1 && copies > 1
                    val encoder = Pcl5JobEncoder(
                        out = out,
                        paper = options.paperSize,
                        dpi = dpi,
                        duplex = options.duplex,
                        ditherMode = options.ditherMode,
                        jobName = source.title,
                        pclCopies = if (useHardwareCopies) copies else 1,
                    )
                    val repeatLoops = if (useHardwareCopies) 1 else copies
                    encoder.beginJob()
                    renderAndStreamPages(
                        context = context,
                        source = source,
                        options = options,
                        pageIndices = pageIndices,
                        repeatLoops = repeatLoops,
                        targetW = encoder.geometry.printableWidth,
                        targetH = encoder.geometry.printableHeight,
                        dpi = dpi,
                        onPageStart = { passIdx, total ->
                            onProgress(
                                PrintProgress(
                                    active = true,
                                    jobName = source.title,
                                    stage = "正在渲染并发送第 $passIdx / $total 页 (PCL 5e)...",
                                    currentPage = passIdx,
                                    totalPages = total,
                                    progress = ((passIdx - 1).toFloat() / total.coerceAtLeast(1)).coerceIn(0.05f, 0.96f),
                                    bytesSent = lastBytes,
                                ),
                            )
                            encoder.beginPage()
                        },
                        onStrip = { strip -> encoder.writeStrip(strip) },
                        onPageEnd = { encoder.endPage() },
                    )
                    encoder.endJob()
                }

                DriverMode.POSTSCRIPT_L2 -> {
                    val encoder = PostScriptJobEncoder(
                        out = out,
                        paper = options.paperSize,
                        dpi = dpi,
                        ditherMode = options.ditherMode,
                        jobName = source.title,
                        wrapPjl = printer.protocol != TransportProtocol.IPP,
                    )
                    encoder.beginJob()
                    renderAndStreamPages(
                        context = context,
                        source = source,
                        options = options,
                        pageIndices = pageIndices,
                        repeatLoops = copies,
                        targetW = encoder.geometry.printableWidth,
                        targetH = encoder.geometry.printableHeight,
                        dpi = dpi,
                        onPageStart = { passIdx, total ->
                            onProgress(
                                PrintProgress(
                                    active = true,
                                    jobName = source.title,
                                    stage = "正在渲染并发送第 $passIdx / $total 页 (PostScript)...",
                                    currentPage = passIdx,
                                    totalPages = total,
                                    progress = ((passIdx - 1).toFloat() / total.coerceAtLeast(1)).coerceIn(0.05f, 0.96f),
                                    bytesSent = lastBytes,
                                ),
                            )
                            encoder.beginPage()
                        },
                        onStrip = { strip -> encoder.writeStrip(strip) },
                        onPageEnd = { encoder.endPage() },
                    )
                    encoder.endJob()
                }

                DriverMode.PWG_RASTER -> {
                    val encoder = PwgRasterJobEncoder(
                        out = out,
                        paper = options.paperSize,
                        dpi = dpi,
                    )
                    encoder.beginJob()
                    renderAndStreamPages(
                        context = context,
                        source = source,
                        options = options,
                        pageIndices = pageIndices,
                        repeatLoops = copies,
                        targetW = encoder.width,
                        targetH = encoder.height,
                        dpi = dpi,
                        onPageStart = { passIdx, total ->
                            onProgress(
                                PrintProgress(
                                    active = true,
                                    jobName = source.title,
                                    stage = "正在渲染并发送第 $passIdx / $total 页 (PWG Raster)...",
                                    currentPage = passIdx,
                                    totalPages = total,
                                    progress = ((passIdx - 1).toFloat() / total.coerceAtLeast(1)).coerceIn(0.05f, 0.96f),
                                    bytesSent = lastBytes,
                                ),
                            )
                            encoder.beginPage()
                        },
                        onStrip = { strip -> encoder.writeStrip(strip) },
                        onPageEnd = { encoder.endPage() },
                    )
                    encoder.endJob()
                }

                DriverMode.PDF_DIRECT -> Unit
            }
            onProgress(
                PrintProgress(
                    active = true,
                    jobName = source.title,
                    stage = "等待打印机接收完毕...",
                    currentPage = totalPasses,
                    totalPages = totalPasses,
                    progress = 0.98f,
                    bytesSent = lastBytes,
                ),
            )
        }
    }

    /**
     * Streams each page in bounded horizontal strips (max [STRIP_HEIGHT] px tall) so 600 DPI
     * rendering uses under ~18MB RAM even on multi-page PDFs.
     */
    private suspend fun renderAndStreamPages(
        context: Context,
        source: PrintSource,
        options: PrintOptions,
        pageIndices: List<Int>,
        repeatLoops: Int,
        targetW: Int,
        targetH: Int,
        dpi: Int,
        onPageStart: (passIdx: Int, totalPasses: Int) -> Unit,
        onStrip: (Bitmap) -> Unit,
        onPageEnd: () -> Unit,
    ) {
        val totalPasses = pageIndices.size * repeatLoops
        var passCounter = 0

        val stripBmp = Bitmap.createBitmap(targetW, min(STRIP_HEIGHT, targetH), Bitmap.Config.ARGB_8888)
        val stripCanvas = Canvas(stripBmp)

        try {
            when (source) {
                is PrintSource.PdfFile -> {
                    ParcelFileDescriptor.open(source.file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            for (copy in 0 until repeatLoops) {
                                for (idx in pageIndices) {
                                    coroutineContext.ensureActive()
                                    passCounter++
                                    onPageStart(passCounter, totalPasses)
                                    renderer.openPage(idx).use { page ->
                                        streamPdfPageInStrips(page, options, targetW, targetH, stripBmp, onStrip)
                                    }
                                    onPageEnd()
                                }
                            }
                        }
                    }
                }

                is PrintSource.PdfUri -> {
                    context.contentResolver.openFileDescriptor(source.uri, "r")?.use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            for (copy in 0 until repeatLoops) {
                                for (idx in pageIndices) {
                                    coroutineContext.ensureActive()
                                    passCounter++
                                    onPageStart(passCounter, totalPasses)
                                    renderer.openPage(idx).use { page ->
                                        streamPdfPageInStrips(page, options, targetW, targetH, stripBmp, onStrip)
                                    }
                                    onPageEnd()
                                }
                            }
                        }
                    } ?: throw IOException("无法打开所选 PDF 文档")
                }

                is PrintSource.Images -> {
                    for (copy in 0 until repeatLoops) {
                        for (idx in pageIndices) {
                            coroutineContext.ensureActive()
                            passCounter++
                            onPageStart(passCounter, totalPasses)
                            val uri = source.uris[idx]
                            val decoded = decodeSampledBitmap(context, uri, max(targetW, targetH))
                                ?: throw IOException("无法解码第 ${idx + 1} 张图片")
                            try {
                                streamCanvasPageInStrips(targetW, targetH, stripBmp, stripCanvas, onStrip) { canvas ->
                                    drawBitmapCentered(canvas, decoded, targetW, targetH, options.landscape)
                                }
                            } finally {
                                decoded.recycle()
                            }
                            onPageEnd()
                        }
                    }
                }

                is PrintSource.PlainText -> {
                    val textPages = paginateText(source.text, options.paperSize, options.landscape)
                    for (copy in 0 until repeatLoops) {
                        for (idx in pageIndices) {
                            coroutineContext.ensureActive()
                            passCounter++
                            onPageStart(passCounter, totalPasses)
                            val pText = textPages[idx.coerceIn(0, textPages.lastIndex)]
                            streamCanvasPageInStrips(targetW, targetH, stripBmp, stripCanvas, onStrip) { canvas ->
                                if (options.landscape) {
                                    canvas.save()
                                    canvas.translate(targetW.toFloat(), 0f)
                                    canvas.rotate(90f)
                                    drawTextPage(canvas, pText, targetH, targetW, options.paperSize, true, idx + 1, textPages.size)
                                    canvas.restore()
                                } else {
                                    drawTextPage(canvas, pText, targetW, targetH, options.paperSize, false, idx + 1, textPages.size)
                                }
                            }
                            onPageEnd()
                        }
                    }
                }

                is PrintSource.TestPage -> {
                    for (copy in 0 until repeatLoops) {
                        coroutineContext.ensureActive()
                        passCounter++
                        onPageStart(passCounter, totalPasses)
                        streamCanvasPageInStrips(targetW, targetH, stripBmp, stripCanvas, onStrip) { canvas ->
                            if (options.landscape) {
                                canvas.save()
                                canvas.translate(targetW.toFloat(), 0f)
                                canvas.rotate(90f)
                                drawTestPage(canvas, source.printer, options, targetH, targetW, dpi)
                                canvas.restore()
                            } else {
                                drawTestPage(canvas, source.printer, options, targetW, targetH, dpi)
                            }
                        }
                        onPageEnd()
                    }
                }
            }
        } finally {
            stripBmp.recycle()
        }
    }

    private suspend fun streamPdfPageInStrips(
        page: PdfRenderer.Page,
        options: PrintOptions,
        targetW: Int,
        targetH: Int,
        reusableStrip: Bitmap,
        onStrip: (Bitmap) -> Unit,
    ) {
        val pageW = page.width.toFloat()
        val pageH = page.height.toFloat()
        // Strictly honor options.landscape so physical output matches preview 1:1
        val baseMatrix = computeFitMatrix(pageW, pageH, targetW.toFloat(), targetH.toFloat(), options.landscape)

        var y = 0
        while (y < targetH) {
            coroutineContext.ensureActive()
            val stripH = min(STRIP_HEIGHT, targetH - y)
            val bmp = if (stripH == reusableStrip.height) {
                reusableStrip
            } else {
                Bitmap.createBitmap(targetW, stripH, Bitmap.Config.ARGB_8888)
            }
            try {
                bmp.eraseColor(Color.WHITE)
                val m = Matrix(baseMatrix)
                m.postTranslate(0f, -y.toFloat())
                page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                onStrip(bmp)
            } finally {
                if (bmp !== reusableStrip) bmp.recycle()
            }
            y += stripH
        }
    }

    private suspend fun streamCanvasPageInStrips(
        targetW: Int,
        targetH: Int,
        reusableStrip: Bitmap,
        reusableCanvas: Canvas,
        onStrip: (Bitmap) -> Unit,
        drawFullPage: (Canvas) -> Unit,
    ) {
        var y = 0
        while (y < targetH) {
            coroutineContext.ensureActive()
            val stripH = min(STRIP_HEIGHT, targetH - y)
            val isReuse = stripH == reusableStrip.height
            val bmp = if (isReuse) reusableStrip else Bitmap.createBitmap(targetW, stripH, Bitmap.Config.ARGB_8888)
            val canvas = if (isReuse) reusableCanvas else Canvas(bmp)
            try {
                bmp.eraseColor(Color.WHITE)
                canvas.save()
                canvas.translate(0f, -y.toFloat())
                drawFullPage(canvas)
                canvas.restore()
                onStrip(bmp)
            } finally {
                if (!isReuse) bmp.recycle()
            }
            y += stripH
        }
    }

    private fun buildPdfFromSource(
        context: Context,
        source: PrintSource,
        options: PrintOptions,
        pageIndices: List<Int>,
        dpi: Int,
    ): File {
        val outFile = File.createTempFile("built_print_", ".pdf", context.cacheDir)
        val doc = PdfDocument()
        val wPt = options.paperSize.widthPt()
        val hPt = options.paperSize.heightPt()
        val geoPt = PageGeometry.forPaper(options.paperSize, 72)
        val innerWPt = geoPt.printableWidth
        val innerHPt = geoPt.printableHeight
        try {
            val renderScale = (dpi.coerceAtMost(300) / 72f)
            val bmpW = (innerWPt * renderScale).roundToInt()
            val bmpH = (innerHPt * renderScale).roundToInt()
            for ((outIdx, srcIdx) in pageIndices.withIndex()) {
                val pageInfo = PdfDocument.PageInfo.Builder(wPt, hPt, outIdx + 1).create()
                val page = doc.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                canvas.save()
                canvas.translate(geoPt.leftOffset.toFloat(), geoPt.topOffset.toFloat())
                when (source) {
                    is PrintSource.Images -> {
                        decodeSampledBitmap(context, source.uris[srcIdx], max(bmpW, bmpH))?.let { img ->
                            try {
                                drawBitmapCentered(canvas, img, innerWPt, innerHPt, options.landscape)
                            } finally {
                                img.recycle()
                            }
                        }
                    }
                    is PrintSource.PlainText -> {
                        val pages = paginateText(source.text, options.paperSize, options.landscape)
                        val pText = pages[srcIdx.coerceIn(0, pages.lastIndex)]
                        if (options.landscape) {
                            canvas.save()
                            canvas.translate(innerWPt.toFloat(), 0f)
                            canvas.rotate(90f)
                            drawTextPage(canvas, pText, innerHPt, innerWPt, options.paperSize, true, srcIdx + 1, pages.size)
                            canvas.restore()
                        } else {
                            drawTextPage(canvas, pText, innerWPt, innerHPt, options.paperSize, false, srcIdx + 1, pages.size)
                        }
                    }
                    is PrintSource.TestPage -> {
                        if (options.landscape) {
                            canvas.save()
                            canvas.translate(innerWPt.toFloat(), 0f)
                            canvas.rotate(90f)
                            drawTestPage(canvas, source.printer, options, innerHPt, innerWPt, 72)
                            canvas.restore()
                        } else {
                            drawTestPage(canvas, source.printer, options, innerWPt, innerHPt, 72)
                        }
                    }
                    is PrintSource.PdfFile, is PrintSource.PdfUri -> {
                        val pfd = when (source) {
                            is PrintSource.PdfFile -> ParcelFileDescriptor.open(source.file, ParcelFileDescriptor.MODE_READ_ONLY)
                            is PrintSource.PdfUri -> context.contentResolver.openFileDescriptor(source.uri, "r")
                            else -> null
                        }
                        pfd?.use { fd ->
                            PdfRenderer(fd).use { r ->
                                r.openPage(srcIdx).use { p ->
                                    val tmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                                    try {
                                        tmp.eraseColor(Color.WHITE)
                                        val m = computeFitMatrix(p.width.toFloat(), p.height.toFloat(), bmpW.toFloat(), bmpH.toFloat(), options.landscape)
                                        p.render(tmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                        canvas.drawBitmap(tmp, null, RectF(0f, 0f, innerWPt.toFloat(), innerHPt.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
                                    } finally {
                                        tmp.recycle()
                                    }
                                }
                            }
                        }
                    }
                }
                canvas.restore()
                doc.finishPage(page)
            }
            FileOutputStream(outFile).use { doc.writeTo(it) }
            return outFile
        } finally {
            doc.close()
        }
    }

    private fun computeFitMatrix(
        srcW: Float,
        srcH: Float,
        dstW: Float,
        dstH: Float,
        rotate90: Boolean,
    ): Matrix {
        val m = Matrix()
        if (srcW <= 0f || srcH <= 0f) return m
        if (rotate90) {
            val scale = min(dstW / srcH, dstH / srcW)
            m.postRotate(90f)
            m.postTranslate(srcH, 0f)
            m.postScale(scale, scale)
            val tx = (dstW - srcH * scale) / 2f
            val ty = (dstH - srcW * scale) / 2f
            m.postTranslate(tx, ty)
        } else {
            val scale = min(dstW / srcW, dstH / srcH)
            m.postScale(scale, scale)
            val tx = (dstW - srcW * scale) / 2f
            val ty = (dstH - srcH * scale) / 2f
            m.postTranslate(tx, ty)
        }
        return m
    }

    private fun drawBitmapCentered(
        canvas: Canvas,
        bitmap: Bitmap,
        targetW: Int,
        targetH: Int,
        rotateForLandscape: Boolean,
    ) {
        // Strictly honor rotateForLandscape so preview and actual print share identical framing
        val matrix = computeFitMatrix(
            bitmap.width.toFloat(),
            bitmap.height.toFloat(),
            targetW.toFloat(),
            targetH.toFloat(),
            rotateForLandscape,
        )
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(bitmap, matrix, paint)
    }

    private fun readExifRotationDegrees(context: Context, uri: Uri): Float = runCatching {
        context.contentResolver.openInputStream(uri)?.use { inp ->
            when (android.media.ExifInterface(inp).getAttributeInt(
                android.media.ExifInterface.TAG_ORIENTATION,
                android.media.ExifInterface.ORIENTATION_NORMAL,
            )) {
                android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
    }.getOrDefault(0f)

    private fun decodeSampledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        val maxSide = max(opts.outWidth, opts.outHeight)
        while (maxSide / (sample * 2) >= maxDim.coerceAtLeast(1024)) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val degrees = readExifRotationDegrees(context, uri)

        if (degrees == 0f) return decoded
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        if (rotated !== decoded) decoded.recycle()
        return rotated
    }

    private fun paginateText(text: String, paper: PaperSize, landscape: Boolean = false): List<String> {
        val refDpi = 300
        val geo = PageGeometry.forPaper(paper, refDpi)
        val refW = if (landscape) geo.printableHeight else geo.printableWidth
        val refH = if (landscape) geo.printableWidth else geo.printableHeight
        val marginPx = (refDpi * 0.42f).roundToInt()
        val contentW = (refW - marginPx * 2).coerceAtLeast(160)
        val contentH = (refH - marginPx * 2 - (refDpi * 0.30f).roundToInt()).coerceAtLeast(200)
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = (refDpi * 11f) / 72f
        }
        val fullLayout = StaticLayout.Builder.obtain(text, 0, text.length, tp, contentW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.32f)
            .build()

        val pages = mutableListOf<String>()
        var pageStartLine = 0
        var pageTopY = 0
        for (line in 0 until fullLayout.lineCount) {
            val bottom = fullLayout.getLineBottom(line)
            if (bottom - pageTopY > contentH && line > pageStartLine) {
                val s = fullLayout.getLineStart(pageStartLine)
                val e = fullLayout.getLineEnd(line - 1)
                pages.add(text.substring(s, e))
                pageStartLine = line
                pageTopY = fullLayout.getLineTop(line)
            }
        }
        if (pageStartLine < fullLayout.lineCount) {
            pages.add(text.substring(fullLayout.getLineStart(pageStartLine)))
        }
        return if (pages.isEmpty()) listOf(text) else pages
    }

    private fun drawTextPage(
        canvas: Canvas,
        pageText: String,
        targetW: Int,
        targetH: Int,
        paper: PaperSize,
        landscape: Boolean,
        pageNum: Int,
        totalPages: Int,
    ) {
        val refDpi = 300
        val geo = PageGeometry.forPaper(paper, refDpi)
        val refW = (if (landscape) geo.printableHeight else geo.printableWidth).toFloat()
        val refH = (if (landscape) geo.printableWidth else geo.printableHeight).toFloat()
        val scaleX = targetW / refW
        val scaleY = targetH / refH
        val margin = refDpi * 0.42f
        val contentW = (refW - margin * 2).roundToInt().coerceAtLeast(160)

        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = (refDpi * 11f) / 72f
        }
        val layout = StaticLayout.Builder.obtain(pageText, 0, pageText.length, tp, contentW)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.32f)
            .build()

        canvas.save()
        canvas.scale(scaleX, scaleY)
        canvas.save()
        canvas.translate(margin, margin)
        layout.draw(canvas)
        canvas.restore()

        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = (refDpi * 8.5f) / 72f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("第 $pageNum / $totalPages 页", refW / 2f, refH - margin * 0.45f, footerPaint)
        canvas.restore()
    }

    private fun drawTestPage(
        canvas: Canvas,
        printer: PrinterConfig,
        options: PrintOptions,
        w: Int,
        h: Int,
        dpi: Int,
    ) {
        val m = w * 0.06f
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = max(2f, dpi / 120f)
        }
        canvas.drawRect(m, m, w - m, h - m, borderPaint)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = w * 0.042f
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = w * 0.022f
        }
        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            typeface = Typeface.MONOSPACE
            textSize = w * 0.020f
        }

        var y = m + w * 0.09f
        val x = m + w * 0.05f
        canvas.drawText("LanPrint 局域网打印测试页", x, y, titlePaint)
        y += w * 0.035f
        canvas.drawLine(x, y, w - x, y, borderPaint)
        y += w * 0.055f

        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date())
        val lines = listOf(
            "打印机名称 : ${printer.name}",
            "连接地址   : ${printer.endpointSummary()}",
            "驱动引擎   : ${printer.driver.label}",
            "纸张规格   : ${options.paperSize.label}",
            "分辨率/抖动: ${options.dpi} DPI · ${options.ditherMode.label}",
            "打印时间   : $now",
        )
        for (line in lines) {
            canvas.drawText(line, x, y, bodyPaint)
            y += w * 0.042f
        }

        y += w * 0.03f
        canvas.drawText("中英文清晰度测试 / Sharpness & Font Test:", x, y, titlePaint.apply { textSize = w * 0.026f })
        y += w * 0.042f
        canvas.drawText("中文测试：床前明月光，疑是地上霜。0123456789 !@#\$%^&*()", x, y, bodyPaint)
        y += w * 0.036f
        canvas.drawText("The quick brown fox jumps over the lazy dog. ABCDEFGHIJKLMNOPQRSTUVWXYZ", x, y, monoPaint)

        // Grayscale halftone test bar (verifies Floyd-Steinberg dithering quality)
        y += w * 0.06f
        canvas.drawText("灰阶抖动测试条 (Grayscale Halftone Ramp):", x, y, bodyPaint)
        y += w * 0.025f
        val barW = w - x * 2
        val barH = w * 0.075f
        val steps = 10
        val stepW = barW / steps
        val fillPaint = Paint()
        for (i in 0 until steps) {
            val gray = (255 * i) / (steps - 1)
            fillPaint.color = Color.rgb(gray, gray, gray)
            canvas.drawRect(x + i * stepW, y, x + (i + 1) * stepW, y + barH, fillPaint)
        }
        canvas.drawRect(x, y, x + barW, y + barH, borderPaint)

        // Geometric alignment check
        y += barH + w * 0.07f
        val radius = w * 0.09f
        val cx = w / 2f
        val cy = y + radius
        canvas.drawCircle(cx, cy, radius, borderPaint)
        canvas.drawLine(cx - radius * 1.3f, cy, cx + radius * 1.3f, cy, borderPaint)
        canvas.drawLine(cx, cy - radius * 1.3f, cx, cy + radius * 1.3f, borderPaint)

        val okPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
            textSize = w * 0.024f
        }
        canvas.drawText("若本页四边边框完整且文字清晰，表示通用驱动配置成功。", w / 2f, h - m - w * 0.04f, okPaint)
    }
}
