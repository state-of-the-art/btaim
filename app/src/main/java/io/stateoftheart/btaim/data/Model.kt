package io.stateoftheart.btaim.data

import io.stateoftheart.btaim.hid.Keymaps
import io.stateoftheart.btaim.hid.Keys
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale
import java.util.UUID

fun newId(): String = UUID.randomUUID().toString().take(8)

@Serializable
enum class ControlType { BUTTON, TOUCHPAD }

/** Which gestures a touchpad control reacts to. Moving the pointer with one finger is always on. */
@Serializable
data class PadOptions(
    /** Tap = left click. */
    val tap: Boolean = true,
    /** Two-finger tap = right click. */
    val twoFingerTap: Boolean = true,
    /** Three-finger tap = middle click. */
    val threeFingerTap: Boolean = true,
    /** Two fingers dragged up/down turn the wheel. */
    val scrollV: Boolean = true,
    /** Two fingers dragged left/right scroll horizontally. */
    val scrollH: Boolean = true,
    /** Tap, then touch again and move = drag with the left button held. Needs [tap]. */
    val tapDrag: Boolean = true,
)

/** A key combination; [key] 0 means modifiers only (e.g. Alt+Shift). */
@Serializable
data class Combo(val mods: Int = 0, val key: Int = 0)

/**
 * The zone of a layout that is hidden while the on-screen keyboard is open: grid rows
 * [from] until [to] (exclusive), across the whole width. The other rows share the space left.
 */
@Serializable
data class Fold(val from: Int, val to: Int)

/**
 * An infrared code. For a known protocol ([proto] != "RAW") the frame is built from
 * [addr]/[cmd] at send time; for "RAW" it is [raw] (microseconds, mark first) at [freq] Hz.
 */
@Serializable
data class IrCode(
    val proto: String = "NEC",
    val addr: Int = 0,
    val cmd: Int = 0,
    val freq: Int = 38000,
    val raw: List<Int> = emptyList(),
)

/** What a button does. Serialized with a "type" discriminator. */
@Serializable
sealed class Action {
    /** Keyboard keys (HID usages) held while the button is down. [mods] is the HID modifier bitmask. */
    @Serializable @SerialName("key")
    data class Key(val mods: Int = 0, val keys: List<Int> = emptyList()) : Action()

    /** Consumer-control usage (media keys, volume, home/back...). */
    @Serializable @SerialName("media")
    data class Media(val usage: Int = 0xCD) : Action()

    /** Mouse button bitmask: 1 left, 2 right, 4 middle, 8 back, 16 forward. */
    @Serializable @SerialName("mouse")
    data class Mouse(val button: Int = 1) : Action()

    /** Types a string on the host. */
    @Serializable @SerialName("text")
    data class Text(val text: String = "", val enter: Boolean = false) : Action()

    /** Sends an infrared code through the phone's IR emitter. */
    @Serializable @SerialName("ir")
    data class Ir(val code: IrCode = IrCode(), val repeat: Boolean = false) : Action()

    /** Runs the steps one after another. */
    @Serializable @SerialName("macro")
    data class Macro(val steps: List<Step> = emptyList()) : Action()

    /**
     * Changes the keyboard layout of the host with the hotkeys set up for that host:
     * [target] is "toggle" (the next one) or the id of a layout, see [Keymaps].
     */
    @Serializable @SerialName("hostlayout")
    data class HostLayout(val target: String = "toggle") : Action() {
        /** The layout id meant; 0.2 wrote "latin" and "cyrillic" for the two layouts it knew. */
        val layoutId: String get() = when (target) { "latin" -> "us"; "cyrillic" -> "ru"; else -> target }
    }
}

@Serializable
data class Step(val action: Action, val delayMs: Int = 100)

/** A control placed on the layout grid: cell [x],[y], spanning [w] x [h] cells. */
@Serializable
data class Control(
    val id: String = newId(),
    val type: ControlType = ControlType.BUTTON,
    val x: Int = 0,
    val y: Int = 0,
    val w: Int = 1,
    val h: Int = 1,
    val label: String = "",
    /** ARGB, 0 = default colour for the control type. */
    val color: Int = 0,
    val action: Action? = null,
    /** Button latches: first tap presses, second tap releases (keys and mouse buttons only). */
    val toggle: Boolean = false,
    /** Gestures of a touchpad control. */
    val pad: PadOptions = PadOptions(),
) {
    fun overlaps(o: Control) = x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h
}

@Serializable
data class Layout(
    val id: String = newId(),
    val name: String = "Layout",
    val cols: Int = 6,
    val rows: Int = 12,
    val controls: List<Control> = emptyList(),
    val fold: Fold? = null,
) {
    /** The zone if it is usable: inside the grid, not empty, and leaving at least one row visible. */
    fun validFold(): Fold? = fold?.takeIf { it.from >= 0 && it.to <= rows && it.to > it.from && it.to - it.from < rows }

    /** What is left of the layout while the on-screen keyboard is open; see [Fold]. */
    fun folded(): Layout {
        val f = validFold() ?: return this
        // Row numbers after the zone's rows are taken out.
        fun row(y: Int) = when { y <= f.from -> y; y >= f.to -> y - (f.to - f.from); else -> f.from }
        // Controls reaching out of the zone keep the part that stays visible.
        val kept = controls.mapNotNull { c ->
            val top = row(c.y)
            val bottom = row(c.y + c.h)
            if (bottom <= top) null else c.copy(y = top, h = bottom - top)
        }
        return copy(rows = rows - (f.to - f.from), controls = kept, fold = null)
    }

    /** True if [c] is inside the grid and does not cover another control. */
    fun fits(c: Control): Boolean =
        c.w >= 1 && c.h >= 1 && c.x >= 0 && c.y >= 0 && c.x + c.w <= cols && c.y + c.h <= rows &&
            controls.none { it.id != c.id && it.overlaps(c) }

    /** First free spot for a [w] x [h] control, scanning rows top to bottom. */
    fun freeSpot(w: Int, h: Int): Pair<Int, Int>? {
        for (y in 0..rows - h) for (x in 0..cols - w) {
            if (fits(Control(id = "", x = x, y = y, w = w, h = h))) return x to y
        }
        return null
    }
}

const val SWITCH_OFF = "off"
const val SWITCH_TOGGLE = "toggle"
const val SWITCH_DIRECT = "direct"

/** One keyboard layout set up on a host ([id] as in [Keymaps]) and the hotkey that selects it there. */
@Serializable
data class HostKeymap(val id: String, val hotkey: Combo = Combo())

/**
 * A host this phone has been connected to, the keyboard layouts it has, and how the app changes
 * between them: not at all ([SWITCH_OFF]), with one hotkey that goes to the next layout
 * ([SWITCH_TOGGLE]), or with one hotkey per layout ([SWITCH_DIRECT]).
 */
@Serializable
data class KnownDevice(
    val address: String,
    val name: String,
    val lastUsed: Long = 0,
    val layoutSwitch: String = SWITCH_OFF,
    val toggle: Combo = Combo(Keys.ALT or Keys.SHIFT),
    /** In the order the host's own switching goes through them; the first is assumed on connect. */
    val keymaps: List<HostKeymap> = emptyList(),
    /**
     * Every state of the keyboard (a key down, the key up again) lasts at least this long, in ms.
     * For hosts that look at the keyboard now and then instead of following every report: they
     * miss a key that goes down and up between two looks. 0 sends keys as fast as they come.
     */
    val pressMs: Int = 0,
    /**
     * While this host is connected and the app is on screen, the keyboard repeats its state a few
     * times a second, so the host has no pause in which to slow the connection down.
     */
    val keepAwake: Boolean = false,
    // Written by 0.2, which knew two layouts. Read once, see [upgraded].
    val toLatin: Combo? = null,
    val toCyrillic: Combo? = null,
) {
    /** The layouts the app can type in on this host; never empty. */
    fun usableKeymaps(): List<HostKeymap> = keymaps.filter { Keymaps[it.id] != null }.ifEmpty { listOf(HostKeymap("us")) }

    /** This host with what 0.1 and 0.2 stored brought into today's form: they typed US and Russian. */
    fun upgraded(): KnownDevice = if (keymaps.isNotEmpty()) this else copy(
        keymaps = listOf(HostKeymap("us", toLatin ?: defaultHotkey(0)), HostKeymap("ru", toCyrillic ?: defaultHotkey(1))),
        toLatin = null, toCyrillic = null,
    )
}

/** The shortest key press a PlayStation 5 takes every key with, together with [KnownDevice.keepAwake]. Found by trying, December 2026. */
const val CONSOLE_PRESS_MS = 60

/** A host seen for the first time gets the key timing its kind is known to need, going by its name. */
fun KnownDevice.withKnownTiming(): KnownDevice =
    if (name.startsWith("PlayStation 5")) copy(pressMs = CONSOLE_PRESS_MS, keepAwake = true) else this

/** The hotkey suggested for the layout at [index] of a host: Alt+Shift+1, +2... as Windows offers them. */
fun defaultHotkey(index: Int): Combo = if (index in 0..8) Combo(Keys.ALT or Keys.SHIFT, 0x1E + index) else Combo()

/**
 * Layouts for a host seen for the first time: what the most recently used of the [known] hosts
 * has, since one person's computers tend to be set up alike; otherwise US plus the layouts of
 * the phone's languages ([locales]).
 */
fun firstKeymaps(known: List<KnownDevice>, locales: List<Locale>): List<HostKeymap> {
    known.maxByOrNull { it.lastUsed }?.keymaps?.takeIf { it.isNotEmpty() }?.let { return it }
    val ids = (listOf("us") + locales.mapNotNull { Keymaps.forLocale(it) }).distinct()
    return ids.mapIndexed { i, id -> HostKeymap(id, defaultHotkey(i)) }
}

@Serializable
data class Settings(
    val layoutId: String = "",
    val lastDevice: String = "",
    val autoConnect: Boolean = true,
    val pointerSpeed: Float = 1f,
    val scrollSpeed: Float = 1f,
    val invertScroll: Boolean = false,
    val haptics: Boolean = true,
    val keepScreenOn: Boolean = true,
    /** "system" follows the phone's dark-theme setting; "light" and "dark" override it. */
    val theme: String = THEME_SYSTEM,
    /** The typing field hides what is typed and asks the keyboard not to suggest or learn words. */
    val passwordMode: Boolean = false,
    /** The remote stays in front of the lock screen, usable without unlocking the phone. */
    val showWhenLocked: Boolean = false,
)

const val THEME_SYSTEM = "system"
const val THEME_LIGHT = "light"
const val THEME_DARK = "dark"

val MOUSE_BUTTONS = listOf("Left" to 1, "Right" to 2, "Middle" to 4, "Back" to 8, "Forward" to 16)

/** Short human-readable description, used as the button caption when no label is set. */
fun Action?.describe(): String = when (this) {
    null -> ""
    is Action.Key -> (Keys.modNames(mods) + keys.map { Keys.name(it) }).joinToString("+")
    is Action.Media -> Keys.mediaName(usage)
    is Action.Mouse -> (MOUSE_BUTTONS.firstOrNull { it.second == button }?.first ?: "Button $button") + " click"
    is Action.Text -> "“" + text.take(12) + (if (text.length > 12) "…" else "") + "”"
    is Action.Ir -> if (code.proto == "RAW") "IR raw" else "IR ${code.proto} %X:%X".format(code.addr, code.cmd)
    is Action.Macro -> "Macro (${steps.size})"
    is Action.HostLayout -> if (target == "toggle") "Language ⇄" else Keymaps[layoutId]?.name ?: layoutId
}

val Combo.isEmpty get() = mods == 0 && key == 0

fun Combo.describe(): String =
    (Keys.modNames(mods) + listOfNotNull(if (key != 0) Keys.name(key) else null)).joinToString("+").ifEmpty { "none" }

fun defaultLayouts(): List<Layout> {
    fun key(x: Int, y: Int, w: Int, label: String, usage: Int, mods: Int = 0) =
        Control(x = x, y = y, w = w, label = label, action = Action.Key(mods, listOf(usage)))
    fun media(x: Int, y: Int, w: Int, h: Int, label: String, usage: Int) =
        Control(x = x, y = y, w = w, h = h, label = label, action = Action.Media(usage))

    val main = Layout(
        name = "Mouse & keys", cols = 6, rows = 12,
        controls = listOf(
            Control(type = ControlType.TOUCHPAD, x = 0, y = 0, w = 6, h = 6),
            Control(x = 0, y = 6, w = 3, h = 2, label = "Left", action = Action.Mouse(1)),
            Control(x = 3, y = 6, w = 3, h = 2, label = "Right", action = Action.Mouse(2)),
            key(0, 8, 2, "Esc", 0x29),
            key(2, 8, 2, "Switch", 0x2B, Keys.ALT).copy(color = 0xFF8E24AA.toInt()),
            key(4, 8, 2, "Enter", 0x28),
            key(0, 9, 2, "←", 0x50), key(2, 9, 1, "↑", 0x52), key(3, 9, 1, "↓", 0x51), key(4, 9, 2, "→", 0x4F),
            media(0, 10, 2, 1, "Vol −", 0xEA), media(2, 10, 2, 1, "Play / Pause", 0xCD), media(4, 10, 2, 1, "Vol +", 0xE9),
            media(0, 11, 2, 1, "Prev", 0xB6), media(2, 11, 2, 1, "Mute", 0xE2), media(4, 11, 2, 1, "Next", 0xB5),
        ),
        // With the keyboard open only the touchpad and the mouse buttons stay.
        fold = Fold(from = 8, to = 12),
    )
    val media = Layout(
        name = "Media", cols = 3, rows = 6,
        controls = listOf(
            media(0, 0, 1, 2, "Prev", 0xB6), media(1, 0, 1, 2, "Play / Pause", 0xCD), media(2, 0, 1, 2, "Next", 0xB5),
            media(0, 2, 1, 2, "Vol −", 0xEA), media(1, 2, 1, 2, "Mute", 0xE2), media(2, 2, 1, 2, "Vol +", 0xE9),
            media(0, 4, 1, 1, "Rewind", 0xB4), media(1, 4, 1, 1, "Stop", 0xB7), media(2, 4, 1, 1, "Forward", 0xB3),
            media(0, 5, 1, 1, "Back", 0x224), media(1, 5, 1, 1, "Home", 0x223), media(2, 5, 1, 1, "Menu", 0x40),
        ),
    )
    return listOf(main, media)
}
