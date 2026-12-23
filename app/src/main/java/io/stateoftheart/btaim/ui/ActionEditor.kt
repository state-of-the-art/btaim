package io.stateoftheart.btaim.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.stateoftheart.btaim.Runner
import io.stateoftheart.btaim.data.Action
import io.stateoftheart.btaim.data.Combo
import io.stateoftheart.btaim.data.Control
import io.stateoftheart.btaim.data.ControlType
import io.stateoftheart.btaim.data.IrCode
import io.stateoftheart.btaim.data.MOUSE_BUTTONS
import io.stateoftheart.btaim.data.Step
import io.stateoftheart.btaim.data.Store
import io.stateoftheart.btaim.data.describe
import io.stateoftheart.btaim.hid.Keymaps
import io.stateoftheart.btaim.hid.Keys
import io.stateoftheart.btaim.ir.Ir

/** Full-screen properties of one control: caption, colour and, for buttons, the action. */
@Composable
fun ControlDialog(initial: Control, onDismiss: () -> Unit, onSave: (Control) -> Unit) {
    var c by remember { mutableStateOf(initial) }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.imePadding()) {
                Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onDismiss) { Icon(Icons.Close, "Cancel") }
                    Text(
                        when (c.type) { ControlType.BUTTON -> "Button"; ControlType.TOUCHPAD -> "Touchpad" },
                        Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleLarge,
                    )
                    TextButton({ onSave(c) }) { Text("Save") }
                }
                Column(
                    Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        c.label, { c = c.copy(label = it) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text("Caption") },
                        placeholder = { Text(if (c.type == ControlType.BUTTON) c.action.describe().ifEmpty { "Optional" } else "Optional") },
                    )
                    Text("Colour", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (argb in PALETTE) {
                            val shown = controlColor(c.copy(color = argb), MaterialTheme.colorScheme.isDark)
                            Box(
                                Modifier.size(38.dp).background(shown, CircleShape)
                                    .border(if (c.color == argb) 3.dp else 1.dp, if (c.color == argb) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
                                    .clickable { c = c.copy(color = argb) },
                            )
                        }
                    }
                    if (c.type == ControlType.BUTTON) {
                        Text("Action", style = MaterialTheme.typography.labelLarge)
                        ActionEditor(c.action) { c = c.copy(action = it) }
                        if (c.action is Action.Key || c.action is Action.Mouse) {
                            SwitchRow("Latch: tap to hold, tap again to release", c.toggle) { c = c.copy(toggle = it) }
                        }
                    } else {
                        val p = c.pad
                        Text("Gestures", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "One finger always moves the pointer. Choose what else this touchpad does.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column {
                            SwitchRow("Tap: left click", p.tap) { c = c.copy(pad = p.copy(tap = it)) }
                            SwitchRow("Two-finger tap: right click", p.twoFingerTap) { c = c.copy(pad = p.copy(twoFingerTap = it)) }
                            SwitchRow("Three-finger tap: middle click", p.threeFingerTap) { c = c.copy(pad = p.copy(threeFingerTap = it)) }
                            SwitchRow("Two fingers up/down: scroll", p.scrollV) { c = c.copy(pad = p.copy(scrollV = it)) }
                            SwitchRow("Two fingers left/right: scroll sideways", p.scrollH) { c = c.copy(pad = p.copy(scrollH = it)) }
                            SwitchRow("Tap, then drag: move with the left button held", p.tapDrag && p.tap, enabled = p.tap) { c = c.copy(pad = p.copy(tapDrag = it)) }
                        }
                        Text(
                            "With “tap, then drag” on, a tap presses the button at once and lets go 0.2 s later, " +
                                "so that a second touch can carry on as a drag. Scroll speed and direction are in Settings.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private val TYPES = listOf("Key", "Media", "Mouse", "Text", "Language", "IR", "Macro")

private fun typeOf(a: Action?): String? = when (a) {
    is Action.Key -> "Key"; is Action.Media -> "Media"; is Action.Mouse -> "Mouse"; is Action.Text -> "Text"
    is Action.HostLayout -> "Language"; is Action.Ir -> "IR"; is Action.Macro -> "Macro"; null -> null
}

private fun blank(type: String): Action = when (type) {
    "Key" -> Action.Key(keys = listOf(Keys.ENTER)); "Media" -> Action.Media(); "Mouse" -> Action.Mouse(); "Text" -> Action.Text()
    "Language" -> Action.HostLayout(); "IR" -> Action.Ir(); else -> Action.Macro()
}

/** Edits one [Action]. [nested] is true inside a macro step (no macros within macros). */
@Composable
fun ActionEditor(action: Action?, nested: Boolean = false, onChange: (Action) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (name in TYPES) {
                if (!(nested && name == "Macro")) FilterChip(typeOf(action) == name, { if (typeOf(action) != name) onChange(blank(name)) }, { Text(name) })
            }
        }
        when (action) {
            null -> Text("Choose what the button does.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            is Action.Key -> KeyForm(action, onChange)
            is Action.Media -> PickRow("Function", Keys.mediaName(action.usage), Keys.MEDIA) { onChange(Action.Media(it)) }
            is Action.Mouse -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((name, mask) in MOUSE_BUTTONS) FilterChip(action.button == mask, { onChange(Action.Mouse(mask)) }, { Text(name) })
            }
            is Action.Text -> {
                OutlinedTextField(action.text, { onChange(action.copy(text = it)) }, Modifier.fillMaxWidth(), label = { Text("Text to type") }, maxLines = 4)
                SwitchRow("Press Enter afterwards", action.enter) { onChange(action.copy(enter = it)) }
            }
            is Action.HostLayout -> {
                val devices by Store.devices.collectAsState()
                val next = action.target == "toggle"
                // The layouts some host has, plus the one this button already names.
                val ids = (devices.flatMap { d -> d.usableKeymaps().map { it.id } } + listOfNotNull(action.layoutId.takeIf { !next })).distinct()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(next, { onChange(Action.HostLayout("toggle")) }, { Text("Next layout") })
                    for (id in ids) FilterChip(!next && action.layoutId == id, { onChange(Action.HostLayout(id)) }, { Text(Keymaps[id]?.name ?: id) })
                }
                Text(
                    "Presses the hotkey that changes the keyboard layout on the host. Each host has its own layouts and hotkeys: Devices → ⋮ → Typing.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            is Action.Ir -> IrForm(action, onChange)
            is Action.Macro -> MacroForm(action, onChange)
        }
        if (action != null) OutlinedButton({ Runner.test(action) }) { Text(if (action is Action.Ir) "Send now" else "Test on connected host") }
    }
}

@Composable
private fun KeyForm(a: Action.Key, onChange: (Action) -> Unit) {
    ComboEditor(Combo(a.mods, a.keys.firstOrNull() ?: 0)) { onChange(a.copy(mods = it.mods, keys = if (it.key != 0) listOf(it.key) else emptyList())) }
}

/** Modifier chips plus one optional key. */
@Composable
fun ComboEditor(c: Combo, onChange: (Combo) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((name, bit) in Keys.MODIFIERS) FilterChip(c.mods and bit != 0, { onChange(c.copy(mods = c.mods xor bit)) }, { Text(name) })
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            PickRow("Key", if (c.key != 0) Keys.name(c.key) else "none", Keys.NAMED) { onChange(c.copy(key = it)) }
        }
        if (c.key != 0) TextButton({ onChange(c.copy(key = 0)) }) { Text("No key") }
    }
}

@Composable
private fun IrForm(a: Action.Ir, onChange: (Action) -> Unit) {
    val code = a.code
    val ctx = LocalContext.current
    var protoMenu by remember { mutableStateOf(false) }
    var imported by remember { mutableStateOf<List<Pair<String, IrCode>>?>(null) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.getOrNull()
            val list = text?.let { Ir.parseFlipper(it) }.orEmpty()
            if (list.isEmpty()) Runner.error.value = "No usable IR signals found in that file" else imported = list
        }
    }
    if (!Ir.available) Text("This phone has no IR emitter, the code cannot be sent from here.", color = MaterialTheme.colorScheme.error)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Protocol", Modifier.weight(1f))
        Box {
            OutlinedButton({ protoMenu = true }) { Text(code.proto + " ▾") }
            DropdownMenu(protoMenu, { protoMenu = false }) {
                for (p in Ir.PROTOCOLS) DropdownMenuItem({ Text(p) }, { protoMenu = false; onChange(a.copy(code = code.copy(proto = p))) })
            }
        }
    }
    if (code.proto == "RAW") {
        var text by remember(code.raw) { mutableStateOf(code.raw.joinToString(" ")) }
        NumberField("Carrier, Hz", code.freq, 10) { onChange(a.copy(code = code.copy(freq = it))) }
        OutlinedTextField(
            text, { t -> text = t; Ir.parseRaw(t, code.freq)?.let { onChange(a.copy(code = it)) } },
            Modifier.fillMaxWidth(), label = { Text("Timings in µs (mark, space, …) or Pronto hex") }, minLines = 3, maxLines = 6,
        )
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { NumberField("Address, hex", code.addr, 16) { onChange(a.copy(code = code.copy(addr = it))) } }
            Box(Modifier.weight(1f)) { NumberField("Command, hex", code.cmd, 16) { onChange(a.copy(code = code.copy(cmd = it))) } }
        }
    }
    SwitchRow("Repeat while held (volume, channels)", a.repeat) { onChange(a.copy(repeat = it)) }
    OutlinedButton({ open.launch(arrayOf("*/*")) }) { Text("Import from Flipper .ir file") }
    imported?.let { list ->
        AlertDialog(
            onDismissRequest = { imported = null },
            title = { Text("Pick a signal") },
            text = {
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(list) { (name, c) ->
                        Column(Modifier.fillMaxWidth().clickable { imported = null; onChange(a.copy(code = c)) }.padding(vertical = 10.dp)) {
                            Text(name)
                            Text(Action.Ir(c).describe(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ imported = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MacroForm(a: Action.Macro, onChange: (Action) -> Unit) {
    var editIndex by remember { mutableStateOf<Int?>(null) }
    a.steps.forEachIndexed { i, s ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}. ${s.action.describe()}", Modifier.weight(1f).clickable { editIndex = i }.padding(vertical = 8.dp))
            Text("then ${s.delayMs} ms", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton({ onChange(a.copy(steps = a.steps.filterIndexed { j, _ -> j != i })) }) { Icon(Icons.Delete, "Remove step") }
        }
    }
    OutlinedButton({ editIndex = -1 }) { Text("Add step") }
    editIndex?.let { i ->
        val initial = a.steps.getOrNull(i)
        var action by remember(i) { mutableStateOf(initial?.action) }
        var pause by remember(i) { mutableStateOf((initial?.delayMs ?: 100).toString()) }
        AlertDialog(
            onDismissRequest = { editIndex = null },
            title = { Text("Macro step") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionEditor(action, nested = true) { action = it }
                    OutlinedTextField(pause, { t -> pause = t.filter(Char::isDigit).take(5) }, label = { Text("Pause afterwards, ms") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton({
                    val step = Step(action ?: return@TextButton, pause.toIntOrNull() ?: 0)
                    onChange(a.copy(steps = if (i < 0) a.steps + step else a.steps.mapIndexed { j, old -> if (j == i) step else old }))
                    editIndex = null
                }, enabled = action != null) { Text("OK") }
            },
            dismissButton = { TextButton({ editIndex = null }) { Text("Cancel") } },
        )
    }
}

// --- small form pieces ------------------------------------------------------------------------

@Composable
fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled) { onChange(!checked) }, verticalAlignment = Alignment.CenterVertically) {
        Text(
            label, Modifier.weight(1f).padding(vertical = 8.dp),
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
        )
        Spacer(Modifier.size(8.dp))
        Switch(checked, onChange, enabled = enabled)
    }
}

/** Integer field in the given [radix]; reports every value that parses. */
@Composable
private fun NumberField(label: String, value: Int, radix: Int, onChange: (Int) -> Unit) {
    fun show(v: Int) = if (radix == 16) "%X".format(v) else v.toString()
    var text by remember { mutableStateOf(show(value)) }
    LaunchedEffect(value) { if (text.toLongOrNull(radix)?.toInt() != value) text = show(value) }
    OutlinedTextField(
        text,
        { t ->
            text = t.filter { it.isLetterOrDigit() }.take(8).uppercase()
            text.toLongOrNull(radix)?.let { onChange(it.toInt()) }
        },
        Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
    )
}

/** A labelled value that opens a searchable list when tapped. */
@Composable
private fun PickRow(label: String, current: String, items: List<Pair<String, Int>>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        OutlinedButton({ open = true }) { Text("$current ▾") }
    }
    if (open) {
        var query by remember { mutableStateOf("") }
        val shown = items.filter { it.first.contains(query, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(label) },
            text = {
                Column {
                    OutlinedTextField(query, { query = it }, placeholder = { Text("Search") }, singleLine = true)
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(shown) { (name, value) ->
                            Text(name, Modifier.fillMaxWidth().clickable { open = false; onPick(value) }.padding(vertical = 12.dp, horizontal = 4.dp))
                        }
                    }
                }
            },
            confirmButton = { TextButton({ open = false }) { Text("Cancel") } },
        )
    }
}
