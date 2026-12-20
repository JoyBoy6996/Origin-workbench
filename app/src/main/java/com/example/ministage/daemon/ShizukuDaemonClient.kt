package com.example.ministage.daemon

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import com.example.ministage.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import rikka.shizuku.Shizuku

enum class ShizukuStatus {
    NOT_RUNNING,
    NEEDS_PERMISSION,
    CONNECTING,
    READY
}

/**
 * Manages Shizuku permission and UserService binding to [DisplayDaemonService].
 */
class ShizukuDaemonClient(private val packageName: String) {

    private val _status = MutableStateFlow(ShizukuStatus.NOT_RUNNING)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    @Volatile
    var daemon: IDisplayDaemon? = null
        private set

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(packageName, DisplayDaemonService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("display_daemon")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service != null && service.pingBinder()) {
                val stub = IDisplayDaemon.Stub.asInterface(service)
                daemon = stub
                val uid = runCatching { stub.uid }.getOrDefault(-1)
                Log.i(TAG, "DisplayDaemonService connected (uid=$uid)")
                _status.value = ShizukuStatus.READY
            } else {
                daemon = null
                _status.value = ShizukuStatus.NOT_RUNNING
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "DisplayDaemonService disconnected")
            daemon = null
            refresh()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { refresh() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        daemon = null
        _status.value = ShizukuStatus.NOT_RUNNING
    }
    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            bindDaemon()
        } else {
            _status.value = ShizukuStatus.NEEDS_PERMISSION
        }
    }

    fun start() {
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refresh()
    }

    fun stop() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
        daemon = null
    }

    fun requestPermission() {
        if (!Shizuku.pingBinder()) {
            _status.value = ShizukuStatus.NOT_RUNNING
            return
        }
        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            bindDaemon()
        } else {
            Shizuku.requestPermission(REQ_CODE_SHIZUKU)
        }
    }

    fun refresh() {
        if (!Shizuku.pingBinder()) {
            _status.value = ShizukuStatus.NOT_RUNNING
            return
        }
        if (Shizuku.isPreV11()) {
            _status.value = ShizukuStatus.NOT_RUNNING
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            _status.value = ShizukuStatus.NEEDS_PERMISSION
            return
        }
        if (daemon == null) {
            bindDaemon()
        } else {
            _status.value = ShizukuStatus.READY
        }
    }

    private fun bindDaemon() {
        _status.value = ShizukuStatus.CONNECTING
        runCatching {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        }.onFailure {
            Log.e(TAG, "bindUserService failed", it)
            _status.value = ShizukuStatus.NOT_RUNNING
        }
    }

    companion object {
        private const val TAG = "ShizukuDaemonClient"
        private const val REQ_CODE_SHIZUKU = 4101
    }
}
