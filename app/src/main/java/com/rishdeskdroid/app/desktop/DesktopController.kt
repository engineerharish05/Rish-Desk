package com.rishdeskdroid.app.desktop

import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Display
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.rishdeskdroid.app.data.AppInfo
import com.rishdeskdroid.app.data.RecentStore

enum class PointerMode { SHIZUKU, ACCESSIBILITY, NONE }

/** The external display session: which display, where the pointer is, and how input reaches it. */
object DesktopController {
    private const val GESTURE_DELAY_MS = 80L
    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    var display by mutableStateOf<Display?>(null)
        private set
    private var width = 1
    private var height = 1
    private var cursor = CursorPosition(0f, 0f)
    private var overlay: CursorOverlay? = null
    private var overlayKey: Pair<Int, Int>? = null

    private var dragFrom: CursorPosition? = null
    private var dragDownTime = 0L
    private var scrollX = 0f
    private var scrollY = 0f

    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        ShizukuBridge.init(app)
        val manager = app.getSystemService(DisplayManager::class.java)
        manager.registerDisplayListener(object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = refreshDisplay()
            override fun onDisplayRemoved(displayId: Int) = refreshDisplay()
            override fun onDisplayChanged(displayId: Int) {
                if (displayId == display?.displayId) refreshDisplay()
            }
        }, main)
        refreshDisplay()
    }

    /** The first public non-phone display: Miracast, wired output, or Android's simulated display. */
    fun refreshDisplay() {
        val app = appContext ?: return
        val found = app.getSystemService(DisplayManager::class.java).displays.firstOrNull {
            it.displayId != Display.DEFAULT_DISPLAY && it.isValid && it.flags and Display.FLAG_PRIVATE == 0
        }
        if (found != null) {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            found.getRealMetrics(metrics)
            val changed = found.displayId != display?.displayId ||
                metrics.widthPixels != width || metrics.heightPixels != height
            width = metrics.widthPixels
            height = metrics.heightPixels
            if (changed) cursor = CursorPosition(width / 2f, height / 2f)
        }
        display = found
        refreshPointer()
    }

    val mode: PointerMode
        get() = when {
            Build.VERSION.SDK_INT < 29 -> PointerMode.NONE
            ShizukuBridge.service != null -> PointerMode.SHIZUKU
            DesktopAccessibilityService.instance != null && Build.VERSION.SDK_INT >= 30 -> PointerMode.ACCESSIBILITY
            else -> PointerMode.NONE
        }

    /** Creates, moves or removes the pointer to match the current display and input mode. */
    fun refreshPointer() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { refreshPointer() }
            return
        }
        val app = appContext ?: return
        val target = display
        val active = mode
        if (target == null || active == PointerMode.NONE) {
            overlay?.remove()
            overlay = null
            overlayKey = null
            return
        }
        val accessibility = DesktopAccessibilityService.instance
        val type: Int
        val context: Context
        if (accessibility != null) {
            type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            context = accessibility
        } else {
            if (!Settings.canDrawOverlays(app)) return
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            context = app
        }
        val key = target.displayId to type
        if (overlayKey != key) {
            overlay?.remove()
            overlay = try {
                CursorOverlay(context, target, type)
            } catch (e: Exception) {
                null
            }
            overlayKey = if (overlay != null) key else null
        }
        overlay?.show(cursor)
    }

    /** Removes the pointer when the trackpad is closed; opening it again brings it back. */
    fun hidePointer() {
        overlay?.remove()
        overlay = null
        overlayKey = null
    }

    fun perform(action: PadAction) {
        val id = display?.displayId ?: return
        when (action) {
            is PadAction.Move -> {
                cursor = moveCursor(cursor, action.dx, action.dy, width, height)
                overlay?.show(cursor)
                if (dragFrom != null) touch(id, MotionEvent.ACTION_MOVE, dragDownTime) else hover(id)
            }
            PadAction.Click -> press(id, 40)
            // A long press opens context menus in far more apps than a mouse right button does
            PadAction.SecondaryClick -> press(id, 650)
            PadAction.DragStart -> {
                dragFrom = cursor
                dragDownTime = SystemClock.uptimeMillis()
                touch(id, MotionEvent.ACTION_DOWN, dragDownTime)
            }
            PadAction.DragEnd -> {
                val from = dragFrom ?: return
                dragFrom = null
                if (mode == PointerMode.ACCESSIBILITY) {
                    gestureAfterLift(id, from, cursor, 500)
                } else {
                    touch(id, MotionEvent.ACTION_UP, dragDownTime)
                }
            }
            is PadAction.Scroll -> scroll(id, action.dx, action.dy)
        }
    }

    /** All fingers have left the trackpad. */
    fun release() {
        val id = display?.displayId
        if (id != null && mode == PointerMode.ACCESSIBILITY && kotlin.math.abs(scrollX) + kotlin.math.abs(scrollY) >= 24f) {
            val to = CursorPosition(
                (cursor.x + scrollX * 2).coerceIn(0f, width - 1f),
                (cursor.y + scrollY * 2).coerceIn(0f, height - 1f),
            )
            gestureAfterLift(id, cursor, to, 180)
        }
        scrollX = 0f
        scrollY = 0f
    }

    /**
     * Android cancels an accessibility gesture if a real touch event arrives after it starts, so wait
     * until the lift that triggered it has been fully delivered.
     */
    private fun gestureAfterLift(id: Int, from: CursorPosition, to: CursorPosition, durationMs: Long) {
        main.postDelayed(
            { DesktopAccessibilityService.instance?.gesture(id, from, to, durationMs) },
            GESTURE_DELAY_MS,
        )
    }

    private fun press(id: Int, durationMs: Long) {
        when (mode) {
            PointerMode.SHIZUKU -> {
                val down = SystemClock.uptimeMillis()
                val at = cursor
                touch(id, MotionEvent.ACTION_DOWN, down, at)
                main.postDelayed({ touch(id, MotionEvent.ACTION_UP, down, at) }, durationMs)
            }
            PointerMode.ACCESSIBILITY ->
                gestureAfterLift(id, cursor, cursor, durationMs)
            PointerMode.NONE -> Unit
        }
    }

    private fun touch(id: Int, action: Int, downTime: Long, at: CursorPosition = cursor) {
        // Accessibility mode cannot stream a touch, so drags are sent as one swipe when released
        if (mode != PointerMode.SHIZUKU) return
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        send(event, id)
    }

    private fun hover(id: Int) {
        if (mode != PointerMode.SHIZUKU) return
        send(mouseEvent(MotionEvent.ACTION_HOVER_MOVE, 0f, 0f), id)
    }

    private fun scroll(id: Int, dx: Float, dy: Float) {
        scrollX += dx
        scrollY += dy
        when (mode) {
            PointerMode.SHIZUKU -> {
                if (kotlin.math.abs(scrollX) + kotlin.math.abs(scrollY) < 24f) return
                send(mouseEvent(MotionEvent.ACTION_SCROLL, -scrollX / 80f, scrollY / 80f), id)
            }
            // Sent as one swipe by release(), because a finger still on the phone cancels gestures
            PointerMode.ACCESSIBILITY -> return
            PointerMode.NONE -> Unit
        }
        scrollX = 0f
        scrollY = 0f
    }

    private fun mouseEvent(action: Int, horizontal: Float, vertical: Float): MotionEvent {
        val now = SystemClock.uptimeMillis()
        val properties = MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val coords = MotionEvent.PointerCoords().apply {
            x = cursor.x
            y = cursor.y
            setAxisValue(MotionEvent.AXIS_HSCROLL, horizontal)
            setAxisValue(MotionEvent.AXIS_VSCROLL, vertical)
        }
        return MotionEvent.obtain(
            now, now, action, 1, arrayOf(properties), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
    }

    private fun send(event: MotionEvent, id: Int) {
        try {
            ShizukuBridge.service?.injectMotion(event, id)
        } catch (e: Exception) {
            ShizukuBridge.refresh()
        } finally {
            event.recycle()
        }
    }

    /** Forwards a key to the external display. Returns false when that is not possible. */
    fun sendKey(event: KeyEvent): Boolean {
        val id = display?.displayId ?: return false
        val shell = ShizukuBridge.service ?: return false
        return try {
            shell.injectKey(KeyEvent(event), id)
        } catch (e: Exception) {
            false
        }
    }

    fun tapKey(keyCode: Int): Boolean {
        val now = SystemClock.uptimeMillis()
        val down = sendKey(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        val up = sendKey(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        return down && up
    }

    /** Types on-screen keyboard text. Returns false for characters Android has no keys for. */
    fun typeText(text: String): Boolean {
        val events = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray())
            ?: return false
        return events.map { sendKey(it) }.all { it }
    }

    fun back() {
        if (!tapKey(KeyEvent.KEYCODE_BACK)) {
            DesktopAccessibilityService.instance
                ?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        }
    }

    /** Opens the RishDesk desktop on the external display. */
    fun showDesktop(context: Context): Boolean {
        val target = display ?: return false
        val intent = Intent(context, DesktopActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(target.displayId)
        return try {
            context.startActivity(intent, options.toBundle())
            true
        } catch (e: Exception) {
            startWithShell(ComponentName(context, DesktopActivity::class.java), target.displayId, false)
        }
    }

    /**
     * Opens an app on the external display. This deliberately does not use the launcher's landscape
     * lock, which would rotate the phone instead of the TV.
     */
    fun launch(context: Context, app: AppInfo, freeform: Boolean): Boolean {
        val target = display ?: return false
        var started = startWithShell(app.component, target.displayId, freeform)
        if (!started) {
            val intent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(app.component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
            started = try {
                context.startActivity(
                    intent,
                    ActivityOptions.makeBasic().setLaunchDisplayId(target.displayId).toBundle(),
                )
                true
            } catch (e: Exception) {
                false
            }
        }
        if (started) {
            RecentStore.record(context, app.packageName)
        } else {
            Toast.makeText(context, "This phone did not allow ${app.label} on that screen", Toast.LENGTH_LONG).show()
        }
        return started
    }

    private fun startWithShell(component: ComponentName, displayId: Int, freeform: Boolean): Boolean = try {
        ShizukuBridge.service?.startOnDisplay(component.flattenToString(), displayId, freeform) == true
    } catch (e: Exception) {
        false
    }
}

/** Opens Android's wireless display screen; phones name and place it differently. */
fun openCastSettings(context: Context) {
    val actions = listOf(
        "android.settings.CAST_SETTINGS",
        "android.settings.WIFI_DISPLAY_SETTINGS",
        Settings.ACTION_DISPLAY_SETTINGS,
    )
    for (action in actions) {
        try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        } catch (e: Exception) {
            // try the next one
        }
    }
    Toast.makeText(context, "Open Screen casting from your quick settings", Toast.LENGTH_LONG).show()
}

fun openTrackpad(context: Context) {
    context.startActivity(Intent(context, TrackpadActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Puts the desktop on the external display and the trackpad on the phone. */
fun startDesktopMode(context: Context) {
    if (!DesktopController.showDesktop(context)) {
        Toast.makeText(context, "This phone did not allow a desktop on that screen", Toast.LENGTH_LONG).show()
        return
    }
    openTrackpad(context)
}

fun openAccessibilitySettings(context: Context) {
    try {
        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Toast.makeText(context, "Can't open accessibility settings", Toast.LENGTH_SHORT).show()
    }
}
