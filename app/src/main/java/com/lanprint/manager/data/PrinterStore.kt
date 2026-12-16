package com.lanprint.manager.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

object PrinterStore {
    private const val PREFS_NAME = "lan_print_store"
    private const val KEY_PRINTERS = "printers_json"
    private const val KEY_HISTORY = "history_json"
    private const val MAX_HISTORY = 100

    private val _printers = MutableStateFlow<List<PrinterConfig>>(emptyList())
    val printers: StateFlow<List<PrinterConfig>> = _printers.asStateFlow()

    private val _history = MutableStateFlow<List<PrintRecord>>(emptyList())
    val history: StateFlow<List<PrintRecord>> = _history.asStateFlow()

    private val _probes = MutableStateFlow<Map<String, PrinterProbeState>>(emptyMap())
    val probes: StateFlow<Map<String, PrinterProbeState>> = _probes.asStateFlow()

    @Volatile
    private var loaded = false

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        reload(context)
        loaded = true
    }

    @Synchronized
    fun reload(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _printers.value = parsePrinters(prefs.getString(KEY_PRINTERS, null))
        _history.value = parseHistory(prefs.getString(KEY_HISTORY, null))
    }

    fun getPrintersSnapshot(context: Context): List<PrinterConfig> {
        ensureLoaded(context)
        return _printers.value
    }

    fun getDefaultPrinter(context: Context): PrinterConfig? {
        val list = getPrintersSnapshot(context)
        return list.firstOrNull { it.isDefault } ?: list.firstOrNull()
    }

    fun savePrinter(context: Context, config: PrinterConfig) {
        ensureLoaded(context)
        val current = _printers.value.toMutableList()
        val shouldBeDefault = config.isDefault || current.isEmpty() ||
            (current.size == 1 && current[0].id == config.id)

        val normalized = if (shouldBeDefault) {
            current.map { it.copy(isDefault = false) }.toMutableList()
        } else {
            current
        }
        val finalCfg = config.copy(isDefault = shouldBeDefault)
        val idx = normalized.indexOfFirst { it.id == finalCfg.id }
        if (idx >= 0) {
            normalized[idx] = finalCfg
        } else {
            normalized.add(finalCfg)
        }
        if (normalized.none { it.isDefault } && normalized.isNotEmpty()) {
            normalized[0] = normalized[0].copy(isDefault = true)
        }
        _printers.value = normalized
        persistPrinters(context, normalized)
    }

    fun setDefaultPrinter(context: Context, id: String) {
        ensureLoaded(context)
        val updated = _printers.value.map { it.copy(isDefault = it.id == id) }
        _printers.value = updated
        persistPrinters(context, updated)
    }

    fun deletePrinter(context: Context, id: String) {
        ensureLoaded(context)
        val updated = _printers.value.filterNot { it.id == id }.toMutableList()
        if (updated.isNotEmpty() && updated.none { it.isDefault }) {
            updated[0] = updated[0].copy(isDefault = true)
        }
        _printers.value = updated
        persistPrinters(context, updated)
        val nextProbes = _probes.value.toMutableMap()
        nextProbes.remove(id)
        _probes.value = nextProbes
    }

    fun updateProbe(id: String, state: PrinterProbeState) {
        val map = _probes.value.toMutableMap()
        map[id] = state
        _probes.value = map
    }

    fun addRecord(context: Context, record: PrintRecord) {
        ensureLoaded(context)
        val updated = (listOf(record) + _history.value).take(MAX_HISTORY)
        _history.value = updated
        persistHistory(context, updated)
    }

    fun clearHistory(context: Context) {
        ensureLoaded(context)
        _history.value = emptyList()
        persistHistory(context, emptyList())
    }

    private fun persistPrinters(context: Context, list: List<PrinterConfig>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("host", p.host)
                    put("port", p.port)
                    put("protocol", p.protocol.id)
                    put("driver", p.driver.id)
                    put("ippPath", p.ippPath)
                    put("lpdQueue", p.lpdQueue)
                    put("dpi", p.dpi)
                    put("defaultPaper", p.defaultPaper.id)
                    put("ditherMode", p.ditherMode.id)
                    put("isDefault", p.isDefault)
                },
            )
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PRINTERS, arr.toString())
            .apply()
    }

    private fun parsePrinters(raw: String?): List<PrinterConfig> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val proto = TransportProtocol.fromId(o.optString("protocol"))
                    add(
                        PrinterConfig(
                            id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                            name = o.optString("name", "局域网打印机"),
                            host = o.optString("host", ""),
                            port = o.optInt("port", proto.defaultPort),
                            protocol = proto,
                            driver = DriverMode.fromId(o.optString("driver")),
                            ippPath = o.optString("ippPath", "ipp/print"),
                            lpdQueue = o.optString("lpdQueue", "lp"),
                            dpi = o.optInt("dpi", 300),
                            defaultPaper = PaperSize.fromId(o.optString("defaultPaper")),
                            ditherMode = DitherMode.fromId(o.optString("ditherMode")),
                            isDefault = o.optBoolean("isDefault", false),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun persistHistory(context: Context, list: List<PrintRecord>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("timestamp", r.timestamp)
                    put("printerName", r.printerName)
                    put("printerHost", r.printerHost)
                    put("jobName", r.jobName)
                    put("driverLabel", r.driverLabel)
                    put("pages", r.pages)
                    put("copies", r.copies)
                    put("bytesSent", r.bytesSent)
                    put("success", r.success)
                    put("message", r.message)
                },
            )
        }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_HISTORY, arr.toString())
            .apply()
    }

    private fun parseHistory(raw: String?): List<PrintRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        PrintRecord(
                            id = o.optString("id"),
                            timestamp = o.optLong("timestamp", 0L),
                            printerName = o.optString("printerName", ""),
                            printerHost = o.optString("printerHost", ""),
                            jobName = o.optString("jobName", ""),
                            driverLabel = o.optString("driverLabel", ""),
                            pages = o.optInt("pages", 0),
                            copies = o.optInt("copies", 1),
                            bytesSent = o.optLong("bytesSent", 0L),
                            success = o.optBoolean("success", false),
                            message = o.optString("message", ""),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}
