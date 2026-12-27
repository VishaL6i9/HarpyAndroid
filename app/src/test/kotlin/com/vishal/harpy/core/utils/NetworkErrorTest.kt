package com.vishal.harpy.core.utils

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkErrorTest {

    @Test
    fun networkResult_onSuccessAndOnErrorDispatchCorrectly() = runBlocking {
        var successValue: String? = null
        var errorCalled = false

        NetworkResult.success("ok")
            .onSuccess { successValue = it }
            .onError { errorCalled = true }

        assertEquals("ok", successValue)
        assertFalse(errorCalled)

        var capturedError: NetworkError? = null
        NetworkResult.error<String>(NetworkError.InvalidIpAddressError("999.0.0.1"))
            .onSuccess { errorCalled = true }
            .onError { capturedError = it }

        assertFalse(errorCalled)
        assertTrue(capturedError is NetworkError.InvalidIpAddressError)
        assertEquals("Invalid IP address: 999.0.0.1", capturedError?.message)
    }

    @Test
    fun detailedReport_includesCauseWhenPresent() {
        val cause = IllegalStateException("boom")
        val error = NetworkError.BlockDeviceError(cause)
        val report = error.getDetailedReport()
        assertTrue(report.contains("Error: Error blocking device"))
        assertTrue(report.contains("Cause: IllegalStateException"))
        assertTrue(report.contains("Message: boom"))
    }
}
