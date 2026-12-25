package com.rishdeskdroid.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerLogicTest {
    private fun pad() = TrackpadGestures(slop = 10f)

    @Test
    fun cursorStaysInsideTheDisplay() {
        assertEquals(CursorPosition(0f, 0f), moveCursor(CursorPosition(5f, 5f), -500f, -500f, 1280, 720))
        assertEquals(CursorPosition(1279f, 719f), moveCursor(CursorPosition(5f, 5f), 5000f, 5000f, 1280, 720))
    }

    @Test
    fun fasterSwipeTravelsFurtherPerPixel() {
        val origin = CursorPosition(0f, 0f)
        val slow = moveCursor(origin, 4f, 0f, 9999, 9999).x / 4f
        val fast = moveCursor(origin, 40f, 0f, 9999, 9999).x / 40f
        assertTrue(fast > slow)
    }

    @Test
    fun shortTapClicks() {
        val pad = pad()
        pad.down(100f, 100f, 0)
        assertNull(pad.move(102f, 101f))
        assertEquals(PadAction.Click, pad.up(100))
    }

    @Test
    fun twoFingerTapIsSecondaryClick() {
        val pad = pad()
        pad.down(100f, 100f, 0)
        pad.fingersChanged(2, 130f, 100f)
        pad.fingersChanged(1, 100f, 100f)
        assertEquals(PadAction.SecondaryClick, pad.up(150))
    }

    @Test
    fun twoFingersScrollAndLeftoverFingerDoesNotMove() {
        val pad = pad()
        pad.down(100f, 100f, 0)
        pad.fingersChanged(2, 100f, 100f)
        assertEquals(PadAction.Scroll(0f, 30f), pad.move(100f, 130f))
        pad.fingersChanged(1, 140f, 130f)
        assertNull(pad.move(170f, 130f))
        assertNull(pad.up(500))
    }

    @Test
    fun holdThenMoveDrags() {
        val pad = pad()
        pad.down(100f, 100f, 0)
        assertEquals(PadAction.DragStart, pad.holdElapsed(450))
        assertEquals(PadAction.Move(30f, 0f), pad.move(130f, 100f))
        assertEquals(PadAction.DragEnd, pad.up(900))
    }

    @Test
    fun movingFingerNeverStartsADrag() {
        val pad = pad()
        pad.down(100f, 100f, 0)
        pad.move(200f, 100f)
        assertNull(pad.holdElapsed(450))
        assertNull(pad.up(460))
    }

    @Test
    fun cancelReleasesDragWithoutClicking() {
        val pad = pad()
        pad.down(100f, 100f, 0)
        assertNull(pad.cancel())
        pad.holdElapsed(450)
        assertEquals(PadAction.DragEnd, pad.cancel())
    }
}
