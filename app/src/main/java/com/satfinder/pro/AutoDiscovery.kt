package com.satfinder.pro

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Discovery/login copied from the working GMX Remote (Stage 6.2):
 *
 *  TCP 20000
 *  frame = Start + 7 digits + End + UTF-8
 *  login = request 998 with <data>Android</data>  (no uuid required)
 *  sleep 1s, drain response (empty response is OK)
 *  keep socket open
 */
object AutoDiscovery {
    private const val TAG = "SatFinderDiscover"
    private const val PORT = 20000
    private const val PREFS = "satfinder_pro"
    private const val LAST_IP = "last_receiver_ip"
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 2000
    private const val LOGIN_WAIT_MS = 1000L

    /**
     * Find a receiver on the LAN (same algorithm as RemoteController.connectAuto).
     * Returns host IP only; caller opens its own long-lived socket via ReceiverClient.connect.
     */
    fun discover(context: Context, onProgress: (Int) -> Unit = {}): String? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = prefs.getString(LAST_IP, null)
        onProgress(5)
        if (!last.isNullOrBlank() && isOpen(last, 2500)) return last

        // كل الشبكات المحلية (واي فاي / نقطة اتصال / كابل)
        val locals = runCatching {
            Collections.list(NetworkInterface.getNetworkInterfaces())
                .filter { n -> n.isUp && !n.isLoopback && listOf("wlan", "ap", "eth", "softap").any { n.name.contains(it) } }
                .flatMap { Collections.list(it.inetAddresses) }
                .filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress }
                .filter(::isUsableIpv4)
        }.getOrDefault(emptyList()).ifEmpty { listOfNotNull(localIpv4(context)) }

        val hosts = locals.map { it.substringBeforeLast('.') }.distinct()
            .flatMap { p -> (1..254).map { "$p.$it" } }
            .filter { it !in locals }
        val found = AtomicReference<String?>(null)
        val done = java.util.concurrent.atomic.AtomicInteger(0)
        val executor = Executors.newFixedThreadPool(48)
        try {
            hosts.forEach { h ->
                executor.execute {
                    if (found.get() == null && isOpen(h, 1000)) found.compareAndSet(null, h)
                    done.incrementAndGet()
                }
            }
            while (found.get() == null && done.get() < hosts.size) {
                Thread.sleep(50)
                onProgress(done.get() * 254 / hosts.size)
            }
        } finally {
            executor.shutdownNow()
        }
        onProgress(254)
        Log.i(TAG, "scan result=${found.get()} locals=$locals")
        return found.get()
    }

    private fun isOpen(host: String, timeout: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, PORT), timeout); true }
    } catch (_: Exception) { false }

    fun remember(context: Context, ip: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(LAST_IP, ip)
            .apply()
    }

    /**
     * Exact probe from RemoteController:
     * TCP connect → frame(998 Android) → sleep 1s → drain → success if TCP held.
     * Empty response is NOT a failure.
     */
    fun probe(host: String): Socket? {
        var s: Socket? = null
        return try {
            s = Socket()
            s.keepAlive = true
            s.tcpNoDelay = true
            s.soTimeout = READ_TIMEOUT_MS
            s.connect(InetSocketAddress(host, PORT), CONNECT_TIMEOUT_MS)

            val login =
                "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>" +
                    "<Command request=\"998\"><data>Android</data></Command>"
            val output = s.getOutputStream()
            output.write(frame(login))
            output.flush()

            Thread.sleep(LOGIN_WAIT_MS)
            drainResponse(s, READ_TIMEOUT_MS)

            s.soTimeout = READ_TIMEOUT_MS
            s
        } catch (_: Exception) {
            runCatching { s?.close() }
            null
        }
    }

    private fun frame(payload: String): ByteArray {
        val data = payload.toByteArray(StandardCharsets.UTF_8)
        val header = "Start" + data.size.toString().padStart(7, '0') + "End"
        return header.toByteArray(StandardCharsets.US_ASCII) + data
    }

    private fun drainResponse(s: Socket, timeoutMs: Int): ByteArray {
        val input = s.getInputStream()
        s.soTimeout = timeoutMs
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16384)
        while (true) {
            try {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                if (n < buf.size) break
            } catch (_: java.net.SocketTimeoutException) {
                break
            }
        }
        return out.toByteArray()
    }

    /** Same localIpv4 resolution as RemoteController (Wi‑Fi first). */
    fun localIpv4(context: Context): String? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork
        if (active != null) {
            val caps = cm.getNetworkCapabilities(active)
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                cm.getLinkProperties(active)?.linkAddresses?.forEach { link ->
                    val address = link.address
                    if (address is Inet4Address) {
                        val host = address.hostAddress
                        if (isUsableIpv4(host)) return host
                    }
                }
            }
        }
        return try {
            Collections.list(NetworkInterface.getNetworkInterfaces()).asSequence()
                .filter {
                    it.isUp && !it.isLoopback && !it.isVirtual &&
                        (it.name?.contains("wlan", true) == true ||
                            it.displayName?.contains("wlan", true) == true)
                }
                .flatMap { Collections.list(it.inetAddresses).asSequence() }
                .filterIsInstance<Inet4Address>()
                .mapNotNull { it.hostAddress }
                .firstOrNull(::isUsableIpv4)
                ?: Collections.list(NetworkInterface.getNetworkInterfaces()).asSequence()
                    .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                    .flatMap { Collections.list(it.inetAddresses).asSequence() }
                    .filterIsInstance<Inet4Address>()
                    .mapNotNull { it.hostAddress }
                    .firstOrNull(::isUsableIpv4)
        } catch (_: Exception) {
            null
        }
    }

    private fun isUsableIpv4(ip: String?): Boolean =
        !ip.isNullOrBlank() && !ip.startsWith("127.") && !ip.startsWith("169.254.") &&
            !ip.startsWith("0.")

    fun localIpv4s(): List<String> {
        // kept for compatibility
        return emptyList()
    }
}
