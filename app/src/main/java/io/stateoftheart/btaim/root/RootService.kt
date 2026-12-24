package io.stateoftheart.btaim.root

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * The app's helper in a root process. Sui or Shizuku starts it when the app asks (and the user
 * has allowed the app), and it lives only as long as the app is using it. It is not an app
 * process: there is no Context here and nothing of the app's own state.
 *
 * It does only what [IRootService] lists, and its property calls take Bluetooth properties only.
 *
 * Where no Sui or Shizuku is there to start it, the app starts it through the root manager's
 * `su` instead, once per call: see [main].
 */
class RootService : IRootService.Stub() {
    private class Result(val code: Int, val out: String)

    /** Runs a program with its arguments as given: no shell in between, so nothing in them is interpreted. */
    private fun run(vararg command: String, seconds: Long = 20): Result = runCatching {
        val p = ProcessBuilder(*command).redirectErrorStream(true).start()
        p.outputStream.close()
        val out = p.inputStream.bufferedReader().readText()
        if (!p.waitFor(seconds, TimeUnit.SECONDS)) { p.destroyForcibly(); Result(-1, out) } else Result(p.exitValue(), out)
    }.getOrElse { Result(-1, it.toString()) }

    private fun get(name: String): String = run("/system/bin/getprop", name).out.trim()

    /** Root tools bring a program that can also remove a property; where it is, if anywhere. */
    private fun resetprop(): List<String>? =
        listOf("/data/adb/ksu/bin/resetprop", "/data/adb/ap/bin/resetprop", "/debug_ramdisk/resetprop", "/sbin/resetprop", "/system/bin/resetprop")
            .firstOrNull { File(it).canExecute() }?.let { listOf(it) }
            ?: listOf("/data/adb/magisk/magisk", "/debug_ramdisk/magisk", "/sbin/magisk", "/system/bin/magisk")
                .firstOrNull { File(it).canExecute() }?.let { listOf(it, "resetprop") }

    override fun destroy() {
        exitProcess(0)
    }

    override fun who(): String = run("/system/bin/id").out.trim()

    override fun properties(prefix: String): String {
        if (!Props.allowed(prefix + "x")) return ""
        return Props.parseGetprop(run("/system/bin/getprop").out).filterKeys { it.startsWith(prefix) }
            .entries.joinToString("\n") { "${it.key}=${it.value}" }
    }

    override fun setProperty(name: String, value: String): Boolean {
        if (!Props.allowed(name, value) || value.isEmpty()) return false
        run("/system/bin/setprop", name, value)
        if (get(name) == value) return true
        // The property service said no (a rule of the phone's maker, perhaps): the root tool writes it directly.
        val tool = resetprop() ?: return false
        run(*(tool + listOf("-n", name, value)).toTypedArray())
        return get(name) == value
    }

    override fun removeProperty(name: String): Boolean {
        if (!Props.allowed(name)) return false
        if (get(name).isEmpty()) return true
        val tool = resetprop() ?: return false
        run(*(tool + listOf("-d", name)).toTypedArray())
        return get(name).isEmpty()
    }

    override fun bluetooth(on: Boolean): Boolean {
        val word = if (on) "enable" else "disable"
        return run("/system/bin/cmd", "bluetooth_manager", word).code == 0 || run("/system/bin/svc", "bluetooth", word).code == 0
    }

    companion object {
        /**
         * One call from the command line: `app_process /system/bin <this class> <call> <arguments>`,
         * with the answer on standard output. The calls are those of [IRootService] and nothing else.
         */
        @JvmStatic
        fun main(args: Array<String>) {
            val helper = RootService()
            fun arg(i: Int) = args.getOrElse(i) { "" }
            val answer = when (arg(0)) {
                "who" -> helper.who()
                "properties" -> helper.properties(arg(1))
                "set" -> helper.setProperty(arg(1), arg(2)).toString()
                "remove" -> helper.removeProperty(arg(1)).toString()
                "bluetooth" -> if (arg(1) == "on" || arg(1) == "off") helper.bluetooth(arg(1) == "on").toString() else null
                else -> null
            }
            if (answer == null) exitProcess(2)
            println(answer)
            exitProcess(0)
        }
    }
}
