package io.stateoftheart.btaim.ui

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.stateoftheart.btaim.Runner
import io.stateoftheart.btaim.data.Control
import io.stateoftheart.btaim.data.ControlType
import io.stateoftheart.btaim.data.Layout
import io.stateoftheart.btaim.data.Settings
import io.stateoftheart.btaim.data.describe
import io.stateoftheart.btaim.hid.Hid
import kotlin.math.min

val ControlShape = RoundedCornerShape(14.dp)

/** A layout in use: every control is live. */
@Composable
fun LayoutView(layout: Layout, settings: Settings, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize().padding(4.dp)) {
        val cw = maxWidth / layout.cols
        val ch = maxHeight / layout.rows
        for (c in layout.controls) key(c.id) {
            Box(Modifier.offset(cw * c.x, ch * c.y).size(cw * c.w, ch * c.h).padding(3.dp)) {
                when (c.type) {
                    ControlType.BUTTON -> ButtonControl(c, settings)
                    ControlType.TOUCHPAD -> TouchpadControl(c, settings)
                }
            }
        }
    }
}

/** What a control looks like; shared by the live view and the editor. */
@Composable
fun ControlFace(c: Control, active: Boolean = false, modifier: Modifier = Modifier) {
    val base = controlColor(c, MaterialTheme.colorScheme.isDark)
    val ink = inkOn(base)
    val bg = if (active) ink.copy(alpha = if (ink == Color.White) 0.28f else 0.16f).compositeOver(base) else base
    BoxWithConstraints(modifier.fillMaxSize().clip(ControlShape).background(bg), contentAlignment = Alignment.Center) {
        val caption = c.label.ifEmpty { if (c.type == ControlType.BUTTON) c.action.describe() else "" }
        when {
            caption.isNotEmpty() -> {
                // As large as fits on one line of the control, within readable bounds;
                // captions that are still too long wrap onto a second line.
                val longest = caption.split('\n').maxOf { it.length }.coerceAtLeast(2)
                val size = with(LocalDensity.current) { min(maxHeight.toPx() * 0.36f, (maxWidth.toPx() - 8.dp.toPx()) / (longest * 0.56f)).toSp() }
                Text(
                    caption,
                    color = ink,
                    fontSize = size.value.coerceIn(11f, 20f).sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
            c.type == ControlType.TOUCHPAD -> Icon(Icons.Mouse, "Touchpad", tint = ink.copy(alpha = 0.25f), modifier = Modifier.size(36.dp))
        }
    }
}

@Composable
private fun ButtonControl(c: Control, settings: Settings) {
    var pressed by remember { mutableStateOf(false) }
    val view = LocalView.current
    val control by rememberUpdatedState(c)
    val haptics by rememberUpdatedState(settings.haptics)
    DisposableEffect(c.id) { onDispose { if (pressed) Runner.release(control) } }
    ControlFace(
        c, active = pressed || Runner.latched[c.id] == true,
        modifier = Modifier.pointerInput(c.id) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false).consume()
                val held = control
                pressed = true
                if (haptics) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                Runner.press(held)
                waitForUpOrCancellation()
                pressed = false
                Runner.release(held)
            }
        },
    )
}

/**
 * Touchpad. The gestures live in [PadGestures]; this feeds it the fingers that are on the control
 * and passes what it decides on to the host.
 */
@Composable
private fun TouchpadControl(c: Control, settings: Settings) {
    val view = LocalView.current
    val density = LocalDensity.current.density
    val haptics by rememberUpdatedState(settings.haptics)
    val pad = remember(c.id, density) {
        val hold = "pad-" + c.id
        fun buzz() { if (haptics) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
        PadGestures(object : PadGestures.Out {
            override fun move(dx: Int, dy: Int) { Hid.move(dx, dy) }
            override fun scroll(wheel: Int, pan: Int) { Hid.scroll(wheel, pan) }
            override fun click(button: Int) { buzz(); Hid.click(button) }
            override fun press(button: Int) { buzz(); Hid.holdButton(hold, button) }
            override fun release() { Hid.releaseButton(hold) }
        }, density)
    }
    SideEffect {
        pad.options = c.pad
        pad.pointerSpeed = settings.pointerSpeed
        pad.scrollSpeed = settings.scrollSpeed
        pad.invertScroll = settings.invertScroll
    }
    DisposableEffect(pad) { onDispose { pad.cancel() } }
    ControlFace(
        c,
        modifier = Modifier.pointerInput(pad) {
            awaitPointerEventScope {
                while (true) {
                    // A tap keeps the button down for a moment; wake up to release it.
                    val wait = pad.deadline?.let { (it - SystemClock.uptimeMillis()).coerceAtLeast(1) }
                    val ev = if (wait == null) awaitPointerEvent() else withTimeoutOrNull(wait) { awaitPointerEvent() }
                    if (ev == null) { pad.timeout(SystemClock.uptimeMillis()); continue }
                    for (ch in ev.changes) {
                        val id = ch.id.value
                        when {
                            ch.pressed && !pad.has(id) -> pad.down(id, ch.position.x, ch.position.y, ch.uptimeMillis)
                            ch.pressed -> pad.move(id, ch.position.x, ch.position.y, ch.uptimeMillis)
                            pad.has(id) -> pad.up(id, ch.uptimeMillis)
                        }
                        ch.consume()
                    }
                }
            }
        },
    )
}
