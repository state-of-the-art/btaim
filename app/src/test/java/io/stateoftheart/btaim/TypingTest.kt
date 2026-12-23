package io.stateoftheart.btaim

import io.stateoftheart.btaim.data.Action
import io.stateoftheart.btaim.data.Combo
import io.stateoftheart.btaim.data.HostKeymap
import io.stateoftheart.btaim.data.KnownDevice
import io.stateoftheart.btaim.data.SWITCH_DIRECT
import io.stateoftheart.btaim.data.SWITCH_OFF
import io.stateoftheart.btaim.data.SWITCH_TOGGLE
import io.stateoftheart.btaim.data.describe
import io.stateoftheart.btaim.data.firstKeymaps
import io.stateoftheart.btaim.hid.Keymap
import io.stateoftheart.btaim.hid.Keymaps
import io.stateoftheart.btaim.hid.Keys
import io.stateoftheart.btaim.hid.LayoutTracker
import io.stateoftheart.btaim.hid.parseAddress
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class TypingTest {
    private val next = Combo(Keys.GUI, 0x2C)                    // Win+Space
    private val toUs = Combo(Keys.ALT or Keys.SHIFT, 0x1E)      // Alt+Shift+1
    private val toRu = Combo(Keys.ALT or Keys.SHIFT, 0x1F)      // Alt+Shift+2
    private val toDe = Combo(Keys.ALT or Keys.SHIFT, 0x20)      // Alt+Shift+3
    private fun host(mode: String, vararg ids: String = arrayOf("us", "ru")) = KnownDevice(
        "AA:BB", "pc", layoutSwitch = mode, toggle = next,
        keymaps = ids.map { HostKeymap(it, when (it) { "us" -> toUs; "ru" -> toRu; "de" -> toDe; else -> Combo() }) },
    )

    /** A stand-in for the host: it has the layouts of [device], one of them active, and turns key presses into text. */
    private class FakeHost(val device: KnownDevice, var active: Int = 0) {
        val maps = device.usableKeymaps().map { Keymaps[it.id]!! }
        val hotkeys = ArrayList<Combo>()

        fun press(hotkey: Combo) {
            hotkeys += hotkey
            if (hotkey == device.toggle) active = (active + 1) % maps.size
            else device.usableKeymaps().indexOfFirst { it.hotkey == hotkey }.takeIf { it >= 0 }?.let { active = it }
        }

        /** The character the active layout gives for [strokes]; '?' if it gives none. */
        fun typed(strokes: IntArray): Char = produced(maps[active], strokes)
    }

    /**
     * Types [text] the way the app does on [host], which starts in its layout number [active].
     * Returns what appears there.
     */
    private fun typeOn(t: LayoutTracker, device: KnownDevice?, text: String, active: Int = 0, at: Long = 0, sent: MutableList<Combo>? = null): String {
        val host = FakeHost(device ?: KnownDevice("", "", keymaps = listOf(HostKeymap("us"), HostKeymap("ru"))), active)
        val out = StringBuilder()
        var now = at
        for (ch in text) {
            now += 100
            val plan = t.plan(ch.code, device, now) ?: continue
            plan.hotkeys.forEach(host::press)
            out.append(host.typed(plan.strokes))
        }
        sent?.addAll(host.hotkeys)
        return out.toString()
    }

    // --- the tables ----------------------------------------------------------------------------

    @Test fun usAndRussianTypeExactlyAsVersion02Did() {
        val us = Keymaps["us"]!!
        val ru = Keymaps["ru"]!!
        for (ch in (' '..'~') + listOf('\n', '\t')) {
            val (mods, usage) = old(ch, false)!!
            assertArrayEquals("US $ch", intArrayOf(mods shl 8 or usage), us.type(ch.code)!!.strokes)
        }
        val shared = (' '..'~').filter { !it.isLetter() && it !in LATIN_ONLY }
        for (ch in ('а'..'я') + ('А'..'Я') + listOf('ё', 'Ё', '№') + shared) {
            val (mods, usage) = old(ch, true)!!
            val now = ru.type(ch.code)
            assertNotNull("RU $ch", now)
            assertArrayEquals("RU $ch", intArrayOf(mods shl 8 or usage), now!!.strokes)
            assertTrue("RU $ch", !now.weak)
        }
        // What the Russian layout has no ordinary key for still sends the app to the Latin layout.
        for (ch in LATIN_ONLY + "azAZ") assertTrue("RU $ch", ru.type(ch.code)?.weak != false)
    }

    @Test fun otherLayoutsPutCharactersWhereTheyBelong() {
        fun keys(id: String, ch: Char) = Keymaps[id]!!.type(ch.code)?.strokes?.toList()
        val shift = Keys.SHIFT shl 8
        val altGr = Keys.ALTGR shl 8
        // German: Z and Y swapped, umlauts, AltGr symbols, the extra key next to left Shift.
        assertEquals(listOf(0x1C), keys("de", 'z'))
        assertEquals(listOf(0x1D), keys("de", 'y'))
        assertEquals(listOf(0x2D), keys("de", 'ß'))
        assertEquals(listOf(shift or 0x34), keys("de", 'Ä'))
        assertEquals(listOf(altGr or 0x14), keys("de", '@'))
        assertEquals(listOf(altGr or 0x08), keys("de", '€'))
        assertEquals(listOf(altGr or 0x24), keys("de", '{'))
        assertEquals(listOf(0x64), keys("de", '<'))
        // Dead keys: the accent, then the letter; the accent, then Space for the bare character.
        assertEquals(listOf(0x2E, 0x08), keys("de", 'é'))
        assertEquals(listOf(shift or 0x2E, 0x04), keys("de", 'à'))
        assertEquals(listOf(0x35, 0x2C), keys("de", '^'))
        assertEquals(listOf(shift or 0x2E, 0x2C), keys("de", '`'))
        // French: AZERTY, digits on Shift, é on its own key, ê through the circumflex.
        assertEquals(listOf(0x14), keys("fr", 'a'))
        assertEquals(listOf(shift or 0x1E), keys("fr", '1'))
        assertEquals(listOf(0x1F), keys("fr", 'é'))
        assertEquals(listOf(0x2F, 0x08), keys("fr", 'ê'))
        assertEquals(listOf(altGr or 0x27), keys("fr", '@'))
        // US international: quotes are dead keys there, so they take a Space.
        assertEquals(listOf(0x34, 0x2C), keys("us-intl", '\''))
        assertEquals(listOf(shift or 0x34, 0x2C), keys("us-intl", '"'))
        assertEquals(listOf(altGr or 0x08), keys("us-intl", 'é'))
        assertEquals(listOf(shift or 0x23, 0x08), keys("us-intl", 'ê'))
        // Ukrainian and Greek letters, a Spanish ñ.
        assertEquals(listOf(0x16), keys("ua", 'і'))
        assertEquals(listOf(0x30), keys("ua", 'ї'))
        assertEquals(listOf(0x04), keys("gr", 'α'))
        assertEquals(listOf(0x33), keys("es", 'ñ'))
        // What a layout cannot type at all.
        assertNull(keys("us", 'é'))
        assertNull(keys("us", 'ж'))
        assertNull(keys("de", 'ж'))
        assertNull(Keymaps["us"]!!.type(0x1F600))
        // Every layout has a space and Enter, and all but a few have the digits in the main block.
        for (map in Keymaps.all) for (ch in " \n\t") assertNotNull("${map.id} '$ch'", map.type(ch.code))
        val noDigits = Keymaps.all.filter { map -> "0123456789".any { map.type(it.code) == null } }.map { it.id }
        assertEquals(listOf("kz", "am", "th"), noDigits)
        assertEquals(Keymaps.all.size, Keymaps.all.map { it.id }.toSet().size)
    }

    @Test fun aGermanHostGetsGermanText() {
        val de = host(SWITCH_OFF, "de")
        val text = "Größe: 5 € @ {x} ^ ` é à Zürich <y>"
        assertEquals(text, typeOn(LayoutTracker(), de, text))
    }

    // --- switching -----------------------------------------------------------------------------

    @Test fun oneHotkeySwitchesWhenTheScriptChanges() {
        val t = LayoutTracker()
        val sent = ArrayList<Combo>()
        val text = "Hi, мир! Цена: 5 руб. it's 100% ok? [да] №7 @home"
        assertEquals(text, typeOn(t, host(SWITCH_TOGGLE), text, sent = sent))
        // Latin → Cyrillic → Latin → Cyrillic (да) → Latin (]) → Cyrillic (№) → Latin (@)
        assertEquals(List(6) { next }, sent)
        assertEquals(0, t.current)
    }

    @Test fun oneHotkeyGoesRoundThreeLayouts() {
        val t = LayoutTracker()
        val sent = ArrayList<Combo>()
        val pc = host(SWITCH_TOGGLE, "us", "ru", "de")
        // us → de is two presses, de → ru two (round the end), ru → us two.
        assertEquals("ßяa", typeOn(t, pc, "ßяa", sent = sent))
        assertEquals(List(6) { next }, sent)
        // German text with characters US has too stays in German once it is there.
        sent.clear()
        assertEquals("über 9", typeOn(t, pc, "über 9", active = 0, sent = sent))
        assertEquals(List(2) { next }, sent)
    }

    @Test fun oneHotkeyTrustsWhatTheUserSays() {
        val t = LayoutTracker()
        // The host is really in Russian while the app assumes Latin: the letters come out wrong...
        assertEquals("руддщ", typeOn(t, host(SWITCH_TOGGLE), "hello", active = 1))
        // ...until the user corrects the app.
        t.assume(1)
        assertEquals("hello мир", typeOn(t, host(SWITCH_TOGGLE), "hello мир", active = 1))
    }

    @Test fun hotkeysPerLayoutNameTheLayoutAndRecoverByThemselves() {
        val t = LayoutTracker()
        val sent = ArrayList<Combo>()
        // A wrong guess about the host at the start does not matter.
        assertEquals("Привет, world.", typeOn(t, host(SWITCH_DIRECT), "Привет, world.", active = 0, sent = sent))
        assertEquals(listOf(toRu, toUs), sent)

        // Someone switches the host to Russian during a pause; the next burst still comes out right,
        // even when it starts with characters that need no particular layout.
        sent.clear()
        assertEquals("  again. да", typeOn(t, host(SWITCH_DIRECT), "  again. да", active = 1, at = 60_000, sent = sent))
        assertEquals(listOf(toUs, toRu), sent)

        // A pause before punctuation that sits on different keys: the layout is confirmed first.
        sent.clear()
        assertEquals("?", typeOn(t, host(SWITCH_DIRECT), "?", active = 0, at = 120_000, sent = sent))
        assertEquals(listOf(toRu), sent)

        // Without a pause nothing is repeated.
        sent.clear()
        assertEquals("ещё, да. 12", typeOn(t, host(SWITCH_DIRECT), "ещё, да. 12", active = 1, at = 120_100, sent = sent))
        assertTrue(sent.isEmpty())

        // Three layouts: each is called by its own hotkey, in any order.
        val three = LayoutTracker()
        sent.clear()
        assertEquals("ßяa", typeOn(three, host(SWITCH_DIRECT, "us", "ru", "de"), "ßяa", active = 1, sent = sent))
        assertEquals(listOf(toDe, toRu, toUs), sent)
    }

    @Test fun withoutSwitchingTheAppFollowsTheLetters() {
        val t = LayoutTracker()
        val sent = ArrayList<Combo>()
        // The user has switched the host to Russian by hand.
        assertEquals("привет, мир.", typeOn(t, host(SWITCH_OFF), "привет, мир.", active = 1, sent = sent))
        // A lone symbol the Russian layout lacks does not make the app think the host changed:
        // the dot after it is still typed the Russian way.
        assertEquals("да\"нет.", typeOn(t, host(SWITCH_OFF), "да@нет.", active = 1, sent = sent))
        assertEquals("ok", typeOn(t, null, "ok", active = 0, sent = sent))
        assertTrue(sent.isEmpty())
    }

    @Test fun aKeyNotEveryKeyboardHasIsTheLastResort() {
        // "|" in the Russian layout sits on the extra ISO key only: with a Latin layout at hand, go there.
        val sent = ArrayList<Combo>()
        val t = LayoutTracker().apply { assume(1) }
        assertEquals("а|б", typeOn(t, host(SWITCH_TOGGLE), "а|б", active = 1, sent = sent))
        assertEquals(List(2) { next }, sent)
        // With nothing else to turn to, that key it is.
        assertEquals("а|б", typeOn(LayoutTracker(), host(SWITCH_OFF, "ru"), "а|б"))
        assertTrue(Keymaps["ru"]!!.type('|'.code)!!.weak)
    }

    @Test fun hotkeysThatAreNotSetAreNotPressed() {
        val none = host(SWITCH_TOGGLE).copy(toggle = Combo())
        val t = LayoutTracker()
        assertTrue(t.plan('ж'.code, none, 0)!!.hotkeys.isEmpty())
        assertEquals(1, t.current)
        val unnamed = host(SWITCH_DIRECT).let { h -> h.copy(keymaps = h.keymaps.map { it.copy(hotkey = Combo()) }) }
        assertTrue(LayoutTracker().plan('ж'.code, unnamed, 0)!!.hotkeys.isEmpty())
        assertEquals(emptyList<Combo>(), LayoutTracker().button("toggle", none, 0))
    }

    @Test fun charactersNoLayoutHasAreSkipped() {
        val t = LayoutTracker()
        assertNull(t.plan('€'.code, host(SWITCH_TOGGLE), 0))
        assertNull(t.plan(0x1F600, host(SWITCH_TOGGLE), 0))
        assertEquals(0, t.current)
        assertNotNull(t.plan('€'.code, host(SWITCH_TOGGLE, "us", "de"), 0))
    }

    @Test fun layoutButtons() {
        val t = LayoutTracker()
        assertEquals(listOf(next), t.button("toggle", host(SWITCH_TOGGLE), 0)); assertEquals(1, t.current)
        assertEquals(listOf(next), t.button("toggle", host(SWITCH_OFF), 0)); assertEquals(0, t.current)
        assertEquals(emptyList<Combo>(), t.button("us", host(SWITCH_TOGGLE), 0))       // already there: a press would leave it
        assertEquals(listOf(next), t.button("ru", host(SWITCH_TOGGLE), 0)); assertEquals(1, t.current)
        assertEquals(listOf(next), t.button("us", host(SWITCH_TOGGLE), 0)); assertEquals(0, t.current)
        // A layout the host does not have.
        assertNull(t.button("de", host(SWITCH_TOGGLE), 0))
        // Three layouts and one hotkey: as many presses as the layout is away.
        assertEquals(listOf(next, next), t.button("de", host(SWITCH_TOGGLE, "us", "ru", "de"), 0)); assertEquals(2, t.current)
        // A host with a single layout known to the app may still have more: "next" presses the hotkey.
        assertEquals(listOf(next), LayoutTracker().button("toggle", host(SWITCH_OFF, "us"), 0))

        val d = LayoutTracker()
        assertEquals(listOf(toUs), d.button("us", host(SWITCH_DIRECT), 0))             // named hotkeys are always pressed
        assertEquals(listOf(toRu), d.button("toggle", host(SWITCH_DIRECT), 0)); assertEquals(1, d.current)
        assertEquals(listOf(toRu), d.button("ru", host(SWITCH_DIRECT), 0))
        // Right after the button the layout is known: typing Cyrillic needs no hotkey.
        assertTrue(d.plan('ж'.code, host(SWITCH_DIRECT), 500)!!.hotkeys.isEmpty())
        assertEquals(listOf(toUs), d.plan('z'.code, host(SWITCH_DIRECT), 600)!!.hotkeys)

        // Buttons saved by 0.2 named the two layouts it knew.
        assertEquals("us", Action.HostLayout("latin").layoutId)
        assertEquals("ru", Action.HostLayout("cyrillic").layoutId)
        assertEquals("toggle", Action.HostLayout().layoutId)
        assertEquals("Russian", Action.HostLayout("cyrillic").describe())
        assertEquals("German", Action.HostLayout("de").describe())
    }

    // --- hosts ---------------------------------------------------------------------------------

    @Test fun hostsSavedByEarlierVersionsKeepTheirLayoutsAndHotkeys() {
        val plain = KnownDevice("AA", "pc").upgraded()
        assertEquals(listOf("us", "ru"), plain.keymaps.map { it.id })
        assertEquals(listOf(toUs, toRu), plain.keymaps.map { it.hotkey })
        val custom = KnownDevice("AA", "pc", layoutSwitch = SWITCH_DIRECT, toLatin = Combo(0, 0x39), toCyrillic = Combo(Keys.SHIFT, 0x39)).upgraded()
        assertEquals(listOf(Combo(0, 0x39), Combo(Keys.SHIFT, 0x39)), custom.keymaps.map { it.hotkey })
        assertEquals(SWITCH_DIRECT, custom.layoutSwitch)
        assertNull(custom.toLatin)
        // Nothing to do twice.
        assertEquals(custom, custom.upgraded())
        // A layout id from some other version is left alone but not used.
        val odd = KnownDevice("AA", "pc", keymaps = listOf(HostKeymap("klingon"), HostKeymap("de")))
        assertEquals(listOf("de"), odd.usableKeymaps().map { it.id })
        assertEquals(listOf("us"), KnownDevice("AA", "pc", keymaps = listOf(HostKeymap("klingon"))).usableKeymaps().map { it.id })
    }

    @Test fun aNewHostStartsWithSensibleLayouts() {
        val old = KnownDevice("AA", "old", lastUsed = 5, keymaps = listOf(HostKeymap("us"), HostKeymap("de")))
        val recent = KnownDevice("BB", "recent", lastUsed = 9, keymaps = listOf(HostKeymap("us", toUs), HostKeymap("ru", toRu)))
        // Like the host used last...
        assertEquals(recent.keymaps, firstKeymaps(listOf(old, recent), listOf(Locale.GERMANY)))
        // ...or, for the very first one, US plus the phone's languages.
        assertEquals(listOf("us", "ua", "ch"), firstKeymaps(emptyList(), listOf(Locale.US, Locale("uk", "UA"), Locale("de", "CH"), Locale("tlh"))).map { it.id })
        assertEquals(listOf("us"), firstKeymaps(emptyList(), emptyList()).map { it.id })
        assertEquals(toRu, firstKeymaps(emptyList(), listOf(Locale("ru", "RU")))[1].hotkey)
    }

    @Test fun bluetoothAddressesAsPeopleTypeThem() {
        assertEquals("00:1A:7D:DA:71:13", parseAddress("00:1a:7d:da:71:13"))
        assertEquals("00:1A:7D:DA:71:13", parseAddress(" 001A7DDA7113 "))
        assertEquals("00:1A:7D:DA:71:13", parseAddress("00-1A-7D-DA-71-13"))
        assertEquals("00:1A:7D:DA:71:13", parseAddress("001a.7dda.7113"))
        assertNull(parseAddress(""))
        assertNull(parseAddress("00:1A:7D:DA:71"))
        assertNull(parseAddress("00:1A:7D:DA:71:1G"))
        assertNull(parseAddress("00:1A:7D:DA:71:13:00"))
    }

    @Test fun comboNames() {
        assertEquals("Alt+Shift", Combo(Keys.ALT or Keys.SHIFT).describe())
        assertEquals("Ctrl+Alt+Shift+Delete", Combo(Keys.CTRL or Keys.ALT or Keys.SHIFT, 0x4C).describe())
        assertEquals("Win/Cmd+Space", next.describe())
        assertEquals("Caps Lock", Combo(0, 0x39).describe())
        assertEquals("none", Combo().describe())
    }

    private companion object {
        /** Characters the fake host can show. */
        val SHOWN: List<Char> = (' '..'~') + ('а'..'я') + ('А'..'Я') + "ёЁ№äöüÄÖÜß€éèàêçñ\n\t".toList()

        fun produced(map: Keymap, strokes: IntArray): Char =
            SHOWN.firstOrNull { map.type(it.code)?.strokes?.contentEquals(strokes) == true } ?: '?'

        // The tables of version 0.2, to check that US and Russian hosts get the very same keys.
        const val US_PLAIN = "abcdefghijklmnopqrstuvwxyz1234567890\n\u001B\b\t -=[]\\\u0000;'`,./"
        const val US_SHIFT = "ABCDEFGHIJKLMNOPQRSTUVWXYZ!@#$%^&*()\u0000\u0000\u0000\u0000\u0000_+{}|\u0000:\"~<>?"
        const val RU_LETTERS = "йцукенгшщзхъфывапролджэячсмитьбюё"
        const val RU_ON_KEYS = "qwertyuiop[]asdfghjkl;'zxcvbnm,.`"
        const val LATIN_ONLY = "@#\$^&[]{}'`~<>|"
        val RU_PUNCT: Map<Char, Pair<Int, Int>> = mapOf(
            '.' to (0 to 0x38), ',' to (Keys.SHIFT to 0x38), '"' to (Keys.SHIFT to 0x1F), '№' to (Keys.SHIFT to 0x20),
            ';' to (Keys.SHIFT to 0x21), ':' to (Keys.SHIFT to 0x23), '?' to (Keys.SHIFT to 0x24), '/' to (Keys.SHIFT to 0x31),
        )

        fun old(ch: Char, ru: Boolean): Pair<Int, Int>? {
            val lower = ch.lowercaseChar()
            val r = RU_LETTERS.indexOf(lower)
            if (r >= 0) return (if (ch != lower) Keys.SHIFT else 0) to old(RU_ON_KEYS[r], false)!!.second
            if (ru) RU_PUNCT[ch]?.let { return it }
            val p = US_PLAIN.indexOf(ch)
            if (p >= 0) return 0 to 0x04 + p
            val s = US_SHIFT.indexOf(ch)
            if (s >= 0) return Keys.SHIFT to 0x04 + s
            return null
        }
    }
}
