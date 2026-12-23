package io.stateoftheart.btaim

import android.view.KeyEvent
import io.stateoftheart.btaim.hid.Keys
import io.stateoftheart.btaim.hid.LocalEcho
import io.stateoftheart.btaim.hid.Passthrough
import io.stateoftheart.btaim.hid.Passthrough.Result.MODIFIER
import io.stateoftheart.btaim.hid.Passthrough.Result.SENT
import io.stateoftheart.btaim.hid.Passthrough.Result.TEXT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Key events as on-screen keyboards send them, and what reaches the host. */
class PassthroughTest {
    private val log = ArrayList<String>()

    /** What the host sees: the modifiers and keys that are down after each change. */
    private val holds = LinkedHashMap<String, Pair<Int, List<Int>>>()
    private val keys = Passthrough(object : Passthrough.Out {
        override fun hold(id: String, mods: Int, keys: List<Int>) { holds[id] = mods to keys; report() }
        override fun release(id: String) { if (holds.remove(id) != null) report() }
    })

    private fun report() {
        val mods = holds.values.fold(0) { m, h -> m or h.first }
        val down = holds.values.flatMap { it.second }
        log += (Keys.modNames(mods) + down.map { Keys.name(it) }).joinToString("+").ifEmpty { "-" }
    }

    private val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    private val alt = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
    private val shift = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON

    private fun down(code: Int, meta: Int = 0, printable: Boolean = false, empty: Boolean = true) = keys.down(code, meta, printable, empty)

    @Test fun textKeysAreLeftToTheTextField() {
        assertEquals(TEXT, down(KeyEvent.KEYCODE_A, printable = true))
        assertEquals(TEXT, down(KeyEvent.KEYCODE_7, printable = true))
        assertEquals(TEXT, down(KeyEvent.KEYCODE_SPACE, shift, printable = true))
        assertEquals(TEXT, keys.up(KeyEvent.KEYCODE_A))
        // Shift itself: its effect arrives with the key it is held for.
        assertEquals(TEXT, down(KeyEvent.KEYCODE_SHIFT_LEFT, shift))
        assertEquals(TEXT, keys.up(KeyEvent.KEYCODE_SHIFT_LEFT))
        // AltGr on an attached keyboard types characters.
        assertEquals(TEXT, down(KeyEvent.KEYCODE_Q, KeyEvent.META_ALT_ON or KeyEvent.META_ALT_RIGHT_ON, printable = true))
        // Keys that mean something to the phone.
        assertEquals(TEXT, down(KeyEvent.KEYCODE_BACK))
        assertEquals(TEXT, down(KeyEvent.KEYCODE_VOLUME_UP))
        assertTrue(log.isEmpty())
    }

    @Test fun navigationAndFunctionKeysGoToTheHost() {
        assertEquals(SENT, down(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(SENT, keys.up(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(SENT, down(KeyEvent.KEYCODE_ESCAPE))
        assertEquals(SENT, keys.up(KeyEvent.KEYCODE_ESCAPE))
        assertEquals(SENT, down(KeyEvent.KEYCODE_F5))
        assertEquals(SENT, keys.up(KeyEvent.KEYCODE_F5))
        assertEquals(SENT, down(KeyEvent.KEYCODE_TAB))
        assertEquals(SENT, keys.up(KeyEvent.KEYCODE_TAB))
        assertEquals(SENT, down(KeyEvent.KEYCODE_ENTER))
        assertEquals(SENT, keys.up(KeyEvent.KEYCODE_ENTER))
        assertEquals(SENT, down(KeyEvent.KEYCODE_FORWARD_DEL))
        assertEquals(SENT, keys.up(KeyEvent.KEYCODE_FORWARD_DEL))
        assertEquals(listOf("←", "-", "Esc", "-", "F5", "-", "Tab", "-", "Enter", "-", "Delete", "-"), log)
    }

    @Test fun shiftWithAnArrowSelects() {
        // As Hacker's Keyboard sends it: Shift down, the arrow with Shift in its state, Shift up.
        down(KeyEvent.KEYCODE_SHIFT_LEFT, shift)
        assertEquals(SENT, down(KeyEvent.KEYCODE_DPAD_RIGHT, shift))
        keys.up(KeyEvent.KEYCODE_DPAD_RIGHT)
        keys.up(KeyEvent.KEYCODE_SHIFT_LEFT)
        assertEquals(listOf("Shift+→", "-"), log)
    }

    @Test fun stickyControlThenALetterIsAShortcut() {
        // Tapping Ctrl to arm it sends nothing...
        assertEquals(MODIFIER, down(KeyEvent.KEYCODE_CTRL_LEFT, ctrl))
        assertEquals(MODIFIER, keys.up(KeyEvent.KEYCODE_CTRL_LEFT))
        assertTrue(log.isEmpty())
        // ...then the letter arrives wrapped in Ctrl.
        down(KeyEvent.KEYCODE_CTRL_LEFT, ctrl)
        assertEquals(SENT, down(KeyEvent.KEYCODE_C, ctrl, printable = false))
        assertEquals(SENT, keys.up(KeyEvent.KEYCODE_C))
        keys.up(KeyEvent.KEYCODE_CTRL_LEFT)
        assertEquals(listOf("Ctrl", "Ctrl+C", "Ctrl", "-"), log)
    }

    @Test fun aKeyboardThatOnlyFlagsTheModifierWorksToo() {
        assertEquals(SENT, down(KeyEvent.KEYCODE_V, ctrl or shift, printable = true))
        keys.up(KeyEvent.KEYCODE_V)
        assertEquals(listOf("Ctrl+Shift+V", "-"), log)
    }

    @Test fun aloneModifierTapDoesNotReachTheHost() {
        // Alone, Alt would open a menu bar and Win the Start menu.
        down(KeyEvent.KEYCODE_ALT_LEFT, alt); keys.up(KeyEvent.KEYCODE_ALT_LEFT)
        down(KeyEvent.KEYCODE_META_LEFT, KeyEvent.META_META_ON); keys.up(KeyEvent.KEYCODE_META_LEFT)
        assertTrue(log.isEmpty())
    }

    @Test fun altStaysDownAcrossSeveralTabs() {
        // Holding Alt and tapping Tab twice walks through the window switcher.
        down(KeyEvent.KEYCODE_ALT_LEFT, alt)
        down(KeyEvent.KEYCODE_TAB, alt); keys.up(KeyEvent.KEYCODE_TAB)
        down(KeyEvent.KEYCODE_TAB, alt); keys.up(KeyEvent.KEYCODE_TAB)
        keys.up(KeyEvent.KEYCODE_ALT_LEFT)
        assertEquals(listOf("Alt", "Alt+Tab", "Alt", "Alt+Tab", "Alt", "-"), log)
    }

    @Test fun backspaceEatsTheLocalTextFirst() {
        assertEquals(TEXT, down(KeyEvent.KEYCODE_DEL, empty = false))
        assertEquals(TEXT, keys.up(KeyEvent.KEYCODE_DEL))
        assertTrue(log.isEmpty())
        assertEquals(SENT, down(KeyEvent.KEYCODE_DEL, empty = true))
        assertEquals(SENT, keys.up(KeyEvent.KEYCODE_DEL))
        // With Ctrl it is "delete a word" on the host, whatever the field holds.
        assertEquals(SENT, down(KeyEvent.KEYCODE_DEL, ctrl, empty = false))
        keys.up(KeyEvent.KEYCODE_DEL)
        assertEquals(listOf("Backspace", "-", "Ctrl+Backspace", "-"), log)
    }

    @Test fun aHeldKeyIsSentOnceAndLetGoOnReset() {
        down(KeyEvent.KEYCODE_DPAD_DOWN)
        down(KeyEvent.KEYCODE_DPAD_DOWN) // auto-repeat of an attached keyboard
        down(KeyEvent.KEYCODE_CTRL_LEFT, ctrl)
        down(KeyEvent.KEYCODE_F4, ctrl)
        keys.reset()
        assertEquals("-", log.last())
        assertTrue(holds.isEmpty())
        assertEquals(1, log.count { it == "↓" })
        // And the state is clean afterwards.
        log.clear()
        down(KeyEvent.KEYCODE_F1); keys.up(KeyEvent.KEYCODE_F1)
        assertEquals(listOf("F1", "-"), log)
    }
}

class LocalEchoTest {
    private fun LocalEcho.type(shown: String, new: String) = edit(shown, new).let { Triple(it.backspaces, it.typed, it.shown) }

    @Test fun ordinaryTypingIsReplayedAsBackspacesAndCharacters() {
        val e = LocalEcho()
        assertEquals(Triple(0, "a", "a"), e.type("", "a"))
        assertEquals(Triple(1, "c", "ac"), e.type("ab", "ac"))
        assertEquals(Triple(2, "", ""), e.type("ab", ""))
    }

    @Test fun textHandedBackByTheKeyboardAfterAClearIsNotTypedAgain() {
        val e = LocalEcho()
        e.cleared("привет, ok")
        assertEquals(Triple(0, "", ""), e.type("", "привет, ok"))
        e.drawn()
        assertEquals(Triple(0, "a", "a"), e.type("", "a"))
    }

    @Test fun theSameTextTypedAgainAfterAClearIsTyped() {
        // "y", Send, "y", Send: the second "y" is new typing, however quickly it follows.
        val e = LocalEcho()
        e.cleared("y"); e.drawn()
        assertEquals(Triple(0, "y", "y"), e.type("", "y"))
        e.cleared("y"); e.drawn()
        assertEquals(Triple(0, "1", "1"), e.type("", "1"))
    }

    @Test fun typingThatArrivesBeforeTheClearIsDrawnOnlyAddsWhatIsNew() {
        val e = LocalEcho()
        e.cleared("hi")
        assertEquals(Triple(0, "x", "x"), e.type("", "hix"))
        assertEquals(Triple(0, "y", "xy"), e.type("x", "hixy"))
        // A second clear in the same moment hides that too.
        e.cleared("xy")
        assertEquals(Triple(0, "", ""), e.type("", "hixy"))
        e.drawn()
        assertEquals(Triple(0, "z", "z"), e.type("", "z"))
    }

    @Test fun aLateCorrectionOfClearedTextReachesTheHost() {
        val e = LocalEcho()
        e.cleared("teh")
        assertEquals(Triple(2, "he", ""), e.type("", "the"))
        assertEquals(Triple(0, " ", " "), e.type("", "the "))
    }

    @Test fun clearingAnEmptyFieldChangesNothing() {
        val e = LocalEcho()
        e.cleared("")
        assertEquals(false, e.pending)
        assertEquals(Triple(0, "hi", "hi"), e.type("", "hi"))
    }
}
