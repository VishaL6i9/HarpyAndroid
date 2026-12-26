package com.vishal.harpy.core.utils

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

class VendorLookupTest {

    @After
    fun tearDown() {
        VendorLookup.resetForTesting()
    }

    @Test
    fun parseOuiLine_handlesCompactAndIeeeFormats() {
        val compact = VendorLookup.parseOuiLine("28-6F-B9\tNokia Shanghai Bell Co., Ltd.")
        assertEquals("28:6F:B9" to "Nokia Shanghai Bell Co., Ltd.", compact)

        val ieee = VendorLookup.parseOuiLine("08-EA-44   (hex)\t\tExtreme Networks Headquarters")
        assertEquals("08:EA:44" to "Extreme Networks Headquarters", ieee)

        assertNull(VendorLookup.parseOuiLine("08EA44     (base 16)\t\tExtreme Networks Headquarters"))
        assertNull(VendorLookup.parseOuiLine("OUI/MA-L Organization"))
    }

    @Test
    fun getVendor_prefersMostSpecificPrefixAndCaches() {
        val sample = """
            B8-27-EB	Raspberry Pi Foundation
            70-B3-D5-00	MA-M Sample Corp
            70-B3-D5-00-11	MA-S Specific Lab
        """.trimIndent()

        val loaded = VendorLookup.loadFromStream(ByteArrayInputStream(sample.toByteArray()))
        assertEquals(3, loaded)

        assertEquals("Raspberry Pi Foundation", VendorLookup.getVendor("b8:27:eb:12:34:56"))
        assertEquals("MA-M Sample Corp", VendorLookup.getVendor("70:b3:d5:00:aa:bb"))
        assertEquals("MA-S Specific Lab", VendorLookup.getVendor("70:b3:d5:00:11:22"))
        assertNull(VendorLookup.getVendor("02:00:00:00:00:00"))
    }
}
