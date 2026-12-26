package com.vishal.harpy.core.utils

import android.content.Context
import android.util.Log
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object VendorLookup {
    private const val TAG = "VendorLookup"

    // Full in-memory OUI table loaded once from assets/oui.txt (prefix "XX:XX:XX" -> Vendor)
    private val ouiDatabase = ConcurrentHashMap<String, String>()
    private val isDatabaseLoaded = AtomicBoolean(false)

    // Resolved lookup cache
    private val ouiCache = ConcurrentHashMap<String, String>()
    private var context: Context? = null

    private val IEEE_HEX_REGEX = Regex("""^([0-9A-Fa-f]{2}(?:[:-][0-9A-Fa-f]{2}){2,4})\s+\(hex\)\s+(.+)$""")
    private val TAB_ENTRY_REGEX = Regex("""^([0-9A-Fa-f]{2}(?:[:-][0-9A-Fa-f]{2}){2,4})\t+(.+)$""")

    // Fallback hardcoded common vendors for instant lookup when assets haven't loaded
    private val commonVendors = mapOf(
        "00:50:43" to "Siemens",
        "00:50:C2" to "IEEE Registration Authority",
        "00:60:2F" to "Hewlett Packard",
        "00:A0:C9" to "Intel Corporation",
        "00:E0:4C" to "Realtek Semiconductor Corp.",
        "08:00:27" to "Oracle VirtualBox",
        "1C:69:7A" to "AcSiP Technology Corp.",
        "24:4B:03" to "Samsung Electronics Co., Ltd",
        "28:C6:3F" to "Apple, Inc.",
        "38:4F:F0" to "Samsung Electronics Co., Ltd",
        "40:B0:FA" to "LG Electronics (Mobile Communications)",
        "44:D9:E7" to "Ubiquiti Networks Inc.",
        "5C:F9:DD" to "Dell Inc.",
        "6C:EC:5A" to "Hon Hai Precision Ind. Co.,Ltd.",
        "78:4F:43" to "Apple, Inc.",
        "80:A5:89" to "AzureWave Technology Inc.",
        "8C:1F:64" to "Intel Corporate",
        "9C:93:4E" to "ASUSTek Computer, Inc.",
        "AC:DE:48" to "Intel Corporate",
        "B8:27:EB" to "Raspberry Pi Foundation",
        "BC:5F:F4" to "Dell Inc.",
        "C8:60:00" to "Apple, Inc.",
        "D8:3B:BF" to "Samsung Electronics Co., Ltd",
        "DC:A6:32" to "Raspberry Pi Trading Ltd",
        "E4:5D:52" to "Intel Corporate",
        "EC:26:CA" to "TP-Link Technologies Co., Ltd.",
        "F0:18:98" to "Apple, Inc.",
        "F4:8C:50" to "Intel Corporate"
    )

    /**
     * Initialize the vendor lookup with application context.
     * Should be called once during app startup.
     */
    fun initialize(appContext: Context) {
        context = appContext.applicationContext
        Log.d(TAG, "VendorLookup initialized")
    }

    /**
     * Parses a single OUI line in either compact ("XX-XX-XX\tOrg") or
     * standard IEEE ("XX-XX-XX   (hex)\t\tOrg") format.
     * Returns normalized ("XX:XX:XX" to "Org") or null if not a valid vendor entry.
     */
    fun parseOuiLine(line: String): Pair<String, String>? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null

        val tabMatch = TAB_ENTRY_REGEX.matchEntire(trimmed)
        if (tabMatch != null) {
            val prefix = tabMatch.groupValues[1].replace("-", ":").uppercase()
            val vendor = tabMatch.groupValues[2].trim()
            return if (vendor.isNotEmpty()) prefix to vendor else null
        }

        val hexMatch = IEEE_HEX_REGEX.matchEntire(trimmed)
        if (hexMatch != null) {
            val prefix = hexMatch.groupValues[1].replace("-", ":").uppercase()
            val vendor = hexMatch.groupValues[2].trim()
            return if (vendor.isNotEmpty()) prefix to vendor else null
        }

        return null
    }

    /**
     * Loads OUI entries from an InputStream into the in-memory table (useful for tests too).
     */
    fun loadFromStream(inputStream: InputStream): Int {
        var count = 0
        BufferedReader(InputStreamReader(inputStream)).useLines { lines ->
            for (line in lines) {
                val entry = parseOuiLine(line) ?: continue
                ouiDatabase.putIfAbsent(entry.first, entry.second)
                count++
            }
        }
        isDatabaseLoaded.set(true)
        return count
    }

    private fun ensureDatabaseLoaded() {
        if (isDatabaseLoaded.get()) return
        synchronized(this) {
            if (isDatabaseLoaded.get()) return
            val ctx = context ?: return
            try {
                val count = ctx.assets.open("oui.txt").use { loadFromStream(it) }
                Log.d(TAG, "Loaded $count OUI entries from assets/oui.txt")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load assets/oui.txt: ${e.message}")
                isDatabaseLoaded.set(true)
            }
        }
    }

    /**
     * Look up vendor name by MAC address OUI.
     * Checks cache, bundled OUI database (5-octet MA-S, 4-octet MA-M, 3-octet OUI),
     * and common fallback vendors.
     */
    fun getVendor(macAddress: String): String? {
        val normalized = macAddress.trim().replace("-", ":").uppercase()
        if (normalized.length < 8) return null

        val oui3 = normalized.substring(0, 8)
        ouiCache[normalized]?.let { return it }

        ensureDatabaseLoaded()

        // Try most specific prefix first: 5-octet (MA-S), 4-octet (MA-M), then 3-octet (OUI)
        val candidatePrefixes = buildList {
            if (normalized.length >= 14) add(normalized.substring(0, 14))
            if (normalized.length >= 11) add(normalized.substring(0, 11))
            add(oui3)
        }

        for (prefix in candidatePrefixes) {
            ouiDatabase[prefix]?.let { vendor ->
                ouiCache[normalized] = vendor
                return vendor
            }
        }

        commonVendors[oui3]?.let { vendor ->
            ouiCache[normalized] = vendor
            return vendor
        }

        return null
    }

    /**
     * Add a custom vendor mapping (useful for local network devices).
     */
    fun addCustomVendor(macPrefix: String, vendorName: String) {
        val normalized = macPrefix.trim().replace("-", ":").uppercase()
        if (normalized.length < 8) return
        val oui = normalized.substring(0, 8)
        ouiDatabase[oui] = vendorName
        ouiCache[oui] = vendorName
        Log.d(TAG, "Added custom vendor mapping: $oui -> $vendorName")
    }

    /**
     * Clear the lookup cache and reset database state (mainly for tests).
     */
    fun clearCache() {
        ouiCache.clear()
        Log.d(TAG, "Vendor cache cleared")
    }

    internal fun resetForTesting() {
        ouiCache.clear()
        ouiDatabase.clear()
        isDatabaseLoaded.set(false)
    }
}
