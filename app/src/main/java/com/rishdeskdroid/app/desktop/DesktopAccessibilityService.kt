package com.rishdeskdroid.app.desktop

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.view.accessibility.AccessibilityEvent

/**
 * The basic trackpad mode, for people without Shizuku: taps and swipes on the external display at
 * the pointer position. It does not read window content or react to events.
 */
class DesktopAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        DesktopController.refreshPointer()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        DesktopController.refreshPointer()
        super.onDestroy()
    }

    /** A tap, long press or swipe on [displayId]. Needs Android 11. */
    fun gesture(displayId: Int, from: CursorPosition, to: CursorPosition, durationMs: Long): Boolean {
        if (Build.VERSION.SDK_INT < 30) return false
        val path = Path().apply {
            moveTo(from.x, from.y)
            if (from != to) lineTo(to.x, to.y)
        }
        return try {
            val description = GestureDescription.Builder()
                .setDisplayId(displayId)
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
                .build()
            dispatchGesture(description, null, null)
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        var instance: DesktopAccessibilityService? = null
            private set
    }
}
