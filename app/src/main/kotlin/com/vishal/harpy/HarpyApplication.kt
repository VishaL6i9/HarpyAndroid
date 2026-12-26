package com.vishal.harpy

import android.app.Application
import android.os.Build
import com.vishal.harpy.core.utils.LogUtils
import com.vishal.harpy.core.utils.VendorLookup
import com.vishal.harpy.core.service.ServiceController
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class HarpyApplication : Application() {

    @Inject
    lateinit var serviceController: ServiceController

    override fun onCreate() {
        super.onCreate()
        if (isShizukuScannerProcess()) {
            // Avoid heavy app/service initialization inside Shizuku's UserService process (Android 16+ safety).
            return
        }
        VendorLookup.initialize(this)
        LogUtils.initialize(this)
        LogUtils.startLogcatCapture(this)
        LogUtils.clearLogBufferAtStart()
        
        // Auto-start notification service on app launch
        serviceController.startNotificationService()
    }

    private fun isShizukuScannerProcess(): Boolean {
        val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getProcessName()
        } else {
            runCatching {
                File("/proc/self/cmdline").readText().trim('\u0000', ' ', '\n')
            }.getOrNull()
        }
        return processName?.endsWith(":shizuku_scanner") == true
    }
}