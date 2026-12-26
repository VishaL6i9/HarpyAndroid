package com.vishal.harpy.core.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import com.vishal.harpy.BuildConfig
import com.vishal.harpy.shizuku.IShizukuScannerService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import javax.inject.Inject
import javax.inject.Singleton

enum class ShizukuState {
    /** Shizuku server is not running or binder is unavailable. */
    UNAVAILABLE,

    /** Shizuku server is running, waiting for user to grant permission to Harpy. */
    PERMISSION_REQUIRED,

    /** Shizuku is running and authorized for network discovery. */
    READY,

    /** Unexpected error (e.g., OEM UserService bind failure). */
    ERROR
}

@Singleton
class ShizukuManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "ShizukuManager"
        private const val REQUEST_CODE_SHIZUKU = 9401
        private const val BIND_TIMEOUT_MS = 8000L
        private const val USER_SERVICE_SUFFIX = "shizuku_scanner"
    }

    private val _state = MutableStateFlow(ShizukuState.UNAVAILABLE)
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val bindMutex = Mutex()
    private var scannerService: IShizukuScannerService? = null
    private var pendingBind: CompletableDeferred<IShizukuScannerService?>? = null
    private var isBound = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        Log.d(TAG, "Shizuku binder received")
        refreshState()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        Log.d(TAG, "Shizuku binder dead")
        scannerService = null
        isBound = false
        pendingBind?.complete(null)
        pendingBind = null
        _state.value = ShizukuState.UNAVAILABLE
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE_SHIZUKU) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                Log.d(TAG, "Shizuku permission granted")
                _lastError.value = null
                _state.value = ShizukuState.READY
            } else {
                Log.w(TAG, "Shizuku permission denied")
                _state.value = ShizukuState.PERMISSION_REQUIRED
            }
        }
    }

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(context.packageName, ShizukuScannerService::class.java.name))
            .daemon(false)
            .processNameSuffix(USER_SERVICE_SUFFIX)
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val iface = IShizukuScannerService.Stub.asInterface(service)
            scannerService = iface
            isBound = true
            _lastError.value = null
            Log.d(TAG, "ShizukuScannerService connected")
            pendingBind?.complete(iface)
            pendingBind = null
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.d(TAG, "ShizukuScannerService disconnected")
            scannerService = null
            isBound = false
            pendingBind?.complete(null)
            pendingBind = null
        }
    }

    init {
        registerListeners()
        refreshState()
    }

    private fun registerListeners() {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }.onFailure { e ->
            Log.w(TAG, "Failed to register Shizuku listeners: ${e.message}")
        }
    }

    fun refreshState(): ShizukuState {
        return try {
            val pingOk = Shizuku.pingBinder()
            if (!pingOk) {
                _state.value = ShizukuState.UNAVAILABLE
                return _state.value
            }
            if (Shizuku.isPreV11()) {
                _lastError.value = "Shizuku v11+ is required."
                _state.value = ShizukuState.ERROR
                return _state.value
            }
            val granted = Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            _state.value = if (granted) ShizukuState.READY else ShizukuState.PERMISSION_REQUIRED
            _state.value
        } catch (e: Throwable) {
            Log.d(TAG, "Shizuku unavailable: ${e.message}")
            _state.value = ShizukuState.UNAVAILABLE
            _state.value
        }
    }

    fun isReady(): Boolean = refreshState() == ShizukuState.READY

    fun requestPermission() {
        try {
            if (!Shizuku.pingBinder()) {
                _lastError.value = "Shizuku is not running. Start Shizuku (v13.6.0+ recommended for Android 16/17) and try again."
                _state.value = ShizukuState.UNAVAILABLE
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                _state.value = ShizukuState.READY
                return
            }
            if (Shizuku.shouldShowRequestPermissionRationale()) {
                _lastError.value = "Shizuku permission was denied. Enable Harpy inside the Shizuku app."
            }
            Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to request Shizuku permission: ${e.message}", e)
            _lastError.value = e.message ?: "Failed to request Shizuku permission"
            _state.value = ShizukuState.ERROR
        }
    }

    /**
     * Binds to ShizukuScannerService (with timeout to handle OEM Android 16 UserService hangs)
     * and returns the AIDL proxy, or null on failure.
     */
    suspend fun getScannerService(): IShizukuScannerService? = bindMutex.withLock {
        val current = scannerService
        if (current != null && current.asBinder().isBinderAlive) {
            return@withLock current
        }

        if (!isReady()) {
            return@withLock null
        }

        val deferred = CompletableDeferred<IShizukuScannerService?>()
        pendingBind = deferred

        try {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        } catch (e: Throwable) {
            Log.e(TAG, "bindUserService failed: ${e.message}", e)
            pendingBind = null
            _lastError.value = "Shizuku service failed to bind: ${e.message}"
            _state.value = ShizukuState.ERROR
            return@withLock null
        }

        val bound = withTimeoutOrNull(BIND_TIMEOUT_MS) {
            deferred.await()
        }

        if (bound == null) {
            pendingBind = null
            Log.e(TAG, "Timed out waiting for ShizukuScannerService to bind")
            _lastError.value = "Timed out binding Shizuku service. On Android 16/17, ensure Shizuku v13.6.0+ from GitHub is running."
        }
        return@withLock bound
    }

    fun unbind() {
        runCatching {
            if (isBound) {
                Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
                isBound = false
            }
            scannerService = null
        }
    }
}
