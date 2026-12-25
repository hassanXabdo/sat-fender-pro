package com.satfinder.pro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Native S4040/G-MScreen protocol client.
 *
 * Important protocol details recovered from the working reference:
 * - TCP 20000
 * - login request 998 + uuid + HANDSHAKE_MOBILE
 * - requests are Start + 7 byte-count digits + End + UTF-8 payload
 * - GCDH responses have a 16-byte header; bytes 4..7 are the little-endian
 *   compressed payload length.
 * - initialization requests 14,15,11,16,19,3,30 are sent before normal use.
 * - 402 tunes and 403 returns signal.
 */
class ReceiverClient(private val context: Context) {
    companion object { const val PORT = 20000 }

    @Volatile var connected: Boolean = false; private set
    @Volatile var lastError: String = ""
    @Volatile var receiverIp: String? = null; private set
    @Volatile private var connecting = false
    @Volatile private var manualDisconnect = false

    @Volatile private var deviceInfo = JSONObject()
    @Volatile private var satellites = JSONArray()
    @Volatile private var transponders = JSONArray()
    @Volatile private var lastSignal = SignalState()

    @Volatile private var searching = false
    @Volatile private var scanProgress = 0f
    @Volatile private var foundResults = emptyList<SearchItem>()

    private var socket: Socket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null
    private val lock = Any()
    private val scanExecutor = Executors.newSingleThreadExecutor()

    fun isConnecting(): Boolean = connecting

    /** Connect using the exact initialization sequence used by the reference client. */
    fun connect(ip: String): Boolean = synchronized(lock) {
        manualDisconnect = false
        val target = ip.trim()
        if (connected && receiverIp == target) return true
        disconnectLocked()
        connecting = true
        try {
            val s = Socket()
            s.keepAlive = true
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(ip.trim(), PORT), 5000)
            s.soTimeout = 5000
            socket = s
            input = BufferedInputStream(s.getInputStream())
            output = s.getOutputStream()

            loginLocked()

            // Mark connected as soon as login succeeds (like the remote).
            // Startup requests are best-effort and must not fail the whole session.
            receiverIp = ip
            connected = true
            lastSignal = SignalState()

            try {
                val info = requestMatchingLocked(
                    JSONObject().put("request", "14"),
                    timeout = 4000
                ) { v -> firstObject(v)?.has("ProductName") == true || firstObject(v)?.has("ChannelNum") == true }
                if (info != null) deviceInfo = firstObject(info) ?: deviceInfo
            } catch (_: Exception) {
            }

            // Best-effort session warmup
            for (rid in listOf("15", "11", "16", "19", "3", "30")) {
                try {
                    requestLocked(JSONObject().put("request", rid))
                } catch (_: Exception) {
                }
            }

            try {
                val sat = requestMatchingLocked(
                    JSONObject().put("request", "22"),
                    timeout = 4000
                ) { v ->
                    val a = v as? JSONArray
                    a != null && a.length() > 0 && a.optJSONObject(0)?.has("SatIndex") == true
                }
                if (sat is JSONArray && sat.length() > 0) satellites = sat
            } catch (_: Exception) {
            }
            if (satellites.length() == 0) satellites = loadAssetArray("satellites.json")

            try {
                val tp = requestMatchingLocked(
                    JSONObject().put("request", "24"),
                    timeout = 5000
                ) { v -> v is JSONArray }
                if (tp is JSONArray && tp.length() > 0) transponders = tp
            } catch (_: Exception) {
            }
            if (transponders.length() == 0) transponders = loadAssetArray("transponders.json")

            lastError = ""
            true
        } catch (e: Exception) {
            lastError = e.message ?: e.javaClass.simpleName
            android.util.Log.e("ReceiverClient", "connect failed: $lastError", e)
            disconnectLocked()
            false
        } finally {
            connecting = false
        }
    }

    fun autoConnect(): Boolean {
        manualDisconnect = false
        if (connected || connecting) return connected
        connecting = true
        return try {
            val ip = AutoDiscovery.discover(context) ?: return false
            if (manualDisconnect) false else connect(ip)
        } finally { connecting = false }
    }

    private fun loginLocked() {
        // Exact login from GMX Remote Stage 6.2 — no uuid required.
        // Empty response is OK; TCP stay-open is the success criterion.
        val login =
            "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>" +
            "<Command request=\"998\"><data>Android</data></Command>"
        sendFrameLocked(login.toByteArray(StandardCharsets.UTF_8))
        try {
            Thread.sleep(1000)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        drainLocked()
        socket?.soTimeout = 5000
    }

    /** يرمي أي ردود قديمة حتى لا يُقرأ رد طلب سابق. */
    private fun drainLocked() {
        val ins = input ?: return
        try {
            val buf = ByteArray(8192)
            while (ins.available() > 0) if (ins.read(buf) < 0) break
        } catch (_: Exception) { }
    }

    private fun frame(data: ByteArray): ByteArray {
        val header = String.format(Locale.US, "Start%07dEnd", data.size)
            .toByteArray(StandardCharsets.US_ASCII)
        return header + data
    }

    private fun sendFrameLocked(data: ByteArray) {
        val o = output ?: throw IOException("Not connected")
        drainLocked()
        o.write(frame(data)); o.flush()
    }

    private fun sendJsonLocked(obj: JSONObject) = sendFrameLocked(obj.toString().toByteArray(StandardCharsets.UTF_8))

    private fun requestLocked(req: JSONObject, retries: Int = 2): Any? {
        if (output == null || socket == null) return null
        repeat(retries + 1) { attempt ->
            try {
                sendJsonLocked(req)
                val r = readResponseLocked(5000)
                if (r != null) return r
            } catch (e: Exception) {
                if (attempt == retries) return null
                try { Thread.sleep(350) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); return null }
            }
        }
        return null
    }

    private fun requestMatchingLocked(req: JSONObject, timeout: Int, predicate: (Any) -> Boolean): Any? {
        if (output == null || socket == null) return null
        try {
            sendJsonLocked(req)
            val deadline = System.currentTimeMillis() + timeout
            while (System.currentTimeMillis() < deadline) {
                val remaining = (deadline - System.currentTimeMillis()).coerceAtLeast(250L).toInt()
                val r = readResponseLocked(remaining) ?: continue
                if (predicate(r)) return r
            }
        } catch (_: Exception) { }
        return null
    }

    /**
     * Read exactly one receiver packet. This is deliberately not based on
     * InputStream.available(): TCP packet boundaries are not message boundaries.
     */
    private fun readPacketBytesLocked(timeout: Int): ByteArray {
        val s = socket ?: throw IOException("Socket closed")
        val ins = input ?: throw IOException("Input closed")
        s.soTimeout = timeout

        val head = ByteArray(16)
        readFully(ins, head, 0, 1) // مهلة هنا لا تضر
        try {
            readFully(ins, head, 1, 15)
        } catch (e: SocketTimeoutException) {
            s.close() // رد ناقص: الاتصال لم يعد متزامناً
            throw e
        }

        if (head[0].toInt().toChar() == 'G' && head[1].toInt().toChar() == 'C' &&
            head[2].toInt().toChar() == 'D' && head[3].toInt().toChar() == 'H') {
            val len = (head[4].toInt() and 0xff) or
                    ((head[5].toInt() and 0xff) shl 8) or
                    ((head[6].toInt() and 0xff) shl 16) or
                    ((head[7].toInt() and 0xff) shl 24)
            if (len < 0 || len > 2 * 1024 * 1024) throw IOException("Invalid GCDH length: $len")
            val all = ByteArray(16 + len)
            System.arraycopy(head, 0, all, 0, 16)
            try {
                readFully(ins, all, 16, len)
            } catch (e: SocketTimeoutException) {
                s.close()
                throw e
            }
            return all
        }

        // Some firmware answers plain JSON. Read the remainder until it is valid JSON.
        val out = ByteArrayOutputStream()
        out.write(head)
        val first = String(head, StandardCharsets.UTF_8).trim()
        val buf = ByteArray(8192)
        val deadline = System.currentTimeMillis() + timeout
        while (System.currentTimeMillis() < deadline) {
            try {
                val n = ins.read(buf)
                if (n < 0) break
                if (n > 0) {
                    out.write(buf, 0, n)
                    val text = out.toString(StandardCharsets.UTF_8.name()).trim()
                    if (text.startsWith("{") || text.startsWith("[")) {
                        try { if (text.startsWith("{")) JSONObject(text) else JSONArray(text); break } catch (_: Exception) { }
                    }
                }
            } catch (_: SocketTimeoutException) { break }
        }
        return out.toByteArray()
    }

    private fun readFully(ins: InputStream, dst: ByteArray, off: Int, len: Int) {
        var p = off
        while (p < off + len) {
            val n = ins.read(dst, p, off + len - p)
            if (n < 0) throw EOFException()
            if (n == 0) continue
            p += n
        }
    }

    private fun readResponseLocked(timeout: Int): Any? = parsePacket(readPacketBytesLocked(timeout))

    private fun parsePacket(data: ByteArray): Any? {
        if (data.isEmpty()) return null
        if (data.size >= 4 && String(data, 0, 4, StandardCharsets.US_ASCII) == "GCDH") {
            for (off in intArrayOf(16, 12, 8, 4, 20)) {
                if (off >= data.size) continue
                try {
                    val text = inflate(data, off, data.size - off).toString(StandardCharsets.UTF_8).trim()
                    if (text.startsWith("[")) return JSONArray(text)
                    if (text.startsWith("{")) return JSONObject(text)
                    if (text.isNotEmpty()) return text
                } catch (_: Exception) { }
            }
        }
        try {
            val text = inflate(data, 0, data.size).toString(StandardCharsets.UTF_8).trim()
            if (text.startsWith("[")) return JSONArray(text)
            if (text.startsWith("{")) return JSONObject(text)
        } catch (_: Exception) { }
        val text = String(data, StandardCharsets.UTF_8).trim()
        return try {
            when {
                text.startsWith("[") -> JSONArray(text)
                text.startsWith("{") -> JSONObject(text)
                text.isEmpty() -> null
                else -> text
            }
        } catch (_: Exception) { null }
    }

    private fun inflate(data: ByteArray, off: Int, len: Int): ByteArray {
        val inflater = Inflater()
        inflater.setInput(data, off, len)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        try {
            while (!inflater.finished() && !inflater.needsInput()) {
                val n = inflater.inflate(buf)
                if (n > 0) out.write(buf, 0, n)
                else if (inflater.needsDictionary()) throw DataFormatException("dictionary required")
                else break
            }
            return out.toByteArray()
        } finally { inflater.end() }
    }

    private fun firstObject(value: Any?): JSONObject? = when (value) {
        is JSONObject -> value
        is JSONArray -> if (value.length() > 0) value.optJSONObject(0) else null
        else -> null
    }

    fun loadSatellites(): JSONArray = synchronized(lock) {
        val r = requestLocked(JSONObject().put("request", "22"))
        if (r is JSONArray && r.length() > 0) satellites = r
        if (satellites.length() == 0) satellites = loadAssetArray("satellites.json")
        satellites
    }

    fun loadTransponders(): JSONArray = synchronized(lock) {
        if (transponders.length() > 0) return transponders
        val r = requestMatchingLocked(JSONObject().put("request", "24"), 7000) { it is JSONArray }
        if (r is JSONArray && r.length() > 0) transponders = r
        if (transponders.length() == 0) transponders = loadAssetArray("transponders.json")
        transponders
    }

    fun transpondersForSatellite(satIndex: Int): JSONArray {
        val all = loadTransponders()
        val result = JSONArray()
        for (i in 0 until all.length()) {
            val o = all.optJSONObject(i) ?: continue
            if (o.optInt("SatIndex", -1) == satIndex) result.put(o)
        }
        return result
    }

    private fun loadAssetArray(name: String): JSONArray = try {
        JSONArray(context.assets.open(name).bufferedReader().use { it.readText() })
    } catch (_: Exception) { JSONArray() }

    /** 402: tune the tuner to one exact satellite/transponder. */
    fun tune(freq: Int, sr: Int, pol: String, satIndex: Int, satAngle: Int, satDirection: Int,
             lnbType: String, diseqc: String): Boolean = synchronized(lock) {
        if (!connected) return false
        val vertical = if (pol.uppercase(Locale.US).startsWith("H")) 0 else 1
        val di = when (diseqc) { "Port 1" -> 1; "Port 2" -> 2; "Port 3" -> 3; "Port 4" -> 4; else -> 0 }
        val ds = if (di == 0) "None" else diseqc
        val cmd = JSONObject()
            .put("request", "402")
            .put("sat_angle", satAngle)
            .put("sat_direction", satDirection)
            .put("cur_tuned_freq", freq)
            .put("request_sym", sr)
            .put("vertical_polor", vertical)
            .put("lnb_type_string", lnbType.ifBlank { "Universal" })
            .put("lnb_type_index", 0)
            .put("lnb_power_string", "On")
            .put("lnb_power_index", 1)
            .put("22K_string", "Auto")
            .put("22K_index", 0)
            .put("diseqc10_string", ds)
            .put("diseqc10_index", di)
        requestLocked(cmd) != null
    }

    /** 403: read the real tuner strength/quality. */
    fun signal(): SignalState? = synchronized(lock) {
        if (!connected) return null
        val r = requestMatchingLocked(JSONObject().put("request", "403"), 4500) { v ->
            val o = firstObject(v)
            o != null && (o.has("strength") || o.has("quality"))
        } ?: return null
        val o = firstObject(r) ?: return null
        val s = o.optInt("strength", 0).coerceIn(0, 100)
        val q = o.optInt("quality", 0).coerceIn(0, 100)
        lastSignal = SignalState(q, s, q > 10)
        return lastSignal
    }

    fun searchBegin(): Boolean = synchronized(lock) {
        connected && requestLocked(JSONObject().put("request", "401")) != null
    }

    fun searchEnd(): Boolean = synchronized(lock) {
        if (!connected) return false
        requestLocked(JSONObject().put("request", "405")) != null
    }

    fun startSearch(start: Int, end: Int, step: Int, rates: List<Int>, pols: List<String>,
                    sat: SatelliteRow, lnb: String, diseqc: String,
                    onProgress: (Float) -> Unit, onResult: (SearchItem) -> Unit,
                    onDone: () -> Unit) {
        if (searching || !connected) return
        searching = true
        scanProgress = 0f
        foundResults = emptyList()
        scanExecutor.execute {
            try {
                searchBegin()
                val fs = minOf(start, end)
                val fe = maxOf(start, end)
                val st = step.coerceAtLeast(1)
                val rr = rates.ifEmpty { listOf(27500) }
                val pp = pols.filter { it == "H" || it == "V" }.ifEmpty { listOf("H", "V") }
                val total = (((fe - fs) / st) + 1).coerceAtLeast(1) * rr.size * pp.size
                var done = 0
                val found = mutableListOf<SearchItem>()
                loop@ for (f in fs..fe step st) {
                    for (rate in rr) for (p in pp) {
                        if (!searching) break@loop
                        tune(f, rate, p, sat.index, sat.angle, sat.dir, lnb, diseqc)
                        Thread.sleep(550)
                        val ss = signal() ?: SignalState()
                        val item = SearchItem(f, rate, p, ss.q, ss.s, ss.locked)
                        if (ss.locked || ss.q > 15) {
                            val old = found.indexOfFirst { it.freq == f && it.sr == rate && it.pol == p }
                            if (old < 0) found += item else if (item.q > found[old].q) found[old] = item
                            foundResults = found.sortedByDescending { it.q }
                            onResult(item)
                        }
                        done++
                        scanProgress = done.toFloat() / total
                        onProgress(scanProgress)
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { searchEnd() } catch (_: Exception) { }
                searching = false
                scanProgress = 1f
                onDone()
            }
        }
    }

    fun stopSearch() {
        searching = false
        try { searchEnd() } catch (_: Exception) { }
    }

    fun signalState(): SignalState = lastSignal
    fun device(): JSONObject = deviceInfo
    fun satellites(): JSONArray = satellites
    fun transponders(): JSONArray = loadTransponders()
    fun isSearching(): Boolean = searching
    fun progress(): Float = scanProgress
    fun found(): List<SearchItem> = foundResults

    fun disconnect() = synchronized(lock) {
        manualDisconnect = true
        disconnectLocked()
    }

    private fun disconnectLocked() {
        connected = false
        connecting = false
        searching = false
        receiverIp = null
        try { socket?.close() } catch (_: Exception) { }
        socket = null; input = null; output = null
    }
}
