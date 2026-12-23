package io.stateoftheart.btaim.hid

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.util.Log
import java.util.concurrent.Executors

/**
 * Bluetooth HID Device profile (android.bluetooth.BluetoothHidDevice, API 28+).
 * While registered, the phone's SDP record advertises a combo keyboard/mouse and hosts can
 * pair with it and connect like to any Bluetooth keyboard.
 */
@SuppressLint("MissingPermission")
class ClassicTransport(
    private val ctx: Context,
    private val adapter: BluetoothAdapter,
    private val onRegistered: (registered: Boolean, connected: List<BluetoothDevice>) -> Unit,
    private val onConnection: (BluetoothDevice, Int) -> Unit,
) {
    private val tag = "btaim.Classic"
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var hid: BluetoothHidDevice? = null
    @Volatile private var stopped = false

    private val sdp = BluetoothHidDeviceAppSdpSettings(
        "btaim", "Keyboard and mouse", "btaim",
        BluetoothHidDevice.SUBCLASS1_COMBO, Keys.DESCRIPTOR,
    )

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            val connected = if (registered) runCatching { hid?.connectedDevices }.getOrNull().orEmpty() else emptyList()
            if (!stopped) onRegistered(registered, connected)
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            if (!stopped) onConnection(device, state)
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            // Hosts may poll the current state; everything is "released" from their point of view.
            val size = when (id.toInt()) { Keys.ID_KEYBOARD -> 8; Keys.ID_MOUSE -> 5; else -> 2 }
            runCatching { hid?.replyReport(device, type, id, ByteArray(size)) }
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray?) {
            // Keyboard LED state (Caps Lock...). Nothing to show, just acknowledge.
            runCatching { hid?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS) }
        }
    }

    private val listener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            val h = proxy as BluetoothHidDevice
            hid = h
            if (stopped) { close(h); return }
            val ok = runCatching { h.registerApp(sdp, null, null, executor, callback) }
                .onFailure { Log.w(tag, "registerApp failed", it) }.getOrDefault(false)
            Log.i(tag, "registerApp -> $ok")
            if (!ok) onRegistered(false, emptyList())
        }

        override fun onServiceDisconnected(profile: Int) {
            hid = null
            if (!stopped) onRegistered(false, emptyList())
        }
    }

    fun start() {
        val ok = adapter.getProfileProxy(ctx, listener, BluetoothProfile.HID_DEVICE)
        Log.i(tag, "getProfileProxy -> $ok")
        if (!ok) onRegistered(false, emptyList())
    }

    fun stop() {
        stopped = true
        hid?.let { close(it) }
        hid = null
    }

    private fun close(h: BluetoothHidDevice) {
        runCatching { h.unregisterApp() }
        runCatching { adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, h) }
    }

    fun connect(dev: BluetoothDevice): Boolean = runCatching { hid?.connect(dev) }.getOrNull() ?: false

    fun disconnect(dev: BluetoothDevice) {
        runCatching { hid?.disconnect(dev) }
    }

    fun send(dev: BluetoothDevice, id: Int, data: ByteArray): Boolean =
        runCatching { hid?.sendReport(dev, id, data) }.getOrNull() ?: false
}
