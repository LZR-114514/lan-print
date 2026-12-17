package com.lanprint.manager.engine

import android.graphics.Bitmap
import com.lanprint.manager.data.DitherMode
import com.lanprint.manager.data.DuplexMode
import com.lanprint.manager.data.PaperSize
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure-Kotlin lossless PackBits (TIFF Method 2 / PostScript RunLengthDecode) and
 * PWG Raster PackBits encoders.
 */
object PackBits {
    /**
     * Encodes [len] bytes of [src] using TIFF PackBits (PCL 5e method 2 & PS RunLengthDecode).
     * Never emits header byte -128 (0x80) inside data so both PCL5 and PS parsers accept it cleanly.
     */
    fun encodeTiff(src: ByteArray, len: Int, out: ByteArrayOutputStream) {
        out.reset()
        var i = 0
        while (i < len) {
            var runLen = 1
            while (i + runLen < len && runLen < 128 && src[i + runLen] == src[i]) {
                runLen++
            }
            if (runLen >= 3) {
                out.write((257 - runLen) and 0xFF) // -(runLen - 1) in two's complement
                out.write(src[i].toInt() and 0xFF)
                i += runLen
            } else {
                val litStart = i
                var litLen = 0
                while (i < len && litLen < 128) {
                    if (i + 2 < len && src[i] == src[i + 1] && src[i] == src[i + 2]) {
                        break
                    }
                    i++
                    litLen++
                }
                out.write((litLen - 1) and 0xFF)
                out.write(src, litStart, litLen)
            }
        }
    }

    /**
     * PWG Raster PackBits encoding for 1-byte-per-pixel (8-bit sGray) scanline.
     * In PWG Raster:
     *   0..127   -> repeat next pixel (n + 1) times (1..128)
     *   128..255 -> copy next (257 - n) literal pixels (2..129)
     */
    fun encodePwgGrayLine(src: ByteArray, len: Int, out: ByteArrayOutputStream) {
        out.reset()
        var i = 0
        while (i < len) {
            var runLen = 1
            while (i + runLen < len && runLen < 128 && src[i + runLen] == src[i]) {
                runLen++
            }
            if (runLen >= 2 || i + 1 >= len) {
                out.write((runLen - 1) and 0xFF)
                out.write(src[i].toInt() and 0xFF)
                i += runLen
            } else {
                val litStart = i
                var litLen = 0
                while (i < len && litLen < 128) {
                    if (i + 1 < len && src[i] == src[i + 1]) {
                        break
                    }
                    i++
                    litLen++
                }
                if (litLen == 1) {
                    out.write(0)
                    out.write(src[litStart].toInt() and 0xFF)
                } else {
                    out.write((257 - litLen) and 0xFF)
                    out.write(src, litStart, litLen)
                }
            }
        }
    }
}

/**
 * Laser halftone lookup tables:
 * 1) 45-degree dual-center clustered-dot screen (8x8 for 300 DPI / preview, 12x12 for 600 DPI)
 *    matching monochrome HP LaserJet hardware screening (~53-71 LPI, zero worm artifacts,
 *    stable toner fusion on OPC drum).
 * 2) Laser dot-gain compensation LUTs so midtones and light skin tones do not print dark/muddy.
 */
object LaserHalftoneTables {
    val clusteredScreen8: IntArray = build45DegClusteredScreen(8)
    val clusteredScreen12: IntArray = build45DegClusteredScreen(12)

    // Laser dot-gain compensation LUT for clustered-dot screen (gentle lift in highlights & midtones)
    val clusteredGammaLut: IntArray = buildGammaLut(gamma = 0.78, blackFloor = 6, whiteCeil = 250)

    // Stronger dot-gain compensation for 1-bit dispersed error diffusion (isolated dots gain more toner)
    val dispersedGammaLut: IntArray = buildGammaLut(gamma = 0.66, blackFloor = 8, whiteCeil = 251)

    // Subtle tone lift for 8-bit hardware-screened monochrome output preview/transfer
    val grayscaleGammaLut: IntArray = buildGammaLut(gamma = 0.88, blackFloor = 0, whiteCeil = 255)

    fun screenSizeForDpi(dpi: Int): Int = if (dpi >= 500) 12 else 8

    fun screenForDpi(dpi: Int): IntArray = if (dpi >= 500) clusteredScreen12 else clusteredScreen8

    /**
     * Generates a rank-ordered 45-degree clustered-dot threshold matrix of size [n]x[n]
     * using the classic dual-center cosine spot function:
     *   spot(x, y) = 0.5 * (cos(2*pi*u) + cos(2*pi*v))
     * where u = (x + y)/n, v = (x - y)/n.
     *
     * Ranks are uniformly mapped to 1..254 so:
     * - pure white (255) always prints white (0 black dots)
     * - pure black (0) always prints solid black (100% black dots)
     * - gray tones grow smoothly as 45-degree clustered dots with strictly monotonic coverage.
     */
    private fun build45DegClusteredScreen(n: Int): IntArray {
        val total = n * n
        val scores = DoubleArray(total)
        val twoPi = 2.0 * Math.PI
        for (y in 0 until n) {
            for (x in 0 until n) {
                val u = (x + y + 0.5) / n.toDouble()
                val v = (x - y + 0.5) / n.toDouble()
                val spot = 0.5 * (cos(twoPi * u) + cos(twoPi * v))
                // Tiny deterministic phase-ordered tie-breaker keeps dot growth circular & balanced
                val tie = 1e-4 * sin(twoPi * (x * 0.37 + y * 0.71)) + 1e-6 * (y * n + x)
                scores[y * n + x] = spot + tie
            }
        }
        val order = (0 until total).sortedBy { scores[it] }
        val table = IntArray(total)
        for (rank in 0 until total) {
            val threshold = ((rank + 0.5) * 254.0 / total).roundToInt().coerceIn(1, 254)
            table[order[rank]] = threshold
        }
        return table
    }

    private fun buildGammaLut(gamma: Double, blackFloor: Int, whiteCeil: Int): IntArray {
        return IntArray(256) { v ->
            when {
                v <= blackFloor -> 0
                v >= whiteCeil -> 255
                else -> {
                    val norm = (v - blackFloor).toDouble() / (whiteCeil - blackFloor).toDouble()
                    (norm.pow(gamma) * 255.0).roundToInt().coerceIn(0, 255)
                }
            }
        }
    }
}

/**
 * Stateful streaming 1-bit halftoner so large 600 DPI pages can be rendered in small horizontal
 * strips without losing error-diffusion state or halftone tile phase across strip boundaries.
 *
 * Output bit convention when [blackIsOne] == true (PCL 5e): 1 = black dot, 0 = white paper.
 * Output bit convention when [blackIsOne] == false (PostScript): 0 = black dot, 1 = white paper.
 */
class StreamingHalftoner(
    val width: Int,
    private val mode: DitherMode,
    private val dpi: Int = 300,
    private val blackIsOne: Boolean = true,
) {
    val rowBytes: Int = (width + 7) ushr 3
    private val pixelBuf = IntArray(width)
    private var currErr = IntArray(width + 2)
    private var nextErr = IntArray(width + 2)
    private val outRow = ByteArray(rowBytes)
    private val screenSize = LaserHalftoneTables.screenSizeForDpi(dpi)
    private val screen = LaserHalftoneTables.screenForDpi(dpi)
    private var globalY = 0

    fun reset() {
        currErr.fill(0)
        nextErr.fill(0)
        globalY = 0
    }

    /**
     * Streams every row of [strip] (must have strip.width == width) into [onRow].
     */
    fun processStrip(strip: Bitmap, onRow: (rowData: ByteArray, rowByteLen: Int) -> Unit) {
        val h = strip.height
        val w = width
        for (y in 0 until h) {
            strip.getPixels(pixelBuf, 0, w, 0, y, w, 1)
            outRow.fill(if (blackIsOne) 0 else 0xFF.toByte())

            when (mode) {
                DitherMode.CLUSTERED_HALFTONE -> {
                    val rowOff = (globalY % screenSize) * screenSize
                    val lut = LaserHalftoneTables.clusteredGammaLut
                    for (x in 0 until w) {
                        val px = pixelBuf[x]
                        val r = (px ushr 16) and 0xFF
                        val g = (px ushr 8) and 0xFF
                        val b = px and 0xFF
                        val lum = lut[(77 * r + 150 * g + 29 * b) ushr 8]
                        val thresh = screen[rowOff + (x % screenSize)]
                        if (lum < thresh) {
                            markBlack(x)
                        }
                    }
                }

                DitherMode.THRESHOLD -> {
                    for (x in 0 until w) {
                        val px = pixelBuf[x]
                        val r = (px ushr 16) and 0xFF
                        val g = (px ushr 8) and 0xFF
                        val b = px and 0xFF
                        val lum = (77 * r + 150 * g + 29 * b) ushr 8
                        if (lum < 176) {
                            markBlack(x)
                        }
                    }
                }

                DitherMode.FLOYD_STEINBERG -> {
                    // Serpentine Floyd-Steinberg with laser dot-gain compensation (eliminates directional worms)
                    val lut = LaserHalftoneTables.dispersedGammaLut
                    nextErr.fill(0)
                    val leftToRight = (globalY and 1) == 0
                    if (leftToRight) {
                        for (x in 0 until w) {
                            val px = pixelBuf[x]
                            val r = (px ushr 16) and 0xFF
                            val g = (px ushr 8) and 0xFF
                            val b = px and 0xFF
                            val lum = lut[(77 * r + 150 * g + 29 * b) ushr 8]
                            if (lum == 255 && currErr[x + 1] >= -8) {
                                continue
                            }
                            val adjusted = (lum + currErr[x + 1]).coerceIn(0, 255)
                            val newVal = if (adjusted < 128) 0 else 255
                            val err = adjusted - newVal
                            if (newVal == 0) {
                                markBlack(x)
                            }
                            if (err != 0) {
                                val e7 = (err * 7) / 16
                                val e3 = (err * 3) / 16
                                val e5 = (err * 5) / 16
                                currErr[x + 2] += e7
                                nextErr[x] += e3
                                nextErr[x + 1] += e5
                                nextErr[x + 2] += err - e7 - e3 - e5
                            }
                        }
                    } else {
                        for (x in (w - 1) downTo 0) {
                            val px = pixelBuf[x]
                            val r = (px ushr 16) and 0xFF
                            val g = (px ushr 8) and 0xFF
                            val b = px and 0xFF
                            val lum = lut[(77 * r + 150 * g + 29 * b) ushr 8]
                            if (lum == 255 && currErr[x + 1] >= -8) {
                                continue
                            }
                            val adjusted = (lum + currErr[x + 1]).coerceIn(0, 255)
                            val newVal = if (adjusted < 128) 0 else 255
                            val err = adjusted - newVal
                            if (newVal == 0) {
                                markBlack(x)
                            }
                            if (err != 0) {
                                val e7 = (err * 7) / 16
                                val e3 = (err * 3) / 16
                                val e5 = (err * 5) / 16
                                currErr[x] += e7
                                nextErr[x + 2] += e3
                                nextErr[x + 1] += e5
                                nextErr[x] += err - e7 - e3 - e5
                            }
                        }
                    }
                    val tmp = currErr
                    currErr = nextErr
                    nextErr = tmp
                }
            }

            globalY++
            onRow(outRow, rowBytes)
        }
    }

    private fun markBlack(x: Int) {
        val byteIdx = x ushr 3
        val bitMask = 0x80 ushr (x and 7)
        if (blackIsOne) {
            outRow[byteIdx] = (outRow[byteIdx].toInt() or bitMask).toByte()
        } else {
            outRow[byteIdx] = (outRow[byteIdx].toInt() and bitMask.inv()).toByte()
        }
    }
}

/**
 * Computes physical & PCL logical page geometry in device dots (always portrait).
 */
data class PageGeometry(
    val physicalWidth: Int,
    val physicalHeight: Int,
    val leftOffset: Int,
    val topOffset: Int,
    val printableWidth: Int,
    val printableHeight: Int,
) {
    companion object {
        fun forPaper(paper: PaperSize, dpi: Int): PageGeometry {
            val physW = paper.widthDots(dpi)
            val physH = paper.heightDots(dpi)
            // Standard HP LaserJet PCL 5 logical page left offset:
            // A4: ~71 dots @ 300 dpi (6.0mm), Letter/others: 75 dots @ 300 dpi (6.35mm)
            val leftOff = if (paper == PaperSize.A4) (71 * dpi) / 300 else (75 * dpi) / 300
            // Unprintable top/bottom border: ~50 dots @ 300 dpi (4.23mm)
            val topOff = (50 * dpi) / 300
            val printW = (physW - leftOff * 2).coerceAtLeast(64)
            val printH = (physH - topOff * 2).coerceAtLeast(64)
            return PageGeometry(physW, physH, leftOff, topOff, printW, printH)
        }
    }
}

/**
 * Streaming HP PJL + PCL 5e/5c Monochrome Raster Encoder.
 * Compatible with HP LaserJet Pro M202n and virtually all PCL 5/5e/5c/6 laser printers.
 */
class Pcl5JobEncoder(
    private val out: OutputStream,
    private val paper: PaperSize,
    private val dpi: Int,
    private val duplex: DuplexMode,
    private val ditherMode: DitherMode,
    private val jobName: String,
    private val pclCopies: Int = 1,
) {
    val geometry: PageGeometry = PageGeometry.forPaper(paper, dpi)
    private val halftoner = StreamingHalftoner(
        width = geometry.printableWidth,
        mode = ditherMode,
        dpi = dpi,
        blackIsOne = true,
    )
    private val packBuf = ByteArrayOutputStream(geometry.printableWidth / 4 + 64)
    private var pendingBlankRows = 0
    private var pageHadDots = false
    private var started = false

    private fun writeAscii(s: String) {
        out.write(s.toByteArray(Charsets.US_ASCII))
    }

    fun beginJob() {
        if (started) return
        started = true
        val safeName = jobName.replace(Regex("[^\\x20-\\x7E]"), "_").replace("\"", "").take(48)
            .ifBlank { "LanPrint" }
        // UEL + PJL framing
        writeAscii("\u001B%-12345X")
        writeAscii("@PJL JOB NAME=\"$safeName\"\r\n")
        writeAscii("@PJL SET RESOLUTION=$dpi\r\n")
        writeAscii("@PJL SET PAPER=${paper.pjlName}\r\n")
        if (pclCopies > 1) {
            writeAscii("@PJL SET COPIES=$pclCopies\r\n")
        }
        writeAscii("@PJL ENTER LANGUAGE=PCL\r\n")

        // PCL 5e setup
        writeAscii("\u001BE") // Printer Reset
        writeAscii("\u001B&l${paper.pclCode}A") // Paper Size
        writeAscii("\u001B&l0O") // Portrait orientation (landscape rotated in renderer)
        if (duplex != DuplexMode.NONE) {
            writeAscii("\u001B&l${duplex.pclCode}S")
        }
        if (pclCopies > 1) {
            writeAscii("\u001B&l${pclCopies}X")
        }
        writeAscii("\u001B&l0E") // Top margin = 0 lines
        writeAscii("\u001B&l0L") // Perforation skip = off
        writeAscii("\u001B&u${dpi}D") // Unit of Measure = DPI
        writeAscii("\u001B*t${dpi}R") // Raster Graphics Resolution = DPI
        writeAscii("\u001B*r0F") // Raster presentation = follow orientation
    }

    fun beginPage() {
        halftoner.reset()
        pendingBlankRows = 0
        pageHadDots = false
        // Position cursor at logical left edge X=0, top margin Y=topOffset
        writeAscii("\u001B*p0x${geometry.topOffset}Y")
        writeAscii("\u001B*r${geometry.printableWidth}S")
        writeAscii("\u001B*r${geometry.printableHeight}T")
        writeAscii("\u001B*r1A") // Start raster at current cursor
        writeAscii("\u001B*b2M") // TIFF PackBits compression
    }

    fun writeStrip(strip: Bitmap) {
        halftoner.processStrip(strip) { row, fullLen ->
            // Trim trailing zero bytes (PCL auto-pads right edge with white)
            var trimLen = fullLen
            while (trimLen > 0 && row[trimLen - 1].toInt() == 0) {
                trimLen--
            }
            if (trimLen == 0) {
                pendingBlankRows++
            } else {
                if (pendingBlankRows > 0) {
                    writeAscii("\u001B*b${pendingBlankRows}Y")
                    pendingBlankRows = 0
                }
                pageHadDots = true
                PackBits.encodeTiff(row, trimLen, packBuf)
                val encSize = packBuf.size()
                writeAscii("\u001B*b${encSize}W")
                packBuf.writeTo(out)
            }
        }
    }

    fun endPage() {
        if (!pageHadDots) {
            // Emit one empty raster row so completely blank pages still eject cleanly
            writeAscii("\u001B*b0W")
        }
        writeAscii("\u001B*rC") // End raster graphics (PCL 5)
        out.write(0x0C) // Form feed
        out.flush()
    }

    fun endJob() {
        writeAscii("\u001BE") // Printer Reset
        writeAscii("\u001B%-12345X@PJL EOJ\r\n\u001B%-12345X")
        out.flush()
    }
}

/**
 * Streaming PostScript Level 2/3 encoder (/ASCII85Decode + /RunLengthDecode).
 * - For photo/halftone modes (CLUSTERED_HALFTONE / FLOYD_STEINBERG), streams native 8-bit
 *   /DeviceGray pixels so the laser printer (e.g. HP M202n PostScript 3) applies its own
 *   hardware 1200-dpi-class halftone screen.
 * - For THRESHOLD mode, streams crisp 1-bit monochrome for ultra-sharp text/line-art.
 */
class PostScriptJobEncoder(
    private val out: OutputStream,
    private val paper: PaperSize,
    private val dpi: Int,
    private val ditherMode: DitherMode,
    private val jobName: String,
    private val wrapPjl: Boolean,
) {
    val geometry: PageGeometry = PageGeometry.forPaper(paper, dpi)
    private val use8BitGray: Boolean = ditherMode != DitherMode.THRESHOLD
    // In PostScript 1-bit grayscale image, 0 = black, 1 = white
    private val halftoner = StreamingHalftoner(
        width = geometry.printableWidth,
        mode = DitherMode.THRESHOLD,
        dpi = dpi,
        blackIsOne = false,
    )
    private val pixelBuf = IntArray(geometry.printableWidth)
    private val grayRow = ByteArray(geometry.printableWidth)
    private val packBuf = ByteArrayOutputStream(geometry.printableWidth + 64)
    private var pageIndex = 0

    // ASCII85 streaming accumulator
    private var a85Tuple: Long = 0L
    private var a85Count = 0
    private var a85LineCols = 0
    private val a85Out = ByteArray(5)

    private fun writeAscii(s: String) {
        out.write(s.toByteArray(Charsets.US_ASCII))
    }

    fun beginJob() {
        val safeName = jobName.replace(Regex("[^\\x20-\\x7E]"), "_").replace("\"", "").take(48)
            .ifBlank { "LanPrint" }
        if (wrapPjl) {
            writeAscii("\u001B%-12345X@PJL JOB NAME=\"$safeName\"\r\n")
            writeAscii("@PJL ENTER LANGUAGE=POSTSCRIPT\r\n")
        }
        writeAscii("%!PS-Adobe-3.0\n")
        writeAscii("%%Creator: LanPrint Android\n")
        writeAscii("%%Title: $safeName\n")
        writeAscii("%%LanguageLevel: 2\n")
        writeAscii("%%EndComments\n")
        writeAscii("<< /PageSize [${paper.widthPt()} ${paper.heightPt()}] >> setpagedevice\n")
    }

    fun beginPage() {
        pageIndex++
        halftoner.reset()
        a85Tuple = 0L
        a85Count = 0
        a85LineCols = 0

        val wPt = (geometry.printableWidth * 72.0) / dpi
        val hPt = (geometry.printableHeight * 72.0) / dpi
        val xPt = (geometry.leftOffset * 72.0) / dpi
        val yPt = (geometry.topOffset * 72.0) / dpi
        val w = geometry.printableWidth
        val h = geometry.printableHeight
        val bpc = if (use8BitGray) 8 else 1

        writeAscii("%%Page: $pageIndex $pageIndex\n")
        writeAscii("gsave\n")
        writeAscii("/DeviceGray setcolorspace\n")
        writeAscii(String.format(Locale.US, "%.2f %.2f translate\n", xPt, yPt))
        writeAscii(String.format(Locale.US, "%.2f %.2f scale\n", wPt, hPt))
        writeAscii("<<\n")
        writeAscii("  /ImageType 1\n")
        writeAscii("  /Width $w\n")
        writeAscii("  /Height $h\n")
        writeAscii("  /BitsPerComponent $bpc\n")
        writeAscii("  /Decode [0 1]\n")
        writeAscii("  /ImageMatrix [$w 0 0 -$h 0 $h]\n")
        writeAscii("  /DataSource currentfile /ASCII85Decode filter /RunLengthDecode filter\n")
        writeAscii(">> image\n")
    }

    fun writeStrip(strip: Bitmap) {
        if (use8BitGray) {
            val h = strip.height
            val w = min(geometry.printableWidth, strip.width)
            for (y in 0 until h) {
                strip.getPixels(pixelBuf, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val px = pixelBuf[x]
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    grayRow[x] = ((77 * r + 150 * g + 29 * b) ushr 8).toByte()
                }
                if (w < geometry.printableWidth) {
                    grayRow.fill(0xFF.toByte(), w, geometry.printableWidth)
                }
                PackBits.encodeTiff(grayRow, geometry.printableWidth, packBuf)
                val bytes = packBuf.toByteArray()
                for (b in bytes) {
                    feedAscii85(b.toInt() and 0xFF)
                }
            }
        } else {
            halftoner.processStrip(strip) { row, len ->
                PackBits.encodeTiff(row, len, packBuf)
                val bytes = packBuf.toByteArray()
                for (b in bytes) {
                    feedAscii85(b.toInt() and 0xFF)
                }
            }
        }
    }

    fun endPage() {
        // PostScript RunLengthDecode EOD byte is 128 (0x80)
        feedAscii85(0x80)
        flushAscii85()
        writeAscii("~>\ngrestore\nshowpage\n")
        out.flush()
    }

    fun endJob() {
        writeAscii("%%Trailer\n%%EOF\n")
        if (wrapPjl) {
            writeAscii("\u001B%-12345X@PJL EOJ\r\n\u001B%-12345X")
        }
        out.flush()
    }

    private fun feedAscii85(b: Int) {
        a85Tuple = (a85Tuple shl 8) or b.toLong()
        a85Count++
        if (a85Count == 4) {
            if (a85Tuple == 0L) {
                out.write('z'.code)
                a85LineCols++
            } else {
                var v = a85Tuple
                for (i in 4 downTo 0) {
                    a85Out[i] = ((v % 85L) + 33L).toByte()
                    v /= 85L
                }
                out.write(a85Out)
                a85LineCols += 5
            }
            if (a85LineCols >= 75) {
                out.write('\n'.code)
                a85LineCols = 0
            }
            a85Tuple = 0L
            a85Count = 0
        }
    }

    private fun flushAscii85() {
        if (a85Count > 0) {
            var v = a85Tuple shl ((4 - a85Count) * 8)
            for (i in 4 downTo 0) {
                a85Out[i] = ((v % 85L) + 33L).toByte()
                v /= 85L
            }
            out.write(a85Out, 0, a85Count + 1)
            a85Tuple = 0L
            a85Count = 0
        }
    }
}

/**
 * Streaming PWG Raster (RaS2, 8-bit sGray) encoder for IPP Everywhere / AirPrint-compatible printers.
 */
class PwgRasterJobEncoder(
    private val out: OutputStream,
    private val paper: PaperSize,
    private val dpi: Int,
) {
    val width: Int = paper.widthDots(dpi)
    val height: Int = paper.heightDots(dpi)
    private val pixelBuf = IntArray(width)
    private val grayRow = ByteArray(width)
    private val prevRow = ByteArray(width)
    private val encodedLine = ByteArrayOutputStream(width + 64)
    private var hasPrevRow = false
    private var repeatCount = 0

    fun beginJob() {
        // PWG Raster Magic Sync Word "RaS2"
        out.write(byteArrayOf('R'.code.toByte(), 'a'.code.toByte(), 'S'.code.toByte(), '2'.code.toByte()))
    }

    fun beginPage() {
        hasPrevRow = false
        repeatCount = 0
        val header = ByteArray(1796)
        // PwgRaster string at offset 0 (64 bytes)
        "PwgRaster".toByteArray(Charsets.US_ASCII).copyInto(header, 0)
        // HWResolution X, Y at offsets 276, 280 (big-endian uint32)
        putIntBE(header, 276, dpi)
        putIntBE(header, 280, dpi)
        // PageSize in points at 352, 356
        putIntBE(header, 352, paper.widthPt())
        putIntBE(header, 356, paper.heightPt())
        // Width, Height in pixels at 372, 376
        putIntBE(header, 372, width)
        putIntBE(header, 376, height)
        // BitsPerColor = 8 at 384, BitsPerPixel = 8 at 388
        putIntBE(header, 384, 8)
        putIntBE(header, 388, 8)
        // BytesPerLine = width at 392
        putIntBE(header, 392, width)
        // ColorOrder = 0 (Chunky) at 396
        putIntBE(header, 396, 0)
        // ColorSpace = 18 (sGray) at 400
        putIntBE(header, 400, 18)
        // NumColors = 1 at 420
        putIntBE(header, 420, 1)
        // PrintQuality = 4 (Normal) at 468
        putIntBE(header, 468, 4)
        out.write(header)
    }

    fun writeStrip(strip: Bitmap) {
        val h = strip.height
        val w = min(width, strip.width)
        for (y in 0 until h) {
            strip.getPixels(pixelBuf, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val px = pixelBuf[x]
                val r = (px ushr 16) and 0xFF
                val g = (px ushr 8) and 0xFF
                val b = px and 0xFF
                grayRow[x] = ((77 * r + 150 * g + 29 * b) ushr 8).toByte()
            }
            if (hasPrevRow && prevRow.contentEquals(grayRow) && repeatCount < 255) {
                repeatCount++
            } else {
                flushPrevLine()
                grayRow.copyInto(prevRow)
                hasPrevRow = true
                repeatCount = 0
            }
        }
    }

    fun endPage() {
        flushPrevLine()
        out.flush()
    }

    fun endJob() {
        out.flush()
    }

    private fun flushPrevLine() {
        if (!hasPrevRow) return
        out.write(repeatCount and 0xFF)
        PackBits.encodePwgGrayLine(prevRow, width, encodedLine)
        encodedLine.writeTo(out)
        hasPrevRow = false
        repeatCount = 0
    }

    private fun putIntBE(buf: ByteArray, offset: Int, v: Int) {
        buf[offset] = ((v ushr 24) and 0xFF).toByte()
        buf[offset + 1] = ((v ushr 16) and 0xFF).toByte()
        buf[offset + 2] = ((v ushr 8) and 0xFF).toByte()
        buf[offset + 3] = (v and 0xFF).toByte()
    }
}
