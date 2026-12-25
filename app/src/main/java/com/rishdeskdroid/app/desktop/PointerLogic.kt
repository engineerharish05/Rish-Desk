package com.rishdeskdroid.app.desktop

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/** Pointer position on the external display, in that display's pixels. */
data class CursorPosition(val x: Float, val y: Float)

/** Moves the pointer by a finger delta. Faster swipes travel further; the result stays on screen. */
fun moveCursor(from: CursorPosition, dx: Float, dy: Float, width: Int, height: Int, speed: Float = 1.6f): CursorPosition {
    val gain = speed * (1f + min(hypot(dx, dy) / 40f, 1.5f))
    return CursorPosition(
        (from.x + dx * gain).coerceIn(0f, (width - 1).coerceAtLeast(0).toFloat()),
        (from.y + dy * gain).coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat()),
    )
}

sealed interface PadAction {
    data class Move(val dx: Float, val dy: Float) : PadAction
    data class Scroll(val dx: Float, val dy: Float) : PadAction
    data object Click : PadAction
    data object SecondaryClick : PadAction
    data object DragStart : PadAction
    data object DragEnd : PadAction
}

/**
 * Turns finger frames (finger count, average position, time) into trackpad actions:
 * one finger moves, tap clicks, two-finger tap is a secondary click, two fingers scroll,
 * and holding still before moving drags.
 */
class TrackpadGestures(
    private val slop: Float,
    private val tapMs: Long = 220,
    private val holdMs: Long = 450,
) {
    private var downAt = 0L
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var count = 0
    private var maxCount = 0
    private var travelled = 0f
    var dragging = false
        private set

    fun down(x: Float, y: Float, time: Long) {
        downAt = time
        startX = x
        startY = y
        lastX = x
        lastY = y
        count = 1
        maxCount = 1
        travelled = 0f
        dragging = false
    }

    /** A finger was added or lifted: the average position jumps, so restart deltas from here. */
    fun fingersChanged(fingers: Int, x: Float, y: Float) {
        count = fingers
        maxCount = maxOf(maxCount, fingers)
        lastX = x
        lastY = y
        startX = x
        startY = y
    }

    /** Call when the hold timer fires. Returns DragStart if one finger is still resting. */
    fun holdElapsed(time: Long): PadAction? {
        if (dragging || maxCount != 1 || count != 1 || travelled > slop || time - downAt < holdMs) return null
        dragging = true
        return PadAction.DragStart
    }

    fun move(x: Float, y: Float): PadAction? {
        val dx = x - lastX
        val dy = y - lastY
        lastX = x
        lastY = y
        travelled = maxOf(travelled, abs(x - startX) + abs(y - startY))
        if (travelled <= slop || (dx == 0f && dy == 0f)) return null
        return when {
            count >= 2 -> PadAction.Scroll(dx, dy)
            // After a two-finger gesture, a leftover finger must not fling the pointer
            maxCount > 1 -> null
            else -> PadAction.Move(dx, dy)
        }
    }

    fun up(time: Long): PadAction? {
        if (dragging) {
            dragging = false
            return PadAction.DragEnd
        }
        if (travelled > slop || time - downAt > tapMs) return null
        return when (maxCount) {
            1 -> PadAction.Click
            2 -> PadAction.SecondaryClick
            else -> null
        }
    }

    /** The system took the gesture away: release a drag, never click. */
    fun cancel(): PadAction? {
        if (!dragging) return null
        dragging = false
        return PadAction.DragEnd
    }
}
