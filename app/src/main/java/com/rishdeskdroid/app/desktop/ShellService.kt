package com.rishdeskdroid.app.desktop

import android.os.IBinder
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import kotlin.system.exitProcess

/**
 * Runs in a separate process started by Shizuku with the shell (ADB) identity, which is allowed to
 * send input to another display and start apps on it. It does nothing else and keeps no data.
 */
class ShellService : IShellService.Stub() {

    private val inputManager: Any by lazy {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, "input") as IBinder
        Class.forName("android.hardware.input.IInputManager\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder)!!
    }

    override fun destroy() {
        exitProcess(0)
    }

    override fun injectMotion(event: MotionEvent, displayId: Int): Boolean = inject(event, displayId)

    override fun injectKey(event: KeyEvent, displayId: Int): Boolean = inject(event, displayId)

    private fun inject(event: InputEvent, displayId: Int): Boolean = try {
        event.javaClass.getMethod("setDisplayId", Int::class.javaPrimitiveType).invoke(event, displayId)
        inputManager.javaClass
            .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            .invoke(inputManager, event, 0) as Boolean // 0 = do not wait for the app
    } catch (e: Exception) {
        false
    }

    override fun startOnDisplay(component: String, displayId: Int, freeform: Boolean): Boolean {
        // 0x18000000 = NEW_TASK | MULTIPLE_TASK, so an app already open on the phone also opens here
        val command = mutableListOf("am", "start", "--display", displayId.toString(), "-f", "0x18000000")
        if (freeform) command += listOf("--windowingMode", "5")
        command += listOf("-n", component)
        return run(command)
    }

    override fun allowOverlay(packageName: String): Boolean =
        run(listOf("appops", "set", packageName, "SYSTEM_ALERT_WINDOW", "allow"))

    /** Arguments are passed as a list, never through a shell string. */
    private fun run(command: List<String>): Boolean = try {
        val process = ProcessBuilder(command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor() == 0 && !output.contains("Error")
    } catch (e: Exception) {
        false
    }
}
