package io.stateoftheart.btaim.data

import android.content.Context
import android.os.LocaleList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.Executors

/** Everything the app remembers: layouts, known hosts, settings. Plain JSON files in filesDir. */
object Store {
    val json = Json { ignoreUnknownKeys = true; prettyPrint = true; isLenient = true }

    private lateinit var dir: File
    private val io = Executors.newSingleThreadExecutor()

    private val _layouts = MutableStateFlow<List<Layout>>(emptyList())
    private val _devices = MutableStateFlow<List<KnownDevice>>(emptyList())
    private val _settings = MutableStateFlow(Settings())
    val layouts: StateFlow<List<Layout>> = _layouts
    val devices: StateFlow<List<KnownDevice>> = _devices
    val settings: StateFlow<Settings> = _settings

    fun init(ctx: Context) {
        dir = ctx.filesDir
        val saved = runCatching { File(dir, "layouts.json").takeIf { it.exists() }?.readText() }.getOrNull()
        val loaded = saved?.let { text -> runCatching { json.parseToJsonElement(text).jsonArray.map(::decodeLayout) }.getOrNull() }
        if (saved != null && (loaded == null || OLD_SCROLL in saved)) {
            // Converted (or unreadable) file: keep the original next to it, just in case.
            runCatching { File(dir, "layouts.before-update.json").writeText(saved) }
        }
        _layouts.value = loaded?.takeIf { it.isNotEmpty() } ?: defaultLayouts()
        if (loaded.isNullOrEmpty() || OLD_SCROLL in saved.orEmpty()) writeLayouts(_layouts.value)
        val known = read("devices.json") { json.decodeFromString(ListSerializer(KnownDevice.serializer()), it) } ?: emptyList()
        _devices.value = known.map { it.upgraded() }
        if (_devices.value != known) writeDevices()
        val settings = runCatching { File(dir, "settings.json").takeIf { it.exists() }?.readText() }.getOrNull()
        _settings.value = settings?.let { runCatching { json.decodeFromString(Settings.serializer(), it) }.getOrNull() } ?: Settings()
        if (settings != null && tapsWereOff(settings)) {
            // "Tap to click" used to be one switch for the whole app; it now belongs to each touchpad.
            _layouts.update { list -> list.map(::withoutTaps) }
            writeLayouts(_layouts.value)
            write("settings.json", json.encodeToString(Settings.serializer(), _settings.value))
        }
    }

    fun tapsWereOff(settingsJson: String): Boolean = runCatching {
        json.parseToJsonElement(settingsJson).jsonObject["tapToClick"]?.jsonPrimitive?.content == "false"
    }.getOrDefault(false)

    fun withoutTaps(l: Layout): Layout = l.copy(controls = l.controls.map {
        if (it.type == ControlType.TOUCHPAD) it.copy(pad = it.pad.copy(tap = false, twoFingerTap = false, threeFingerTap = false, tapDrag = false)) else it
    })

    private const val OLD_SCROLL = "\"SCROLL\""

    /**
     * Reads one layout, converting what earlier versions wrote: scroll strips are gone (touchpads
     * scroll with two fingers), and a touchpad that sat right next to a strip takes over its cells.
     */
    fun decodeLayout(el: JsonElement): Layout {
        val obj = el.jsonObject
        val all = obj["controls"]?.jsonArray.orEmpty()
        val strips = all.filter { it.jsonObject["type"]?.jsonPrimitive?.content == "SCROLL" }
        if (strips.isEmpty()) return json.decodeFromJsonElement(Layout.serializer(), el)
        var layout = json.decodeFromJsonElement(Layout.serializer(), JsonObject(obj + ("controls" to JsonArray(all - strips.toSet()))))
        for (s in strips) {
            fun cell(name: String, default: Int) = s.jsonObject[name]?.jsonPrimitive?.int ?: default
            val sx = cell("x", 0); val sy = cell("y", 0); val sw = cell("w", 1); val sh = cell("h", 1)
            val grown = layout.controls.firstNotNullOfOrNull { t ->
                when {
                    t.type != ControlType.TOUCHPAD -> null
                    t.y == sy && t.h == sh && (t.x + t.w == sx || sx + sw == t.x) -> t.copy(x = minOf(t.x, sx), w = t.w + sw)
                    t.x == sx && t.w == sw && (t.y + t.h == sy || sy + sh == t.y) -> t.copy(y = minOf(t.y, sy), h = t.h + sh)
                    else -> null
                }
            }
            if (grown != null && layout.fits(grown)) layout = layout.copy(controls = layout.controls.map { if (it.id == grown.id) grown else it })
        }
        return layout
    }

    private fun <T> read(name: String, parse: (String) -> T): T? =
        runCatching { File(dir, name).takeIf { it.exists() }?.readText()?.let(parse) }.getOrNull()

    private fun write(name: String, text: String) = io.execute {
        runCatching {
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(text)
            tmp.renameTo(File(dir, name))
        }
    }

    private fun writeLayouts(list: List<Layout>) = write("layouts.json", json.encodeToString(ListSerializer(Layout.serializer()), list))

    // --- layouts ---

    fun saveLayout(layout: Layout) {
        _layouts.update { list -> if (list.any { it.id == layout.id }) list.map { if (it.id == layout.id) layout else it } else list + layout }
        writeLayouts(_layouts.value)
    }

    fun deleteLayout(id: String) {
        _layouts.update { list -> list.filter { it.id != id }.ifEmpty { defaultLayouts() } }
        writeLayouts(_layouts.value)
    }

    fun exportLayout(layout: Layout): String = json.encodeToString(Layout.serializer(), layout)

    /** Parses a layout exported by [exportLayout] and adds it under a fresh id. */
    fun importLayout(text: String): Layout {
        val parsed = decodeLayout(json.parseToJsonElement(text))
        val sized = parsed.copy(id = newId(), cols = parsed.cols.coerceIn(1, 12), rows = parsed.rows.coerceIn(1, 24))
        val layout = sized.copy(controls = parsed.controls.map { it.copy(id = newId()) }, fold = sized.validFold())
        saveLayout(layout)
        return layout
    }

    // --- settings ---

    fun updateSettings(change: (Settings) -> Settings) {
        _settings.update(change)
        write("settings.json", json.encodeToString(Settings.serializer(), _settings.value))
    }

    // --- known hosts ---

    fun rememberDevice(address: String, name: String) {
        val now = System.currentTimeMillis()
        _devices.update { list ->
            val old = list.firstOrNull { it.address == address }
            // Keep a name the user (or an earlier connection) gave us if the stack reports none now.
            val keep = if (name.isBlank() || name == address) old?.name ?: address else name
            // Everything else the user set up for this host (typing options) stays.
            val host = old ?: KnownDevice(address, keep, keymaps = firstKeymaps(list, phoneLocales())).withKnownTiming()
            listOf(host.copy(name = keep, lastUsed = now)) + list.filter { it.address != address }
        }
        writeDevices()
        updateSettings { it.copy(lastDevice = address) }
    }

    /** The languages set up on the phone, most preferred first. */
    fun phoneLocales(): List<java.util.Locale> = runCatching { LocaleList.getDefault().let { l -> List(l.size()) { l[it] } } }.getOrDefault(emptyList())

    fun renameDevice(address: String, name: String) = updateDevice(address) { it.copy(name = name) }

    fun updateDevice(address: String, change: (KnownDevice) -> KnownDevice) {
        _devices.update { list -> list.map { if (it.address == address) change(it) else it } }
        writeDevices()
    }

    fun forgetDevice(address: String) {
        _devices.update { list -> list.filter { it.address != address } }
        writeDevices()
        if (_settings.value.lastDevice == address) updateSettings { it.copy(lastDevice = "") }
    }

    private fun writeDevices() = write("devices.json", json.encodeToString(ListSerializer(KnownDevice.serializer()), _devices.value))
}
