package com.vishal.harpy.core.shizuku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuScannerServiceTest {

    @Test
    fun sanitizePrefix_acceptsValidIpv4PrefixAndRejectsBadInput() {
        assertEquals("192.168.1", ShizukuScannerService.sanitizePrefix("192.168.1"))
        assertEquals("10.0.2", ShizukuScannerService.sanitizePrefix("10.0.2.0"))
        assertEquals("172.16.0", ShizukuScannerService.sanitizePrefix(" 172.16.0 "))
        assertNull(ShizukuScannerService.sanitizePrefix("192.168.999"))
        assertNull(ShizukuScannerService.sanitizePrefix("192.168.1; rm -rf /"))
        assertNull(ShizukuScannerService.sanitizePrefix(""))
        assertNull(ShizukuScannerService.sanitizePrefix(null))
    }

    @Test
    fun sanitizeInterface_allowsStandardNamesAndBlocksInjection() {
        assertEquals("wlan0", ShizukuScannerService.sanitizeInterface("wlan0"))
        assertEquals("ap_br-0.1", ShizukuScannerService.sanitizeInterface(" ap_br-0.1 "))
        assertNull(ShizukuScannerService.sanitizeInterface("wlan0; id"))
        assertNull(ShizukuScannerService.sanitizeInterface("wlan0 && whoami"))
        assertNull(ShizukuScannerService.sanitizeInterface("   "))
        assertNull(ShizukuScannerService.sanitizeInterface(null))
    }

    @Test
    fun isValidIpv4_and_isValidMac_validateProperly() {
        assertTrue(ShizukuScannerService.isValidIpv4("192.168.1.254"))
        assertTrue(ShizukuScannerService.isValidIpv4("0.0.0.0"))
        assertFalse(ShizukuScannerService.isValidIpv4("256.1.1.1"))
        assertFalse(ShizukuScannerService.isValidIpv4("192.168.1"))
        assertFalse(ShizukuScannerService.isValidIpv4("not.an.ip.addr"))

        assertTrue(ShizukuScannerService.isValidMac("b4:8c:9d:8c:ef:09"))
        assertTrue(ShizukuScannerService.isValidMac("AA:BB:CC:DD:EE:FF"))
        assertFalse(ShizukuScannerService.isValidMac("00:00:00:00:00:00"))
        assertFalse(ShizukuScannerService.isValidMac("ff:ff:ff:ff:ff:ff"))
        assertFalse(ShizukuScannerService.isValidMac("invalid"))
    }

    @Test
    fun parseNeighborTable_extractsValidEntriesAndSkipsIncompleteOrOtherSubnets() {
        val sample = """
            192.168.1.1 dev wlan0 lladdr 64:FB:92:B5:A9:B2 REACHABLE
            192.168.1.10 dev wlan0 FAILED
            192.168.1.20 dev wlan0 lladdr 00:00:00:00:00:00 STALE
            10.0.2.2 dev wlan0 lladdr 52:55:0a:00:02:02 REACHABLE
            192.168.1.44 dev wlan0 lladdr 00:d4:9e:ae:38:eb DELAY
        """.trimIndent()

        val result = linkedMapOf<String, String>()
        ShizukuScannerService.parseNeighborTable(sample, "192.168.1", result)

        assertEquals(
            mapOf(
                "192.168.1.1" to "64:fb:92:b5:a9:b2",
                "192.168.1.44" to "00:d4:9e:ae:38:eb"
            ),
            result
        )
    }

    @Test
    fun parseProcNetArp_extractsEntriesWithoutOverwritingExisting() {
        val sample = """
            IP address       HW type     Flags       HW address            Mask     Device
            192.168.1.1      0x1         0x2         aa:bb:cc:dd:ee:01     *        wlan0
            192.168.1.50     0x1         0x2         12:34:56:78:9a:bc     *        wlan0
            192.168.1.60     0x1         0x0         00:00:00:00:00:00     *        wlan0
        """.trimIndent()

        val result = mutableMapOf("192.168.1.1" to "64:fb:92:b5:a9:b2")
        ShizukuScannerService.parseProcNetArp(sample, "192.168.1", result)

        assertEquals("64:fb:92:b5:a9:b2", result["192.168.1.1"])
        assertEquals("12:34:56:78:9a:bc", result["192.168.1.50"])
        assertNull(result["192.168.1.60"])
    }

    @Test
    fun parseInterfaceMac_parsesSysfsAndIpLinkOutput() {
        assertEquals("b4:8c:9d:8c:ef:09", ShizukuScannerService.parseInterfaceMac("B4:8C:9D:8C:EF:09\n"))
        val ipLink = "    link/ether 42:cf:d4:e8:f6:4f brd ff:ff:ff:ff:ff:ff"
        assertEquals("42:cf:d4:e8:f6:4f", ShizukuScannerService.parseInterfaceMac(ipLink))
        assertEquals("", ShizukuScannerService.parseInterfaceMac("00:00:00:00:00:00"))
        assertEquals("", ShizukuScannerService.parseInterfaceMac("no mac here"))
    }
}
