package io.stateoftheart.btaim.hid

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** A device seen in a search. [name] is null until the device has told it. */
data class Found(val address: String, val name: String?, val kind: String, val paired: Boolean)

/** Searches for Bluetooth devices nearby that could be hosts. */
@SuppressLint("MissingPermission")
object Finder {
    private const val TAG = "btaim.Finder"
    private lateinit var app: Context
    private var registered = false

    private val _found = MutableStateFlow<List<Found>>(emptyList())
    val found: StateFlow<List<Found>> = _found

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching

    private val adapter: BluetoothAdapter?
        get() = app.getSystemService(BluetoothManager::class.java)?.adapter

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    /** What Android wants granted before it reports devices: "Nearby devices" from 12 on, location before. */
    fun permissions(): Array<String> = when {
        Build.VERSION.SDK_INT >= 31 -> arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        Build.VERSION.SDK_INT >= 29 -> arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        else -> arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)
    }

    fun permitted(): Boolean = permissions().all { app.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                BluetoothAdapter.ACTION_DISCOVERY_STARTED -> _searching.value = true
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> _searching.value = false
                BluetoothDevice.ACTION_FOUND, BluetoothDevice.ACTION_NAME_CHANGED -> {
                    val dev = Hid.deviceOf(i) ?: return
                    val cls: BluetoothClass? =
                        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_CLASS, BluetoothClass::class.java)
                        else @Suppress("DEPRECATION") i.getParcelableExtra(BluetoothDevice.EXTRA_CLASS)
                    val name = (i.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: runCatching { dev.name }.getOrNull())?.takeIf { it.isNotBlank() }
                    val known = _found.value.any { it.address == dev.address }
                    Log.d(TAG, "${i.action?.substringAfterLast('.')} type=${runCatching { dev.type }.getOrNull()} class=${cls?.deviceClass?.toString(16)} named=${name != null}")
                    if (i.action == BluetoothDevice.ACTION_NAME_CHANGED && !known) return
                    if (!known && !Hid.canBeHost(dev, cls)) return
                    val paired = runCatching { dev.bondState }.getOrNull() == BluetoothDevice.BOND_BONDED
                    _found.update { list ->
                        val old = list.firstOrNull { it.address == dev.address }
                        val entry = Found(dev.address, name ?: old?.name, kindOf(cls ?: runCatching { dev.bluetoothClass }.getOrNull()).ifEmpty { old?.kind.orEmpty() }, paired)
                        val all = if (old == null) list + entry else list.map { if (it.address == dev.address) entry else it }
                        // Devices that gave a name first; otherwise in the order they were found.
                        all.sortedBy { it.name == null }
                    }
                }
            }
        }
    }

    private fun kindOf(cls: BluetoothClass?): String = when (cls?.majorDeviceClass) {
        BluetoothClass.Device.Major.COMPUTER -> "Computer"
        BluetoothClass.Device.Major.PHONE -> "Phone or tablet"
        BluetoothClass.Device.Major.AUDIO_VIDEO -> "TV or media box"
        BluetoothClass.Device.Major.TOY -> "Console"
        else -> ""
    }

    /** Starts a search (about 12 seconds); results arrive in [found]. False if it could not start. */
    fun start(): Boolean {
        val a = adapter ?: return false
        if (!permitted() || !a.isEnabled) return false
        if (!registered) {
            val filter = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_FOUND)
                addAction(BluetoothDevice.ACTION_NAME_CHANGED)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
                addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            }
            // These come from the Bluetooth stack, which is not the system process: see Hid.start.
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
            else app.registerReceiver(receiver, filter)
            registered = true
        }
        _found.value = emptyList()
        runCatching { if (a.isDiscovering) a.cancelDiscovery() }
        val ok = runCatching { a.startDiscovery() }.getOrDefault(false)
        Log.i(TAG, "search started: $ok")
        _searching.value = ok
        return ok
    }

    fun stop() {
        runCatching { adapter?.cancelDiscovery() }
        if (registered) {
            runCatching { app.unregisterReceiver(receiver) }
            registered = false
        }
        _searching.value = false
    }
}

/**
 * A Bluetooth address as the system wants it (AA:BB:CC:DD:EE:FF) from what a person may type:
 * any case, with colons, dashes, dots, spaces or nothing in between. Null if it is not one.
 */
fun parseAddress(text: String): String? {
    val hex = text.filter { it !in ":-. \t" }
    if (hex.length != 12 || hex.any { it !in '0'..'9' && it.uppercaseChar() !in 'A'..'F' }) return null
    return hex.uppercase().chunked(2).joinToString(":")
}
