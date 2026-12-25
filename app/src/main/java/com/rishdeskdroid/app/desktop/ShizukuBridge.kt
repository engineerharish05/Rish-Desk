package com.rishdeskdroid.app.desktop

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import rikka.shizuku.Shizuku

enum class ShizukuState { NOT_RUNNING, NEEDS_PERMISSION, CONNECTING, READY }

/** Connection to [ShellService]. Every call is safe when Shizuku is missing or has stopped. */
object ShizukuBridge {
    private const val REQUEST = 4107

    var state by mutableStateOf(ShizukuState.NOT_RUNNING)
        private set
    var service: IShellService? = null
        private set

    private var appContext: Context? = null
    private var args: Shizuku.UserServiceArgs? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (binder == null || !binder.pingBinder()) return
            val shell = IShellService.Stub.asInterface(binder)
            service = shell
            state = ShizukuState.READY
            // Lets the pointer be drawn without sending the user to another settings screen
            val pkg = appContext?.packageName
            if (pkg != null) {
                Thread {
                    try {
                        shell.allowOverlay(pkg)
                    } catch (e: Exception) {
                        // The pointer stays hidden; the trackpad screen offers the permission page
                    }
                    DesktopController.refreshPointer()
                }.start()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            refresh()
        }
    }

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
            service = null
            state = ShizukuState.NOT_RUNNING
        }
        Shizuku.addRequestPermissionResultListener { code, _ -> if (code == REQUEST) refresh() }
    }

    fun refresh() {
        update()
        Log.d("RishDesk", "Shizuku $state")
    }

    private fun update() {
        val context = appContext ?: return
        try {
            if (!Shizuku.pingBinder() || Shizuku.isPreV11()) {
                state = ShizukuState.NOT_RUNNING
                return
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                state = ShizukuState.NEEDS_PERMISSION
                return
            }
            if (service != null) {
                state = ShizukuState.READY
                return
            }
            state = ShizukuState.CONNECTING
            val wanted = args ?: Shizuku.UserServiceArgs(
                ComponentName(context.packageName, ShellService::class.java.name),
            )
                .daemon(false)
                .processNameSuffix("shell")
                .version(versionCode(context))
                .also { args = it }
            Shizuku.bindUserService(wanted, connection)
        } catch (e: Exception) {
            Log.w("RishDesk", "Shizuku unavailable", e)
            state = ShizukuState.NOT_RUNNING
        }
    }

    fun requestPermission() {
        try {
            if (Shizuku.pingBinder()) Shizuku.requestPermission(REQUEST)
        } catch (e: Exception) {
            refresh()
        }
    }

    @Suppress("DEPRECATION")
    private fun versionCode(context: Context): Int =
        context.packageManager.getPackageInfo(context.packageName, 0).versionCode
}
