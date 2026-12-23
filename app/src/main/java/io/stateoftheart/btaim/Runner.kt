package io.stateoftheart.btaim

import androidx.compose.runtime.mutableStateMapOf
import io.stateoftheart.btaim.data.Action
import io.stateoftheart.btaim.data.Control
import io.stateoftheart.btaim.hid.Hid
import io.stateoftheart.btaim.ir.Ir
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Executes button actions: what happens when a button goes down and when it comes back up. */
object Runner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = HashMap<String, Job>()

    /** Ids of latching buttons that are currently "down". Observed by the UI. */
    val latched = mutableStateMapOf<String, Boolean>()

    /** Last problem worth telling the user about (e.g. IR failed). */
    val error = MutableStateFlow<String?>(null)

    private fun latches(c: Control) = c.toggle && (c.action is Action.Key || c.action is Action.Mouse)

    fun press(c: Control) {
        val a = c.action ?: return
        if (latches(c)) {
            if (latched.remove(c.id) != null) up(c.id, a) else { latched[c.id] = true; down(c.id, a) }
            return
        }
        when (a) {
            is Action.Key, is Action.Mouse, is Action.Media -> down(c.id, a)
            is Action.Text -> Hid.type(a.text + if (a.enter) "\n" else "")
            is Action.HostLayout -> Hid.switchLayout(a.layoutId)
            is Action.Ir -> {
                jobs.remove(c.id)?.cancel()
                jobs[c.id] = scope.launch {
                    sendIr(a)
                    if (a.repeat) {
                        delay(300)
                        while (isActive) { sendIr(a); delay(110) }
                    }
                }
            }
            is Action.Macro -> if (jobs[c.id]?.isActive != true) jobs[c.id] = scope.launch { a.steps.forEach { tap(it.action); delay(it.delayMs.toLong()) } }
        }
    }

    fun release(c: Control) {
        val a = c.action ?: return
        if (latches(c)) return
        when (a) {
            is Action.Key, is Action.Mouse, is Action.Media -> up(c.id, a)
            is Action.Ir -> if (a.repeat) jobs.remove(c.id)?.cancel()
            else -> {}
        }
    }

    /** Releases everything that is latched (layout switched, editor opened...). */
    fun releaseAll(controls: List<Control>) {
        for (c in controls) if (latched.remove(c.id) != null) c.action?.let { up(c.id, it) }
    }

    private fun down(id: String, a: Action) {
        when (a) {
            is Action.Key -> Hid.holdKeys(id, a.mods, a.keys)
            is Action.Mouse -> Hid.holdButton(id, a.button)
            is Action.Media -> Hid.consumer(a.usage)
            else -> {}
        }
    }

    private fun up(id: String, a: Action) {
        when (a) {
            is Action.Key -> Hid.releaseKeys(id)
            is Action.Mouse -> Hid.releaseButton(id)
            is Action.Media -> Hid.consumer(0)
            else -> {}
        }
    }

    private fun sendIr(a: Action.Ir) {
        Ir.transmit(a.code)?.let { error.value = it }
    }

    /** One complete press-and-release of [a]; used for macro steps and the editor's "Test" button. */
    suspend fun tap(a: Action) {
        when (a) {
            is Action.Key -> Hid.tapKeysAwait(a.mods, a.keys)
            is Action.Mouse -> Hid.clickAwait(a.button)
            is Action.Media -> Hid.consumerAwait(a.usage)
            is Action.Text -> Hid.typeAwait(a.text + if (a.enter) "\n" else "")
            is Action.HostLayout -> Hid.switchLayoutAwait(a.layoutId)
            is Action.Ir -> sendIr(a)
            is Action.Macro -> a.steps.forEach { tap(it.action); delay(it.delayMs.toLong()) }
        }
    }

    fun test(a: Action) {
        scope.launch { tap(a) }
    }
}
