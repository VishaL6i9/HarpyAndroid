package com.vishal.harpy.core.utils

/**
 * Selects which privilege engine Harpy uses for network discovery and shell lookups.
 */
enum class PrivilegeEngine(val displayName: String, val description: String) {
    AUTO(
        displayName = "Auto (Root → Shizuku)",
        description = "Uses root wrapper when available; falls back to Shizuku only when unrooted."
    ),
    ROOT_WRAPPER(
        displayName = "Root Wrapper (su)",
        description = "Uses direct su and native helper binary only. Disables Shizuku fallback."
    ),
    SHIZUKU(
        displayName = "Shizuku (Discovery Only)",
        description = "Uses Shizuku UserService for scanning and lookups even on rooted devices."
    )
}

/**
 * Data class representing the application's general settings.
 */
data class AppSettings(
    val scanTimeoutSeconds: Int = 10,
    val networkInterface: String = "wlan0",
    val isDebugMode: Boolean = false,
    val isVerboseLogging: Boolean = false,
    val customDnsServer: String = "8.8.8.8",
    val fallbackDnsServer: String = "8.8.4.4",
    val dhcpLeaseTimeSeconds: Int = 3600,
    val enableWhitelist: Boolean = false,
    val blockingMethod: BlockingMethod = BlockingMethod.ARP_SPOOF,
    val trafficControlRateKbps: Int = 0,  // 0 = block, >0 = rate limit in kbit/s
    val privilegeEngine: PrivilegeEngine = PrivilegeEngine.AUTO
)
