package io.stateoftheart.btaim.hid

/** HID usage tables used by the app: report descriptor, named keys, consumer usages. Characters are in [Keymaps]. */
object Keys {
    const val ID_KEYBOARD = 1
    const val ID_MOUSE = 2
    const val ID_CONSUMER = 3

    const val CTRL = 0x01
    const val SHIFT = 0x02
    const val ALT = 0x04
    const val GUI = 0x08

    /** Right Alt: the key that reaches the third and fourth character of a key in many layouts. */
    const val ALTGR = 0x40

    const val ENTER = 0x28
    const val ESC = 0x29
    const val BACKSPACE = 0x2A
    const val TAB = 0x2B

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    /**
     * Composite report descriptor.
     *  1: keyboard  [modifiers, reserved, 6 keys] + LED output report
     *  2: mouse     [5 buttons, dx, dy, wheel, horizontal pan]
     *  3: consumer  [16-bit usage]
     */
    val DESCRIPTOR: ByteArray = bytes(
        0x05, 0x01, 0x09, 0x06, 0xA1, 0x01, 0x85, ID_KEYBOARD,
        0x05, 0x07, 0x19, 0xE0, 0x29, 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, 0x95, 0x08, 0x81, 0x02,
        0x95, 0x01, 0x75, 0x08, 0x81, 0x01,
        0x95, 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05, 0x91, 0x02,
        0x95, 0x01, 0x75, 0x03, 0x91, 0x01,
        0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x26, 0xFF, 0x00, 0x05, 0x07, 0x19, 0x00, 0x2A, 0xFF, 0x00, 0x81, 0x00,
        0xC0,

        0x05, 0x01, 0x09, 0x02, 0xA1, 0x01, 0x85, ID_MOUSE, 0x09, 0x01, 0xA1, 0x00,
        0x05, 0x09, 0x19, 0x01, 0x29, 0x05, 0x15, 0x00, 0x25, 0x01, 0x95, 0x05, 0x75, 0x01, 0x81, 0x02,
        0x95, 0x01, 0x75, 0x03, 0x81, 0x01,
        0x05, 0x01, 0x09, 0x30, 0x09, 0x31, 0x09, 0x38, 0x15, 0x81, 0x25, 0x7F, 0x75, 0x08, 0x95, 0x03, 0x81, 0x06,
        0x05, 0x0C, 0x0A, 0x38, 0x02, 0x95, 0x01, 0x81, 0x06,
        0xC0, 0xC0,

        0x05, 0x0C, 0x09, 0x01, 0xA1, 0x01, 0x85, ID_CONSUMER,
        0x15, 0x00, 0x26, 0xFF, 0x03, 0x19, 0x00, 0x2A, 0xFF, 0x03, 0x75, 0x10, 0x95, 0x01, 0x81, 0x00,
        0xC0,
    )

    val MODIFIERS = listOf("Ctrl" to CTRL, "Shift" to SHIFT, "Alt" to ALT, "Win/Cmd" to GUI)

    /** Names of the modifiers in [mods], in the order hotkeys are usually written: Ctrl+Alt+Shift+X, Win+Space. */
    fun modNames(mods: Int): List<String> =
        listOf("Ctrl" to CTRL, "Win/Cmd" to GUI, "Alt" to ALT, "AltGr" to ALTGR, "Shift" to SHIFT).filter { mods and it.second != 0 }.map { it.first }

    /** Keys offered in the picker, most used first. */
    val NAMED: List<Pair<String, Int>> = buildList {
        add("Enter" to ENTER); add("Esc" to ESC); add("Tab" to TAB); add("Space" to 0x2C)
        add("Backspace" to BACKSPACE); add("Delete" to 0x4C)
        add("←" to 0x50); add("→" to 0x4F); add("↑" to 0x52); add("↓" to 0x51)
        add("Home" to 0x4A); add("End" to 0x4D); add("Page Up" to 0x4B); add("Page Down" to 0x4E)
        for (i in 0 until 26) add(('A' + i).toString() to 0x04 + i)
        for (i in 1..9) add(i.toString() to 0x1D + i)
        add("0" to 0x27)
        for (i in 1..12) add("F$i" to 0x39 + i)
        listOf(
            "-" to 0x2D, "=" to 0x2E, "[" to 0x2F, "]" to 0x30, "\\" to 0x31, ";" to 0x33, "'" to 0x34,
            "`" to 0x35, "," to 0x36, "." to 0x37, "/" to 0x38,
            "Insert" to 0x49, "Print Screen" to 0x46, "Caps Lock" to 0x39, "Scroll Lock" to 0x47,
            "Num Lock" to 0x53, "Pause" to 0x48, "Menu" to 0x65,
        ).forEach { add(it) }
        for (i in 13..24) add("F$i" to 0x68 + i - 13)
    }

    private val keyNames = NAMED.associate { it.second to it.first }
    fun name(usage: Int): String = keyNames[usage] ?: "0x%02X".format(usage)

    /** Consumer-page usages (HID Usage Tables, page 0x0C). */
    val MEDIA: List<Pair<String, Int>> = listOf(
        "Play / Pause" to 0xCD, "Next" to 0xB5, "Prev" to 0xB6, "Stop" to 0xB7,
        "Vol +" to 0xE9, "Vol −" to 0xEA, "Mute" to 0xE2,
        "Fast forward" to 0xB3, "Rewind" to 0xB4, "Record" to 0xB2, "Eject" to 0xB8,
        "Home" to 0x223, "Back" to 0x224, "Forward" to 0x225, "Refresh" to 0x227, "Search" to 0x221,
        "Menu" to 0x40, "Power" to 0x30, "Sleep" to 0x32,
        "Brightness +" to 0x6F, "Brightness −" to 0x70,
        "Channel +" to 0x9C, "Channel −" to 0x9D,
        "Zoom in" to 0x22D, "Zoom out" to 0x22E,
        "Browser" to 0x196, "Mail" to 0x18A, "Calculator" to 0x192, "File browser" to 0x194,
        "Media player" to 0x183, "Voice command" to 0xCF, "Lock screen" to 0x19E,
    )

    private val mediaNames = MEDIA.associate { it.second to it.first }
    fun mediaName(usage: Int): String = mediaNames[usage] ?: "Media 0x%X".format(usage)
}
