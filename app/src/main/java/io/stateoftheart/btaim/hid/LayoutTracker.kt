package io.stateoftheart.btaim.hid

import io.stateoftheart.btaim.data.Combo
import io.stateoftheart.btaim.data.KnownDevice
import io.stateoftheart.btaim.data.SWITCH_DIRECT
import io.stateoftheart.btaim.data.SWITCH_TOGGLE
import io.stateoftheart.btaim.data.isEmpty

/**
 * A keyboard sends key positions; which letter appears is decided by the layout active on the
 * host. This keeps track of which of the host's layouts is believed to be active and says, for
 * each character, which hotkeys to press there first and then which keys, so that text in any
 * of the host's layouts comes out right.
 *
 * Plain logic: the caller sends the hotkeys and the key strokes.
 */
class LayoutTracker {
    /** Index into [KnownDevice.usableKeymaps] of the layout the host is believed to be in. */
    var current = 0
        private set

    /** Separate-hotkey mode: the belief was set by a hotkey sent a moment ago. */
    private var sure = false
    private var last = 0L

    /** What to send for one character: [hotkeys] to change the layout, then the [strokes] (see [Typed]). */
    class Plan(val hotkeys: List<Combo>, val strokes: IntArray)

    fun reset() {
        current = 0
        sure = false
    }

    /** The user says which layout the host is really in. */
    fun assume(index: Int) {
        current = index.coerceAtLeast(0)
        sure = false
    }

    /**
     * Call for each code point [cp] typed at time [now] (ms). Returns null if none of the host's
     * layouts has a key for it. [host] is the connected host, null if it is not a remembered one.
     */
    fun plan(cp: Int, host: KnownDevice?, now: Long): Plan? {
        val layouts = (host ?: UNKNOWN).usableKeymaps()
        val maps = layouts.map { Keymaps[it.id]!! }
        if (current >= maps.size) current = 0
        val here = maps[current].type(cp)
        // Stay in the current layout if it can type the character on an ordinary key; otherwise
        // the first layout that can, and only then a doubtful key (see Typed.weak).
        val target = when {
            here != null && !here.weak -> current
            else -> maps.indexOfFirst { it.type(cp)?.weak == false }.takeIf { it >= 0 }
                ?: if (here != null) current else maps.indexOfFirst { it.type(cp) != null }.takeIf { it >= 0 } ?: return null
        }
        val typed = maps[target].type(cp)!!
        val idle = now - last > IDLE_MS
        last = now
        val hotkeys: List<Combo> = when (host?.layoutSwitch) {
            SWITCH_TOGGLE -> {
                val presses = (target - current).mod(maps.size)
                current = target
                if (host.toggle.isEmpty) emptyList() else List(presses) { host.toggle }
            }
            SWITCH_DIRECT -> {
                // After a pause someone may have changed the layout on the host. A hotkey that
                // names its layout is harmless to repeat, so it is sent again to be certain,
                // but only before a character that the layouts do not all type the same way.
                if (idle) sure = false
                val same = maps.all { it.type(cp)?.strokes?.contentEquals(typed.strokes) == true }
                if (target == current && (sure || same)) emptyList()
                else {
                    current = target
                    val combo = layouts[target].hotkey
                    sure = !combo.isEmpty
                    if (combo.isEmpty) emptyList() else listOf(combo)
                }
            }
            else -> {
                // No switching: the user changes the layout on the host and the app follows the
                // letters. A lone symbol borrowed from another layout does not move the belief.
                if (Character.isLetter(cp)) current = target
                emptyList()
            }
        }
        return Plan(hotkeys, typed.strokes)
    }

    /**
     * A "switch layout" button was pressed; [target] is "toggle" (next layout) or a layout id.
     * Returns the hotkeys to press (maybe none), or null if the host has no such layout.
     */
    fun button(target: String, host: KnownDevice, now: Long): List<Combo>? {
        val layouts = host.usableKeymaps()
        if (current >= layouts.size) current = 0
        val next = target == "toggle"
        val to = if (next) (current + 1) % layouts.size else layouts.indexOfFirst { it.id == target }
        if (to < 0) return null
        val direct = host.layoutSwitch == SWITCH_DIRECT
        val combos = when {
            direct -> listOf(layouts[to].hotkey)
            // "Next" presses the hotkey even if the app knows a single layout: the host may have more.
            next -> listOf(host.toggle)
            // With only a hotkey for "next", going to a named layout takes as many presses as it is away.
            else -> List((to - current).mod(layouts.size)) { host.toggle }
        }.filter { !it.isEmpty }
        current = to
        sure = direct && combos.isNotEmpty()
        last = now
        return combos
    }

    companion object {
        /** A gap in typing after which the layout of the host is no longer taken for granted. */
        const val IDLE_MS = 2000L

        private val UNKNOWN = KnownDevice("", "")
    }
}
