package io.stateoftheart.btaim

import io.stateoftheart.btaim.data.Action
import io.stateoftheart.btaim.data.Control
import io.stateoftheart.btaim.data.ControlType
import io.stateoftheart.btaim.data.Fold
import io.stateoftheart.btaim.data.KnownDevice
import io.stateoftheart.btaim.data.Layout
import io.stateoftheart.btaim.data.PadOptions
import io.stateoftheart.btaim.data.SWITCH_OFF
import io.stateoftheart.btaim.data.Settings
import io.stateoftheart.btaim.data.Store
import io.stateoftheart.btaim.data.defaultLayouts
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutModelTest {
    private fun cells(l: Layout) = l.controls.associate { it.id to listOf(it.x, it.y, it.w, it.h) }

    @Test fun defaultLayoutKeepsTouchpadAndMouseButtonsWhileTyping() {
        val main = defaultLayouts().first()
        val folded = main.folded()
        assertEquals(8, folded.rows)
        assertEquals(listOf("", "Left", "Right"), folded.controls.map { it.label })
        assertEquals(ControlType.TOUCHPAD, folded.controls.first().type)
        assertTrue(folded.controls.all { folded.fits(it) })
        // The other default layout has no zone and stays as it is.
        val media = defaultLayouts()[1]
        assertSame(media, media.folded())
    }

    @Test fun zoneInTheMiddleClosesUp() {
        val l = Layout(
            cols = 2, rows = 10, fold = Fold(3, 7),
            controls = listOf(
                Control(id = "above", y = 0, h = 3),
                Control(id = "inside", y = 4, h = 2),
                Control(id = "below", y = 8, h = 2),
                Control(id = "into", x = 1, y = 1, h = 4),     // rows 1-4: two rows stay
                Control(id = "across", x = 1, y = 5, h = 4),   // rows 5-8: two rows stay
            ),
        )
        val f = l.folded()
        assertEquals(6, f.rows)
        assertNull(f.fold)
        assertEquals(
            mapOf("above" to listOf(0, 0, 1, 3), "below" to listOf(0, 4, 1, 2), "into" to listOf(1, 1, 1, 2), "across" to listOf(1, 3, 1, 2)),
            cells(f),
        )
        assertTrue(f.controls.all { f.fits(it) })
    }

    @Test fun zoneAtTheTop() {
        val l = Layout(cols = 1, rows = 4, fold = Fold(0, 2), controls = listOf(Control(id = "a", y = 0, h = 2), Control(id = "b", y = 2, h = 2)))
        assertEquals(mapOf("b" to listOf(0, 0, 1, 2)), cells(l.folded()))
    }

    @Test fun unusableZonesAreIgnored() {
        val l = Layout(cols = 1, rows = 4, controls = listOf(Control(id = "a", h = 4)))
        for (bad in listOf(Fold(0, 4), Fold(2, 2), Fold(3, 1), Fold(-1, 2), Fold(2, 5))) {
            val x = l.copy(fold = bad)
            assertNull("$bad", x.validFold())
            assertSame(x, x.folded())
        }
        assertEquals(Fold(1, 4), l.copy(fold = Fold(1, 4)).validFold())
    }

    /** What version 0.1 saved: scroll strips as controls, no gestures, no zone. */
    private val v1 = """
        [
          {"id":"m","name":"Mouse & keys","cols":6,"rows":12,"controls":[
            {"id":"pad","type":"TOUCHPAD","w":5,"h":6},
            {"id":"strip","type":"SCROLL","x":5,"h":6},
            {"id":"l","y":6,"w":3,"h":2,"label":"Left","action":{"type":"mouse"}},
            {"id":"k","y":8,"w":2,"label":"Esc","action":{"type":"key","keys":[41]}}
          ]},
          {"id":"c","name":"Custom","cols":4,"rows":8,"controls":[
            {"id":"pad","type":"TOUCHPAD","x":1,"w":3,"h":4},
            {"id":"side","type":"SCROLL","h":4},
            {"id":"under","type":"SCROLL","x":1,"y":4,"w":3},
            {"id":"far","type":"SCROLL","y":7,"w":4},
            {"id":"b","y":5,"label":"A","color":-7461718,"toggle":true,"action":{"type":"key","mods":2}}
          ]}
        ]
    """.trimIndent()

    @Test fun oldLayoutsLoseScrollStripsAndTouchpadsTakeTheirPlace() {
        val (main, custom) = Store.json.parseToJsonElement(v1).jsonArray.map(Store::decodeLayout)
        assertEquals(mapOf("pad" to listOf(0, 0, 6, 6), "l" to listOf(0, 6, 3, 2), "k" to listOf(0, 8, 2, 1)), cells(main))
        assertEquals("Mouse & keys", main.name)
        assertEquals(Action.Key(keys = listOf(41)), main.controls.last().action)
        assertNull(main.fold)
        // The strip beside the touchpad is absorbed. The one below is narrower than the touchpad
        // has become, and the last one touches nothing: those are simply gone.
        assertEquals(mapOf("pad" to listOf(0, 0, 4, 4), "b" to listOf(0, 5, 1, 1)), cells(custom))
        val b = custom.controls.last()
        assertTrue(b.toggle && b.color == -7461718 && b.action == Action.Key(mods = 2))
        for (l in listOf(main, custom)) {
            assertTrue(l.controls.all { l.fits(it) })
            assertEquals(PadOptions(), l.controls.first().pad)     // every gesture on, as before
        }
        // What is written back no longer mentions strips and reads the same again.
        val saved = Store.json.encodeToString(ListSerializer(Layout.serializer()), listOf(main, custom))
        assertFalse("SCROLL" in saved)
        assertEquals(listOf(main, custom), Store.json.parseToJsonElement(saved).jsonArray.map(Store::decodeLayout))
    }

    @Test fun touchpadDoesNotGrowOverAnotherControl() {
        val text = """{"name":"x","cols":3,"rows":2,"controls":[
            {"id":"pad","type":"TOUCHPAD","w":2},{"id":"s","type":"SCROLL","x":2,"h":1},{"id":"s2","type":"SCROLL","y":1,"w":2},
            {"id":"b","x":1,"y":1}]}"""
        val l = Store.decodeLayout(Store.json.parseToJsonElement(text))
        // The strip beside it is absorbed; the one below is not as wide as the result, so it is dropped.
        assertEquals(mapOf("pad" to listOf(0, 0, 3, 1), "b" to listOf(1, 1, 1, 1)), cells(l))
    }

    @Test fun newFieldsSurviveSaving() {
        val l = Layout(
            name = "z", cols = 2, rows = 4, fold = Fold(2, 4),
            controls = listOf(
                Control(type = ControlType.TOUCHPAD, w = 2, h = 2, pad = PadOptions(tap = false, scrollH = false, tapDrag = false)),
                Control(y = 2, action = Action.HostLayout("cyrillic")),
                Control(x = 1, y = 2, action = Action.Macro(listOf(io.stateoftheart.btaim.data.Step(Action.HostLayout(), 10)))),
            ),
        )
        assertEquals(l, Store.decodeLayout(Store.json.parseToJsonElement(Store.exportLayout(l))))
    }

    @Test fun oldSettingsAndHosts() {
        // Settings from 0.1 carry a switch that is gone; everything else is kept.
        val old = """{"layoutId":"m","lastDevice":"00:11","pointerSpeed":1.5,"tapToClick":false,"haptics":false}"""
        val s = Store.json.decodeFromString(Settings.serializer(), old)
        assertEquals(Settings(layoutId = "m", lastDevice = "00:11", pointerSpeed = 1.5f, haptics = false), s)
        assertTrue(Store.tapsWereOff(old))
        assertFalse(Store.tapsWereOff("""{"layoutId":"m","tapToClick":true}"""))
        assertFalse(Store.tapsWereOff("""{"layoutId":"m"}"""))
        assertFalse(Store.tapsWereOff("not json"))
        val pads = Store.withoutTaps(defaultLayouts().first()).controls
        assertEquals(PadOptions(tap = false, twoFingerTap = false, threeFingerTap = false, tapDrag = false), pads.first().pad)
        assertEquals(PadOptions(), pads[1].pad)

        // A host remembered by 0.1 has no typing options: switching stays off.
        val d = Store.json.decodeFromString(ListSerializer(KnownDevice.serializer()), """[{"address":"00:11","name":"pc","lastUsed":5}]""").single()
        assertEquals(SWITCH_OFF, d.layoutSwitch)
        assertEquals("pc", d.name)
    }
}
