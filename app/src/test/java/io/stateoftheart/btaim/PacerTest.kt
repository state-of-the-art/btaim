package io.stateoftheart.btaim

import io.stateoftheart.btaim.hid.Pacer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What reaches the host, and when, for each kind of host. Time is the test's own: nothing really waits. */
@OptIn(ExperimentalCoroutinesApi::class)
class PacerTest {
    private val up = ByteArray(8)
    private fun down(key: Int) = ByteArray(8).also { it[2] = key.toByte() }

    /** One report on its way to the host: when it went out and the key it holds down (0: none). */
    private data class Sent(val at: Long, val key: Int)

    private class Link(scope: TestScope, var timing: Pacer.Timing?) {
        val sent = mutableListOf<Sent>()
        val pacer = Pacer({ scope.currentTime }, { r -> sent += Sent(scope.currentTime, r[2].toInt()); true }, { timing })

        init { scope.backgroundScope.launch { pacer.keepAwake() } }

        /** The reports that told the host something new, without the repeats in between. */
        fun changes(): List<Sent> = sent.filterIndexed { i, s -> i == 0 || sent[i - 1].key != s.key }

        /** The longest the link was quiet between [from] and [to]. */
        fun longestGap(from: Long, to: Long): Long = (listOf(from) + sent.map { it.at }.filter { it in from..to } + to).zipWithNext { a, b -> b - a }.max()
    }

    /** A key the way typed text presses it: down, a moment, up. */
    private suspend fun Link.stroke(key: Int) {
        pacer.send(ByteArray(8).also { it[2] = key.toByte() })
        delay(8)
        pacer.send(ByteArray(8))
        delay(8)
    }

    @Test fun ordinaryHostGetsKeysAsTheyCome() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 0, keepAwake = false))
        link.stroke(4)
        link.stroke(5)
        delay(10_000)
        assertEquals(listOf(Sent(0, 4), Sent(8, 0), Sent(16, 5), Sent(24, 0)), link.sent)
    }

    @Test fun noHostNoDelays() = runTest {
        val link = Link(this, null)
        link.stroke(4)
        assertEquals(16L, currentTime)
    }

    @Test fun firstKeyAfterPauseWaitsForTheLinkThenLastsItsTime() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 80, keepAwake = false))
        link.stroke(4)
        delay(10_000)
        // The link is woken with the state the host already knows, and only then the key goes down.
        assertEquals(Sent(0, 0), link.sent.first())
        assertEquals(listOf(Sent(0, 0), Sent(250, 4), Sent(330, 0)), link.changes())
        // While the key is on its way nothing leaves the link quiet long enough to fall asleep again.
        assertTrue(link.longestGap(0, 330 + Pacer.LINGER_MS) <= Pacer.AWAKE_MS)
        // And some seconds after the last key the phone stops talking.
        assertTrue(link.sent.last().at <= 330 + Pacer.LINGER_MS + Pacer.AWAKE_MS)
        assertEquals("the last thing the host hears is that the key is up", 0, link.sent.last().key)
    }

    @Test fun typingKeepsEveryStateForItsTime() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 80, keepAwake = false))
        for (k in listOf(4, 4, 5)) link.stroke(k)
        delay(10_000)
        // The same letter twice: the host must see it come up in between.
        assertEquals(
            listOf(Sent(0, 0), Sent(250, 4), Sent(330, 0), Sent(410, 4), Sent(490, 0), Sent(570, 5), Sent(650, 0)),
            link.changes(),
        )
        assertTrue(link.longestGap(0, 650) <= Pacer.AWAKE_MS)
    }

    @Test fun nextKeySoonAfterGoesOutAtOnce() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 80, keepAwake = false))
        link.stroke(4)                    // down at 250, up at 330
        delay(1_000)
        val t = currentTime
        link.stroke(5)
        delay(10_000)
        assertEquals(listOf(Sent(t, 5), Sent(t + 80, 0)), link.changes().takeLast(2))
    }

    @Test fun keyAfterLongPauseWakesTheLinkAgain() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 80, keepAwake = false))
        link.stroke(4)
        delay(20_000)
        val t = currentTime
        link.stroke(5)
        delay(10_000)
        assertEquals(listOf(Sent(t + 250, 5), Sent(t + 330, 0)), link.changes().takeLast(2))
    }

    @Test fun heldKeyKeepsTheLinkAwakeUntilItIsReleased() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 80, keepAwake = false))
        link.pacer.send(down(4))          // a button held with a finger: down at 250
        delay(8_000)
        val t = currentTime
        link.pacer.send(up)
        delay(10_000)
        assertEquals(listOf(Sent(0, 0), Sent(250, 4), Sent(t, 0)), link.changes())
        assertTrue(link.longestGap(0, t) <= Pacer.AWAKE_MS)
    }

    @Test fun shortTapOnAButtonIsStretched() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 100, keepAwake = true))
        delay(5_000)
        val t = currentTime
        link.pacer.send(down(4))
        delay(30)                         // the finger is gone after 30 ms
        link.pacer.send(up)
        assertEquals(listOf(Sent(t, 4), Sent(t + 100, 0)), link.changes().takeLast(2))
    }

    @Test fun keptAwakeHostHearsFromTheKeyboardAllTheTime() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 0, keepAwake = true))
        delay(5_000)
        val t = currentTime
        link.stroke(4)                    // no shortest press set: as it comes
        delay(5_000)
        assertEquals(listOf(Sent(t, 4), Sent(t + 8, 0)), link.changes().takeLast(2))
        assertTrue(link.longestGap(1_000, 10_000) <= Pacer.AWAKE_MS)
        assertEquals(0, link.sent.last().key)
    }

    @Test fun mouseTrafficCountsAsAwake() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 80, keepAwake = false))
        delay(5_000)
        link.pacer.traffic()              // the touchpad moved the pointer a moment ago
        delay(40)
        val t = currentTime
        link.stroke(4)
        assertEquals(Sent(t, 4), link.changes().first())
    }

    @Test fun optionsSwitchedOffStopTheRepeats() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 0, keepAwake = true))
        delay(3_000)
        link.timing = Pacer.Timing(pressMs = 0, keepAwake = false)
        delay(2_000)
        val n = link.sent.size
        delay(10_000)
        assertEquals(n, link.sent.size)
    }

    @Test fun newConnectionStartsFromScratch() = runTest {
        val link = Link(this, Pacer.Timing(pressMs = 80, keepAwake = false))
        link.pacer.send(down(4))
        delay(500)
        link.pacer.reset()                // the host went away with the key down and came back
        link.sent.clear()
        delay(5_000)
        assertTrue("nothing is repeated to a host that was told nothing", link.sent.isEmpty())
    }
}
