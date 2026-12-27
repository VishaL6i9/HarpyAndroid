package com.vishal.harpy.core.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {

    @Test
    fun defaults_useAutoPrivilegeEngineAndArpSpoof() {
        val settings = AppSettings()
        assertEquals(PrivilegeEngine.AUTO, settings.privilegeEngine)
        assertEquals(BlockingMethod.ARP_SPOOF, settings.blockingMethod)
        assertEquals(10, settings.scanTimeoutSeconds)
        assertEquals("wlan0", settings.networkInterface)
    }

    @Test
    fun privilegeEngine_hasAllThreeModesWithDescriptions() {
        val entries = PrivilegeEngine.entries
        assertEquals(
            listOf(PrivilegeEngine.AUTO, PrivilegeEngine.ROOT_WRAPPER, PrivilegeEngine.SHIZUKU),
            entries
        )
        entries.forEach { engine ->
            assertTrue(engine.displayName.isNotBlank())
            assertTrue(engine.description.isNotBlank())
        }
    }
}
