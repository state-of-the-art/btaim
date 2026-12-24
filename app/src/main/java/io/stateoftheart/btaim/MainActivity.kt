package io.stateoftheart.btaim

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.stateoftheart.btaim.data.Layout
import io.stateoftheart.btaim.data.Store
import io.stateoftheart.btaim.data.THEME_DARK
import io.stateoftheart.btaim.data.THEME_LIGHT
import io.stateoftheart.btaim.hid.Conn
import io.stateoftheart.btaim.hid.Hid
import io.stateoftheart.btaim.hid.HidService
import io.stateoftheart.btaim.hid.HidState
import io.stateoftheart.btaim.hid.SoloPairing
import io.stateoftheart.btaim.ui.BtaimTheme
import io.stateoftheart.btaim.ui.DevicesScreen
import io.stateoftheart.btaim.ui.EditorScreen
import io.stateoftheart.btaim.ui.Icons
import io.stateoftheart.btaim.ui.LayoutView
import io.stateoftheart.btaim.ui.LayoutsScreen
import io.stateoftheart.btaim.ui.SendTextDialog
import io.stateoftheart.btaim.ui.SettingsScreen
import io.stateoftheart.btaim.ui.TypingBar
import io.stateoftheart.btaim.ui.TypingProgress
import io.stateoftheart.btaim.ui.whenUnlocked
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { activate() }
    private var asked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Not after a rotation or a restore: the text was taken in the first time round.
        if (savedInstanceState == null) takeShared(intent)
        setContent {
            val settings by Store.settings.collectAsState()
            val dark = when (settings.theme) { THEME_LIGHT -> false; THEME_DARK -> true; else -> isSystemInDarkTheme() }
            // Status and navigation bar icons have to contrast with the theme, not with the system setting.
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            BtaimTheme(dark) { AppRoot(::askPermissions) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShared(intent)
    }

    /** "Share" from another app: keep the text until the user confirms typing it (see AppRoot). */
    private fun takeShared(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (!text.isNullOrEmpty()) App.shared.value = text
    }

    override fun onStart() {
        super.onStart()
        App.visible.value = true
        when {
            Hid.hasPermission() -> activate()
            !asked -> { asked = true; askPermissions() }
            else -> Hid.start()
        }
    }

    override fun onStop() {
        App.visible.value = false
        super.onStop()
    }

    private fun askPermissions() {
        val list = buildList {
            if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_CONNECT); add(Manifest.permission.BLUETOOTH_ADVERTISE) }
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (list.isEmpty()) activate() else permissions.launch(list.toTypedArray())
    }

    private fun activate() {
        Hid.start()
        if (Hid.hasPermission()) HidService.start(this)
    }
}

enum class Screen { MAIN, EDITOR, DEVICES, LAYOUTS, SETTINGS }

@Composable
fun AppRoot(askPermissions: () -> Unit) {
    var screen by rememberSaveable { mutableStateOf(Screen.MAIN) }
    var editId by rememberSaveable { mutableStateOf("") }
    val settings by Store.settings.collectAsState()
    val view = LocalView.current
    SideEffect { view.keepScreenOn = settings.keepScreenOn }
    BackHandler(screen != Screen.MAIN) { screen = Screen.MAIN }
    // In front of the lock screen there is only the remote itself. The other screens stay behind
    // the lock, and going to them from the remote asks for the unlock first.
    val activity = LocalActivity.current
    val overLock = settings.showWhenLocked && screen == Screen.MAIN
    LaunchedEffect(overLock) { activity?.setShowWhenLocked(overLock) }
    val edit: (String) -> Unit = { id -> activity.whenUnlocked { editId = id; screen = Screen.EDITOR } }
    val home = { screen = Screen.MAIN }
    // A pairing that left the phone's other Bluetooth services off is not to be forgotten: its screen is under Devices.
    LaunchedEffect(Unit) { if (SoloPairing.state.value != SoloPairing.State.Idle) screen = Screen.DEVICES }
    val shared by App.shared.collectAsState()
    // Shared text is typed from the main screen, where the connection and the progress show.
    LaunchedEffect(shared) { if (shared != null) screen = Screen.MAIN }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when (screen) {
            Screen.MAIN -> MainScreen({ target -> activity.whenUnlocked { screen = target } }, edit, askPermissions)
            Screen.EDITOR -> EditorScreen(editId, home)
            Screen.DEVICES -> DevicesScreen(home)
            Screen.LAYOUTS -> LayoutsScreen(home, edit)
            Screen.SETTINGS -> SettingsScreen(home)
        }
    }
    shared?.let { text -> SendTextDialog("Type the shared text on the host", text) { App.shared.value = null } }
}

fun statusText(s: HidState): String {
    val name = s.device?.name ?: "Host"
    return when {
        !s.supported -> "Bluetooth not available"
        !s.permitted -> "Bluetooth permission needed"
        !s.btOn -> "Bluetooth is off"
        s.conn == Conn.CONNECTED -> "$name connected"
        s.pairing -> "$name pairing…"
        s.conn == Conn.CONNECTING -> "$name connecting…"
        s.conn == Conn.DISCONNECTING -> "$name disconnecting…"
        !s.registered -> "Starting…"
        s.device != null -> "$name disconnected"
        else -> "Not connected"
    }
}

@Composable
private fun MainScreen(go: (Screen) -> Unit, edit: (String) -> Unit, askPermissions: () -> Unit) {
    val state by Hid.state.collectAsState()
    val layouts by Store.layouts.collectAsState()
    val settings by Store.settings.collectAsState()
    val layout = layouts.firstOrNull { it.id == settings.layoutId } ?: layouts.firstOrNull() ?: return
    var typing by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val say: (String) -> Unit = { text -> scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(text) } }
    val error by Runner.error.collectAsState()
    LaunchedEffect(error) { error?.let { snackbar.showSnackbar(it); Runner.error.value = null } }
    val notice by Hid.notice.collectAsState()
    LaunchedEffect(notice) { notice?.let { Hid.notice.value = null; snackbar.showSnackbar(it) } }
    // While the on-screen keyboard is up, the layout drops the zone marked for that in the editor.
    val keyboardOpen = WindowInsets.isImeVisible
    val shown = remember(layout, keyboardOpen) { if (keyboardOpen) layout.folded() else layout }
    LaunchedEffect(state.message) { state.message?.let { snackbar.showSnackbar(it) } }
    // Leaving a layout releases whatever its latching buttons were holding.
    DisposableEffect(layout.id) { onDispose { Runner.releaseAll(layout.controls) } }

    Scaffold(
        topBar = { MainTopBar(state, layout, layouts, typing, { typing = !typing }, go, edit) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Column(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) {
            Notice(state, askPermissions) { go(Screen.DEVICES) }
            TypingProgress()
            LayoutView(shown, settings, Modifier.weight(1f))
            if (typing) TypingBar(state, settings, say)
        }
    }
}

@Composable
private fun MainTopBar(
    state: HidState, layout: Layout, layouts: List<Layout>, typing: Boolean,
    toggleTyping: () -> Unit, go: (Screen) -> Unit, edit: (String) -> Unit,
) {
    val devices by Store.devices.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var layoutMenu by remember { mutableStateOf(false) }
    var deviceMenu by remember { mutableStateOf(false) }
    TopAppBar(
        navigationIcon = {
            Box {
                IconButton({ menu = true }) { Icon(Icons.Menu, "Menu") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Layouts") }, { menu = false; go(Screen.LAYOUTS) })
                    DropdownMenuItem({ Text("Devices") }, { menu = false; go(Screen.DEVICES) })
                    DropdownMenuItem({ Text("Settings") }, { menu = false; go(Screen.SETTINGS) })
                }
            }
        },
        title = {
            Column {
                Box {
                    Text(
                        layout.name + " ▾", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.clickable { layoutMenu = true },
                    )
                    DropdownMenu(layoutMenu, { layoutMenu = false }) {
                        for (l in layouts) DropdownMenuItem(
                            { Text(l.name) },
                            { layoutMenu = false; Store.updateSettings { it.copy(layoutId = l.id) } },
                            trailingIcon = { if (l.id == layout.id) Icon(Icons.Check, "Current") },
                        )
                    }
                }
                Box {
                    Text(
                        statusText(state) + " ▾", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state.conn == Conn.CONNECTED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { deviceMenu = true },
                    )
                    DropdownMenu(deviceMenu, { deviceMenu = false }) {
                        for (d in devices) DropdownMenuItem(
                            { Text(d.name) },
                            { deviceMenu = false; Hid.connect(d.address) },
                            trailingIcon = { if (state.conn == Conn.CONNECTED && state.device?.address == d.address) Icon(Icons.Check, "Connected") },
                        )
                        if (devices.isNotEmpty()) HorizontalDivider()
                        if (state.conn != Conn.DISCONNECTED) DropdownMenuItem({ Text("Disconnect") }, { deviceMenu = false; Hid.disconnect() })
                        DropdownMenuItem({ Text("Add or manage devices…") }, { deviceMenu = false; go(Screen.DEVICES) })
                    }
                }
            }
        },
        actions = {
            IconButton(toggleTyping) {
                Icon(Icons.Keyboard, "Keyboard", tint = if (typing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
            IconButton({ edit(layout.id) }) { Icon(Icons.Edit, "Edit layout") }
        },
    )
}

/** One line telling the user what stands between them and a working connection. */
@Composable
private fun Notice(state: HidState, askPermissions: () -> Unit, addDevice: () -> Unit) {
    val ctx = LocalContext.current
    val devices by Store.devices.collectAsState()
    // Registration normally takes a moment; only call it a problem if it stays down.
    var stalled by remember { mutableStateOf(false) }
    LaunchedEffect(state.registered, state.permitted, state.btOn) {
        stalled = false
        if (state.permitted && state.btOn && !state.registered) { delay(2500); stalled = true }
    }
    val (text, button, action) = when {
        !state.supported -> Triple("This device has no Bluetooth.", null, {})
        !state.permitted -> Triple("Allow “Nearby devices” so the app can act as a Bluetooth keyboard.", "Allow", askPermissions)
        !state.btOn -> Triple("Bluetooth is off.", "Turn on") {
            runCatching { ctx.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
            Unit
        }
        stalled -> Triple(
            "The keyboard/mouse service is not running. If Start does not help, another app may be acting as the phone's Bluetooth keyboard (close it), or this phone's Bluetooth lacks the HID device profile.",
            "Start", askPermissions,
        )
        state.registered && devices.isEmpty() && state.conn == Conn.DISCONNECTED ->
            Triple("No host yet. Pair a computer, TV or console with this phone.", "Add device", addDevice)
        else -> return
    }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (button != null) Button(action, Modifier.padding(start = 8.dp)) { Text(button) }
        }
    }
}
