package io.stateoftheart.btaim.hid

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import io.stateoftheart.btaim.App
import io.stateoftheart.btaim.data.Store
import io.stateoftheart.btaim.data.withKnownTiming
import io.stateoftheart.btaim.root.Props
import io.stateoftheart.btaim.root.Root
import io.stateoftheart.btaim.root.RootOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.io.File

/**
 * Pairing as a plain HID device, with a host that wants the keyboard and mouse alone. A
 * PlayStation 5 reads the list of services the phone offers over Bluetooth before it pairs, and
 * turns the phone away when it finds audio, phone book, file transfer or GATT next to the
 * keyboard. So for the time of pairing those services are switched off, through the Bluetooth
 * stack's own system properties, and switched back on once the host has connected: the pairing
 * keeps working afterwards.
 *
 * Changing the properties takes root (see [Root]) and each change a restart of Bluetooth.
 * The phone is never left like that on purpose: the services come back by themselves when a host
 * has paired, when the user leaves, when nobody pairs for [WAIT_MS], and, since what was changed
 * is written down first, the next time the app is opened after it got closed half way. A restart
 * of the phone puts everything back as well: the changes are not permanent.
 */
object SoloPairing {
    /** What the app can be busy with: switching the other services off, or back on. */
    enum class Step { OFF, BACK }

    sealed interface State {
        data object Idle : State

        /** The app is busy with [step]; [text] says with what. In [Step.BACK], [host] is the one that has just paired, if any. */
        data class Working(val step: Step, val text: String, val host: String? = null) : State

        /**
         * The other services are off and it is the user's turn: make the phone visible, pair on the
         * host. [note] tells of a host that came and went again.
         */
        data class Waiting(val note: String? = null) : State

        /** [host] has connected, and the app watches whether it stays. */
        data class Checking(val host: String) : State

        /**
         * [host] is paired and the other services are back on. [connected] says whether it took the
         * phone back after that; [pressMs] is the shortest key press it was given, 0 for none.
         */
        data class Done(val host: String, val connected: Boolean, val pressMs: Int) : State

        /**
         * It ended without a pairing; [message] says how. With [servicesOff] the other services are
         * still off, and [stop] is worth another try.
         */
        data class Failed(val message: String, val servicesOff: Boolean) : State
    }

    /** What was changed, to put it back: the service switches that were on, and GATT over classic Bluetooth as it was. */
    @Serializable
    private data class Saved(val boot: Int, val props: Map<String, String>, val gatt: String? = null)

    private class Problem(message: String) : Exception(message)

    private const val TAG = "btaim.Solo"
    private const val FILE = "solo-pairing.json"

    /** How long the phone waits for a host before it switches its services back on by itself. */
    private const val WAIT_MS = 10 * 60_000L

    /** How long a new host has to stay connected to count as paired: a host that refuses the phone drops it at once. */
    const val SETTLE_MS = 5_000L

    /**
     * How long Bluetooth is left alone after its restart before the user is asked to go on. Right
     * after it has come up the phone does not answer a host yet, and a visibility asked for that
     * early does not last.
     */
    private const val READY_MS = 8_000L

    /**
     * How long the app may be out of sight before that counts as leaving. The questions of the
     * system and of the root manager cover it for a moment, which must not end the pairing.
     */
    private const val AWAY_MS = 60_000L

    /** How long the host gets to take the phone back after the last restart of Bluetooth. */
    private const val RETURN_MS = 12_000L

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    /** True from the start until the app is putting the services back anyway: leaving then means [stop]. */
    fun underWay(s: State): Boolean = s is State.Waiting || s is State.Checking || (s is State.Working && s.step == Step.OFF)

    fun init(ctx: Context) {
        app = ctx.applicationContext
        val saved = load() ?: return
        if (saved.boot != bootCount()) {
            // The phone has been restarted since: its services are back as they were.
            file().delete()
            return
        }
        // The app was closed half way and the services are still off. They are put back once the app
        // is looked at: that may take a question about root access, which needs someone to answer it.
        Hid.waitForHost = true
        _state.value = State.Working(Step.BACK, "The app was closed while the phone's other Bluetooth services were off. Switching them back on…")
        inBackground {
            App.visible.first { it }
            end(null, "The app was closed while a pairing was under way. The phone's other Bluetooth services are back on.", quiet = true)
        }
    }

    /** Switches the other services off, asking for root first where that is still open, and waits for a host to pair. */
    fun start() = inBackground { begin() }

    /** Switches the other services back on, whatever was under way. */
    fun stop() = inBackground { end(null, null) }

    /** The user has seen how it ended. */
    fun dismiss() {
        val s = _state.value
        if (s is State.Done || (s is State.Failed && !s.servicesOff)) _state.value = State.Idle
    }

    /** One thing at a time: what was under way is stopped, and has let go of root, before [block] starts. */
    private fun inBackground(block: suspend () -> Unit) {
        val before = job
        job = scope.launch {
            before?.cancelAndJoin()
            block()
        }
    }

    private suspend fun begin() {
        _state.value = State.Working(Step.OFF, "Getting root access…")
        val before = Hid.bondedAddresses()
        Hid.watchPairings()
        try {
            Root.use { root ->
                _state.value = State.Working(Step.OFF, "Looking at the phone's Bluetooth services…")
                val others = Props.othersOn(Props.parseLines(root.properties(Props.PROFILES)))
                if (others.isEmpty()) throw Problem("This phone has no switches for its Bluetooth services; they came with Android 13.")
                val gatt = Props.parseLines(root.properties(Props.GATT_CLASSIC))[Props.GATT_CLASSIC]
                save(Saved(bootCount(), others.associateWith { "true" }, gatt))
                _state.value = State.Working(Step.OFF, "Switching the other Bluetooth services off…")
                // From here on the phone calls no host by itself: it is there for a new one.
                Hid.waitForHost = true
                for (name in others) if (!root.setProperty(name, "false")) throw Problem("The phone did not let $name be switched off.")
                if (!root.setProperty(Props.GATT_CLASSIC, "false")) throw Problem("The phone did not let ${Props.GATT_CLASSIC} be switched off.")
                restartBluetooth(root, Step.OFF)
            }
            awaitKeyboard()
            _state.value = State.Working(Step.OFF, "Waiting for Bluetooth to be ready…")
            delay(READY_MS)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "could not start", e)
            val back = load() == null || runCatching { restore() }.onFailure { Log.w(TAG, "could not put back", it) }.isSuccess
            _state.value = State.Failed(reason(e) + if (back) "" else " The phone's other Bluetooth services are still off.", servicesOff = !back)
            return
        }
        wait(before)
    }

    /**
     * Waits for a host the phone was not paired with when [before] was taken, or one that has
     * paired anew since, and for it to stay connected; then puts the services back. So it does when
     * nobody comes, and when the user has left the app.
     */
    private suspend fun wait(before: Set<String>) {
        _state.value = State.Waiting()
        val started = SystemClock.elapsedRealtime()
        var hidden = 0L // since when the app is out of sight; 0 while it is on screen
        var host: DeviceInfo? = null // the new host that is connected now
        var since = 0L
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (App.visible.value) hidden = 0L else if (hidden == 0L) hidden = now
            if (hidden != 0L && now - hidden >= AWAY_MS) {
                return end(null, "The pairing was stopped because the app was left. The phone's other Bluetooth services are back on.")
            }
            val s = Hid.state.value
            val d = s.device?.takeIf { s.conn == Conn.CONNECTED }
            val h = host
            when {
                d == null -> {
                    if (h != null) {
                        // It came and went: what a host does that will not have the phone.
                        host = null
                        _state.value = State.Waiting("${h.name} connected and dropped the phone again.")
                    }
                    if (now - started >= WAIT_MS) {
                        return end(null, "No host paired with the phone in ten minutes. Its other Bluetooth services are back on.")
                    }
                }
                h != null && h.address == d.address -> if (now - since >= SETTLE_MS) return end(h, null)
                d.address in before && !Hid.pairedAnew(d.address) -> {
                    // A host from before came back by itself. Not now: the keyboard takes one host at a time.
                    // Should it be the host the user is at, with an old pairing left on the phone, this says what to do.
                    onMain { Hid.disconnect() }
                    _state.value = State.Waiting(
                        "${d.name} was turned away: the phone is paired with it from before. To pair it anew, remove that pairing on the phone and on the host first."
                    )
                    withTimeoutOrNull(5_000) { Hid.state.first { it.conn != Conn.CONNECTED } }
                }
                else -> {
                    host = d
                    since = now
                    _state.value = State.Checking(d.name)
                }
            }
            delay(200)
        }
    }

    /**
     * Switches the other services back on. With [host], the one that has just paired, it is
     * connected again after that. Without one, [note] says why it ended; no note, when the user
     * stopped it. [quiet] keeps the text that is on screen while the services are put back.
     */
    private suspend fun end(host: DeviceInfo?, note: String?, quiet: Boolean = false) {
        if (!quiet) _state.value = State.Working(Step.BACK, "Switching the other Bluetooth services back on…", host?.name)
        try {
            restore(host)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "could not put back", e)
            _state.value = State.Failed(reason(e) + " The phone's other Bluetooth services are still off.", servicesOff = true)
            return
        }
        if (host == null) {
            _state.value = if (note != null) State.Failed(note, servicesOff = false) else State.Idle
            return
        }
        // A host that is known to need its own key timing gets it, unless the user has set something already.
        Store.updateDevice(host.address) { if (it.pressMs == 0 && !it.keepAwake) it.withKnownTiming() else it }
        _state.value = State.Working(Step.BACK, "Connecting to ${host.name} again…", host.name)
        // The restart of Bluetooth dropped the host. It takes the phone back without pairing again.
        // The keyboard was held back from calling anyone by itself, so this is the only call; unless the host was faster.
        onMain { if (Hid.state.value.conn == Conn.DISCONNECTED) Hid.connect(host.address) }
        val connected = withTimeoutOrNull(RETURN_MS) { Hid.state.first { it.conn == Conn.CONNECTED && it.device?.address == host.address } } != null
        val known = Store.devices.value.firstOrNull { it.address == host.address }
        _state.value = State.Done(host.name, connected, known?.pressMs ?: 0)
    }

    /**
     * Puts the services back as they were written down. With [next] the keyboard calls no host by
     * itself when it comes back after the restart: the caller has that one to call.
     */
    private suspend fun restore(next: DeviceInfo? = null) {
        val saved = load()
        if (saved == null) {
            Hid.waitForHost = false
            return
        }
        Root.use { root ->
            val stuck = saved.props.filter { (name, value) -> !root.setProperty(name, value) }.keys
            val gatt = saved.gatt
            // The property was not there before: best removed again, and where the phone cannot do that, "true" says the same.
            val gattBack = if (gatt == null) root.removeProperty(Props.GATT_CLASSIC) || root.setProperty(Props.GATT_CLASSIC, "true")
            else root.setProperty(Props.GATT_CLASSIC, gatt)
            if (stuck.isNotEmpty() || !gattBack) throw Problem("The phone did not let ${(stuck + listOfNotNull(Props.GATT_CLASSIC.takeIf { !gattBack })).joinToString()} be switched back on.")
            Hid.waitForHost = next != null
            restartBluetooth(root, Step.BACK, next?.name)
        }
        file().delete()
        awaitKeyboard()
        Hid.waitForHost = false
    }

    /** Bluetooth reads its service switches when it starts. */
    private suspend fun restartBluetooth(root: RootOps, step: Step, host: String? = null) {
        _state.value = State.Working(step, "Restarting Bluetooth…", host)
        if (!root.bluetooth(false)) throw Problem("Bluetooth could not be switched off.")
        if (!awaitAdapter(BluetoothAdapter.STATE_OFF, 20_000)) throw Problem("Bluetooth did not switch off.")
        delay(1_500)
        if (!root.bluetooth(true) || !awaitAdapter(BluetoothAdapter.STATE_ON, 30_000)) {
            throw Problem("Bluetooth did not come back on. Switch it on in the phone's settings.")
        }
    }

    private suspend fun awaitAdapter(state: Int, ms: Long): Boolean =
        withTimeoutOrNull(ms) { while (Hid.adapterState() != state) delay(200); true } ?: false

    private suspend fun awaitKeyboard() {
        onMain { Hid.start() }
        withTimeoutOrNull(15_000) { Hid.state.first { it.registered } }
            ?: throw Problem("Bluetooth is back on, but the keyboard did not start.")
    }

    /**
     * The keyboard is told what to do on the main thread, like everywhere else in the app. Bluetooth
     * coming back on starts it there as well, and two starts at the same moment would be two keyboards.
     */
    private suspend fun onMain(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    private fun reason(e: Throwable): String = when (e) {
        is Problem -> e.message.orEmpty()
        is Root.Refused -> e.message.orEmpty()
        else -> "Root access did not work (${e.message ?: e.javaClass.simpleName})."
    }

    private fun bootCount(): Int = runCatching { Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT) }.getOrDefault(0)

    private fun file() = File(app.filesDir, FILE)

    private fun load(): Saved? = runCatching { file().takeIf { it.exists() }?.readText()?.let { Store.json.decodeFromString(Saved.serializer(), it) } }.getOrNull()

    private fun save(saved: Saved) = file().writeText(Store.json.encodeToString(Saved.serializer(), saved))
}
