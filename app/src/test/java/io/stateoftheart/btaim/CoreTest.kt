package io.stateoftheart.btaim

import io.stateoftheart.btaim.data.Action
import io.stateoftheart.btaim.data.Control
import io.stateoftheart.btaim.data.IrCode
import io.stateoftheart.btaim.data.Layout
import io.stateoftheart.btaim.data.Step
import io.stateoftheart.btaim.data.Store
import io.stateoftheart.btaim.data.defaultLayouts
import io.stateoftheart.btaim.hid.Keys
import io.stateoftheart.btaim.ir.Ir
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private fun timings(code: IrCode) = Ir.encode(code)!!.second.toList()

    @Test fun necFrame() {
        val (freq, p) = Ir.encode(IrCode("NEC", addr = 0x04, cmd = 0x08))!!
        assertEquals(38000, freq)
        // header + 32 bits + stop mark + gap
        assertEquals(68, p.size)
        assertEquals(listOf(9000, 4500), p.take(2))
        // Bits go out least significant first: 0x04, ~0x04, 0x08, ~0x08.
        val bits = (0 until 32).map { if (p[3 + 2 * it] > 1000) 1 else 0 }
        val bytes = (0 until 4).map { b -> (0 until 8).sumOf { bits[b * 8 + it] shl it } }
        assertEquals(listOf(0x04, 0xFB, 0x08, 0xF7), bytes)
        assertTrue((0 until 33).all { p[2 + 2 * it] == 560 })
    }

    @Test fun necExtAndSamsungPayloads() {
        fun bytes(p: List<Int>) = (0 until 4).map { b -> (0 until 8).sumOf { (if (p[3 + 2 * (b * 8 + it)] > 1000) 1 else 0) shl it } }
        assertEquals(listOf(0x00, 0x7F, 0x1E, 0xE1), bytes(timings(IrCode("NECext", addr = 0x7F00, cmd = 0xE11E))))
        val samsung = timings(IrCode("Samsung32", addr = 0x07, cmd = 0x02))
        assertEquals(listOf(4500, 4500), samsung.take(2))
        assertEquals(listOf(0x07, 0x07, 0x02, 0xFD), bytes(samsung))
    }

    @Test fun sircFrames() {
        val p = timings(IrCode("SIRC", addr = 1, cmd = 21))
        assertEquals(3 * (2 + 2 * 12), p.size)          // three identical 12-bit frames
        val frame = p.take(26)
        assertEquals(2400, frame[0])
        assertEquals(45000, frame.sum())                // frames repeat every 45 ms
        val bits = (0 until 12).map { if (frame[2 + 2 * it] == 1200) 1 else 0 }
        assertEquals(21, (0 until 7).sumOf { bits[it] shl it })
        assertEquals(1, (0 until 5).sumOf { bits[7 + it] shl it })
    }

    /** Decodes Manchester timings back to half-bit levels (true = mark). */
    private fun halfBits(p: List<Int>, unit: Int): List<Boolean> {
        val out = ArrayList<Boolean>()
        p.forEachIndexed { i, d -> repeat(Math.round(d.toFloat() / unit)) { out += i % 2 == 0 } }
        return out
    }

    @Test fun rc5Frame() {
        val p = timings(IrCode("RC5", addr = 5, cmd = 0x35))
        assertEquals(0, p.size % 2)
        assertTrue(p.dropLast(1).all { it == 889 || it == 1778 })
        // Put back the leading space that a transmitter cannot send, then read 14 bits: space,mark = 1.
        val levels = listOf(false) + halfBits(p.dropLast(1), 889)
        val bits = (0 until 14).map { if (!levels[2 * it] && levels.getOrElse(2 * it + 1) { false }) 1 else 0 }
        assertEquals(listOf(1, 1), bits.take(2))                       // start bits (command < 64)
        assertEquals(5, bits.subList(3, 8).fold(0) { a, b -> a * 2 + b })
        assertEquals(0x35, bits.subList(8, 14).fold(0) { a, b -> a * 2 + b })
        // The toggle bit flips between presses.
        val again = listOf(false) + halfBits(timings(IrCode("RC5", addr = 5, cmd = 0x35)).dropLast(1), 889)
        assertTrue(levels[5] != again[5])
    }

    @Test fun rc6Frame() {
        val p = timings(IrCode("RC6", addr = 0x00, cmd = 0x0C))
        assertEquals(listOf(2664, 888), p.take(2))
        assertEquals(0, p.size % 2)
        val levels = halfBits(p.dropLast(1), 444).drop(8)              // skip the 6+2 unit leader
        fun bit(i: Int) = if (levels[2 * i]) 1 else 0                  // mark,space = 1
        assertEquals(listOf(1, 0, 0, 0), (0 until 4).map(::bit))       // start bit, mode 0
        // The toggle bit is twice as long, so address starts 4 half-bits later.
        val data = levels.drop(8 + 4)
        val value = (0 until 16).fold(0) { a, i -> a * 2 + if (data[2 * i]) 1 else 0 }
        assertEquals(0x000C, value)
    }

    @Test fun prontoHex() {
        val c = Ir.parsePronto("0000 006D 0001 0001 0157 00AC 0015 0689")!!
        assertEquals("RAW", c.proto)
        assertTrue(c.freq in 38000..38060)
        assertEquals(4, c.raw.size)
        assertTrue(c.raw[0] in 8950..9080 && c.raw[1] in 4480..4560 && c.raw[2] in 530..580)
        assertNull(Ir.parsePronto("0000 006D 0002 0000 0157"))
        assertEquals(c, Ir.parseRaw("0000 006D 0001 0001 0157 00AC 0015 0689", 40000))
        assertEquals(listOf(9000, 4500, 560), Ir.parseRaw("+9000 -4500, 560", 38000)!!.raw)
    }

    @Test fun flipperFile() {
        val text = """
            Filetype: IR signals file
            Version: 1
            #
            name: Power
            type: parsed
            protocol: NECext
            address: 00 7F 00 00
            command: 1E E1 00 00
            #
            name: Vol_up
            type: raw
            frequency: 38000
            duty_cycle: 0.330000
            data: 9000 4500 560 560
            #
            name: Unsupported
            type: parsed
            protocol: Kaseikyo
            address: 01 02 03 00
            command: 04 00 00 00
            #
            name: Ch_up
            type: parsed
            protocol: RC5X
            address: 05 00 00 00
            command: 0A 00 00 00
        """.trimIndent()
        val list = Ir.parseFlipper(text)
        assertEquals(listOf("Power", "Vol_up", "Ch_up"), list.map { it.first })
        assertEquals(IrCode("NECext", 0x7F00, 0xE11E), list[0].second)
        assertEquals(IrCode("RAW", freq = 38000, raw = listOf(9000, 4500, 560, 560)), list[1].second)
        assertEquals(IrCode("RC5", 5, 0x4A), list[2].second)
        list.forEach { assertNotNull(Ir.encode(it.second)) }
    }

    @Test fun layoutsSurviveExportAndImport() {
        val all = Layout(
            name = "Everything", cols = 4, rows = 4,
            controls = listOf(
                Control(action = Action.Key(Keys.CTRL or Keys.ALT, listOf(0x4C)), toggle = true, color = 0xFF8E24AA.toInt()),
                Control(x = 1, action = Action.Media(0xE9)),
                Control(x = 2, action = Action.Mouse(4)),
                Control(x = 3, action = Action.Text("Привет", enter = true)),
                Control(y = 1, action = Action.Ir(IrCode("RAW", freq = 36000, raw = listOf(900, 800)), repeat = true)),
                Control(x = 1, y = 1, action = Action.Macro(listOf(Step(Action.Key(keys = listOf(4)), 50), Step(Action.Ir(), 0)))),
            ),
        )
        for (l in defaultLayouts() + all) {
            assertEquals(l, Store.json.decodeFromString(Layout.serializer(), Store.exportLayout(l)))
            assertTrue(l.controls.all { l.fits(it) })   // nothing overlaps or leaves the grid
        }
    }

    /** Walks a HID report descriptor: the report ids it declares, and the usage of each top-level collection. */
    private fun describe(d: ByteArray): Pair<List<Int>, List<Int>> {
        val ids = mutableListOf<Int>()
        val tops = mutableListOf<Int>()
        var i = 0
        var depth = 0
        var page = 0
        var usage = 0
        while (i < d.size) {
            val head = d[i].toInt() and 0xFF
            val size = intArrayOf(0, 1, 2, 4)[head and 3]
            var value = 0
            for (k in 0 until size) value = value or ((d[i + 1 + k].toInt() and 0xFF) shl (8 * k))
            when (head and 0xFC) {
                0x04 -> page = value
                0x08 -> usage = value
                0x84 -> ids += value
                0xA0 -> { if (depth == 0) tops += (page shl 16) or usage; depth++ }
                0xC0 -> depth--
            }
            i += 1 + size
        }
        assertEquals("the items fill the descriptor exactly", d.size, i)
        assertEquals("every collection is closed", 0, depth)
        return ids to tops
    }

    @Test fun whatHostsAreTold() {
        // Generic Desktop keyboard, Generic Desktop mouse, Consumer control: one report each.
        val (ids, tops) = describe(Keys.DESCRIPTOR)
        assertEquals(listOf(Keys.ID_KEYBOARD, Keys.ID_MOUSE, Keys.ID_CONSUMER), ids)
        assertEquals(listOf(0x10006, 0x10002, 0xC0001), tops)
    }
}
