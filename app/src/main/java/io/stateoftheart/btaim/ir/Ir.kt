package io.stateoftheart.btaim.ir

import android.content.Context
import android.hardware.ConsumerIrManager
import android.os.SystemClock
import android.util.Log
import io.stateoftheart.btaim.data.IrCode
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Infrared output through android.hardware.ConsumerIrManager (transmit only: Android has no
 * public API for receiving IR, and most phones, this one included, have no IR receiver).
 */
object Ir {
    /** Protocols that can be entered as address + command. "RAW" is a list of timings. */
    val PROTOCOLS = listOf("NEC", "NECext", "Samsung32", "SIRC", "SIRC15", "SIRC20", "RC5", "RC6", "RAW")

    private var mgr: ConsumerIrManager? = null
    private var toggle = 0

    fun init(ctx: Context) {
        mgr = ctx.getSystemService(ConsumerIrManager::class.java)
    }

    val available: Boolean get() = runCatching { mgr?.hasIrEmitter() == true }.getOrDefault(false)

    /** Carrier ranges the emitter supports, e.g. "30–60 kHz". */
    fun carriers(): String = runCatching {
        mgr?.carrierFrequencies?.joinToString { "${it.minFrequency / 1000}–${it.maxFrequency / 1000} kHz" }
    }.getOrNull().orEmpty()

    /** Sends [code]; returns an error message or null on success. Blocks for the length of the frame. */
    fun transmit(code: IrCode): String? {
        val m = mgr
        if (m == null || !available) return "This phone has no IR emitter"
        val (freq, pattern) = encode(code) ?: return "Invalid IR code"
        return try {
            val t0 = SystemClock.elapsedRealtime()
            synchronized(this) { m.transmit(freq, pattern) }
            Log.i("btaim.Ir", "sent ${code.proto} at $freq Hz: ${pattern.size} timings, ${pattern.sum() / 1000} ms frame, took ${SystemClock.elapsedRealtime() - t0} ms")
            null
        } catch (e: Exception) {
            Log.w("btaim.Ir", "transmit failed", e)
            e.message ?: "IR transmit failed"
        }
    }

    /** Carrier frequency and mark/space timings (µs, mark first) for [code]. */
    fun encode(code: IrCode): Pair<Int, IntArray>? {
        val a = code.addr
        val c = code.cmd
        fun inv(v: Int) = v.inv() and 0xFF
        val (freq, seq) = when (code.proto) {
            "NEC" -> 38000 to spaceCoded(9000, 4500,
                (a and 0xFF).toLong() or (inv(a).toLong() shl 8) or ((c and 0xFF).toLong() shl 16) or (inv(c).toLong() shl 24))
            "NECext" -> 38000 to spaceCoded(9000, 4500, (a and 0xFFFF).toLong() or ((c and 0xFFFF).toLong() shl 16))
            "Samsung32" -> 38000 to spaceCoded(4500, 4500,
                (a and 0xFF).toLong() or ((a and 0xFF).toLong() shl 8) or ((c and 0xFF).toLong() shl 16) or (inv(c).toLong() shl 24))
            "SIRC" -> 40000 to sirc(5, a, c)
            "SIRC15" -> 40000 to sirc(8, a, c)
            "SIRC20" -> 40000 to sirc(13, a, c)
            "RC5" -> 36000 to rc5(a, c, nextToggle())
            "RC6" -> 36000 to rc6(a, c, nextToggle())
            "RAW" -> code.freq to code.raw
            else -> return null
        }
        if (seq.isEmpty() || seq.any { it <= 0 } || freq !in 10_000..100_000) return null
        // Frames longer than ~2 s are rejected by the platform.
        if (seq.sumOf { it.toLong() } > 1_900_000) return null
        return freq to seq.toIntArray()
    }

    // RC5/RC6 flip one bit on every new key press so the receiver can tell repeats from presses.
    private fun nextToggle(): Int { toggle = toggle xor 1; return toggle }

    /** NEC-style pulse distance coding: 32 bits, least significant first. */
    private fun spaceCoded(headMark: Int, headSpace: Int, bits: Long): List<Int> {
        val p = ArrayList<Int>(70)
        p += headMark; p += headSpace
        for (i in 0 until 32) { p += 560; p += if ((bits shr i) and 1L == 1L) 1690 else 560 }
        p += 560; p += 40000
        return p
    }

    /** Sony SIRC: pulse width coding, 7 command bits then the address, frame sent three times. */
    private fun sirc(addrBits: Int, addr: Int, cmd: Int): List<Int> {
        val data = (cmd and 0x7F).toLong() or ((addr.toLong() and ((1L shl addrBits) - 1)) shl 7)
        val frame = ArrayList<Int>()
        frame += 2400; frame += 600
        for (i in 0 until 7 + addrBits) { frame += if ((data shr i) and 1L == 1L) 1200 else 600; frame += 600 }
        frame[frame.lastIndex] = max(45000 - (frame.sum() - 600), 10000) // frames repeat every 45 ms
        return frame + frame + frame
    }

    /** Joins consecutive half-bits of the same level into mark/space runs; leading spaces are dropped. */
    private fun runs(parts: List<Pair<Boolean, Int>>, gap: Int): List<Int> {
        val out = ArrayList<Int>()
        var level = true
        var acc = 0
        for ((l, d) in parts) {
            if (acc == 0) { if (l) { acc = d; level = true }; continue }
            if (l == level) acc += d else { out += acc; level = l; acc = d }
        }
        out += acc
        if (level) out += gap else out[out.lastIndex] = out.last() + gap
        return out
    }

    /** Philips RC5 (RC5X when command > 63): Manchester, 889 µs half-bit, "1" = space then mark. */
    private fun rc5(addr: Int, cmd: Int, toggle: Int): List<Int> {
        val bits = (1 shl 13) or ((if (cmd and 0x40 == 0) 1 else 0) shl 12) or (toggle shl 11) or
            ((addr and 0x1F) shl 6) or (cmd and 0x3F)
        val parts = ArrayList<Pair<Boolean, Int>>()
        for (i in 13 downTo 0) {
            val one = (bits shr i) and 1 == 1
            parts += !one to 889; parts += one to 889
        }
        return runs(parts, 90000)
    }

    /** Philips RC6 mode 0: 444 µs unit, "1" = mark then space, double-width toggle bit. */
    private fun rc6(addr: Int, cmd: Int, toggle: Int): List<Int> {
        val t = 444
        val parts = ArrayList<Pair<Boolean, Int>>()
        fun bit(one: Boolean, w: Int = t) { parts += one to w; parts += !one to w }
        parts += true to 6 * t; parts += false to 2 * t // leader
        bit(true)                                       // start
        repeat(3) { bit(false) }                        // mode 0
        bit(toggle == 1, 2 * t)
        for (i in 7 downTo 0) bit((addr shr i) and 1 == 1)
        for (i in 7 downTo 0) bit((cmd shr i) and 1 == 1)
        return runs(parts, 83000)
    }

    // --- importing codes ----------------------------------------------------------------------

    private val ws = Regex("\\s+")

    /** Pronto Hex ("0000 006D 0022 0002 ...") as found in most online code collections. */
    fun parsePronto(text: String): IrCode? {
        val w = text.trim().split(ws).map { it.toIntOrNull(16) ?: return null }
        if (w.size < 6 || w[0] != 0 || w[1] == 0) return null
        val freq = (1_000_000.0 / (w[1] * 0.241246)).roundToInt()
        val count = (w[2] + w[3]) * 2
        if (count == 0 || w.size < 4 + count) return null
        val unit = 1_000_000.0 / freq
        return IrCode("RAW", freq = freq, raw = w.subList(4, 4 + count).map { max((it * unit).roundToInt(), 1) })
    }

    /** Either Pronto Hex or a plain list of microsecond timings ("9000 4500 560 ..."). */
    fun parseRaw(text: String, freq: Int): IrCode? {
        val tokens = text.trim().split(ws).filter { it.isNotEmpty() }
        if (tokens.size >= 6 && tokens[0] == "0000" && tokens.all { it.length == 4 }) parsePronto(text)?.let { return it }
        val nums = Regex("\\d+").findAll(text).mapNotNull { it.value.toIntOrNull() }.filter { it > 0 }.toList()
        return if (nums.size >= 2) IrCode("RAW", freq = freq, raw = nums) else null
    }

    /**
     * Flipper Zero ".ir" file (the format of the public Flipper-IRDB collection):
     * named signals, each either "parsed" (protocol/address/command) or "raw" (frequency/data).
     * Signals in protocols this app cannot encode are skipped.
     */
    fun parseFlipper(text: String): List<Pair<String, IrCode>> {
        val out = ArrayList<Pair<String, IrCode>>()
        var cur = HashMap<String, String>()
        fun flush() {
            val name = cur["name"]
            if (name != null) flipperCode(cur)?.let { out += name to it }
            cur = HashMap()
        }
        for (line in text.lineSequence()) {
            val l = line.trim()
            if (l.startsWith("#")) { flush(); continue }
            val i = l.indexOf(':')
            if (i <= 0) continue
            val k = l.substring(0, i).trim()
            if (k == "name" && cur.containsKey("name")) flush()
            cur[k] = l.substring(i + 1).trim()
        }
        flush()
        return out
    }

    private fun flipperCode(m: Map<String, String>): IrCode? {
        if (m["type"] == "raw") {
            val data = m["data"]?.split(ws)?.mapNotNull { it.toIntOrNull() }?.filter { it > 0 } ?: return null
            if (data.size < 2) return null
            return IrCode("RAW", freq = m["frequency"]?.toIntOrNull() ?: 38000, raw = data)
        }
        val proto = m["protocol"] ?: return null
        // Values are written as little-endian hex bytes: "04 00 00 00".
        fun le(s: String?): Int = s?.split(ws)?.mapNotNull { it.toIntOrNull(16) }
            ?.foldIndexed(0) { i, acc, b -> if (i < 4) acc or (b shl (8 * i)) else acc } ?: 0
        val addr = le(m["address"])
        val cmd = le(m["command"])
        if (proto.equals("RC5X", true)) return IrCode("RC5", addr, cmd or 0x40)
        val known = PROTOCOLS.firstOrNull { it != "RAW" && it.equals(proto, true) } ?: return null
        return IrCode(known, addr, cmd)
    }
}
