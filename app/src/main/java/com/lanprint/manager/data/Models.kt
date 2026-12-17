package com.lanprint.manager.data

import android.print.PrintAttributes
import java.util.UUID

enum class TransportProtocol(
    val id: String,
    val label: String,
    val defaultPort: Int,
    val desc: String,
) {
    RAW_9100("raw", "TCP 9100 (Raw)", 9100, "HP JetDirect 直连，兼容性最佳"),
    IPP("ipp", "IPP (631)", 631, "Internet Printing Protocol"),
    LPD("lpd", "LPD (515)", 515, "Line Printer Daemon"),
    ;

    companion object {
        fun fromId(id: String?): TransportProtocol =
            entries.firstOrNull { it.id == id } ?: RAW_9100
    }
}

enum class DriverMode(
    val id: String,
    val label: String,
    val shortLabel: String,
    val desc: String,
) {
    PCL5E_RASTER(
        "pcl5e",
        "通用 PCL 5e/5c 光栅（推荐）",
        "通用 PCL5",
        "45° 激光聚簇网屏 / 蛇形半色调 + PackBits 压缩，兼容 HP M202n 及绝大多数激光机",
    ),
    PDF_DIRECT(
        "pdf",
        "PDF 直打（PJL 封装）",
        "PDF 直打",
        "原样发送 PDF（带 PJL 头），速度快，需打印机硬件支持 PDF",
    ),
    POSTSCRIPT_L2(
        "ps2",
        "通用 PostScript 8-bit 灰度",
        "PostScript",
        "发送 8-bit 灰度图像由打印机硬件原生挂网（HP M202n 等支持 PS 机型画质细腻）",
    ),
    PWG_RASTER(
        "pwg",
        "通用 PWG 光栅（IPP Everywhere）",
        "PWG 光栅",
        "标准 PWG Raster 8-bit 灰度流，推荐配合 IPP 631 使用",
    ),
    ;

    companion object {
        fun fromId(id: String?): DriverMode =
            entries.firstOrNull { it.id == id } ?: PCL5E_RASTER
    }
}

enum class PaperSize(
    val id: String,
    val label: String,
    val widthMm: Float,
    val heightMm: Float,
    val pclCode: Int,
    val pjlName: String,
    val mediaSize: PrintAttributes.MediaSize,
) {
    A4("A4", "A4 (210×297mm)", 210f, 297f, 26, "A4", PrintAttributes.MediaSize.ISO_A4),
    LETTER("LETTER", "Letter (216×279mm)", 215.9f, 279.4f, 2, "LETTER", PrintAttributes.MediaSize.NA_LETTER),
    A5("A5", "A5 (148×210mm)", 148f, 210f, 25, "A5", PrintAttributes.MediaSize.ISO_A5),
    B5("B5", "JIS B5 (182×257mm)", 182f, 257f, 45, "JISB5", PrintAttributes.MediaSize.JIS_B5),
    LEGAL("LEGAL", "Legal (216×356mm)", 215.9f, 355.6f, 3, "LEGAL", PrintAttributes.MediaSize.NA_LEGAL),
    ;

    fun widthDots(dpi: Int): Int = ((widthMm / 25.4f) * dpi).toInt()
    fun heightDots(dpi: Int): Int = ((heightMm / 25.4f) * dpi).toInt()
    fun widthPt(): Int = ((widthMm / 25.4f) * 72f).toInt()
    fun heightPt(): Int = ((heightMm / 25.4f) * 72f).toInt()

    companion object {
        fun fromId(id: String?): PaperSize =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: A4

        fun fromMediaSize(ms: PrintAttributes.MediaSize?): PaperSize {
            if (ms == null) return A4
            return when (ms.id) {
                PrintAttributes.MediaSize.NA_LETTER.id -> LETTER
                PrintAttributes.MediaSize.ISO_A5.id -> A5
                PrintAttributes.MediaSize.JIS_B5.id -> B5
                PrintAttributes.MediaSize.NA_LEGAL.id -> LEGAL
                else -> A4
            }
        }
    }
}

enum class DitherMode(
    val id: String,
    val label: String,
    val shortLabel: String,
) {
    CLUSTERED_HALFTONE("cluster", "激光聚簇网屏（推荐·均匀无条纹）", "激光网屏"),
    FLOYD_STEINBERG("fs", "蛇形误差扩散（细腻照片）", "蛇形扩散"),
    THRESHOLD("th", "高对比黑白（纯文字/扫描件）", "锐利黑白"),
    ;

    companion object {
        fun fromId(id: String?): DitherMode =
            entries.firstOrNull { it.id == id } ?: CLUSTERED_HALFTONE
    }
}

enum class DuplexMode(val id: String, val label: String, val pclCode: Int) {
    NONE("none", "单面", 0),
    LONG_EDGE("long", "双面（长边翻转）", 1),
    SHORT_EDGE("short", "双面（短边翻转）", 2),
    ;

    companion object {
        fun fromId(id: String?): DuplexMode =
            entries.firstOrNull { it.id == id } ?: NONE
    }
}

data class PrinterConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "HP LaserJet Pro M202n",
    val host: String = "",
    val port: Int = 9100,
    val protocol: TransportProtocol = TransportProtocol.RAW_9100,
    val driver: DriverMode = DriverMode.PCL5E_RASTER,
    val ippPath: String = "ipp/print",
    val lpdQueue: String = "lp",
    val dpi: Int = 300,
    val defaultPaper: PaperSize = PaperSize.A4,
    val ditherMode: DitherMode = DitherMode.CLUSTERED_HALFTONE,
    val isDefault: Boolean = false,
) {
    fun endpointSummary(): String = when (protocol) {
        TransportProtocol.RAW_9100 -> "socket://$host:$port"
        TransportProtocol.IPP -> "ipp://$host:$port/${ippPath.trimStart('/')}"
        TransportProtocol.LPD -> "lpd://$host:$port/${lpdQueue.ifBlank { "lp" }}"
    }
}

data class PrinterProbeState(
    val checking: Boolean = false,
    val online: Boolean? = null,
    val latencyMs: Long? = null,
    val openPorts: List<Int> = emptyList(),
    val deviceInfo: String? = null,
    val error: String? = null,
)

data class PrintOptions(
    val paperSize: PaperSize = PaperSize.A4,
    val copies: Int = 1,
    val landscape: Boolean = false,
    val dpi: Int = 300,
    val ditherMode: DitherMode = DitherMode.CLUSTERED_HALFTONE,
    val duplex: DuplexMode = DuplexMode.NONE,
    val pageRange: String = "",
    val fitToMargin: Boolean = true,
)

data class PrintProgress(
    val active: Boolean = false,
    val jobName: String = "",
    val stage: String = "",
    val currentPage: Int = 0,
    val totalPages: Int = 0,
    val progress: Float = 0f,
    val bytesSent: Long = 0L,
)

data class PrintRecord(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long = System.currentTimeMillis(),
    val printerName: String,
    val printerHost: String,
    val jobName: String,
    val driverLabel: String,
    val pages: Int,
    val copies: Int,
    val bytesSent: Long,
    val success: Boolean,
    val message: String,
)

object Formatters {
    fun bytes(b: Long): String {
        if (b < 1024L) return "$b B"
        val kb = b / 1024.0
        if (kb < 1024.0) return String.format("%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format("%.2f MB", mb)
    }

    fun parsePageRange(expr: String, totalPages: Int): List<Int> {
        if (totalPages <= 0) return emptyList()
        val trimmed = expr.trim()
        if (trimmed.isEmpty()) return (0 until totalPages).toList()
        val result = linkedSetOf<Int>()
        for (part in trimmed.split(",", "，", " ")) {
            val token = part.trim()
            if (token.isEmpty()) continue
            if ("-" in token) {
                val segs = token.split("-")
                if (segs.size == 2) {
                    val s = segs[0].trim().toIntOrNull()
                    val e = segs[1].trim().toIntOrNull()
                    if (s != null && e != null) {
                        val start = s.coerceIn(1, totalPages)
                        val end = e.coerceIn(1, totalPages)
                        if (start <= end) {
                            for (p in start..end) result.add(p - 1)
                        } else {
                            for (p in start downTo end) result.add(p - 1)
                        }
                    }
                }
            } else {
                val single = token.toIntOrNull()
                if (single != null && single in 1..totalPages) {
                    result.add(single - 1)
                }
            }
        }
        return if (result.isEmpty()) (0 until totalPages).toList() else result.toList()
    }
}
