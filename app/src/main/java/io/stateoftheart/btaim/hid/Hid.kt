package io.stateoftheart.btaim.hid

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import io.stateoftheart.btaim.data.Combo
import io.stateoftheart.btaim.data.KnownDevice
import io.stateoftheart.btaim.App
import io.stateoftheart.btaim.data.Store
import io.stateoftheart.btaim.data.firstKeymaps
import io.stateoftheart.btaim.data.isEmpty
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class Conn { DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING }

data class DeviceInfo(val address: String, val name: String)

data class HidState(
    val supported: Boolean = true,
    val permitted: Boolean = false,
    val btOn: Boolean = false,
    /** Our HID service record is registered with the Bluetooth stack: hosts can see a keyboard/mouse. */
    val registered: Boolean = false,
    val device: DeviceInfo? = null,
    val conn: Conn = Conn.DISCONNECTED,
    /** While connecting: the two devices are being paired first (system dialogs ask to confirm). */
    val pairing: Boolean = false,
    val message: String? = null,
)

/**
 * The phone as a Bluetooth keyboard + mouse. Owns the connection state and turns
 * "hold these keys", "move the pointer", "type this text" into HID reports for the current host.
 */
@SuppressLint("MissingPermission")
object Hid {
    private const val TAG = "btaim.Hid"

    /** Pause after a layout hotkey before the next key. */
    private const val SWITCH_MS = 150L

    /** How long the user gets to confirm a pairing before the app stops waiting. */
    private const val PAIR_TIMEOUT_MS = 60_000L

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** All reports go through this queue so that typing, macros and held keys never interleave. */
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    private val _state = MutableStateFlow(HidState())
    val state: StateFlow<HidState> = _state

    @Volatile private var transport: ClassicTransport? = null
    @Volatile private var current: BluetoothDevice? = null
    @Volatile private var pending: BluetoothDevice? = null

    /** The device being paired on the way to connecting to it. */
    @Volatile private var bonding: BluetoothDevice? = null
    private var bondTimeout: Job? = null
    private var receiverRegistered = false
    private var autoConnectDone = false

    /** While set, the phone calls no host by itself when Bluetooth comes up: it is waiting for a new one. See [SoloPairing]. */
    @Volatile var waitForHost = false

    /** The last try to register the keyboard ended without it (as opposed to: is still under way). */
    @Volatile private var refused = false

    // Report state. Touched only from the queue consumer.
    private val keyHolds = LinkedHashMap<String, Pair<Int, List<Int>>>()
    private val buttonHolds = LinkedHashMap<String, Int>()
    private val layout = LayoutTracker()
    /** Sends the keyboard's reports, with the timing the connected host is set to. */
    private val pacer = Pacer(SystemClock::elapsedRealtime, ::sendKeyboardReport, ::timing)
    private var awake: Job? = null

    private val _hostLayout = MutableStateFlow(0)

    /** The keyboard layout the host is believed to be in: an index into its [KnownDevice.usableKeymaps]. */
    val hostLayout: StateFlow<Int> = _hostLayout

    private val _typing = MutableStateFlow(0)

    /** How many characters of text are still waiting to be typed on the host. */
    val typing: StateFlow<Int> = _typing

    /** Bumped by [stopTyping]: text queued under an older number is dropped. */
    @Volatile private var typingRun = 0

    /** A one-off remark for the user, e.g. a character no key can type. The UI shows it and sets it back to null. */
    val notice = MutableStateFlow<String?>(null)

    private val adapter: BluetoothAdapter?
        get() = app.getSystemService(BluetoothManager::class.java)?.adapter

    fun init(ctx: Context) {
        app = ctx.applicationContext
        scope.launch { for (job in queue) runCatching { job() }.onFailure { Log.w(TAG, "report failed", it) } }
    }

    fun hasPermission(): Boolean = Build.VERSION.SDK_INT < 31 ||
        app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    // --- lifecycle ---------------------------------------------------------------------------

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)) {
                // Not after the keyboard was stopped for good: this receiver lives as long as the app's process does.
                BluetoothAdapter.STATE_ON -> if (!parked) start()
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    stop()
                    _state.update { it.copy(btOn = false) }
                }
            }
        }
    }

    /** Hosts that went through pairing since [watchPairings], whoever started it. */
    private val pairings: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Starts noting which hosts pair with the phone from now on. */
    fun watchPairings() = pairings.clear()

    /** True for a host that has paired since [watchPairings]: also one the phone knew before and that paired anew. */
    fun pairedAnew(address: String): Boolean = address in pairings

    /** The outcome of a pairing started by [open]; and for [pairedAnew], every pairing there is. */
    private val bondReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val dev = deviceOf(i) ?: return
            val bond = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
            if (bond == BluetoothDevice.BOND_BONDING || bond == BluetoothDevice.BOND_BONDED) pairings.add(dev.address)
            if (dev.address != bonding?.address) return
            when (bond) {
                BluetoothDevice.BOND_BONDED -> {
                    bonding = null
                    bondTimeout?.cancel()
                    Log.i(TAG, "paired")
                    // The name is known by now, an address typed in by hand had none.
                    _state.update { if (it.device?.address == dev.address) it.copy(pairing = false, device = DeviceInfo(dev.address, nameOf(dev))) else it }
                    scope.launch {
                        // Many hosts connect by themselves right after pairing; only call if they do not.
                        delay(1500)
                        val st = _state.value
                        if (current == null && st.device?.address == dev.address && st.conn == Conn.CONNECTING && transport?.connect(dev) != true) {
                            failed(dev, "Paired, but could not connect to ${nameOf(dev)}")
                        }
                    }
                }
                BluetoothDevice.BOND_NONE -> {
                    bonding = null
                    bondTimeout?.cancel()
                    failed(dev, "Pairing with ${nameOf(dev)} was not completed")
                }
            }
        }
    }

    internal fun deviceOf(i: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    /** Registers the HID service with the Bluetooth stack. Safe to call repeatedly. */
    /**
     * The keyboard was stopped for good, by the notification's button or for want of use. Bluetooth
     * switching on again does not bring it back then; [start] does, which the app calls when opened.
     */
    private var parked = false

    /** Stops the keyboard until the app is opened again. */
    fun park() {
        parked = true
        stop()
    }

    fun start() {
        parked = false
        val a = adapter
        if (a == null) {
            _state.update { it.copy(supported = false) }
            return
        }
        val perm = hasPermission()
        _state.update { it.copy(permitted = perm, btOn = a.isEnabled) }
        if (!receiverRegistered) {
            val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(btReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(btReceiver, filter)
            // Sent by the Bluetooth stack, which is not the system process, so this one has to be
            // "exported"; other apps still cannot send it, the action is reserved for the system.
            val bonds = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(bondReceiver, bonds, Context.RECEIVER_EXPORTED)
            else app.registerReceiver(bondReceiver, bonds)
            receiverRegistered = true
        }
        if (perm && a.isEnabled) {
            if (transport != null && refused) {
                // Only one app at a time can be the phone's Bluetooth keyboard. If another one held
                // that role last time, it may be free by now: start over instead of waiting forever.
                transport?.stop()
                transport = null
            }
            if (transport == null) {
                refused = false
                autoConnectDone = false
                transport = ClassicTransport(app, a, ::onRegistered, ::onConnection).also { it.start() }
            }
        }
    }

    fun stop() {
        transport?.stop()
        transport = null
        current = null
        pending = null
        bonding = null
        bondTimeout?.cancel()
        awake?.cancel()
        _state.update { it.copy(registered = false, conn = Conn.DISCONNECTED, pairing = false) }
    }

    private fun onRegistered(registered: Boolean, connected: List<BluetoothDevice>) {
        Log.i(TAG, "registered=$registered connected=${connected.size}")
        refused = !registered
        _state.update { it.copy(registered = registered, message = if (registered) null else it.message) }
        if (!registered) return
        connected.firstOrNull()?.let { onConnection(it, BluetoothProfile.STATE_CONNECTED); return }
        val s = Store.settings.value
        if (!waitForHost && !autoConnectDone && s.autoConnect && s.lastDevice.isNotEmpty() && current == null) {
            autoConnectDone = true
            connect(s.lastDevice)
        }
    }

    /** True while the app is dropping [dev] in order to connect to another device. */
    private fun switching(dev: BluetoothDevice): Boolean = pending.let { it != null && it.address != dev.address }

    private fun onConnection(dev: BluetoothDevice, st: Int) {
        val info = DeviceInfo(dev.address, nameOf(dev))
        Log.i(TAG, "connection ${info.name} state=$st")
        when (st) {
            BluetoothProfile.STATE_CONNECTED -> {
                current = dev
                pending = null
                Store.rememberDevice(info.address, info.name)
                if (bonding?.address == dev.address) { bonding = null; bondTimeout?.cancel() }
                _state.update { it.copy(device = info, conn = Conn.CONNECTED, pairing = false, message = null) }
                awake?.cancel()
                pacer.reset()
                awake = scope.launch { pacer.keepAwake() }
                enqueue {
                    keyHolds.clear(); buttonHolds.clear()
                    layout.reset(); _hostLayout.value = 0
                    sendKeyboard(); sendMouse(0, 0, 0, 0)
                }
            }
            // While the app is leaving one host for another ([pending]), the status line belongs to the
            // new one: the old host going away must not take it back.
            BluetoothProfile.STATE_CONNECTING -> if (switching(dev)) Unit else _state.update { it.copy(device = info, conn = Conn.CONNECTING) }
            BluetoothProfile.STATE_DISCONNECTING -> if (switching(dev)) Unit else _state.update { it.copy(device = info, conn = Conn.DISCONNECTING) }
            else -> {
                val wasConnecting = _state.value.conn == Conn.CONNECTING && _state.value.device?.address == dev.address
                if (current?.address == dev.address) { current = null; awake?.cancel() }
                val next = pending
                if (next != null && next.address != dev.address) {
                    pending = null
                    _state.update { it.copy(device = DeviceInfo(next.address, nameOf(next)), conn = Conn.CONNECTING, pairing = false, message = null) }
                    open(next)
                } else if (bonding?.address == dev.address) {
                    // Still pairing with it: the outcome of that decides, not this.
                } else if (_state.value.device?.address == dev.address) {
                    _state.update {
                        it.copy(conn = Conn.DISCONNECTED, pairing = false, message = if (wasConnecting) "Could not connect to ${info.name}" else null)
                    }
                }
            }
        }
    }

    // --- devices -----------------------------------------------------------------------------

    private fun nameOf(dev: BluetoothDevice): String {
        // A remembered name wins (the user may have renamed the host), unless it is only the address.
        val known = Store.devices.value.firstOrNull { it.address == dev.address }?.name?.takeIf { it != dev.address }
        val reported = runCatching { dev.name }.getOrNull()
        return known ?: reported?.takeIf { it.isNotBlank() } ?: dev.address
    }

    /** Devices paired with the phone in system settings that could be HID hosts. */
    fun bondedDevices(): List<DeviceInfo> = runCatching {
        if (!hasPermission()) emptyList()
        else adapter?.bondedDevices.orEmpty().filter(::canBeHost)
            .map { DeviceInfo(it.address, runCatching { it.name }.getOrNull() ?: it.address) }
    }.getOrDefault(emptyList())

    /** The addresses of everything paired with the phone. */
    fun bondedAddresses(): Set<String> = runCatching {
        if (!hasPermission()) emptySet() else adapter?.bondedDevices.orEmpty().map { it.address }.toSet()
    }.getOrDefault(emptySet())

    /** One of BluetoothAdapter's STATE_ values. */
    fun adapterState(): Int = runCatching { adapter?.state }.getOrNull() ?: BluetoothAdapter.STATE_OFF

    /** Leaves out what is obviously an accessory: BLE-only gadgets, pens, watches, headphones. */
    internal fun canBeHost(d: BluetoothDevice, known: BluetoothClass? = null): Boolean {
        if (runCatching { d.type }.getOrNull() == BluetoothDevice.DEVICE_TYPE_LE) return false
        val cls = known ?: runCatching { d.bluetoothClass }.getOrNull() ?: return true
        return when (cls.majorDeviceClass) {
            BluetoothClass.Device.Major.PERIPHERAL, BluetoothClass.Device.Major.WEARABLE,
            BluetoothClass.Device.Major.HEALTH, BluetoothClass.Device.Major.IMAGING -> false
            BluetoothClass.Device.Major.AUDIO_VIDEO -> cls.deviceClass in setOf(
                BluetoothClass.Device.AUDIO_VIDEO_SET_TOP_BOX, BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER,
                BluetoothClass.Device.AUDIO_VIDEO_VIDEO_MONITOR, BluetoothClass.Device.AUDIO_VIDEO_VIDEO_GAMING_TOY,
                BluetoothClass.Device.AUDIO_VIDEO_VCR, BluetoothClass.Device.AUDIO_VIDEO_UNCATEGORIZED,
            )
            else -> true
        }
    }

    fun localName(): String = runCatching { if (hasPermission()) adapter?.name else null }.getOrNull() ?: "this phone"

    /** Renames a remembered host; the status line follows if it shows that host. */
    fun rename(address: String, name: String) {
        Store.renameDevice(address, name)
        _state.update { s -> if (s.device?.address == address) s.copy(device = s.device.copy(name = name)) else s }
    }

    /** Drops a remembered host; a host that is not connected also leaves the status line. */
    fun forget(address: String) {
        Store.forgetDevice(address)
        _state.update { if (it.device?.address == address && it.conn == Conn.DISCONNECTED) it.copy(device = null, message = null) else it }
    }

    fun connect(address: String) {
        val t = transport
        if (t == null || !_state.value.registered) {
            _state.update { it.copy(message = "The Bluetooth keyboard is not active yet") }
            return
        }
        val dev = runCatching { adapter?.getRemoteDevice(address.uppercase()) }.getOrNull()
        if (dev == null) {
            _state.update { it.copy(message = "“$address” is not a Bluetooth address") }
            return
        }
        val cur = current
        if (cur?.address == dev.address && _state.value.conn == Conn.CONNECTED) return
        bonding = null
        bondTimeout?.cancel()
        _state.update { it.copy(device = DeviceInfo(dev.address, nameOf(dev)), conn = Conn.CONNECTING, pairing = false, message = null) }
        if (cur != null && cur.address != dev.address) {
            // One host at a time: drop the current one, connect when it is gone.
            pending = dev
            t.disconnect(cur)
        } else open(dev)
    }

    /**
     * Connects to [dev]. A device the phone is not paired with yet is paired first: the system
     * shows its dialog here and the other device asks on its side, then [bondReceiver] goes on.
     */
    private fun open(dev: BluetoothDevice) {
        val bond = runCatching { dev.bondState }.getOrDefault(BluetoothDevice.BOND_NONE)
        if (bond == BluetoothDevice.BOND_BONDED) {
            if (transport?.connect(dev) != true) failed(dev, "Could not connect to ${nameOf(dev)}")
            return
        }
        // BOND_BONDING means a pairing is under way already (the other side started it): wait for it.
        if (bond == BluetoothDevice.BOND_NONE && !runCatching { dev.createBond() }.getOrDefault(false)) {
            // Some stacks refuse to pair on request but do it as part of connecting.
            if (transport?.connect(dev) != true) failed(dev, "Could not start pairing with ${nameOf(dev)}")
            return
        }
        Log.i(TAG, "pairing")
        bonding = dev
        _state.update { it.copy(pairing = true) }
        bondTimeout?.cancel()
        bondTimeout = scope.launch {
            delay(PAIR_TIMEOUT_MS)
            if (bonding?.address == dev.address) {
                bonding = null
                failed(dev, "Pairing with ${nameOf(dev)} was not completed")
            }
        }
    }

    private fun failed(dev: BluetoothDevice, message: String) {
        _state.update { if (it.device?.address == dev.address) it.copy(conn = Conn.DISCONNECTED, pairing = false, message = message) else it }
    }

    fun disconnect() {
        pending = null
        bonding = null
        bondTimeout?.cancel()
        val dev = current ?: _state.value.device?.let { runCatching { adapter?.getRemoteDevice(it.address) }.getOrNull() }
        if (dev != null) transport?.disconnect(dev)
        if (current == null) _state.update { it.copy(conn = Conn.DISCONNECTED, pairing = false) }
    }

    // --- reports -----------------------------------------------------------------------------

    private fun enqueue(block: suspend () -> Unit) {
        queue.trySend(block)
    }

    /** Runs [block] on the report queue and waits for it. */
    private suspend fun await(block: suspend () -> Unit) {
        val done = CompletableDeferred<Unit>()
        enqueue { try { block() } finally { done.complete(Unit) } }
        done.await()
    }

    /** Mouse and media key reports. Keyboard reports go through [sendKeyboard]. */
    private fun send(id: Int, data: ByteArray) {
        val dev = current ?: return
        if (transport?.send(dev, id, data) == true) pacer.traffic()
    }

    private fun sendKeyboardReport(report: ByteArray): Boolean {
        val dev = current ?: return false
        return transport?.send(dev, Keys.ID_KEYBOARD, report) ?: false
    }

    /** The key timing the connected host is set to. Kept awake all the time only while the app is on screen. */
    private fun timing(): Pacer.Timing? = host()?.let { Pacer.Timing(it.pressMs, it.keepAwake && App.visible.value) }

    /** Sends the keys held now, with the timing the host needs: see [Pacer]. */
    private suspend fun sendKeyboard() {
        var mods = 0
        val keys = LinkedHashSet<Int>()
        for ((m, k) in keyHolds.values) { mods = mods or m; keys.addAll(k) }
        val r = ByteArray(8)
        r[0] = mods.toByte()
        keys.take(6).forEachIndexed { i, k -> r[2 + i] = k.toByte() }
        pacer.send(r)
    }

    private fun sendMouse(dx: Int, dy: Int, wheel: Int, pan: Int) {
        var buttons = 0
        for (b in buttonHolds.values) buttons = buttons or b
        send(Keys.ID_MOUSE, byteArrayOf(buttons.toByte(), dx.toByte(), dy.toByte(), wheel.toByte(), pan.toByte()))
    }

    /** Holds [mods]+[keys] until [releaseKeys] with the same [id]. Holds from several buttons combine. */
    fun holdKeys(id: String, mods: Int, keys: List<Int>) = enqueue { keyHolds[id] = mods to keys; sendKeyboard() }

    fun releaseKeys(id: String) = enqueue { if (keyHolds.remove(id) != null) sendKeyboard() }

    /** Releases every hold whose id starts with [prefix]. */
    fun releaseKeysOf(prefix: String) = enqueue { if (keyHolds.keys.removeAll { it.startsWith(prefix) }) sendKeyboard() }

    fun holdButton(id: String, mask: Int) = enqueue { buttonHolds[id] = mask; sendMouse(0, 0, 0, 0) }

    fun releaseButton(id: String) = enqueue { if (buttonHolds.remove(id) != null) sendMouse(0, 0, 0, 0) }

    fun click(mask: Int) = enqueue {
        buttonHolds["click"] = mask; sendMouse(0, 0, 0, 0)
        delay(20)
        buttonHolds.remove("click"); sendMouse(0, 0, 0, 0)
    }

    /** Relative pointer motion; deltas beyond one report's range are split. */
    fun move(dx: Int, dy: Int) = enqueue {
        var x = dx
        var y = dy
        while (x != 0 || y != 0) {
            val sx = x.coerceIn(-127, 127)
            val sy = y.coerceIn(-127, 127)
            sendMouse(sx, sy, 0, 0)
            x -= sx
            y -= sy
        }
    }

    fun scroll(wheel: Int, pan: Int = 0) = enqueue { sendMouse(0, 0, wheel.coerceIn(-127, 127), pan.coerceIn(-127, 127)) }

    /** Consumer-control usage; 0 releases. */
    fun consumer(usage: Int) = enqueue { send(Keys.ID_CONSUMER, byteArrayOf(usage.toByte(), (usage shr 8).toByte())) }

    private suspend fun stroke(mods: Int, usage: Int) {
        keyHolds["type"] = mods to listOf(usage); sendKeyboard()
        delay(8)
        keyHolds.remove("type"); sendKeyboard()
        delay(8)
    }

    /** The connected host with its typing options. */
    private fun host(): KnownDevice? = current?.let { c ->
        Store.devices.value.firstOrNull { it.address == c.address }
            // Forgotten while still connected: type as on a host seen for the first time.
            ?: KnownDevice(c.address, c.address, keymaps = firstKeymaps(Store.devices.value, Store.phoneLocales()))
    }

    /** Presses a hotkey the way a person does: modifiers go down first, everything comes up together. */
    private suspend fun combo(c: Combo) {
        if (c.isEmpty) return
        // Shift last: "Alt+Shift" style layout hotkeys expect it on top of the other modifier.
        val first = c.mods and Keys.SHIFT.inv()
        if (first != 0 && first != c.mods) { keyHolds["type"] = first to emptyList(); sendKeyboard(); delay(12) }
        if (c.mods != 0) { keyHolds["type"] = c.mods to emptyList(); sendKeyboard(); delay(12) }
        if (c.key != 0) { keyHolds["type"] = c.mods to listOf(c.key); sendKeyboard() }
        delay(30)
        keyHolds.remove("type"); sendKeyboard()
        delay(8)
    }

    /**
     * Types [text] as far as the host's layouts allow, changing the layout on the way when the
     * host is set up for that. [run] is the [typingRun] the text was queued under; [secret]
     * keeps the characters out of the remark about what could not be typed.
     */
    private suspend fun typeNow(text: String, run: Int, secret: Boolean) {
        val host = host()
        val lost = LinkedHashSet<Int>()
        var i = 0
        while (i < text.length) {
            if (run != typingRun) return
            var cp = text.codePointAt(i)
            val units = Character.charCount(cp)
            i += units
            // Windows line ends: "\r\n" is one Enter, and so is a lone "\r".
            val skip = cp == '\r'.code && i < text.length && text[i] == '\n'
            if (cp == '\r'.code) cp = '\n'.code
            if (!skip) {
                val plan = layout.plan(cp, host, SystemClock.uptimeMillis())
                if (plan == null) {
                    if (!Character.isISOControl(cp)) lost.add(cp)
                } else {
                    _hostLayout.value = layout.current
                    for (hotkey in plan.hotkeys) {
                        combo(hotkey)
                        delay(SWITCH_MS) // the host needs a moment before keys arrive in the new layout
                    }
                    for (s in plan.strokes) stroke(s shr 8, s and 0xFF)
                }
            }
            if (run == typingRun) _typing.update { (it - units).coerceAtLeast(0) }
        }
        if (lost.isNotEmpty()) {
            notice.value = if (secret) "The host's keyboard layouts have no key for some of that"
            else "The host's keyboard layouts have no key for " + lost.take(6).joinToString(" ") { String(Character.toChars(it)) }
        }
    }

    private suspend fun switchNow(target: String) {
        val host = host() ?: return
        val combos = layout.button(target, host, SystemClock.uptimeMillis())
        if (combos == null) {
            notice.value = "${host.name} has no ${Keymaps[target]?.name ?: target} layout. Add it in Devices → ⋮ → Typing."
            return
        }
        _hostLayout.value = layout.current
        for (c in combos) { combo(c); delay(SWITCH_MS) }
    }

    /** Changes the host's keyboard layout with its hotkeys: [target] is "toggle" (the next one) or a layout id. */
    fun switchLayout(target: String) = enqueue { switchNow(target) }

    /** Tells the app which layout the host is really in, without pressing anything there. */
    fun assumeLayout(index: Int) = enqueue { layout.assume(index); _hostLayout.value = layout.current }

    /** Presses [c] once (to try out a hotkey). */
    fun tapCombo(c: Combo) = enqueue { combo(c) }

    /** Press and release one key combination. */
    fun tapKey(mods: Int, usage: Int) = enqueue { stroke(mods, usage) }

    /** Types [text] on the host, after erasing [backspaces] characters. See [typeNow] for [secret]. */
    fun type(text: String, backspaces: Int = 0, secret: Boolean = false) {
        val run = typingRun
        _typing.update { it + text.length }
        enqueue {
            if (run == typingRun) repeat(backspaces) { stroke(0, Keys.BACKSPACE) }
            typeNow(text, run, secret)
        }
    }

    /** Drops all text that is still waiting to be typed. */
    fun stopTyping() {
        typingRun++
        _typing.value = 0
    }

    // Suspending variants for macros: return when the host has received everything.
    suspend fun typeAwait(text: String) {
        val run = typingRun
        _typing.update { it + text.length }
        await { typeNow(text, run, false) }
    }
    suspend fun switchLayoutAwait(target: String) = await { switchNow(target) }
    suspend fun tapKeysAwait(mods: Int, keys: List<Int>) = await {
        keyHolds["tap"] = mods to keys; sendKeyboard()
        delay(30)
        keyHolds.remove("tap"); sendKeyboard()
    }
    suspend fun clickAwait(mask: Int) = await {
        buttonHolds["tap"] = mask; sendMouse(0, 0, 0, 0)
        delay(30)
        buttonHolds.remove("tap"); sendMouse(0, 0, 0, 0)
    }
    suspend fun consumerAwait(usage: Int) = await {
        send(Keys.ID_CONSUMER, byteArrayOf(usage.toByte(), (usage shr 8).toByte()))
        delay(30)
        send(Keys.ID_CONSUMER, byteArrayOf(0, 0))
    }
}
