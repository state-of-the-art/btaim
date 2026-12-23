package io.stateoftheart.btaim.ui

import io.stateoftheart.btaim.data.PadOptions
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

/**
 * Turns finger positions on a touchpad control into mouse actions.
 *
 *  - one finger moves the pointer;
 *  - a tap clicks: one finger = left, two = right, three = middle;
 *  - two fingers scroll, vertically or horizontally (the axis is chosen once per touch);
 *  - tap, then touch again and move = drag with the left button held.
 *
 * Each of these except pointer movement can be switched off with [options].
 * Plain logic without Android types, so unit tests can drive it. Positions are pixels, times are
 * milliseconds on any one clock.
 */
class PadGestures(private val out: Out, private val density: Float) {
    interface Out {
        fun move(dx: Int, dy: Int)

        /** [wheel] > 0 turns the wheel away from the user (scroll up), [pan] > 0 scrolls right. */
        fun scroll(wheel: Int, pan: Int)

        /** Press and release [button]. */
        fun click(button: Int)

        /** Hold [button] until [release]. */
        fun press(button: Int)
        fun release()
    }

    var options = PadOptions()
    var pointerSpeed = 1f
    var scrollSpeed = 1f
    var invertScroll = false

    /** When set, [timeout] must be called at this time unless another event arrives first. */
    var deadline: Long? = null
        private set

    private class Finger(var x: Float, var y: Float, var t: Long) {
        /** Centre of the dead zone this finger has to leave before its movement counts. */
        var x0 = x
        var y0 = y
        var free = false

        /** Resting longer than a tap lasts also ends the dead zone (only for the first phase of a touch). */
        var patient = true
    }

    private val fingers = LinkedHashMap<Long, Finger>()
    private val slop = SLOP_DP * density
    private val wheelStep = WHEEL_DP * density

    // One touch = from the first finger down until the last finger up.
    private var start = 0L
    private var maxFingers = 0
    private var moved = false
    private var remX = 0f
    private var remY = 0f

    // Scrolling: axis lock and what is left over after whole wheel steps.
    private var axis = 0
    private var pendX = 0f
    private var pendY = 0f
    private var remWheel = 0f
    private var remPan = 0f

    /** A tap has just pressed the left button; it is released at [deadline] unless a drag follows. */
    private var tapped = false

    /** This touch began right after a tap, with the button still held: a drag or a double tap. */
    private var follow = false

    fun has(id: Long) = fingers.containsKey(id)

    fun down(id: Long, x: Float, y: Float, now: Long) {
        if (fingers.isEmpty()) {
            start = now; maxFingers = 0; moved = false
            remX = 0f; remY = 0f
            follow = tapped
            if (tapped) { tapped = false; deadline = null }
        }
        fingers[id] = Finger(x, y, now)
        maxFingers = maxOf(maxFingers, fingers.size)
        if (fingers.size == 2) { axis = 0; pendX = 0f; pendY = 0f; remWheel = 0f; remPan = 0f }
        // More fingers right after a tap: not a drag after all, let go of the button.
        if (follow && fingers.size > 1 && !moved) { follow = false; out.release() }
    }

    fun move(id: Long, x: Float, y: Float, now: Long) {
        val f = fingers[id] ?: return
        val dx = x - f.x
        val dy = y - f.y
        val dt = (now - f.t).coerceAtLeast(1)
        f.x = x; f.y = y; f.t = now
        if (dx == 0f && dy == 0f) return
        if (!f.free) {
            // Inside the dead zone nothing moves, so a tap never nudges the pointer. A finger that
            // has rested longer than a tap takes is positioning precisely and gets no dead zone.
            val rested = f.patient && now - start > tapTime()
            if (!rested && hypot(x - f.x0, y - f.y0) <= slop) return
            f.free = true
            moved = true
        }
        when (fingers.size) {
            1 -> pointer(dx, dy, dt)
            // Each finger contributes half, so two fingers moving together count once.
            2 -> if (options.scrollV || options.scrollH) scroll(dx / 2, dy / 2) else pointer(dx / 2, dy / 2, dt)
        }
    }

    fun up(id: Long, now: Long) {
        fingers.remove(id) ?: return
        if (fingers.isNotEmpty()) {
            // Fingers never lift at the same instant: the ones still down get a new dead zone,
            // or the end of every scroll would drag the pointer along.
            for (f in fingers.values) { f.free = false; f.patient = false; f.x0 = f.x; f.y0 = f.y }
            return
        }
        val tap = !moved && now - start <= tapTime()
        when {
            follow -> {
                follow = false
                out.release()
                if (tap) pressForTap(now) // second tap of a double tap
            }
            tap -> when (maxFingers) {
                1 -> if (options.tap) { if (options.tapDrag) pressForTap(now) else out.click(LEFT) }
                2 -> if (options.twoFingerTap) out.click(RIGHT)
                3 -> if (options.threeFingerTap) out.click(MIDDLE)
            }
        }
    }

    /** Call when [deadline] has passed. */
    fun timeout(now: Long) {
        val d = deadline ?: return
        if (now < d) return
        deadline = null
        if (tapped) { tapped = false; out.release() }
    }

    /** The control is going away or lost its touches: let go of everything. */
    fun cancel() {
        fingers.clear()
        deadline = null
        if (tapped || follow) out.release()
        tapped = false
        follow = false
    }

    private fun tapTime() = if (maxFingers > 1) MULTI_TAP_MS else TAP_MS

    /**
     * The button goes down at once and comes back up a moment later, unless the finger returns
     * first: then it stays down and the movement that follows is a drag.
     */
    private fun pressForTap(now: Long) {
        out.press(LEFT)
        tapped = true
        deadline = now + DRAG_MS
    }

    private fun pointer(dx: Float, dy: Float, dt: Long) {
        // Faster strokes travel further, slow ones stay precise.
        val speed = hypot(dx, dy) / density / dt // dp per ms
        val k = pointerSpeed * COUNTS_PER_DP / density * (1f + min(speed / 1.5f, 1.5f))
        remX += dx * k
        remY += dy * k
        val ix = remX.toInt()
        val iy = remY.toInt()
        if (ix != 0 || iy != 0) { out.move(ix, iy); remX -= ix; remY -= iy }
    }

    private fun scroll(dx: Float, dy: Float) {
        if (axis != 0) return scrollBy(dx, dy)
        pendX += dx
        pendY += dy
        axis = when {
            !options.scrollH -> VERTICAL
            !options.scrollV -> HORIZONTAL
            // Both allowed: wait until the direction is clear, then stay on that axis.
            hypot(pendX, pendY) < slop -> return
            abs(pendY) >= abs(pendX) -> VERTICAL
            else -> HORIZONTAL
        }
        scrollBy(pendX, pendY)
    }

    private fun scrollBy(dx: Float, dy: Float) {
        // Content follows the fingers, like on a phone; invertScroll makes it a classic wheel.
        val k = (if (invertScroll) -1f else 1f) * scrollSpeed / wheelStep
        if (axis == VERTICAL) remWheel += dy * k else remPan -= dx * k
        val w = remWheel.toInt()
        val p = remPan.toInt()
        if (w != 0 || p != 0) { out.scroll(w, p); remWheel -= w; remPan -= p }
    }

    companion object {
        const val LEFT = 1
        const val RIGHT = 2
        const val MIDDLE = 4

        /** A touch shorter than this that stays in place is a tap. */
        const val TAP_MS = 200L

        /** Several fingers take longer to land and lift. */
        const val MULTI_TAP_MS = 300L

        /** How long after a tap a new touch still continues it (drag, double tap). */
        const val DRAG_MS = 200L

        /** Radius of the dead zone around the point where a finger landed. */
        const val SLOP_DP = 6f

        /** Finger travel per wheel step at scroll speed 1. */
        const val WHEEL_DP = 14f

        /** Pointer counts per dp of finger travel at pointer speed 1, before acceleration. */
        const val COUNTS_PER_DP = 3f

        private const val VERTICAL = 1
        private const val HORIZONTAL = 2
    }
}
