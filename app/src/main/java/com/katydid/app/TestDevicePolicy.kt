package com.katydid.app

/**
 * How the test alert's fake device is labelled, and when it goes away.
 *
 * ## Why this exists
 *
 * "Test alert" injects a synthetic Axon body-camera sighting through the real
 * detection path - that is the point of it, and it is why it is trustworthy as
 * a test. But it also means every screen downstream treats it as a real
 * device, and only the Map ever said otherwise.
 *
 * So after tapping Test alert, Scan listed **"Body camera (Axon)"** with
 * nothing anywhere saying it was not a real body camera sitting beside you.
 * The Map's banner said "(test)"; Scan's card and summary did not. An app whose
 * entire job is telling you what is nearby must never leave a device on screen
 * that it knows is not there.
 *
 * And it outlived its own warning. The Map banner expires
 * [RADIO_ALERT_HOLD_MS] after the device was last heard, but the probe stays in
 * the device store until the scan is torn down - so Scan went on showing a body
 * camera long after the Map had stopped warning about one.
 *
 * ## One rule, both screens
 *
 * The suffix and the expiry both live here, for the same reason
 * [AlertVisibility] exists: the Map and Scan disagreeing about the same device
 * is the defect, not the symptom. The Map's banner builder uses [label] too,
 * so the wording cannot drift between them.
 */
object TestDevicePolicy {

    /** What is appended to a test device's name, everywhere it is named. */
    const val SUFFIX = " (test)"

    /**
     * [text] marked as a test when [isTest].
     *
     * Appended rather than prefixed: the label answers "what did Katydid hear",
     * and the test marker is a caveat on that answer, not a different answer.
     * It reads the same way in a card title, a banner headline and a summary
     * line, which is what lets one function serve all three.
     */
    fun label(text: String, isTest: Boolean): String = if (isTest) "$text$SUFFIX" else text

    /**
     * True when this is the test probe AND its Map warning has already ended.
     *
     * Deliberately the same window the Map banner uses - [radioAlertVisible] -
     * rather than a second timeout of its own. "Remove it when its warning
     * ends" is only true if both screens are reading the same clock; a
     * separate constant here would be two timeouts that agree until one of them
     * is changed.
     *
     * Real devices are never expired by this. A real body camera that has gone
     * quiet is still a thing that was genuinely heard, and the device list is a
     * record of what the radio received - it is only the SYNTHETIC one that has
     * no business outliving the demonstration it was made for.
     */
    fun isExpired(device: DetectedDevice, nowElapsed: Long): Boolean =
        device.isTest && !radioAlertVisible(device.lastSeenElapsed, nowElapsed)

    /** [devices] without any test probe whose warning has ended. Order preserved. */
    fun withoutExpired(devices: List<DetectedDevice>, nowElapsed: Long): List<DetectedDevice> =
        devices.filterNot { isExpired(it, nowElapsed) }
}
