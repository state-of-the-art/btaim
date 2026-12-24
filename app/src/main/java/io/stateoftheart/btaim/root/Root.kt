package io.stateoftheart.btaim.root

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.TimeUnit

/** What the root helper does for the app, however it was started. The calls are those of [IRootService]. */
interface RootOps {
    fun who(): String
    fun properties(prefix: String): String
    fun setProperty(name: String, value: String): Boolean
    fun removeProperty(name: String): Boolean
    fun bluetooth(on: Boolean): Boolean
}

/**
 * Root access the way the phone's owner has set it up. Preferably through Sui (a module for
 * KernelSU and Magisk) or Shizuku started with root: the user allows the app there once, and
 * that service starts [RootService] for it in a root process. Where neither is there, through
 * the root manager's `su`, which starts the same helper, one call at a time. Either way root
 * runs nothing but that helper.
 */
object Root {
    enum class Access {
        /** No Sui, no Shizuku, no `su` the app may use. */
        ABSENT,

        /** Sui or Shizuku is there and the user has not been asked yet. */
        ASK,

        /** The user said no there, and not to ask again. */
        DENIED,

        /** Shizuku started over adb runs as the shell user, which may not change Bluetooth's properties. */
        NO_ROOT,

        /** No Sui or Shizuku, but there is `su`: the root manager decides, and may ask, when the app calls it. */
        SU,

        /** Allowed in Sui or Shizuku. */
        READY,
    }

    /** The app did not get root; [message] says why, in words for the user. */
    class Refused(message: String) : Exception(message)

    private const val TAG = "btaim.Root"
    private const val REQUEST = 7411
    private const val BIND_MS = 15_000L

    /** How long the question of Sui or Shizuku may stay unanswered. */
    private const val ANSWER_MS = 120_000L

    /** How long after the app's start the service of Sui or Shizuku may take to show up. */
    private const val ARRIVE_MS = 3_000L

    private lateinit var app: Context
    private val _access = MutableStateFlow(Access.ABSENT)
    val access: StateFlow<Access> = _access

    /** The answer [request] is waiting for, while the question is on screen. */
    @Volatile private var answer: CompletableDeferred<Boolean>? = null

    fun init(ctx: Context) {
        app = ctx.applicationContext
        // Sui is found when the Shizuku provider starts; the service of either may also come up later.
        runCatching {
            Shizuku.addBinderReceivedListenerSticky { refresh() }
            Shizuku.addBinderDeadListener { refresh() }
            Shizuku.addRequestPermissionResultListener { code, result ->
                refresh()
                if (code == REQUEST) answer?.complete(result == PackageManager.PERMISSION_GRANTED)
            }
        }.onFailure { Log.w(TAG, "no Shizuku API", it) }
        refresh()
    }

    /** Looks again at what there is: the user may have installed or allowed something meanwhile. */
    fun refresh() {
        val service = runCatching {
            when {
                !Shizuku.pingBinder() || Shizuku.isPreV11() -> Access.ABSENT
                Shizuku.getUid() != 0 -> Access.NO_ROOT
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> Access.READY
                Shizuku.shouldShowRequestPermissionRationale() -> Access.DENIED
                else -> Access.ASK
            }
        }.getOrDefault(Access.ABSENT)
        _access.value = if (service != Access.READY && service != Access.ASK && su() != null) Access.SU else service
    }

    /**
     * Makes sure the app may use root, and says whether it may. Where Sui or Shizuku has not been
     * told yet, their question is shown and this waits for the user's answer: they give root to an
     * app as a whole and word the question themselves, so what the app will do with it has to be
     * said before calling this.
     */
    suspend fun request(): Boolean {
        refresh()
        if (_access.value == Access.ABSENT) withTimeoutOrNull(ARRIVE_MS) { access.first { it != Access.ABSENT } }
        return when (_access.value) {
            Access.READY, Access.SU -> true
            Access.ASK -> {
                val reply = CompletableDeferred<Boolean>()
                answer = reply
                try {
                    runCatching { Shizuku.requestPermission(REQUEST) }.onFailure { Log.w(TAG, "could not ask", it); reply.complete(false) }
                    withTimeoutOrNull(ANSWER_MS) { reply.await() } ?: false
                } finally {
                    answer = null
                    refresh()
                }
            }
            else -> false
        }
    }

    /** Starts the helper as root, asking for root first where needed, lets [block] use it and ends it again. */
    suspend fun <T> use(block: suspend (RootOps) -> T): T {
        if (!request()) throw Refused("The app was not given root access.")
        return when (_access.value) {
            Access.READY -> bound(block)
            Access.SU -> {
                val helper = ViaSu(su() ?: throw Refused("The su program is gone."), app.applicationInfo.sourceDir)
                val who = helper.who()
                Log.i(TAG, "helper through su runs as $who")
                if ("uid=0" !in who) throw Refused("The phone's root manager did not let the app use su.")
                block(helper)
            }
            else -> throw Refused("The app was not given root access.")
        }
    }

    /** The `su` program this app can see, if any. KernelSU shows it only to apps on its list; Magisk asks when it is called. */
    private fun su(): String? = System.getenv("PATH").orEmpty().split(':').filter { it.isNotEmpty() }
        .map { File(it, "su") }.firstOrNull { runCatching { it.canExecute() }.getOrDefault(false) }?.path

    private suspend fun <T> bound(block: suspend (RootOps) -> T): T {
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode.toInt() }.getOrDefault(1)
        val args = Shizuku.UserServiceArgs(ComponentName(app.packageName, RootService::class.java.name))
            .daemon(false).processNameSuffix("root").tag("root").version(version)
        val service = CompletableDeferred<IRootService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (binder.pingBinder()) service.complete(IRootService.Stub.asInterface(binder))
                else service.completeExceptionally(IllegalStateException("the root helper did not start"))
            }

            override fun onServiceDisconnected(name: ComponentName) {
                service.completeExceptionally(IllegalStateException("the root helper went away"))
            }
        }
        withContext(Dispatchers.Main) { Shizuku.bindUserService(args, connection) }
        try {
            val helper = withTimeoutOrNull(BIND_MS) { service.await() } ?: error("the root helper did not start")
            val who = runCatching { helper.who() }.getOrDefault("")
            Log.i(TAG, "helper runs as $who")
            // Some versions of Sui can also allow an app as the shell user, which may not set Bluetooth's properties.
            if ("uid=0" !in who) throw Refused("The app was allowed to act as the shell user, not as root. In Sui or Shizuku, allow it as root.")
            return block(Bound(helper))
        } finally {
            // Also when the caller was cancelled half way: the helper must not stay behind.
            withContext(NonCancellable + Dispatchers.Main) { runCatching { Shizuku.unbindUserService(args, connection, true) } }
        }
    }

    /** The helper as a service of Sui or Shizuku. */
    private class Bound(private val service: IRootService) : RootOps {
        override fun who(): String = service.who()
        override fun properties(prefix: String): String = service.properties(prefix)
        override fun setProperty(name: String, value: String): Boolean = service.setProperty(name, value)
        override fun removeProperty(name: String): Boolean = service.removeProperty(name)
        override fun bluetooth(on: Boolean): Boolean = service.bluetooth(on)
    }

    /**
     * The helper started through `su`, once per call: `su -c "app_process … RootService <call> …"`.
     * What goes on that command line is the app's own file and words that hold nothing but
     * letters, digits and `. _ , -`, so there is nothing in it for a shell to take another way.
     */
    private class ViaSu(private val su: String, private val apk: String) : RootOps {
        private val word = Regex("[A-Za-z0-9_.,-]+")

        private fun call(vararg words: String): String {
            if (words.any { !word.matches(it) } || '\'' in apk) return ""
            val command = "CLASSPATH='$apk' exec /system/bin/app_process /system/bin ${RootService::class.java.name} ${words.joinToString(" ")} 2>/dev/null"
            return runCatching {
                val p = ProcessBuilder(su, "-c", command).start()
                p.outputStream.close()
                val out = p.inputStream.bufferedReader().readText()
                if (!p.waitFor(90, TimeUnit.SECONDS)) p.destroyForcibly()
                out.trim()
            }.getOrDefault("")
        }

        override fun who(): String = call("who")
        override fun properties(prefix: String): String = call("properties", prefix)
        override fun setProperty(name: String, value: String): Boolean = call("set", name, value) == "true"
        override fun removeProperty(name: String): Boolean = call("remove", name) == "true"
        override fun bluetooth(on: Boolean): Boolean = call("bluetooth", if (on) "on" else "off") == "true"
    }
}
