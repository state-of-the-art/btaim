package io.stateoftheart.btaim.ui

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.stateoftheart.btaim.hid.Conn
import io.stateoftheart.btaim.hid.Finder
import io.stateoftheart.btaim.hid.Hid
import io.stateoftheart.btaim.hid.HidState
import io.stateoftheart.btaim.hid.parseAddress

const val ADD_BY_SEARCH = 0
const val ADD_BY_ADDRESS = 1

/**
 * Adding a host from the phone's side, two ways: pick it from a search of what is nearby, or,
 * for a device that never shows up in searches, type its Bluetooth address. Either way the
 * phone pairs with the device and connects; the dialog closes when that has worked.
 */
@Composable
fun AddHostDialog(startTab: Int, close: () -> Unit) {
    val state by Hid.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(startTab) }
    // The device picked here. Once it is connected there is nothing left to do in this dialog.
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.conn, state.device, chosen) {
        if (chosen != null && state.conn == Conn.CONNECTED && state.device?.address == chosen) close()
    }
    val connect: (String) -> Unit = { address ->
        // A running search slows a connection down a lot.
        Finder.stop()
        chosen = address
        Hid.connect(address)
    }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column {
                Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.Back, "Back") }
                    Text("Add a host", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge)
                }
                PrimaryTabRow(selectedTabIndex = tab) {
                    Tab(tab == ADD_BY_SEARCH, { tab = ADD_BY_SEARCH }, text = { Text("Search nearby") })
                    Tab(tab == ADD_BY_ADDRESS, { tab = ADD_BY_ADDRESS }, text = { Text("By address") })
                }
                Attempt(state, chosen)
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (tab == ADD_BY_SEARCH) SearchTab(state, connect) { tab = ADD_BY_ADDRESS } else AddressTab(state, connect)
                }
            }
        }
    }
}

/** How the connection to the device picked in the dialog is going. */
@Composable
private fun Attempt(state: HidState, chosen: String?) {
    if (chosen == null || state.device?.address != chosen) return
    val name = state.device.name
    val (text, busy) = when {
        state.pairing -> "Pairing with $name. Confirm it here and on the other device if they ask." to true
        state.conn == Conn.CONNECTING -> "Connecting to $name…" to true
        state.conn == Conn.CONNECTED -> "$name connected" to false
        else -> (state.message ?: "Not connected to $name") to false
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (busy) CircularProgressIndicator(Modifier.padding(end = 12.dp).size(18.dp), strokeWidth = 2.dp)
            Text(
                text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium,
                color = if (!busy && state.conn != Conn.CONNECTED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            )
            if (busy) TextButton({ Hid.disconnect() }) { Text("Cancel") }
        }
    }
}

@Composable
private fun SearchTab(state: HidState, connect: (String) -> Unit, byAddress: () -> Unit) {
    val found by Finder.found.collectAsState()
    val searching by Finder.searching.collectAsState()
    var permitted by remember { mutableStateOf(Finder.permitted()) }
    var started by remember { mutableStateOf(true) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permitted = Finder.permitted()
        if (permitted) started = Finder.start()
    }
    LaunchedEffect(Unit) { if (permitted) started = Finder.start() else ask.launch(Finder.permissions()) }
    DisposableEffect(Unit) { onDispose { Finder.stop() } }

    if (!permitted) {
        Note(
            if (Build.VERSION.SDK_INT >= 31) "To search, the app needs the “Nearby devices” permission."
            else "To search, Android wants the app to have the location permission, and Location switched on."
        )
        Button({ ask.launch(Finder.permissions()) }, Modifier.padding(top = 8.dp)) { Text("Allow") }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (searching) {
            CircularProgressIndicator(Modifier.padding(end = 12.dp).size(18.dp), strokeWidth = 2.dp)
            Text("Searching…", Modifier.weight(1f))
        } else {
            Text(
                when {
                    !started -> "The search could not start. Is Bluetooth on?"
                    found.isEmpty() -> "Nothing found"
                    else -> "Found ${found.size}"
                },
                Modifier.weight(1f),
            )
            TextButton({ started = Finder.start() }) { Text("Search again") }
        }
    }
    for (f in found) {
        HorizontalDivider(Modifier.padding(top = if (f === found.first()) 8.dp else 0.dp))
        Row(
            Modifier.fillMaxWidth().clickable(enabled = state.registered) { connect(f.address) }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(f.name ?: f.address)
                val details = listOfNotNull(f.kind.takeIf { it.isNotEmpty() }, f.address.takeIf { f.name != null }, "already paired".takeIf { f.paired })
                if (details.isNotEmpty()) Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Connect", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
    }
    if (found.isNotEmpty()) HorizontalDivider()
    Note(
        "Only devices that are visible right now show up. Computers, TVs and consoles are usually visible while their Bluetooth settings are open on screen. " +
            "A host that is connected already does not show up either.",
        Modifier.padding(top = 12.dp),
    )
    TextButton(byAddress, Modifier.padding(top = 4.dp)) { Text("Not in the list? Connect by address") }
}

@Composable
private fun AddressTab(state: HidState, connect: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val address = parseAddress(text)
    Note(
        "Some devices never show up in a search, for example Chromecast with Google TV and other media boxes. " +
            "They still accept a keyboard that knows their Bluetooth address. " +
            "Look for it in the device's settings, usually under “About” or “Status”."
    )
    OutlinedTextField(
        text, { text = it },
        Modifier.fillMaxWidth().padding(top = 12.dp),
        label = { Text("Bluetooth address") },
        placeholder = { Text("00:11:22:AA:BB:CC") },
        singleLine = true,
        supportingText = { Text(if (address != null) "Will connect to $address" else "12 digits and letters A–F, with or without colons") },
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Done,
        ),
    )
    Button({ address?.let(connect) }, Modifier.padding(top = 8.dp), enabled = address != null && state.registered) { Text("Connect") }
    Note("The phone pairs with the device first. If either of them asks, confirm the pairing.", Modifier.padding(top = 12.dp))
}

@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
