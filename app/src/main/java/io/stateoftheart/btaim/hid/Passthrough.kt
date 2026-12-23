package io.stateoftheart.btaim.hid

import android.view.KeyEvent

/** Android key codes as HID keyboard usages. */
object AndroidKeys {
    private val usages: Map<Int, Int> = buildMap {
        for (i in 0 until 26) put(KeyEvent.KEYCODE_A + i, 0x04 + i)
        for (i in 1..9) put(KeyEvent.KEYCODE_0 + i, 0x1D + i)
        put(KeyEvent.KEYCODE_0, 0x27)
        for (i in 0 until 12) put(KeyEvent.KEYCODE_F1 + i, 0x3A + i)
        put(KeyEvent.KEYCODE_ENTER, Keys.ENTER); put(KeyEvent.KEYCODE_NUMPAD_ENTER, 0x58)
        put(KeyEvent.KEYCODE_ESCAPE, Keys.ESC); put(KeyEvent.KEYCODE_DEL, Keys.BACKSPACE); put(KeyEvent.KEYCODE_TAB, Keys.TAB)
        put(KeyEvent.KEYCODE_SPACE, 0x2C); put(KeyEvent.KEYCODE_MINUS, 0x2D); put(KeyEvent.KEYCODE_EQUALS, 0x2E)
        put(KeyEvent.KEYCODE_LEFT_BRACKET, 0x2F); put(KeyEvent.KEYCODE_RIGHT_BRACKET, 0x30); put(KeyEvent.KEYCODE_BACKSLASH, 0x31)
        put(KeyEvent.KEYCODE_SEMICOLON, 0x33); put(KeyEvent.KEYCODE_APOSTROPHE, 0x34); put(KeyEvent.KEYCODE_GRAVE, 0x35)
        put(KeyEvent.KEYCODE_COMMA, 0x36); put(KeyEvent.KEYCODE_PERIOD, 0x37); put(KeyEvent.KEYCODE_SLASH, 0x38)
        put(KeyEvent.KEYCODE_SYSRQ, 0x46); put(KeyEvent.KEYCODE_SCROLL_LOCK, 0x47); put(KeyEvent.KEYCODE_BREAK, 0x48)
        put(KeyEvent.KEYCODE_INSERT, 0x49); put(KeyEvent.KEYCODE_MOVE_HOME, 0x4A); put(KeyEvent.KEYCODE_PAGE_UP, 0x4B)
        put(KeyEvent.KEYCODE_FORWARD_DEL, 0x4C); put(KeyEvent.KEYCODE_MOVE_END, 0x4D); put(KeyEvent.KEYCODE_PAGE_DOWN, 0x4E)
        put(KeyEvent.KEYCODE_DPAD_RIGHT, 0x4F); put(KeyEvent.KEYCODE_DPAD_LEFT, 0x50)
        put(KeyEvent.KEYCODE_DPAD_DOWN, 0x51); put(KeyEvent.KEYCODE_DPAD_UP, 0x52)
        put(KeyEvent.KEYCODE_NUM_LOCK, 0x53); put(KeyEvent.KEYCODE_MENU, 0x65)
    }

    /** The HID usage for the Android key [code]; 0 for keys that are not sent to a host. */
    fun usage(code: Int): Int = usages[code] ?: 0

    /**
     * The HID modifier bit of a Ctrl, Alt or Win key; 0 for any other key. Shift is not in here
     * on purpose: it reaches the host through the state of the keys pressed with it.
     */
    fun modifier(code: Int): Int = when (code) {
        KeyEvent.KEYCODE_CTRL_LEFT -> Keys.CTRL
        KeyEvent.KEYCODE_CTRL_RIGHT -> Keys.CTRL shl 4
        KeyEvent.KEYCODE_ALT_LEFT -> Keys.ALT
        KeyEvent.KEYCODE_ALT_RIGHT -> Keys.ALTGR
        KeyEvent.KEYCODE_META_LEFT -> Keys.GUI
        KeyEvent.KEYCODE_META_RIGHT -> Keys.GUI shl 4
        else -> 0
    }

    /** HID modifiers for the modifier state of a key event. */
    fun mods(meta: Int): Int {
        var m = 0
        if (meta and KeyEvent.META_CTRL_ON != 0) m = m or Keys.CTRL
        if (meta and KeyEvent.META_SHIFT_ON != 0) m = m or Keys.SHIFT
        if (meta and KeyEvent.META_META_ON != 0) m = m or Keys.GUI
        if (meta and KeyEvent.META_ALT_ON != 0) {
            // Right Alt alone is AltGr; anything else counts as plain Alt.
            val rightOnly = meta and KeyEvent.META_ALT_RIGHT_ON != 0 && meta and KeyEvent.META_ALT_LEFT_ON == 0
            m = m or if (rightOnly) Keys.ALTGR else Keys.ALT
        }
        return m
    }
}

/**
 * Decides what to do with the key events an on-screen (or attached) keyboard sends besides
 * text: arrows, Esc, Tab, F-keys, Ctrl/Alt/Win combinations. Those go to the host as the same
 * keys; anything that types a character is left to the text field, which sends it as text.
 *
 * Plain logic over [Out], so it can be tested without a device.
 */
class Passthrough(private val out: Out) {
    interface Out {
        fun hold(id: String, mods: Int, keys: List<Int>)
        fun release(id: String)
    }

    enum class Result {
        /** Not ours: let the text field have the event. */
        TEXT,
        /** A Ctrl, Alt or Win key changed state; nothing for the text field to do. */
        MODIFIER,
        /** The key went to the host. What the text field shows no longer mirrors the host. */
        SENT,
    }

    /** Ctrl/Alt/Win keys that are down on the phone's keyboard, and those of them the host knows about. */
    private var held = 0
    private var heldSent = 0
    private val down = HashSet<Int>()

    /**
     * A key went down. [printable]: on its own it would type a character. [fieldEmpty]: the
     * local text field has nothing left to delete.
     */
    fun down(code: Int, meta: Int, printable: Boolean, fieldEmpty: Boolean): Result {
        val bit = AndroidKeys.modifier(code)
        if (bit != 0) {
            // Not sent yet: on-screen keyboards with sticky modifiers tap Ctrl or Alt before the
            // key, and a lone tap would open the host's menu bar or Start menu.
            held = held or bit
            return Result.MODIFIER
        }
        val usage = AndroidKeys.usage(code)
        if (usage == 0) return Result.TEXT
        val mods = AndroidKeys.mods(meta)
        val command = (mods or held) and COMMAND != 0
        if (!command) {
            if (printable) return Result.TEXT
            // Backspace first eats the local echo, which sends a Backspace of its own.
            if (code == KeyEvent.KEYCODE_DEL && !fieldEmpty) return Result.TEXT
        }
        if (held != heldSent) {
            out.hold(MODS, held, emptyList())
            heldSent = held
        }
        // A key that is already down repeats on the host by itself.
        if (down.add(code)) out.hold(ID + code, mods, listOf(usage))
        return Result.SENT
    }

    fun up(code: Int): Result {
        val bit = AndroidKeys.modifier(code)
        if (bit != 0) {
            held = held and bit.inv()
            if (heldSent and bit != 0) {
                heldSent = heldSent and bit.inv()
                if (heldSent == 0) out.release(MODS) else out.hold(MODS, heldSent, emptyList())
            }
            return Result.MODIFIER
        }
        if (down.remove(code)) {
            out.release(ID + code)
            return Result.SENT
        }
        return Result.TEXT
    }

    /** Lets go of everything, e.g. when the keyboard closes with a key still down. */
    fun reset() {
        for (code in down) out.release(ID + code)
        down.clear()
        if (heldSent != 0) out.release(MODS)
        held = 0
        heldSent = 0
    }

    companion object {
        /** Prefix of the hold ids used with [Out]. */
        const val ID = "ime-"
        private const val MODS = ID + "mods"

        /** Modifiers that turn a letter key into a command: Ctrl, left Alt, Win (either side). AltGr types characters. */
        private const val COMMAND = Keys.CTRL or Keys.ALT or Keys.GUI or (Keys.CTRL shl 4) or (Keys.GUI shl 4)
    }
}
