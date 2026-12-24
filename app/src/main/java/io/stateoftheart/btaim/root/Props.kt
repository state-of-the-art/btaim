package io.stateoftheart.btaim.root

/** The Bluetooth system properties the app works with, and how their listings are read. */
object Props {
    /** One switch per Bluetooth service of the phone: `bluetooth.profile.<service>.enabled`. Android 13 and newer. */
    const val PROFILES = "bluetooth.profile."

    /** GATT over classic Bluetooth: with it the phone lists two more services to classic hosts. Absent means on. */
    const val GATT_CLASSIC = "bluetooth.gatt.over_bredr.enabled"

    /**
     * What stays on while the keyboard is to be the only service: the keyboard itself, the
     * phone's use of other keyboards and mice (it adds nothing to what hosts see), and GATT,
     * which the Bluetooth stack does not start without.
     */
    private val KEEP = setOf("hid.device", "hid.host", "gatt")

    private val NAME = Regex("""bluetooth\.[A-Za-z0-9_.]+""")
    private val VALUE = Regex("""[A-Za-z0-9_.,-]*""")

    /** Only Bluetooth properties, with names and values that cannot be taken for anything else. */
    fun allowed(name: String, value: String = ""): Boolean = NAME.matches(name) && VALUE.matches(value)

    /** The output of `getprop`, lines of `[name]: [value]`, as pairs. */
    fun parseGetprop(text: String): Map<String, String> = text.lineSequence().mapNotNull { line ->
        Regex("""^\[([^\]]+)]: \[(.*)]$""").find(line.trim())?.let { it.groupValues[1] to it.groupValues[2] }
    }.toMap()

    /** "name=value" lines, as [IRootService.properties] gives them. */
    fun parseLines(text: String): Map<String, String> = text.lineSequence().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }

    /** Of the phone's service switches, the ones to switch off for the keyboard to be alone: those that are on now. */
    fun othersOn(props: Map<String, String>): List<String> = props.filter { (name, value) ->
        name.startsWith(PROFILES) && name.endsWith(".enabled") && value == "true" &&
            name.removePrefix(PROFILES).removeSuffix(".enabled") !in KEEP
    }.keys.sorted()
}
