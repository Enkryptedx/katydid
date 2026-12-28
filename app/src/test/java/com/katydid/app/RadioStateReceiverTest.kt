package com.katydid.app

import android.bluetooth.BluetoothAdapter
import android.net.wifi.WifiManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which broadcasts are allowed to change what the app says about its radios.
 *
 * ## Why the receiver is exported at all
 *
 * The radio on/off receiver exists so that killing Bluetooth from the shade
 * repaints the screen at once instead of leaving "listening" over a dead
 * radio. It was registered `RECEIVER_NOT_EXPORTED`, which accepts broadcasts
 * only from our own UID and the system UID. Android's own guidance is that
 * Bluetooth broadcasts are **not** guaranteed to be sent by the system UID -
 * on many devices the Bluetooth stack runs under its own identity - so a
 * NOT_EXPORTED registration can silently drop the exact event the receiver was
 * added for, and the bug comes back with no sign that anything is wrong.
 *
 * Exporting is safe because both actions are *protected* system broadcasts.
 * The platform refuses to let an ordinary app send either one, so nothing can
 * forge a radio state we would then report as real.
 *
 * ## What this test pins
 *
 * Exported does not mean trusting. An exported receiver can be handed some
 * other action, so [isRadioStateAction] is the gate: the two registered
 * actions pass, and everything else - including a null action, an empty
 * action, and lookalike strings that differ only in case or by a suffix - is
 * ignored before it can touch the tick that drives availability.
 */
class RadioStateReceiverTest {

    @Test
    fun `bluetooth state change is acted on`() {
        assertTrue(isRadioStateAction(BluetoothAdapter.ACTION_STATE_CHANGED))
    }

    @Test
    fun `wifi state change is acted on`() {
        assertTrue(isRadioStateAction(WifiManager.WIFI_STATE_CHANGED_ACTION))
    }

    @Test
    fun `the two accepted actions are the real platform constants`() {
        // Guards against someone "fixing" a failure by hardcoding a typo'd
        // literal into the gate - the strings must be the ones we filter on.
        assertTrue(isRadioStateAction("android.bluetooth.adapter.action.STATE_CHANGED"))
        assertTrue(isRadioStateAction("android.net.wifi.WIFI_STATE_CHANGED"))
    }

    @Test
    fun `a null action is ignored`() {
        // A broadcast with no action reaches onReceive as a null intent action.
        assertFalse(isRadioStateAction(null))
    }

    @Test
    fun `an empty action is ignored`() {
        assertFalse(isRadioStateAction(""))
    }

    @Test
    fun `an unrelated system action is ignored`() {
        assertFalse(isRadioStateAction("android.intent.action.BATTERY_CHANGED"))
        assertFalse(isRadioStateAction("android.intent.action.AIRPLANE_MODE"))
        assertFalse(isRadioStateAction("android.net.conn.CONNECTIVITY_CHANGE"))
    }

    @Test
    fun `an action from another app is ignored`() {
        assertFalse(isRadioStateAction("com.example.evil.RADIO_OFF"))
        assertFalse(isRadioStateAction("com.katydid.app.FAKE_STATE_CHANGED"))
    }

    @Test
    fun `a neighbouring bluetooth action is ignored`() {
        // These really are delivered to apps that listen for them; the receiver
        // registers for neither, and a stray delivery must not move state.
        assertFalse(isRadioStateAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED))
        assertFalse(isRadioStateAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED))
        assertFalse(isRadioStateAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED))
    }

    @Test
    fun `a neighbouring wifi action is ignored`() {
        assertFalse(isRadioStateAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION))
        assertFalse(isRadioStateAction(WifiManager.NETWORK_STATE_CHANGED_ACTION))
    }

    @Test
    fun `matching is exact, not case-insensitive or prefix-based`() {
        assertFalse(isRadioStateAction("ANDROID.BLUETOOTH.ADAPTER.ACTION.STATE_CHANGED"))
        assertFalse(isRadioStateAction("android.bluetooth.adapter.action.STATE_CHANGED.EXTRA"))
        assertFalse(isRadioStateAction("android.bluetooth.adapter.action.STATE_CHANGE"))
        assertFalse(isRadioStateAction(" android.net.wifi.WIFI_STATE_CHANGED"))
        assertFalse(isRadioStateAction("android.net.wifi.WIFI_STATE_CHANGED "))
    }
}
