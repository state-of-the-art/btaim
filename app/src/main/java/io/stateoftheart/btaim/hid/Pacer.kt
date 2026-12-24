package io.stateoftheart.btaim.hid

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends the keyboard's states to the host, with the timing some hosts need. Such a host looks
 * at the keyboard now and then instead of following every report, and two things go wrong:
 *
 * - It misses a key that goes down and up between two looks. So every state (a key down, the
 *   key up again) stays for [Timing.pressMs] before the next one follows.
 * - A Bluetooth link that has been quiet for a moment goes to sleep: the host asks for news
 *   only a few times a second, and reports that had to wait arrive together or late. Together,
 *   a key's down and up are one look and the key is lost; a late "up" makes the host repeat
 *   the key. So while keys are in use the last state is said again every [AWAKE_MS], which a
 *   host takes as no change, and before the first key after a pause the link gets [WAKE_MS]
 *   to wake up.
 *
 * A host with neither option set gets every report as it comes and nothing else.
 */
class Pacer(
    private val now: () -> Long,
    /** Sends one keyboard report; false when it did not go out. */
    private val out: (ByteArray) -> Boolean,
    /** What the connected host needs; null when no host is connected. */
    private val host: () -> Timing?,
) {
    /**
     * [pressMs]: how long every state of the keyboard lasts at least; 0 for as it comes.
     * [keepAwake]: the link is kept awake all the time, not only around keys.
     */
    data class Timing(val pressMs: Int, val keepAwake: Boolean)

    /** Guards what goes out: the repeats come from a coroutine of their own and must not overtake a new state. */
    private val lock = Any()

    /** What the host was told last. */
    private var state = ByteArray(8)
    private var changedAt: Long? = null
    private var sentAt: Long? = null

    @Volatile private var awakeUntil = 0L
    private val kick = Channel<Unit>(Channel.CONFLATED)

    /** A host has just connected: nothing has been said to it yet. */
    fun reset() {
        synchronized(lock) { state = ByteArray(8); changedAt = null; sentAt = null }
        awakeUntil = 0
    }

    /** Sends a new state of the keyboard, once the state before has had its time. For one caller at a time. */
    suspend fun send(report: ByteArray) {
        val pace = (host()?.pressMs ?: 0).toLong()
        if (pace > 0) {
            if (quiet() > QUIET_MS) {
                // The link may be asleep. Say the old state again and wait for the host to come back,
                // so that this state gets its own look and the one after it is not late.
                again()
                stayAwake()
                delay(WAKE_MS)
            }
            delay(remaining(pace))
            stayAwake()
        }
        synchronized(lock) {
            if (out(report)) {
                state = report
                changedAt = now()
                sentAt = changedAt
            }
        }
    }

    /** Another report (mouse, media keys) went out: that keeps the link awake as well. */
    fun traffic() {
        synchronized(lock) { sentAt = now() }
    }

    /** Keeps the link awake while the host needs that. Runs until cancelled: one per connection. */
    suspend fun keepAwake() {
        while (true) {
            if (!awakeWanted()) {
                withTimeoutOrNull(IDLE_MS) { kick.receive() }
                continue
            }
            val wait = AWAKE_MS - quiet()
            if (wait > 0) delay(wait) else again()
        }
    }

    private fun awakeWanted(): Boolean {
        val t = host() ?: return false
        if (t.keepAwake) return true
        // Around keys only: for a while after the last one, and for as long as one is down.
        return t.pressMs > 0 && (now() < awakeUntil || synchronized(lock) { state.any { it.toInt() != 0 } })
    }

    private fun stayAwake() {
        awakeUntil = now() + LINGER_MS
        kick.trySend(Unit)
    }

    /** Says the last state once more. */
    private fun again() {
        synchronized(lock) {
            out(state)
            sentAt = now()
        }
    }

    /** How long nothing has gone out. */
    private fun quiet(): Long = synchronized(lock) { sentAt?.let { now() - it } ?: Long.MAX_VALUE }

    /** How long the state sent last still has to stay. */
    private fun remaining(pace: Long): Long = synchronized(lock) { changedAt?.let { (it + pace - now()).coerceAtLeast(0) } ?: 0 }

    companion object {
        /** How often the last state is repeated to keep the link awake. */
        const val AWAKE_MS = 50L

        /** With nothing sent for longer than this, the link is taken to be asleep. */
        const val QUIET_MS = 80L

        /** How long a sleeping link gets to wake up: hosts ask a sleeping keyboard for news about every 225 ms. */
        const val WAKE_MS = 250L

        /** How long after a key the link is still kept awake, for the next key to go out at once. */
        const val LINGER_MS = 3000L

        /** How often an idle [keepAwake] looks whether it is wanted again. */
        private const val IDLE_MS = 1000L
    }
}
