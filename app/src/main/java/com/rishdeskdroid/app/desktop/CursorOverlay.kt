package com.rishdeskdroid.app.desktop

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/** The arrow drawn on the external display. It never takes focus or touches. */
class CursorOverlay(base: Context, display: Display, private val windowType: Int) {

    private val context: Context = base.createDisplayContext(display).let {
        if (Build.VERSION.SDK_INT >= 30) it.createWindowContext(windowType, null) else it
    }
    private val windows = context.getSystemService(WindowManager::class.java)
    private val view = ArrowView(context)
    private var added = false

    private val params = WindowManager.LayoutParams(
        view.sizePx,
        view.sizePx,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        // Android 12+ blocks input passing through a more opaque overlay window
        alpha = 0.8f
    }

    fun show(position: CursorPosition): Boolean {
        params.x = position.x.toInt()
        params.y = position.y.toInt()
        return try {
            if (added) windows.updateViewLayout(view, params) else windows.addView(view, params)
            added = true
            true
        } catch (e: Exception) {
            false // permission missing or the display has gone
        }
    }

    fun remove() {
        if (!added) return
        added = false
        try {
            windows.removeView(view)
        } catch (e: Exception) {
            // already gone with its display
        }
    }

    private class ArrowView(context: Context) : View(context) {
        private val unit = context.resources.displayMetrics.density
        val sizePx = (24 * unit).toInt()
        private val arrow = Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, 18 * unit)
            lineTo(5 * unit, 14 * unit)
            lineTo(8 * unit, 21 * unit)
            lineTo(12 * unit, 19 * unit)
            lineTo(9 * unit, 13 * unit)
            lineTo(15 * unit, 13 * unit)
            close()
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * unit
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawPath(arrow, fill)
            canvas.drawPath(arrow, edge)
        }
    }
}
