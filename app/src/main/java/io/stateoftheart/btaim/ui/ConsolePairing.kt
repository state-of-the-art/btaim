package io.stateoftheart.btaim.ui

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.stateoftheart.btaim.hid.Hid
import io.stateoftheart.btaim.hid.SoloPairing
import io.stateoftheart.btaim.hid.SoloPairing.State
import io.stateoftheart.btaim.hid.SoloPairing.Step
import io.stateoftheart.btaim.root.Root
import io.stateoftheart.btaim.statusText
import kotlinx.coroutines.launch

/** Where the app sends people who ask how to get root on their phone. */
private const val ROOT_GUIDE = "https://awesome-android-root.xyz/"

/** For how many seconds the phone is made visible to the host. */
private const val VISIBLE_S = 300

/**
 * "Connect as HID": pairing with a host, a PlayStation 5 for one, that takes the phone only while
 * the keyboard and mouse are all it offers over Bluetooth. The five steps of it stand below one
 * another, each with what it does and its button; a step that cannot be taken yet is greyed out.
 * See [SoloPairing].
 */
@Composable
fun ConsolePairingDialog(close: () -> Unit) {
    val solo by SoloPairing.state.collectAsState()
    val access by Root.access.collectAsState()
    val hid by Hid.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // The question of Sui or Shizuku about root is on screen.
    var asking by remember { mutableStateOf(false) }
    // In this run the system's question about visibility was answered with yes.
    var visible by rememberSaveable { mutableStateOf(false) }
    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { visible = it.resultCode > 0 }
    // The user wants out while the phone's services are off: the screen stays until they are back.
    var leaving by remember { mutableStateOf(false) }
    val leave: () -> Unit = {
        if (SoloPairing.underWay(solo)) {
            leaving = true
            SoloPairing.stop()
        } else {
            SoloPairing.dismiss()
            close()
        }
    }

    LaunchedEffect(Unit) { Root.refresh() }
    LaunchedEffect(solo) {
        when (val s = solo) {
            State.Idle -> { visible = false; if (leaving) close() }
            is State.Failed -> { leaving = false; if (!s.servicesOff) visible = false }
            else -> Unit
        }
    }

    Dialog(leave, DialogProperties(usePlatformDefaultWidth = false)) {
        // The user looks at the host while the phone waits: its screen must not go dark and lock.
        val view = LocalView.current
        val keepOn = SoloPairing.underWay(solo)
        DisposableEffect(keepOn) {
            view.keepScreenOn = keepOn
            onDispose { view.keepScreenOn = false }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column {
                Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(leave) { Icon(Icons.Back, "Back") }
                    Text("Connect as HID", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val s = solo
                    // Before a start, and after an end that left the phone as it was, the steps are all still to take.
                    val fresh = s == State.Idle || (s is State.Failed && !s.servicesOff)
                    val working = s as? State.Working
                    // A host has paired: the steps up to that are done, whatever follows.
                    val paired = s is State.Done || (working?.step == Step.BACK && working.host != null)
                    val root = access == Root.Access.READY || access == Root.Access.SU

                    if (s is State.Failed) {
                        Text(s.message, color = if (s.servicesOff) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        if (s.servicesOff) {
                            Para("While they are off, Bluetooth headphones and other devices of the phone do not connect. Step 5 switches them back on; restarting the phone does it too.")
                        }
                    }
                    if (fresh) {
                        Para(
                            "Some hosts, a PlayStation 5 for one, refuse a phone because it offers audio, calls, file transfer and GATT next to the keyboard. " +
                                "For the time of pairing the app makes the phone a plain HID keyboard and mouse. " +
                                "If the host and this phone were paired before, remove that pairing on both first."
                        )
                    }

                    Column {
                        StepRow(
                            1, "Root access",
                            when {
                                access == Root.Access.READY -> "The app may use root."
                                access == Root.Access.SU -> "The app will call su; the phone's root manager may ask whether to allow that."
                                asking -> "Answer the question of Sui or Shizuku."
                                access == Root.Access.ASK -> "Sui or Shizuku will ask whether the app may use root."
                                access == Root.Access.DENIED -> "Switching Bluetooth services takes root."
                                else -> "Switching Bluetooth services takes root, and the app found no way to it on this phone."
                            },
                            when {
                                root -> Look.DONE
                                asking -> Look.BUSY
                                else -> Look.OPEN
                            },
                            button = if (root) null else "Allow",
                            enabled = access == Root.Access.ASK && !asking,
                            onClick = {
                                scope.launch {
                                    asking = true
                                    try { Root.request() } finally { asking = false }
                                }
                            },
                        ) {
                            if (!root && access != Root.Access.ASK) {
                                NoRoot(access) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ROOT_GUIDE))) } }
                            }
                            if (fresh) RootDetails()
                        }
                        StepRow(
                            2, "Other services off",
                            if (working?.step == Step.OFF) working.text
                            else "Everything the phone offers over Bluetooth except keyboard and mouse is switched off, and Bluetooth restarts. " +
                                "Headphones, a watch and the like stay disconnected until step 5.",
                            when {
                                working?.step == Step.OFF -> Look.BUSY
                                fresh -> if (root) Look.OPEN else Look.SHUT
                                working?.step == Step.BACK && !paired -> Look.SHUT
                                else -> Look.DONE
                            },
                            button = "Switch off", enabled = fresh && root, onClick = { SoloPairing.start() },
                        )
                        StepRow(
                            3, "Phone visible",
                            "The system asks whether other devices may see the phone. Allow it.",
                            when {
                                paired || (visible && (s is State.Waiting || s is State.Checking)) -> Look.DONE
                                s is State.Waiting -> Look.OPEN
                                else -> Look.SHUT
                            },
                            button = "Make visible", enabled = s is State.Waiting && hid.registered,
                            onClick = {
                                runCatching {
                                    discoverable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, VISIBLE_S))
                                }
                            },
                        )
                        StepRow(
                            4, "Pairing on the host",
                            "In the host's Bluetooth settings choose “${Hid.localName()}” and confirm the pairing on both sides. " +
                                "On a PlayStation 5: Settings → Accessories → General → Bluetooth Accessories.",
                            when {
                                paired -> Look.DONE
                                s is State.Checking -> Look.BUSY
                                s is State.Waiting -> Look.OPEN
                                else -> Look.SHUT
                            },
                        ) {
                            val status = when (s) {
                                is State.Waiting -> s.note ?: statusText(hid)
                                is State.Checking -> "${s.host} has connected. Checking that it stays…"
                                else -> null
                            }
                            if (status != null) Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        StepRow(
                            5, "Services back on",
                            if (working?.step == Step.BACK) working.text
                            else "Happens by itself once the host has stayed connected for ${SoloPairing.SETTLE_MS / 1000} seconds, and when you leave this screen or the app.",
                            when {
                                s is State.Done -> Look.DONE
                                working?.step == Step.BACK -> Look.BUSY
                                SoloPairing.underWay(s) || (s is State.Failed && s.servicesOff) -> Look.OPEN
                                else -> Look.SHUT
                            },
                            button = "Switch on", enabled = SoloPairing.underWay(s) || (s is State.Failed && s.servicesOff), onClick = { SoloPairing.stop() },
                            last = true,
                        )
                    }

                    if (s is State.Done) {
                        Text(
                            if (s.connected) "${s.host} is paired and connected." else "${s.host} is paired.",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (!s.connected) Para("It has not taken the connection back yet. Connect to it from the list of devices.")
                        Para("From now on this host connects like any other: from the list of devices, or by itself when the app starts.")
                        if (s.pressMs > 0) {
                            Para(
                                "Its keys are sent with a shortest press of ${s.pressMs} ms and the connection kept awake, which a PlayStation 5 needs to take every key. " +
                                    "Both can be changed under Devices → ⋮ → Typing."
                            )
                        }
                        Button(leave) { Text("Done") }
                    }
                }
            }
        }
    }
}

/** How a step shows: done, there to be taken, being worked at by the app, or not to be taken yet. */
private enum class Look { DONE, OPEN, BUSY, SHUT }

/**
 * One step: its number in a circle, joined to the next step's by a line, and next to that its
 * [title] with the [button] that takes it, [text] saying what it does, and [more] where there is
 * more to say. A step that is [Look.SHUT] is greyed out; one that is done shows without its text.
 */
@Composable
private fun StepRow(
    number: Int,
    title: String,
    text: String,
    look: Look,
    button: String? = null,
    enabled: Boolean = false,
    onClick: () -> Unit = {},
    last: Boolean = false,
    more: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val shut = look == Look.SHUT
    val faint = colors.onSurface.copy(alpha = 0.38f)
    Row(Modifier.height(IntrinsicSize.Min)) {
        // The circle sits level with the title and its button.
        Column(Modifier.width(32.dp).fillMaxHeight().padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(32.dp).then(
                    when (look) {
                        Look.DONE -> Modifier.background(colors.primary, CircleShape)
                        Look.OPEN -> Modifier.border(2.dp, colors.primary, CircleShape)
                        Look.BUSY -> Modifier
                        Look.SHUT -> Modifier.border(1.5.dp, colors.outlineVariant, CircleShape)
                    }
                ),
                contentAlignment = Alignment.Center,
            ) {
                if (look == Look.BUSY) CircularProgressIndicator(Modifier.size(32.dp), strokeWidth = 2.dp)
                if (look == Look.DONE) Text("✓", color = colors.onPrimary, fontWeight = FontWeight.Bold)
                else Text("$number", style = MaterialTheme.typography.titleSmall, color = if (shut) faint else colors.primary)
            }
            if (!last) {
                Box(
                    Modifier.padding(vertical = 4.dp).width(2.dp).weight(1f)
                        .background(if (look == Look.DONE) colors.primary else colors.outlineVariant)
                )
            }
        }
        Column(
            Modifier.weight(1f).padding(start = 12.dp, bottom = if (last) 0.dp else 18.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title, Modifier.weight(1f).padding(vertical = 6.dp), style = MaterialTheme.typography.titleMedium,
                    color = if (shut) faint else colors.onSurface,
                )
                if (button != null) {
                    FilledTonalButton(
                        onClick, Modifier.padding(start = 8.dp), enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    ) { Text(button) }
                }
            }
            // What is done needs no more words: the step folds to its title.
            if (look != Look.DONE) Text(text, style = MaterialTheme.typography.bodyMedium, color = if (shut) faint else colors.onSurfaceVariant)
            more()
        }
    }
}

/**
 * What root is used for, to read before saying yes: Sui and Shizuku give root to an app as a
 * whole and ask in their own words, so they cannot show this themselves.
 */
@Composable
private fun RootDetails() {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton({ open = !open }, contentPadding = PaddingValues(0.dp)) { Text(if (open) "What the app does with root ▴" else "What the app does with root ▾") }
    if (!open) return
    Para(
        "Sui and Shizuku can only give an app root as a whole, not for single commands, and their question is theirs to word. " +
            "So here is all the app runs with it, through a helper of its own that can do nothing else:"
    )
    Text(
        "getprop\n" +
            "setprop bluetooth.profile.<service>.enabled false\n" +
            "setprop bluetooth.gatt.over_bredr.enabled false\n" +
            "cmd bluetooth_manager disable\n" +
            "cmd bluetooth_manager enable",
        style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
    )
    Para(
        "The second line goes once for every service that is on, except the keyboard and GATT. In step 5 the same properties are set back " +
            "to what they were (resetprop removes the one that was not there before) and Bluetooth restarts again. " +
            "If the question offers “only this time”, that is enough."
    )
}

/** What stands between the app and root, where it can neither have it nor ask for it. */
@Composable
private fun NoRoot(access: Root.Access, openGuide: () -> Unit) {
    when (access) {
        Root.Access.DENIED -> Para(
            "It was refused for this app. It can be allowed in the list of apps of Sui or Shizuku; " +
                "Sui's list opens from the phone's developer options, or by dialling *#*#784784#*#*."
        )
        Root.Access.NO_ROOT -> Para("Shizuku runs without root on this phone (it was started over adb). That is not enough.")
        else -> Unit
    }
    if (access != Root.Access.DENIED) {
        Para(
            "On a rooted phone: allow this app in the root manager (in KernelSU: Superuser), or install the Sui module, or start Shizuku with root. " +
                "A phone that is not rooted has to be rooted first, for example with KernelSU; awesome-android-root.xyz collects guides for that."
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (access != Root.Access.DENIED) OutlinedButton(openGuide) { Text("Open awesome-android-root.xyz") }
        OutlinedButton({ Root.refresh() }) { Text("Look again") }
    }
}

@Composable
private fun Para(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
