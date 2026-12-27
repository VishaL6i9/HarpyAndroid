package com.vishal.harpy.core.shizuku

import com.vishal.harpy.shizuku.IShizukuScannerService
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku UserService running with ADB shell (UID 2000) privileges.
 * Uses only standard Linux binaries (ping, ip neigh, ip link) and /proc/net/arp —
 * no hidden Android framework calls, avoiding API 37 signature breaks.
 */
class ShizukuScannerService : IShizukuScannerService.Stub() {

    companion object {
        private const val SWEEP_THREADS = 32
        private const val TCP_WAKE_TIMEOUT_MS = 120
        private val IPV4_PREFIX_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
        private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
        private val IFACE_REGEX = Regex("""^[a-zA-Z0-9._-]+$""")
        private val MAC_REGEX = Regex("""([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private const val ZERO_MAC = "00:00:00:00:00:00"
        private const val BROADCAST_MAC = "ff:ff:ff:ff:ff:ff"

        internal fun parseNeighborTable(
            output: String,
            subnetPrefix: String,
            out: MutableMap<String, String>
        ) {
            output.lineSequence().forEach { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty()) return@forEach
                val parts = trimmed.split(WHITESPACE_REGEX)
                if (parts.isEmpty()) return@forEach

                val ip = parts[0]
                if (!ip.startsWith("$subnetPrefix.")) return@forEach
                if (!isValidIpv4(ip)) return@forEach

                val lladdrIdx = parts.indexOf("lladdr")
                if (lladdrIdx == -1 || lladdrIdx + 1 >= parts.size) return@forEach

                val mac = parts[lladdrIdx + 1].lowercase()
                if (!isValidMac(mac)) return@forEach

                out.putIfAbsent(ip, mac)
            }
        }

        internal fun parseProcNetArp(
            output: String,
            subnetPrefix: String,
            out: MutableMap<String, String>
        ) {
            output.lineSequence().drop(1).forEach { line ->
                val parts = line.trim().split(WHITESPACE_REGEX)
                if (parts.size < 4) return@forEach

                val ip = parts[0]
                val mac = parts[3].lowercase()
                if (!ip.startsWith("$subnetPrefix.")) return@forEach
                if (!isValidIpv4(ip)) return@forEach
                if (!isValidMac(mac)) return@forEach

                out.putIfAbsent(ip, mac)
            }
        }

        internal fun parseInterfaceMac(output: String): String {
            val match = MAC_REGEX.find(output) ?: return ""
            val mac = match.value.lowercase()
            return if (isValidMac(mac)) mac else ""
        }

        internal fun isValidMac(mac: String): Boolean {
            return MAC_REGEX.matches(mac) && mac != ZERO_MAC && mac != BROADCAST_MAC
        }

        internal fun isValidIpv4(ip: String): Boolean {
            val match = IPV4_REGEX.matchEntire(ip) ?: return false
            return match.groupValues.drop(1).all { (it.toIntOrNull() ?: -1) in 0..255 }
        }

        internal fun sanitizePrefix(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val base = raw.trim()
            val trimmed = if (base.count { it == '.' } == 3 && base.endsWith(".0")) {
                base.removeSuffix(".0")
            } else {
                base
            }
            val match = IPV4_PREFIX_REGEX.matchEntire(trimmed) ?: return null
            val octets = match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
            if (octets.size != 3 || octets.any { it !in 0..255 }) return null
            return octets.joinToString(".")
        }

        internal fun sanitizeInterface(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val trimmed = raw.trim()
            return trimmed.takeIf { IFACE_REGEX.matches(it) }
        }
    }

    override fun destroy() {
        exitProcess(0)
    }

    override fun scanSubnet(interfaceName: String?, subnetPrefix: String?, timeoutSeconds: Int): String {
        val safePrefix = sanitizePrefix(subnetPrefix) ?: return ""
        val safeIface = sanitizeInterface(interfaceName)
        val effectiveTimeout = timeoutSeconds.coerceIn(2, 30)

        // 1. Active parallel ping sweep (+ lightweight TCP wake probe if ICMP is silent)
        val executor = Executors.newFixedThreadPool(SWEEP_THREADS)
        val discovered = ConcurrentHashMap<String, String>()
        try {
            for (host in 1..254) {
                val targetIp = "$safePrefix.$host"
                executor.submit {
                    val alive = runPing(targetIp, waitSeconds = 1)
                    if (!alive) {
                        tcpWakeProbe(targetIp, port = 80, timeoutMs = TCP_WAKE_TIMEOUT_MS)
                    }
                }
            }
            executor.shutdown()
            executor.awaitTermination(effectiveTimeout.toLong(), TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            executor.shutdownNow()
        }

        // Brief settle window for late ARP replies to hit the kernel neighbor table
        try {
            Thread.sleep(250)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        // 2. Read full unmasked neighbor table (ip neigh show + /proc/net/arp fallback)
        val rawTable = getNeighborTable(safeIface)
        parseNeighborTable(rawTable, safePrefix, discovered)

        val procArp = readProcNetArp()
        if (procArp.isNotBlank()) {
            parseProcNetArp(procArp, safePrefix, discovered)
        }

        return discovered.entries
            .sortedBy { it.key.substringAfterLast('.').toIntOrNull() ?: 999 }
            .joinToString("\n") { (ip, mac) -> "$ip|$mac" }
    }

    override fun getNeighborTable(interfaceName: String?): String {
        val safeIface = sanitizeInterface(interfaceName)
        val command = if (safeIface != null) {
            listOf("ip", "neigh", "show", "dev", safeIface)
        } else {
            listOf("ip", "neigh", "show")
        }

        val ipNeighOutput = runCommand(command, timeoutSeconds = 5)
        if (ipNeighOutput.isNotBlank()) {
            return ipNeighOutput
        }
        return readProcNetArp()
    }

    override fun pingHost(ipAddress: String?): Boolean {
        val safeIp = ipAddress?.takeIf { isValidIpv4(it) } ?: return false
        return runPing(safeIp, waitSeconds = 1)
    }

    override fun getInterfaceMac(interfaceName: String?): String {
        val safeIface = sanitizeInterface(interfaceName) ?: return ""
        val sysfsMac = runCatching {
            val file = File("/sys/class/net/$safeIface/address")
            if (file.exists() && file.canRead()) file.readText() else ""
        }.getOrDefault("")
        parseInterfaceMac(sysfsMac).takeIf { it.isNotEmpty() }?.let { return it }

        val linkOut = runCommand(listOf("ip", "link", "show", safeIface), timeoutSeconds = 3)
        return parseInterfaceMac(linkOut)
    }

    private fun runPing(ip: String, waitSeconds: Int): Boolean {
        return try {
            val process = ProcessBuilder("ping", "-c", "1", "-W", waitSeconds.toString(), ip)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor((waitSeconds + 2).toLong(), TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return false
            }
            process.exitValue() == 0
        } catch (_: Exception) {
            false
        }
    }

    private fun tcpWakeProbe(ip: String, port: Int, timeoutMs: Int) {
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(ip, port), timeoutMs)
            }
        } catch (_: Exception) {
            // Connection refused/timed out still triggers an ARP lookup in the kernel cache.
        }
    }

    private fun runCommand(command: List<String>, timeoutSeconds: Long): String {
        return try {
            val process = ProcessBuilder(command)
                .redirectErrorStream(false)
                .start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
            }
            output
        } catch (_: Exception) {
            ""
        }
    }

    private fun readProcNetArp(): String {
        return try {
            val file = File("/proc/net/arp")
            if (file.exists() && file.canRead()) {
                file.readText()
            } else {
                runCommand(listOf("cat", "/proc/net/arp"), timeoutSeconds = 3)
            }
        } catch (_: Exception) {
            ""
        }
    }
}
