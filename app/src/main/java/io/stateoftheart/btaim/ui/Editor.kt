package io.stateoftheart.btaim.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.stateoftheart.btaim.data.Control
import io.stateoftheart.btaim.data.ControlType
import io.stateoftheart.btaim.data.Fold
import io.stateoftheart.btaim.data.Layout
import io.stateoftheart.btaim.data.Store
import io.stateoftheart.btaim.data.newId
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Selection id of the keyboard-hidden zone (control ids are random and never start with '#'). */
private const val ZONE = "#zone"

/**
 * Layout editor. Controls live on a grid: drag one to move it, drag the handle of the selected
 * control to resize it, tap it again (or the pencil) for its properties. The zone that hides
 * while the on-screen keyboard is open is moved by its two edge handles. Changes save immediately.
 */
@Composable
fun EditorScreen(layoutId: String, done: () -> Unit) {
    val layouts by Store.layouts.collectAsState()
    val layout = layouts.firstOrNull { it.id == layoutId }
    if (layout == null) {
        LaunchedEffect(Unit) { done() }
        return
    }
    var selected by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Control?>(null) }
    var addMenu by remember { mutableStateOf(false) }
    var gridDialog by remember { mutableStateOf(false) }
    var renameDialog by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val say: (String) -> Unit = { msg -> scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(msg) } }
    val sel = layout.controls.firstOrNull { it.id == selected }
    val zone = layout.validFold()
    // How far the zone's edges are being dragged right now, in pixels.
    var zoneDrag by remember { mutableStateOf(Offset.Zero) }

    fun place(c: Control): Boolean {
        if (!layout.fits(c)) { say("That spot is taken"); return false }
        Store.saveLayout(layout.copy(controls = layout.controls.map { if (it.id == c.id) c else it }))
        return true
    }

    fun add(type: ControlType) {
        // Preferred size first, then smaller ones until something fits.
        val sizes = when (type) {
            ControlType.BUTTON -> listOf(2 to 1, 1 to 1)
            ControlType.TOUCHPAD -> listOf(4 to 4, 3 to 3, 2 to 2, 1 to 1)
        }
        for ((w, h) in sizes) {
            if (w > layout.cols || h > layout.rows) continue
            val spot = layout.freeSpot(w, h) ?: continue
            val c = Control(type = type, x = spot.first, y = spot.second, w = w, h = h)
            Store.saveLayout(layout.copy(controls = layout.controls + c))
            selected = c.id
            if (type == ControlType.BUTTON) editing = c
            return
        }
        say("No free space. Add rows in the grid settings or shrink a control.")
    }

    fun addZone() {
        if (zone == null) {
            if (layout.rows < 2) { say("The zone needs a grid with at least two rows"); return }
            // Start below the lowest touchpad: what usually stays useful while typing.
            val from = (layout.controls.filter { it.type == ControlType.TOUCHPAD }.maxOfOrNull { it.y + it.h } ?: (layout.rows / 2))
                .coerceIn(1, layout.rows - 1)
            Store.saveLayout(layout.copy(fold = Fold(from, layout.rows)))
        }
        selected = ZONE
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(done) { Icon(Icons.Back, "Done") } },
                title = { Text(layout.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.pointerInput(Unit) { detectTapGestures { renameDialog = true } }) },
                actions = {
                    IconButton({ gridDialog = true }) { Icon(Icons.Grid, "Grid size") }
                    Box {
                        IconButton({ addMenu = true }) { Icon(Icons.Add, "Add control") }
                        DropdownMenu(addMenu, { addMenu = false }) {
                            DropdownMenuItem({ Text("Button") }, { addMenu = false; add(ControlType.BUTTON) })
                            DropdownMenuItem({ Text("Touchpad") }, { addMenu = false; add(ControlType.TOUCHPAD) })
                            DropdownMenuItem(
                                { Text(if (zone == null) "Zone hidden by the keyboard" else "Zone hidden by the keyboard ✓") },
                                { addMenu = false; addZone() },
                            )
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selected == ZONE && zone != null) {
                        Text(
                            (if (zone.to - zone.from == 1) "Row ${zone.to} hides" else "Rows ${zone.from + 1}–${zone.to} hide") +
                                " while the on-screen keyboard is open. Drag the two handles.",
                            Modifier.weight(1f).padding(12.dp), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton({ Store.saveLayout(layout.copy(fold = null)); selected = null }) { Icon(Icons.Delete, null); Text(" Remove") }
                    } else if (sel == null) {
                        Text(
                            "Tap a control to select it. Drag to move, drag the dot to resize.",
                            Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        TextButton({ editing = sel }) { Icon(Icons.Edit, null); Text(" Edit") }
                        TextButton({
                            val spot = layout.freeSpot(sel.w, sel.h)
                            if (spot == null) say("No free space for a copy") else {
                                val c = sel.copy(id = newId(), x = spot.first, y = spot.second)
                                Store.saveLayout(layout.copy(controls = layout.controls + c))
                                selected = c.id
                            }
                        }) { Icon(Icons.Copy, null); Text(" Copy") }
                        TextButton({
                            Store.saveLayout(layout.copy(controls = layout.controls.filter { it.id != sel.id }))
                            selected = null
                        }) { Icon(Icons.Delete, null); Text(" Delete") }
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        BoxWithConstraints(
            Modifier.padding(pad).fillMaxSize().padding(4.dp)
                .pointerInput(Unit) { detectTapGestures { selected = null } },
        ) {
            val cw = constraints.maxWidth.toFloat() / layout.cols
            val ch = constraints.maxHeight.toFloat() / layout.rows
            val line = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
            Canvas(Modifier.fillMaxSize()) {
                for (i in 0..layout.cols) drawLine(line, Offset(i * cw, 0f), Offset(i * cw, size.height))
                for (i in 0..layout.rows) drawLine(line, Offset(0f, i * ch), Offset(size.width, i * ch))
            }
            for (c in layout.controls) key(c.id) {
                EditableControl(
                    c, cw, ch, layout, selected == c.id,
                    onSelect = { if (selected == c.id) editing = c else selected = c.id },
                    onGrab = { selected = c.id },
                    onChange = { place(it) },
                )
            }
            if (zone != null) {
                val tint = MaterialTheme.colorScheme.secondary
                val top = zone.from * ch + zoneDrag.x
                val bottom = zone.to * ch + zoneDrag.y
                // Drawn over the controls, but a Canvas takes no touches: they stay editable.
                Canvas(Modifier.fillMaxSize()) {
                    drawRect(tint.copy(alpha = if (selected == ZONE) 0.22f else 0.13f), Offset(0f, top), Size(size.width, bottom - top))
                    val dash = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))
                    for (y in listOf(top, bottom)) drawLine(tint, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx(), pathEffect = dash)
                }
                // The upper handle sits left, the lower one right, so they never cover each other.
                ZoneHandle(top, 0.25f, constraints.maxWidth, constraints.maxHeight, selected == ZONE, { selected = ZONE }, { zoneDrag = zoneDrag.copy(x = it) }) { moved ->
                    val least = if (zone.to == layout.rows) 1 else 0 // at least one row must stay visible
                    val from = (zone.from + moved / ch).roundToInt().coerceIn(min(least, zone.to - 1), zone.to - 1)
                    zoneDrag = Offset.Zero
                    if (from != zone.from) Store.saveLayout(layout.copy(fold = zone.copy(from = from)))
                }
                ZoneHandle(bottom, 0.75f, constraints.maxWidth, constraints.maxHeight, selected == ZONE, { selected = ZONE }, { zoneDrag = zoneDrag.copy(y = it) }) { moved ->
                    val most = if (zone.from == 0) layout.rows - 1 else layout.rows
                    val to = (zone.to + moved / ch).roundToInt().coerceIn(zone.from + 1, max(most, zone.from + 1))
                    zoneDrag = Offset.Zero
                    if (to != zone.to) Store.saveLayout(layout.copy(fold = zone.copy(to = to)))
                }
            }
        }
    }

    editing?.let { c ->
        ControlDialog(c, onDismiss = { editing = null }) { changed ->
            Store.saveLayout(layout.copy(controls = layout.controls.map { if (it.id == changed.id) changed else it }))
            editing = null
        }
    }
    if (gridDialog) GridDialog(layout, { gridDialog = false }) { cols, rows ->
        // A zone that no longer fits the grid is cut down, or dropped if nothing would stay visible.
        val resized = layout.copy(cols = cols, rows = rows, fold = layout.fold?.let { it.copy(to = min(it.to, rows)) })
        Store.saveLayout(resized.copy(fold = resized.validFold()))
        gridDialog = false
    }
    if (renameDialog) NameDialog("Layout name", layout.name, { renameDialog = false }) {
        Store.saveLayout(layout.copy(name = it))
        renameDialog = false
    }
}

@Composable
private fun EditableControl(
    c: Control, cw: Float, ch: Float, layout: Layout, selected: Boolean,
    onSelect: () -> Unit, onGrab: () -> Unit, onChange: (Control) -> Unit,
) {
    var move by remember { mutableStateOf(Offset.Zero) }
    var grow by remember { mutableStateOf(Offset.Zero) }
    val cur by rememberUpdatedState(c)
    val lay by rememberUpdatedState(layout)
    // Gesture blocks outlive recompositions, so they must call the latest callbacks.
    val select by rememberUpdatedState(onSelect)
    val grab by rememberUpdatedState(onGrab)
    val changeTo by rememberUpdatedState(onChange)
    val density = LocalDensity.current
    val wPx = max(c.w * cw + grow.x, cw * 0.6f)
    val hPx = max(c.h * ch + grow.y, ch * 0.6f)
    Box(
        Modifier
            .offset { IntOffset((c.x * cw + move.x).roundToInt(), (c.y * ch + move.y).roundToInt()) }
            .size(with(density) { wPx.toDp() }, with(density) { hPx.toDp() })
            .padding(3.dp)
            .pointerInput(c.id) { detectTapGestures { select() } }
            .pointerInput(c.id, cw, ch) {
                detectDragGestures(
                    onDragStart = { grab() },
                    onDragCancel = { move = Offset.Zero },
                    onDragEnd = {
                        val k = cur
                        val x = ((k.x * cw + move.x) / cw).roundToInt().coerceIn(0, max(lay.cols - k.w, 0))
                        val y = ((k.y * ch + move.y) / ch).roundToInt().coerceIn(0, max(lay.rows - k.h, 0))
                        move = Offset.Zero
                        if (x != k.x || y != k.y) changeTo(k.copy(x = x, y = y))
                    },
                ) { change, d -> change.consume(); move += d }
            },
    ) {
        ControlFace(c)
        if (selected) {
            Box(Modifier.fillMaxSize().border(2.dp, MaterialTheme.colorScheme.primary, ControlShape))
            Box(
                Modifier.align(Alignment.BottomEnd).size(34.dp)
                    .pointerInput(c.id, cw, ch) {
                        detectDragGestures(
                            onDragCancel = { grow = Offset.Zero },
                            onDragEnd = {
                                val k = cur
                                val w = ((k.w * cw + grow.x) / cw).roundToInt().coerceIn(1, max(lay.cols - k.x, 1))
                                val h = ((k.h * ch + grow.y) / ch).roundToInt().coerceIn(1, max(lay.rows - k.y, 1))
                                grow = Offset.Zero
                                if (w != k.w || h != k.h) changeTo(k.copy(w = w, h = h))
                            },
                        ) { change, d -> change.consume(); grow += d }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(18.dp).background(MaterialTheme.colorScheme.primary, CircleShape).border(2.dp, Color.Black.copy(alpha = 0.5f), CircleShape))
            }
        }
    }
}

/**
 * One edge of the keyboard-hidden zone: a pill on the line at height [y] (pixels), dragged up and
 * down. [at] is its horizontal position as a fraction of [width].
 */
@Composable
private fun ZoneHandle(
    y: Float, at: Float, width: Int, height: Int, selected: Boolean,
    onSelect: () -> Unit, onDrag: (Float) -> Unit, onDrop: (Float) -> Unit,
) {
    val select by rememberUpdatedState(onSelect)
    val drag by rememberUpdatedState(onDrag)
    val drop by rememberUpdatedState(onDrop)
    val density = LocalDensity.current
    val w = with(density) { 64.dp.roundToPx() }
    val h = with(density) { 30.dp.roundToPx() }
    var moved by remember { mutableStateOf(0f) }
    val color = MaterialTheme.colorScheme.secondary
    Box(
        Modifier
            // Kept inside the grid: touches outside the parent would not reach it.
            .offset { IntOffset((width * at).roundToInt() - w / 2, (y.roundToInt() - h / 2).coerceIn(0, max(height - h, 0))) }
            .size(64.dp, 30.dp)
            .pointerInput(Unit) { detectTapGestures { select() } }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { moved = 0f; select() },
                    onDragCancel = { moved = 0f; drag(0f) },
                    onDragEnd = { val by = moved; moved = 0f; drop(by) },
                ) { change, d -> change.consume(); moved += d.y; drag(moved) }
            }
            .background(if (selected) color else color.copy(alpha = 0.75f), CircleShape)
            .border(2.dp, Color.Black.copy(alpha = 0.5f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Keyboard, "Zone hidden by the keyboard", tint = MaterialTheme.colorScheme.onSecondary, modifier = Modifier.size(18.dp))
            Icon(Icons.UpDown, null, tint = MaterialTheme.colorScheme.onSecondary, modifier = Modifier.padding(start = 4.dp).size(18.dp))
        }
    }
}

@Composable
private fun GridDialog(layout: Layout, dismiss: () -> Unit, apply: (Int, Int) -> Unit) {
    // The grid cannot shrink past the controls already on it.
    val minCols = layout.controls.maxOfOrNull { it.x + it.w } ?: 1
    val minRows = layout.controls.maxOfOrNull { it.y + it.h } ?: 1
    var cols by remember { mutableStateOf(layout.cols) }
    var rows by remember { mutableStateOf(layout.rows) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Grid size") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Stepper("Columns", cols, max(minCols, 1)..12) { cols = it }
                Stepper("Rows", rows, max(minRows, 1)..24) { rows = it }
                Text(
                    "More cells give finer placement. Sizes of existing controls stay the same in cells.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton({ apply(cols, rows) }) { Text("Apply") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } },
    )
}

@Composable
fun Stepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        TextButton({ onChange(value - 1) }, enabled = value > range.first) { Text("−") }
        Text(value.toString(), Modifier.padding(horizontal = 8.dp))
        TextButton({ onChange(value + 1) }, enabled = value < range.last) { Text("+") }
    }
}

@Composable
fun NameDialog(title: String, initial: String, dismiss: () -> Unit, apply: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
        confirmButton = { TextButton({ apply(text.trim()) }, enabled = text.isNotBlank()) { Text("OK") } },
        dismissButton = { TextButton(dismiss) { Text("Cancel") } },
    )
}
