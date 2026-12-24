package io.stateoftheart.btaim

import io.stateoftheart.btaim.data.CONSOLE_PRESS_MS
import io.stateoftheart.btaim.data.KnownDevice
import io.stateoftheart.btaim.data.withKnownTiming
import io.stateoftheart.btaim.root.Props
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which Bluetooth services get switched off for a host that wants the keyboard alone. */
class PropsTest {
    /** The service switches of a phone with Android 16, as `getprop` lists them, among other properties. */
    private val getprop = """
        [bluetooth.device.default_name]: [Phone]
        [bluetooth.profile.a2dp.sink.enabled]: [false]
        [bluetooth.profile.a2dp.source.enabled]: [true]
        [bluetooth.profile.asha.central.enabled]: [true]
        [bluetooth.profile.avrcp.controller.enabled]: [false]
        [bluetooth.profile.avrcp.target.enabled]: [true]
        [bluetooth.profile.bap.broadcast.assist.enabled]: [true]
        [bluetooth.profile.bap.broadcast.source.enabled]: [true]
        [bluetooth.profile.bap.unicast.client.enabled]: [true]
        [bluetooth.profile.bas.client.enabled]: [true]
        [bluetooth.profile.ccp.server.enabled]: [true]
        [bluetooth.profile.csip.set_coordinator.enabled]: [true]
        [bluetooth.profile.gatt.enabled]: [true]
        [bluetooth.profile.hap.client.enabled]: [true]
        [bluetooth.profile.hfp.ag.enabled]: [true]
        [bluetooth.profile.hfp.hf.enabled]: [false]
        [bluetooth.profile.hid.device.enabled]: [true]
        [bluetooth.profile.hid.host.enabled]: [true]
        [bluetooth.profile.map.client.enabled]: [false]
        [bluetooth.profile.map.server.enabled]: [true]
        [bluetooth.profile.mcp.server.enabled]: [true]
        [bluetooth.profile.opp.enabled]: [true]
        [bluetooth.profile.pan.nap.enabled]: [true]
        [bluetooth.profile.pan.panu.enabled]: [true]
        [bluetooth.profile.pbap.client.enabled]: [false]
        [bluetooth.profile.pbap.server.enabled]: [true]
        [bluetooth.profile.sap.server.enabled]: [false]
        [bluetooth.profile.vcp.controller.enabled]: [true]
        [ro.build.version.release]: [16]
    """.trimIndent()

    @Test fun readsThePropertyListing() {
        val props = Props.parseGetprop(getprop)
        assertEquals(29, props.size)
        assertEquals("true", props["bluetooth.profile.opp.enabled"])
        assertEquals("16", props["ro.build.version.release"])
        assertEquals(emptyMap<String, String>(), Props.parseGetprop("no properties here\n\n"))
    }

    @Test fun theHelpersLinesComeBackAsPairs() {
        val props = Props.parseGetprop(getprop).filterKeys { it.startsWith(Props.PROFILES) }
        val lines = props.entries.joinToString("\n") { "${it.key}=${it.value}" }
        assertEquals(props, Props.parseLines(lines))
        assertEquals(emptyMap<String, String>(), Props.parseLines(""))
    }

    @Test fun switchesOffWhatIsOnExceptTheKeyboardAndWhatItNeeds() {
        val others = Props.othersOn(Props.parseGetprop(getprop))
        assertEquals(18, others.size)
        assertTrue("bluetooth.profile.a2dp.source.enabled" in others)
        assertTrue("bluetooth.profile.pbap.server.enabled" in others)
        // The keyboard itself, the stack's own GATT service and the phone's use of other keyboards stay.
        for (kept in listOf("hid.device", "hid.host", "gatt")) assertFalse("bluetooth.profile.$kept.enabled" in others)
        // What is off already is left alone, so that putting things back does not switch it on.
        assertFalse("bluetooth.profile.a2dp.sink.enabled" in others)
        // Properties that are no service switches are never touched.
        assertFalse(others.any { !it.startsWith(Props.PROFILES) })
    }

    @Test fun aPhoneWithoutSwitchesHasNothingToSwitch() {
        assertEquals(emptyList<String>(), Props.othersOn(mapOf("ro.build.version.release" to "12", "bluetooth.device.default_name" to "Phone")))
    }

    @Test fun theHelperTakesBluetoothPropertiesOnly() {
        assertTrue(Props.allowed("bluetooth.profile.opp.enabled", "false"))
        assertTrue(Props.allowed(Props.GATT_CLASSIC, "true"))
        assertFalse(Props.allowed("ro.debuggable", "1"))
        assertFalse(Props.allowed("persist.sys.usb.config", "adb"))
        assertFalse(Props.allowed("bluetooth.profile.opp.enabled; reboot", "false"))
        assertFalse(Props.allowed("bluetooth.profile.opp.enabled", "false; reboot"))
        assertFalse(Props.allowed("xbluetooth.profile.opp.enabled", "false"))
    }

    @Test fun aPlayStationGetsItsKeyTimingFromTheStart() {
        val console = KnownDevice("00:00:00:00:00:01", "PlayStation 5").withKnownTiming()
        assertEquals(CONSOLE_PRESS_MS, console.pressMs)
        assertTrue(console.keepAwake)
        // A computer that only has a similar name types as fast as it comes.
        for (name in listOf("playstation-01", "workstation-1", "Living room TV", "00:00:00:00:00:02")) {
            val host = KnownDevice("00:00:00:00:00:02", name).withKnownTiming()
            assertEquals(name, 0, host.pressMs)
            assertFalse(name, host.keepAwake)
        }
    }
}
