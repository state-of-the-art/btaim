package io.stateoftheart.btaim

import io.stateoftheart.btaim.data.PadOptions
import io.stateoftheart.btaim.ui.PadGestures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GesturesTest {
    private class Rec : PadGestures.Out {
        val log = ArrayList<String>()
        var dx = 0; var dy = 0; var wheel = 0; var pan = 0
        override fun move(dx: Int, dy: Int) { this.dx += dx; this.dy += dy }
        override fun scroll(wheel: Int, pan: Int) { this.wheel += wheel; this.pan += pan }
        override fun click(button: Int) { log += "click$button" }
        override fun press(button: Int) { log += "press$button" }
        override fun release() { log += "release" }
        val still get() = dx == 0 && dy == 0 && wheel == 0 && pan == 0
    }

    // density 3: the dead zone is 18 px, a wheel step is 42 px of finger travel.
    private val rec = Rec()
    private val pad = PadGestures(rec, 3f)
    private var now = 1000L

    private fun down(id: Long, x: Float, y: Float) = pad.down(id, x, y, now)
    private fun up(id: Long) = pad.up(id, now)
    private fun pause(ms: Long) { now += ms }

    /** Moves the given fingers by ([dx], [dy]) in [steps] steps, 10 ms apart. */
    private fun drag(pos: MutableMap<Long, Pair<Float, Float>>, dx: Float, dy: Float, steps: Int = 10) {
        repeat(steps) {
            pause(10)
            for (id in pos.keys.toList()) {
                val p = pos.getValue(id)
                val q = p.first + dx / steps to p.second + dy / steps
                pos[id] = q
                pad.move(id, q.first, q.second, now)
            }
        }
    }

    private fun fingers(vararg at: Pair<Float, Float>): MutableMap<Long, Pair<Float, Float>> {
        val pos = LinkedHashMap<Long, Pair<Float, Float>>()
        at.forEachIndexed { i, p -> pos[i.toLong()] = p; down(i.toLong(), p.first, p.second); pause(8) }
        return pos
    }

    private fun tap(count: Int = 1, hold: Long = 60) {
        val pos = fingers(*Array(count) { 100f + 150f * it to 300f })
        pause(hold)
        for (id in pos.keys) { up(id); pause(5) }
    }

    private fun expire() {
        val d = pad.deadline ?: return
        now = maxOf(now, d)
        pad.timeout(now)
    }

    @Test fun tapClicksLeftAndLetsGoShortlyAfter() {
        tap()
        assertEquals(listOf("press1"), rec.log)
        assertNotNull(pad.deadline)
        pad.timeout(now)                       // too early: still held
        assertEquals(listOf("press1"), rec.log)
        expire()
        assertEquals(listOf("press1", "release"), rec.log)
        assertNull(pad.deadline)
        assertTrue(rec.still)
    }

    @Test fun tapWithoutDragOptionIsAPlainClick() {
        pad.options = PadOptions(tapDrag = false)
        tap()
        assertEquals(listOf("click1"), rec.log)
        assertNull(pad.deadline)
    }

    @Test fun tapWobbleDoesNotMoveThePointer() {
        val pos = fingers(100f to 300f)
        drag(pos, 9f, -8f, steps = 3)          // inside the dead zone
        up(0)
        expire()
        assertEquals(listOf("press1", "release"), rec.log)
        assertTrue(rec.still)
    }

    @Test fun twoAndThreeFingerTaps() {
        tap(2); expire()
        tap(3); expire()
        assertEquals(listOf("click2", "click4"), rec.log)
        tap(4); expire()
        assertEquals(listOf("click2", "click4"), rec.log)
        assertTrue(rec.still)
    }

    @Test fun fingersOfATapMayLandAndLiftApart() {
        down(0, 100f, 300f); pause(70); down(1, 260f, 310f); pause(60)
        up(0); pause(80); up(1)
        assertEquals(listOf("click2"), rec.log)
    }

    @Test fun switchedOffTapsDoNothing() {
        pad.options = PadOptions(tap = false, twoFingerTap = false, threeFingerTap = false)
        tap(); expire(); tap(2); tap(3)
        assertTrue(rec.log.isEmpty())
        pad.options = PadOptions(twoFingerTap = false)
        tap(2); tap(3)
        assertEquals(listOf("click4"), rec.log)
    }

    @Test fun restingFingerIsNotATap() {
        tap(hold = 400)
        tap(2, hold = 500)
        assertTrue(rec.log.isEmpty())
    }

    @Test fun oneFingerMovesThePointer() {
        val pos = fingers(100f to 300f)
        drag(pos, 120f, -60f)
        up(0)
        assertTrue(rec.log.isEmpty())
        assertTrue("dx=${rec.dx}", rec.dx in 100..400)
        assertTrue("dy=${rec.dy}", rec.dy in -200..-50)
        assertEquals(0, rec.wheel); assertEquals(0, rec.pan)
    }

    @Test fun pointerSpeedScalesMovement() {
        fun travel(speed: Float): Int {
            val r = Rec()
            val p = PadGestures(r, 3f).apply { pointerSpeed = speed }
            p.down(0, 0f, 0f, 0)
            for (i in 1..20) p.move(0, i * 10f, 0f, i * 10L)
            return r.dx
        }
        val slow = travel(0.5f); val normal = travel(1f); val fast = travel(2f)
        assertTrue("$slow $normal $fast", slow * 2 in normal - 2..normal + 2 && normal * 2 in fast - 2..fast + 2)
    }

    @Test fun afterAPauseSmallMovesCountAtOnce() {
        val pos = fingers(100f to 300f)
        pause(400)
        drag(pos, 12f, 0f, steps = 4)          // less than the dead zone, but the finger had rested
        assertTrue("dx=${rec.dx}", rec.dx > 0)
    }

    @Test fun twoFingersScrollVertically() {
        val pos = fingers(100f to 300f, 260f to 300f)
        drag(pos, 6f, 210f)
        for (id in pos.keys) up(id)
        assertTrue("wheel=${rec.wheel}", rec.wheel in 3..5)   // fingers down: content follows, wheel up
        assertEquals(0, rec.pan)
        assertEquals(0, rec.dx); assertEquals(0, rec.dy)
        assertTrue(rec.log.isEmpty())
    }

    @Test fun twoFingersScrollSideways() {
        val pos = fingers(100f to 300f, 260f to 300f)
        drag(pos, -210f, 10f)
        assertTrue("pan=${rec.pan}", rec.pan in 3..5)          // fingers left: content follows, view goes right
        assertEquals(0, rec.wheel)
        assertEquals(0, rec.dx)
    }

    @Test fun scrollAxisIsKeptForTheWholeTouch() {
        val pos = fingers(100f to 300f, 260f to 300f)
        drag(pos, 0f, 100f)
        val before = rec.wheel
        drag(pos, 300f, 0f)                     // wandering sideways does not start a horizontal scroll
        assertEquals(before, rec.wheel)
        assertEquals(0, rec.pan)
    }

    @Test fun invertedScroll() {
        pad.invertScroll = true
        val pos = fingers(100f to 300f, 260f to 300f)
        drag(pos, 0f, 210f)
        assertTrue("wheel=${rec.wheel}", rec.wheel in -5..-3)
    }

    @Test fun onlyTheAllowedAxisScrolls() {
        pad.options = PadOptions(scrollV = false)
        val pos = fingers(100f to 300f, 260f to 300f)
        drag(pos, 0f, 300f)
        assertTrue(rec.still)                   // vertical is off: nothing, and no pointer movement either
        drag(pos, 210f, 0f)
        assertTrue("pan=${rec.pan}", rec.pan < 0)
        for (id in pos.keys) up(id)

        val r = Rec()
        val p = PadGestures(r, 3f).apply { options = PadOptions(scrollH = false) }
        p.down(0, 100f, 300f, 0); p.down(1, 260f, 300f, 5)
        for (i in 1..20) { p.move(0, 100f + i * 20f, 300f + i * 4f, 10L * i); p.move(1, 260f + i * 20f, 300f + i * 4f, 10L * i) }
        assertEquals(0, r.pan)                  // mostly sideways, but only vertical is on
        assertTrue("wheel=${r.wheel}", r.wheel in 1..2)
    }

    @Test fun withScrollingOffTwoFingersMoveThePointer() {
        pad.options = PadOptions(scrollV = false, scrollH = false)
        val pos = fingers(100f to 300f, 260f to 300f)
        drag(pos, 120f, 0f)
        assertTrue("dx=${rec.dx}", rec.dx > 50)
        assertEquals(0, rec.wheel); assertEquals(0, rec.pan)
    }

    @Test fun liftingOneFingerAfterAScrollDoesNotJerkThePointer() {
        val pos = fingers(100f to 300f, 260f to 300f)
        drag(pos, 0f, 200f)
        up(1); pos.remove(1)
        drag(pos, 5f, 12f, steps = 2)           // the other finger is on its way up
        up(0)
        assertEquals(0, rec.dx); assertEquals(0, rec.dy)
        assertTrue(rec.log.isEmpty())
    }

    @Test fun theRemainingFingerCanCarryOnAsPointer() {
        val pos = fingers(100f to 300f, 260f to 300f)
        drag(pos, 0f, 200f)
        up(1); pos.remove(1)
        drag(pos, 150f, 0f)
        assertTrue("dx=${rec.dx}", rec.dx > 80)
    }

    @Test fun tapThenDragHoldsTheButton() {
        tap()
        pause(90)
        val pos = fingers(100f to 300f)
        assertNull(pad.deadline)                // the release is called off
        drag(pos, 200f, 100f)
        assertEquals(listOf("press1"), rec.log)
        assertTrue(rec.dx > 100 && rec.dy > 40)
        up(0)
        assertEquals(listOf("press1", "release"), rec.log)
        assertNull(pad.deadline)
    }

    @Test fun doubleTapIsTwoClicks() {
        tap(); pause(80); tap()
        assertEquals(listOf("press1", "release", "press1"), rec.log)
        expire()
        assertEquals(listOf("press1", "release", "press1", "release"), rec.log)
    }

    @Test fun tooLateForADragIsANewTap() {
        tap(); expire(); pause(300)
        val pos = fingers(100f to 300f)
        drag(pos, 200f, 0f)
        up(0)
        assertEquals(listOf("press1", "release"), rec.log)   // just the first tap; the second touch only moved
    }

    @Test fun tapFollowedByTwoFingerTap() {
        tap(); pause(60); tap(2)
        assertEquals(listOf("press1", "release", "click2"), rec.log)
        assertNull(pad.deadline)
    }

    @Test fun cancelLetsGoOfTheButton() {
        tap()
        pad.cancel()
        assertEquals(listOf("press1", "release"), rec.log)
        tap(); pause(50); fingers(100f to 300f)
        pad.cancel()
        assertEquals(listOf("press1", "release", "press1", "release"), rec.log)
        assertNull(pad.deadline)
    }
}
