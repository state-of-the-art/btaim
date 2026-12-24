package io.stateoftheart.btaim.ui

import android.content.ClipboardManager
import android.view.KeyEvent
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.password
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.stateoftheart.btaim.data.SWITCH_OFF
import io.stateoftheart.btaim.data.Settings
import io.stateoftheart.btaim.data.Store
import io.stateoftheart.btaim.hid.Conn
import io.stateoftheart.btaim.hid.Hid
import io.stateoftheart.btaim.hid.HidState
import io.stateoftheart.btaim.hid.Keymaps
import io.stateoftheart.btaim.hid.Keys
import io.stateoftheart.btaim.hid.LocalEcho
import io.stateoftheart.btaim.hid.Passthrough
import io.stateoftheart.btaim.statusText

/** Text up to this long, on one line, is pasted without asking first. */
private const val PASTE_UNASKED = 200

/**
 * Text typed with the phone's own keyboard goes to the host as you type. The field keeps a local
 * echo; every edit is replayed on the host as backspaces plus the new characters. Keys that do
 * not type text (arrows, Esc, F-keys, Ctrl combinations...) go to the host as they are.
 */
@Composable
fun TypingBar(state: HidState, settings: Settings, say: (String) -> Unit) {
    val ctx = LocalContext.current
    val activity = LocalActivity.current
    var field by remember { mutableStateOf(TextFieldValue("")) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val secret = settings.passwordMode
    val echo = remember { LocalEcho() }
    // Empties the local echo; the host keeps what was typed.
    fun clear() {
        echo.cleared(field.text)
        field = TextFieldValue("")
    }
    // Runs once the field has been drawn with its current text (this function reads it below).
    SideEffect { echo.drawn() }
    val keys = remember {
        Passthrough(object : Passthrough.Out {
            override fun hold(id: String, mods: Int, keys: List<Int>) = Hid.holdKeys(id, mods, keys)
            override fun release(id: String) = Hid.releaseKeys(id)
        })
    }
    // The keyboard can close with a key still down.
    DisposableEffect(Unit) { onDispose { keys.reset(); Hid.releaseKeysOf(Passthrough.ID) } }
    var confirm by remember { mutableStateOf<String?>(null) }

    val devices by Store.devices.collectAsState()
    val believed by Hid.hostLayout.collectAsState()
    val host = devices.firstOrNull { it.address == state.device?.address }?.takeIf { state.conn == Conn.CONNECTED }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Narrower than stock buttons, so that everything fits on small screens too.
            val tight = PaddingValues(horizontal = 10.dp)
            for ((name, usage) in listOf("Esc" to Keys.ESC, "Tab" to Keys.TAB, "⌫" to Keys.BACKSPACE, "⏎" to Keys.ENTER)) {
                TextButton({ Hid.tapKey(0, usage) }, Modifier.defaultMinSize(minWidth = 44.dp), contentPadding = tight) { Text(name) }
            }
            IconButton({
                // The phone keeps its clipboard to itself while it is locked.
                activity.whenUnlocked {
                    val text = clipboardText(ctx)
                    when {
                        text.isEmpty() -> say("The clipboard has no text")
                        text.length <= PASTE_UNASKED && '\n' !in text && '\r' !in text -> Hid.type(text, secret = secret)
                        else -> confirm = text
                    }
                }
            }) { Icon(Icons.Paste, "Paste the clipboard on the host", tint = MaterialTheme.colorScheme.primary) }
            Spacer(Modifier.weight(1f))
            // The layout the app believes the host is in. If the letters come out wrong, the
            // belief is wrong: a tap corrects it without pressing anything on the host.
            val layouts = host?.usableKeymaps().orEmpty()
            if (host != null && host.layoutSwitch != SWITCH_OFF && layouts.size > 1) {
                var menu by remember { mutableStateOf(false) }
                Box {
                    TextButton(
                        { if (layouts.size == 2) Hid.assumeLayout(1 - believed.coerceIn(0, 1)) else menu = true },
                        contentPadding = tight,
                    ) {
                        Text("Host: " + (Keymaps[layouts.getOrElse(believed) { layouts[0] }.id]?.short ?: "?"), maxLines = 1, softWrap = false)
                    }
                    DropdownMenu(menu, { menu = false }) {
                        layouts.forEachIndexed { i, l ->
                            DropdownMenuItem(
                                { Text("The host is in " + (Keymaps[l.id]?.name ?: l.id)) },
                                { menu = false; Hid.assumeLayout(i) },
                                trailingIcon = { if (i == believed) Icon(Icons.Check, "Current") },
                            )
                        }
                    }
                }
            }
        }
        OutlinedTextField(
            value = field,
            onValueChange = { new ->
                val stale = echo.pending
                val edit = echo.edit(field.text, new.text)
                if (edit.backspaces > 0 || edit.typed.isNotEmpty()) Hid.type(edit.typed, backspaces = edit.backspaces, secret = secret)
                field = if (stale) TextFieldValue(edit.shown, TextRange(edit.shown.length)) else new
            },
            placeholder = { Text(if (secret) "Password mode: what you type is hidden" else "Type here — it is sent to the host", maxLines = 1) },
            singleLine = true,
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text,
                autoCorrectEnabled = !secret,
                imeAction = ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(onSend = { Hid.tapKey(0, Keys.ENTER); clear() }),
            trailingIcon = {
                Row {
                    if (field.text.isNotEmpty()) IconButton({ clear() }) { Icon(Icons.Close, "Clear the field (the host keeps the text)") }
                    IconButton({
                        // What was typed so far must not show up, or stay behind, when the mode changes.
                        clear()
                        Store.updateSettings { it.copy(passwordMode = !secret) }
                        say(if (secret) "Password mode off: the keyboard may suggest words again" else "Password mode: typing is hidden, the keyboard is asked not to learn it")
                    }) {
                        Icon(
                            if (secret) Icons.EyeOff else Icons.Eye, if (secret) "Password mode is on" else "Password mode is off",
                            tint = if (secret) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { if (secret) password() }.onPreviewKeyEvent { ev ->
                val e = ev.nativeKeyEvent
                val result = when (e.action) {
                    KeyEvent.ACTION_DOWN -> {
                        val char = e.unicodeChar
                        keys.down(e.keyCode, e.metaState, printable = char != 0 && !Character.isISOControl(char), fieldEmpty = field.text.isEmpty())
                    }
                    KeyEvent.ACTION_UP -> keys.up(e.keyCode)
                    else -> Passthrough.Result.TEXT
                }
                // After an arrow, Esc or a shortcut the host's text is no longer what the field shows.
                if (result == Passthrough.Result.SENT) clear()
                result != Passthrough.Result.TEXT
            },
        )
    }
    confirm?.let { text -> SendTextDialog("Paste on the host", text, secret) { confirm = null } }
}

private fun clipboardText(ctx: android.content.Context): String = runCatching {
    val clip = ctx.getSystemService(ClipboardManager::class.java)?.primaryClip
    if (clip == null || clip.itemCount == 0) "" else clip.getItemAt(0).coerceToText(ctx)?.toString().orEmpty()
}.getOrDefault("")

/**
 * Asks before typing [text] on the host: it shows where the text goes and what it is, because
 * line breaks press Enter there and a long text takes a while. [masked] hides the text itself.
 */
@Composable
fun SendTextDialog(title: String, text: String, masked: Boolean = false, done: () -> Unit) {
    val state by Hid.state.collectAsState()
    val connected = state.conn == Conn.CONNECTED
    var enter by remember { mutableStateOf(false) }
    val lines = text.count { it == '\n' }
    AlertDialog(
        onDismissRequest = done,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    if (connected) "To: ${state.device?.name}" else statusText(state) + ". Connect a host first.",
                    color = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.small,
                    modifier = Modifier.padding(vertical = 10.dp).fillMaxWidth().heightIn(max = 180.dp),
                ) {
                    Text(
                        if (masked) "•".repeat(text.length.coerceAtMost(24)) else text.take(2000) + if (text.length > 2000) "…" else "",
                        Modifier.verticalScroll(rememberScrollState()).padding(10.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Text(
                    "${text.length} characters" + (if (lines > 0) ", $lines line ${if (lines == 1) "break (it presses Enter)" else "breaks (each presses Enter)"}" else "") +
                        (if (text.length > 600) ", about ${text.length / 55 + 1} s" else "") + ". It is typed where the cursor is on the host.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                SwitchRow("Press Enter afterwards", enter) { enter = it }
            }
        },
        confirmButton = { TextButton({ Hid.type(text + if (enter) "\n" else "", secret = masked); done() }, enabled = connected) { Text("Type it") } },
        dismissButton = { TextButton(done) { Text("Cancel") } },
    )
}

/** A line shown while a longer text is being typed on the host, with a way to stop it. */
@Composable
fun TypingProgress() {
    val left by Hid.typing.collectAsState()
    if (left < 40) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Typing on the host… $left characters left", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton({ Hid.stopTyping() }) { Text("Stop") }
        }
    }
}
