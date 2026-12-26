package com.vishal.harpy.core.shizuku

import com.vishal.harpy.shizuku.IShizukuScannerService
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku UserService running with ADB shell (UID 2000) privileges.
 * Uses only standard Linux binaries (ping, ip neigh) and /proc/net/arp —
 * no hidden Android framework calls, avoiding API 37 signature breaks.
 */
class ShizukuScannerService : IShizukuScannerService.Stub() {

    companion object {
        private const val SWEEP_THREADS = 32
        private val IPV4_PREFIX_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
        private val IPV4_REGEX = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
        private val IFACE_REGEX = Regex("""^[a-zA-Z0-9._-]+$""")
        private val MAC_REGEX = Regex("""([0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}""")
        private val WHITESPACE_REGEX = Regex("""\s+""")
        private const val ZERO_MAC = "00:00:00:00:00:00"
        private const val BROADCAST_MAC = "ff:ff:ff:ff:ff:ff"
    }

    override fun destroy() {
        exitProcess(0)
    }

    override fun scanSubnet(interfaceName: String?, subnetPrefix: String?, timeoutSeconds: Int): String {
        val safePrefix = sanitizePrefix(subnetPrefix) ?: return ""
        val safeIface = sanitizeInterface(interfaceName)
        val effectiveTimeout = timeoutSeconds.coerceIn(2, 30)

        // 1. Active parallel ping sweep to populate kernel neighbor cache (catches sleeping/quiet hosts)
        val executor = Executors.newFixedThreadPool(SWEEP_THREADS)
        val discovered = ConcurrentHashMap<String, String>()
        try {
            for (host in 1..254) {
                val targetIp = "$safePrefix.$host"
                executor.submit {
                    runPing(targetIp, waitSeconds = 1)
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

        // Also pull /proc/net/arp as a secondary source if readable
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
        val safeIp = ipAddress?.takeIf { IPV4_REGEX.matches(it) } ?: return false
        return runPing(safeIp, waitSeconds = 1)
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

    private fun parseNeighborTable(output: String, subnetPrefix: String, out: ConcurrentHashMap<String, String>) {
        output.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEach
            val parts = trimmed.split(WHITESPACE_REGEX)
            if (parts.isEmpty()) return@forEach

            val ip = parts[0]
            if (!ip.startsWith("$subnetPrefix.")) return@forEach
            if (!IPV4_REGEX.matches(ip)) return@forEach

            val lladdrIdx = parts.indexOf("lladdr")
            if (lladdrIdx == -1 || lladdrIdx + 1 >= parts.size) return@forEach

            val mac = parts[lladdrIdx + 1].lowercase()
            if (!isValidMac(mac)) return@forEach

            out.putIfAbsent(ip, mac)
        }
    }

    private fun parseProcNetArp(output: String, subnetPrefix: String, out: ConcurrentHashMap<String, String>) {
        output.lineSequence().drop(1).forEach { line ->
            val parts = line.trim().split(WHITESPACE_REGEX)
            if (parts.size < 4) return@forEach

            val ip = parts[0]
            val mac = parts[3].lowercase()
            if (!ip.startsWith("$subnetPrefix.")) return@forEach
            if (!IPV4_REGEX.matches(ip)) return@forEach
            if (!isValidMac(mac)) return@forEach

            out.putIfAbsent(ip, mac)
        }
    }

    private fun isValidMac(mac: String): Boolean {
        return MAC_REGEX.matches(mac) && mac != ZERO_MAC && mac != BROADCAST_MAC
    }

    private fun sanitizePrefix(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim().removeSuffix(".0")
        val match = IPV4_PREFIX_REGEX.matchEntire(trimmed) ?: return null
        val octets = match.groupValues.drop(1).mapNotNull { it.toIntOrNull() }
        if (octets.size != 3 || octets.any { it !in 0..255 }) return null
        return octets.joinToString(".")
    }

    private fun sanitizeInterface(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        return trimmed.takeIf { IFACE_REGEX.matches(it) }
    }
}
