package io.stateoftheart.btaim.ui

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.stateoftheart.btaim.data.Combo
import io.stateoftheart.btaim.data.HostKeymap
import io.stateoftheart.btaim.data.KnownDevice
import io.stateoftheart.btaim.data.Layout
import io.stateoftheart.btaim.data.SWITCH_DIRECT
import io.stateoftheart.btaim.data.SWITCH_OFF
import io.stateoftheart.btaim.data.SWITCH_TOGGLE
import io.stateoftheart.btaim.data.Store
import io.stateoftheart.btaim.data.THEME_DARK
import io.stateoftheart.btaim.data.THEME_LIGHT
import io.stateoftheart.btaim.data.THEME_SYSTEM
import io.stateoftheart.btaim.data.defaultHotkey
import io.stateoftheart.btaim.data.describe
import io.stateoftheart.btaim.data.newId
import io.stateoftheart.btaim.hid.Conn
import io.stateoftheart.btaim.hid.Hid
import io.stateoftheart.btaim.hid.Keymaps
import io.stateoftheart.btaim.hid.Keys
import io.stateoftheart.btaim.hid.SoloPairing
import io.stateoftheart.btaim.ir.Ir
import io.stateoftheart.btaim.statusText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
private fun Page(title: String, back: () -> Unit, actions: @Composable () -> Unit = {}, snackbar: SnackbarHostState? = null, content: @Composable () -> Unit) {
    Scaffold(
        topBar = { TopAppBar(title = { Text(title) }, navigationIcon = { IconButton(back) { Icon(Icons.Back, "Back") } }, actions = { actions() }) },
        snackbarHost = { if (snackbar != null) SnackbarHost(snackbar) },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) { content() }
    }
}

@Composable
private fun Header(text: String) {
    Text(text, Modifier.padding(top = 20.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Hosts: the ones this app has been connected to, how to add a new one, and what else is paired. */
@Composable
fun DevicesScreen(back: () -> Unit) {
    val state by Hid.state.collectAsState()
    val devices by Store.devices.collectAsState()
    var bonded by remember { mutableStateOf(Hid.bondedDevices()) }
    // Pairing happens in system dialogs, so keep the list fresh while this screen is open.
    LaunchedEffect(Unit) { while (true) { bonded = Hid.bondedDevices(); delay(2000) } }
    var rename by remember { mutableStateOf<KnownDevice?>(null) }
    var typingFor by remember { mutableStateOf<String?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var adding by remember { mutableStateOf<Int?>(null) }
    val solo by SoloPairing.state.collectAsState()
    // Open at once when a pairing is under way or was cut short: there is something to finish.
    var console by remember { mutableStateOf(SoloPairing.state.value != SoloPairing.State.Idle) }
    val discoverable = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}

    Page("Devices", back) {
        Text(statusText(state), style = MaterialTheme.typography.titleMedium,
            color = if (state.conn == Conn.CONNECTED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
        if (state.conn != Conn.DISCONNECTED) OutlinedButton({ Hid.disconnect() }, Modifier.padding(top = 6.dp)) { Text("Disconnect") }

        Header("Add a new host")
        Choice(Icons.Search, "Search nearby", "Pick the host from the devices that are visible right now.", state.registered) { adding = ADD_BY_SEARCH }
        Choice(Icons.Edit, "Connect by address", "For a host that stays hidden from searches, like some TVs and media boxes.", state.registered) { adding = ADD_BY_ADDRESS }
        Choice(
            Icons.Keyboard, "Connect as HID",
            when (val pairing = solo) {
                SoloPairing.State.Idle -> "Useful for PlayStation 5 or other hosts expecting a simple device without profiles/GATT. Needs root."
                is SoloPairing.State.Failed ->
                    if (pairing.servicesOff) "The phone's other Bluetooth services are still off. Tap to switch them back on." else "The last pairing has ended. Tap to see how."
                else -> "A pairing is under way. Tap to see it."
            },
            true,
        ) { console = true }
        Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Or start on the other device: make this phone visible, then add “${Hid.localName()}” in its Bluetooth settings.",
                Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                {
                    runCatching {
                        discoverable.launch(Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180))
                    }
                },
                enabled = state.registered,
            ) { Text("Make visible") }
        }

        Header("Remembered hosts")
        if (devices.isEmpty()) Hint("None yet.")
        for (d in devices) {
            val isCurrent = state.device?.address == d.address && state.conn != Conn.DISCONNECTED
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(d.name)
                    Text(d.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Layouts: " + d.usableKeymaps().joinToString(", ") { Keymaps[it.id]?.short ?: it.id } +
                            when (d.layoutSwitch) { SWITCH_TOGGLE, SWITCH_DIRECT -> " · switched by the app"; else -> "" },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (isCurrent) TextButton({ Hid.disconnect() }) { Text(if (state.conn == Conn.CONNECTED) "Disconnect" else "Cancel") }
                else TextButton({ Hid.connect(d.address) }, enabled = state.registered) { Text("Connect") }
                Box {
                    IconButton({ menuFor = d.address }) { Icon(Icons.More, "More") }
                    DropdownMenu(menuFor == d.address, { menuFor = null }) {
                        DropdownMenuItem({ Text("Typing") }, { menuFor = null; typingFor = d.address })
                        DropdownMenuItem({ Text("Rename") }, { menuFor = null; rename = d })
                        DropdownMenuItem({ Text("Forget") }, { menuFor = null; Hid.forget(d.address) })
                    }
                }
            }
        }

        val others = bonded.filter { b -> devices.none { it.address == b.address } }
        if (others.isNotEmpty()) {
            Header("Paired with this phone")
            Hint("Devices paired in system settings. A host paired before this app was running may have to be removed and paired again to see the keyboard.")
            for (b in others) {
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(b.name, Modifier.weight(1f))
                    TextButton({ Hid.connect(b.address) }, enabled = state.registered) { Text("Connect") }
                }
            }
        }
    }
    rename?.let { d -> NameDialog("Host name", d.name, { rename = null }) { Hid.rename(d.address, it); rename = null } }
    devices.firstOrNull { it.address == typingFor }?.let { d ->
        TypingDialog(d, connected = state.conn == Conn.CONNECTED && state.device?.address == d.address) { typingFor = null }
    }
    adding?.let { tab -> AddHostDialog(tab) { adding = null } }
    if (console) ConsolePairingDialog { console = false }
}

/** One of the ways to add a host: a card with what it does and when to use it. */
@Composable
private fun Choice(icon: ImageVector, title: String, text: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled, shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.padding(end = 16.dp), tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private val HOTKEY_PRESETS = listOf(
    Combo(Keys.ALT or Keys.SHIFT), Combo(Keys.CTRL or Keys.SHIFT), Combo(Keys.GUI, 0x2C), Combo(Keys.CTRL, 0x2C),
    Combo(0, 0x39), Combo(Keys.SHIFT, 0x39), Combo(Keys.ALT or Keys.SHIFT, 0x1E), Combo(Keys.ALT or Keys.SHIFT, 0x1F),
    Combo(Keys.CTRL or Keys.SHIFT, 0x1E), Combo(Keys.CTRL or Keys.SHIFT, 0x1F),
)

private const val PRESS_STEP = 10
private const val PRESS_MAX = 200

/**
 * How text gets typed on one host: which keyboard layouts the host has, and whether (and how)
 * the app switches the host between them. Changes are saved as they are made.
 */
@Composable
private fun TypingDialog(d: KnownDevice, connected: Boolean, close: () -> Unit) {
    // Which hotkey is being edited: the index of a layout, or NEXT for the "next layout" hotkey.
    var editing by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    val layouts = d.usableKeymaps()
    fun set(change: (KnownDevice) -> KnownDevice) = Store.updateDevice(d.address, change)
    fun setLayouts(list: List<HostKeymap>) = set { it.copy(keymaps = list) }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column {
                Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.Back, "Back") }
                    Text("Typing on ${d.name}", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                    Hint(
                        "A Bluetooth keyboard sends keys, not letters: the layout active on the host decides what appears. " +
                            "Tell the app which layouts this host has, and it presses the right keys for each of them."
                    )
                    Header("Keyboard layouts on this host")
                    layouts.forEachIndexed { i, l ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}.", Modifier.padding(end = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(Keymaps[l.id]?.name ?: l.id, Modifier.weight(1f))
                            if (i > 0) IconButton({ setLayouts(layouts.toMutableList().apply { add(i - 1, removeAt(i)) }) }) { Icon(Icons.Up, "Move up") }
                            IconButton({ setLayouts(layouts - l) }, enabled = layouts.size > 1) { Icon(Icons.Close, "Remove") }
                        }
                        if (d.layoutSwitch == SWITCH_DIRECT) {
                            Row(Modifier.fillMaxWidth().padding(start = 26.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("Its hotkey", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                OutlinedButton({ editing = i }) { Text(l.hotkey.describe() + " ▾") }
                            }
                        }
                    }
                    TextButton({ adding = true }) {
                        Icon(Icons.Add, null, Modifier.padding(end = 6.dp).size(18.dp))
                        Text("Add a layout")
                    }
                    Hint("In the same order as on the host. The first one is taken to be active when the host connects.")

                    Header("Switching between them")
                    for ((mode, title, note) in listOf(
                        Triple(SWITCH_OFF, "Off", "You switch the layout on the host yourself."),
                        Triple(SWITCH_TOGGLE, "With one hotkey", "It goes to the next layout, in the order above."),
                        Triple(SWITCH_DIRECT, "With a hotkey per layout", "Most reliable: these cannot get out of step."),
                    )) {
                        Row(Modifier.fillMaxWidth().clickable { set { it.copy(layoutSwitch = mode) } }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(d.layoutSwitch == mode, { set { it.copy(layoutSwitch = mode) } })
                            Column {
                                Text(title)
                                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (d.layoutSwitch != SWITCH_DIRECT) HotkeyRow("Hotkey for the next layout", d.toggle) { editing = NEXT }
                    Hint(
                        "The hotkeys must match what is set up on the host. “Language” buttons in layouts use them too.\n\n" +
                            "Windows: Settings → Time & language → Typing → Advanced keyboard settings → Input language hot keys. " +
                            "“Between input languages” is the single hotkey; each language can also get its own, e.g. Left Alt+Shift+1 and +2.\n" +
                            "Linux: the XKB option grp:caps_select gives Caps Lock = first layout, Shift+Caps Lock = second; " +
                            "desktop settings usually offer Alt+Shift or Win+Space as the single hotkey. " +
                            "With three or more layouts make sure that hotkey goes through them in order.\n" +
                            "macOS: Keyboard Shortcuts → Input Sources → “Select the previous input source”.\n\n" +
                            "If the wrong letters appear while typing, the app and the host disagree about the current layout: " +
                            "tap “Host: …” next to the typing field to correct the app.\n\n" +
                            "The layouts are the standard PC ones. Where a system has its own version of a layout " +
                            "(macOS often does), rarely used symbols may sit on other keys."
                    )

                    Header("Key timing")
                    Text(if (d.pressMs == 0) "Shortest key press: as short as it comes" else "Shortest key press: ${d.pressMs} ms")
                    Slider(
                        d.pressMs.coerceAtMost(PRESS_MAX).toFloat(),
                        { v -> set { it.copy(pressMs = (v / PRESS_STEP).roundToInt() * PRESS_STEP) } },
                        valueRange = 0f..PRESS_MAX.toFloat(),
                        steps = PRESS_MAX / PRESS_STEP - 1,
                    )
                    SwitchRow("Keep the connection awake", d.keepAwake) { v -> set { it.copy(keepAwake = v) } }
                    Hint(
                        "Some hosts look at the keyboard only now and then, and miss a key that goes down and up between two looks: " +
                            "a short tap does nothing, a long one works. Make the shortest press longer until typed text arrives whole; " +
                            "typing gets slower by as much. Too long, and the host starts repeating the key.\n\n" +
                            "With a shortest press set, the app keeps the connection awake while keys are in use. " +
                            "After a few seconds without keys the connection goes to sleep, and the first key then takes a quarter of a second longer. " +
                            "Kept awake all the time, it has no such delay; that takes more battery while this host is connected and the app is on screen."
                    )
                }
            }
        }
    }
    editing?.let { which ->
        val current = if (which == NEXT) d.toggle else layouts.getOrNull(which)?.hotkey ?: Combo()
        var c by remember(which) { mutableStateOf(current) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(if (which == NEXT) "Next layout" else "Switch to " + (Keymaps[layouts.getOrNull(which)?.id.orEmpty()]?.name ?: "layout")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ComboEditor(c) { c = it }
                    Text("Common ones", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (p in HOTKEY_PRESETS) AssistChip({ c = p }, { Text(p.describe()) })
                    }
                    OutlinedButton({ Hid.tapCombo(c) }, enabled = connected) { Text(if (connected) "Press it on the host now" else "Connect the host to try it") }
                }
            },
            confirmButton = {
                TextButton({
                    if (which == NEXT) set { it.copy(toggle = c) }
                    else setLayouts(layouts.mapIndexed { i, l -> if (i == which) l.copy(hotkey = c) else l })
                    editing = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ editing = null }) { Text("Cancel") } },
        )
    }
    if (adding) LayoutPicker(exclude = layouts.map { it.id }, dismiss = { adding = false }) { id ->
        setLayouts(layouts + HostKeymap(id, defaultHotkey(layouts.size)))
        adding = false
    }
}

private const val NEXT = -1

/** A searchable list of the keyboard layouts the app knows, without those in [exclude]. */
@Composable
private fun LayoutPicker(exclude: List<String>, dismiss: () -> Unit, pick: (String) -> Unit) {
    var query by remember { mutableStateOf("") }
    val shown = Keymaps.all.filter { it.id !in exclude && (query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) || it.short.equals(query.trim(), ignoreCase = true)) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Add a layout") },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text("Search") }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 340.dp).padding(top = 8.dp)) {
                    items(shown, key = { it.id }) { k ->
                        Text(k.name, Modifier.fillMaxWidth().clickable { pick(k.id) }.padding(vertical = 12.dp))
                    }
                }
                if (shown.isEmpty()) Hint("No layout with that name.")
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(dismiss) { Text("Cancel") } },
    )
}

@Composable
private fun HotkeyRow(label: String, combo: Combo, edit: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        OutlinedButton(edit) { Text(combo.describe() + " ▾") }
    }
}

/** All layouts: pick the active one, create, rename, copy, export, import, delete. */
@Composable
fun LayoutsScreen(back: () -> Unit, edit: (String) -> Unit) {
    val layouts by Store.layouts.collectAsState()
    val settings by Store.settings.collectAsState()
    val ctx = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var menuFor by remember { mutableStateOf<String?>(null) }
    var rename by remember { mutableStateOf<Layout?>(null) }
    var delete by remember { mutableStateOf<Layout?>(null) }
    var creating by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf<Layout?>(null) }
    val currentId = layouts.firstOrNull { it.id == settings.layoutId }?.id ?: layouts.firstOrNull()?.id

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val l = exporting
        exporting = null
        if (uri != null && l != null) {
            val ok = runCatching { ctx.contentResolver.openOutputStream(uri)!!.use { it.write(Store.exportLayout(l).toByteArray()) } }.isSuccess
            scope.launch { snackbar.showSnackbar(if (ok) "Layout exported" else "Could not write the file") }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val l = runCatching { Store.importLayout(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) }.getOrNull()
            scope.launch { snackbar.showSnackbar(if (l != null) "Imported “${l.name}”" else "That file is not a btaim layout") }
        }
    }

    Page(
        "Layouts", back, snackbar = snackbar,
        actions = {
            TextButton({ open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("Import") }
            IconButton({ creating = true }) { Icon(Icons.Add, "New layout") }
        },
    ) {
        for (l in layouts) {
            Row(
                Modifier.fillMaxWidth().clickable { Store.updateSettings { it.copy(layoutId = l.id) }; back() }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(l.id == currentId, { Store.updateSettings { it.copy(layoutId = l.id) } })
                Column(Modifier.weight(1f)) {
                    Text(l.name)
                    Text("${l.cols} × ${l.rows} grid, ${l.controls.size} controls", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton({ edit(l.id) }) { Icon(Icons.Edit, "Edit") }
                Box {
                    IconButton({ menuFor = l.id }) { Icon(Icons.More, "More") }
                    DropdownMenu(menuFor == l.id, { menuFor = null }) {
                        DropdownMenuItem({ Text("Rename") }, { menuFor = null; rename = l })
                        DropdownMenuItem({ Text("Duplicate") }, {
                            menuFor = null
                            Store.saveLayout(l.copy(id = newId(), name = l.name + " copy", controls = l.controls.map { it.copy(id = newId()) }))
                        })
                        DropdownMenuItem({ Text("Export to file") }, { menuFor = null; exporting = l; save.launch(l.name + ".btaim.json") })
                        DropdownMenuItem({ Text("Delete") }, { menuFor = null; delete = l })
                    }
                }
            }
            HorizontalDivider()
        }
    }

    if (creating) NameDialog("New layout", "", { creating = false }) { name ->
        val l = Layout(name = name)
        Store.saveLayout(l)
        creating = false
        edit(l.id)
    }
    rename?.let { l -> NameDialog("Layout name", l.name, { rename = null }) { Store.saveLayout(l.copy(name = it)); rename = null } }
    delete?.let { l ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("Delete “${l.name}”?") },
            text = { Text("The layout and its ${l.controls.size} controls will be removed.") },
            confirmButton = { TextButton({ Store.deleteLayout(l.id); delete = null }) { Text("Delete") } },
            dismissButton = { TextButton({ delete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
fun SettingsScreen(back: () -> Unit) {
    val s by Store.settings.collectAsState()
    Page("Settings", back) {
        Header("Touchpad")
        Text("Pointer speed")
        Slider(s.pointerSpeed, { v -> Store.updateSettings { it.copy(pointerSpeed = v) } }, valueRange = 0.3f..3f)
        Text("Scroll speed")
        Slider(s.scrollSpeed, { v -> Store.updateSettings { it.copy(scrollSpeed = v) } }, valueRange = 0.3f..3f)
        SwitchRow("Invert scroll direction", s.invertScroll) { v -> Store.updateSettings { it.copy(invertScroll = v) } }
        Hint("Taps and two-finger scrolling are switched on and off per touchpad, in the layout editor.")

        Header("Typing")
        Hint("Keyboard layouts and switching between them are set up per host: Devices → ⋮ → Typing.")

        Header("Appearance")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((value, name) in listOf(THEME_SYSTEM to "As the system", THEME_LIGHT to "Light", THEME_DARK to "Dark")) {
                FilterChip(s.theme == value, { Store.updateSettings { it.copy(theme = value) } }, { Text(name) })
            }
        }

        Header("Behaviour")
        SwitchRow("Vibrate on button press", s.haptics) { v -> Store.updateSettings { it.copy(haptics = v) } }
        SwitchRow("Keep the screen on", s.keepScreenOn) { v -> Store.updateSettings { it.copy(keepScreenOn = v) } }
        SwitchRow("Reconnect to the last host on start", s.autoConnect) { v -> Store.updateSettings { it.copy(autoConnect = v) } }
        SwitchRow("Stay in front of the lock screen", s.showWhenLocked) { v -> Store.updateSettings { it.copy(showWhenLocked = v) } }
        Hint(
            "A remote that was open when the phone locked is there again as soon as the screen turns on, " +
                "and works without unlocking, for anyone holding the phone. " +
                "Other screens, editing and pasting still ask for the unlock."
        )

        Header("Infrared")
        Hint(
            if (Ir.available) "IR emitter found, carrier ${Ir.carriers().ifEmpty { "range unknown" }}. Add IR codes to buttons in the layout editor."
            else "This phone has no IR emitter."
        )
    }
}
