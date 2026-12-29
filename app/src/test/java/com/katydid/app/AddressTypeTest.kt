package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The address type shown on the device detail page.
 *
 * ## Three states, and the third one is the honest one
 *
 * A BLE address is either IEEE-assigned (public) or random, and the difference
 * matters to the user for one concrete reason: a public address is fixed, so
 * the device can be recognised tomorrow and a name marked against it sticks; a
 * random address rotates - Apple Find My tags roughly daily - so it cannot be
 * followed across days and a marked name comes loose when it turns over.
 *
 * `BluetoothDevice.getAddressType()` only arrived in API 35, and `minSdk` here
 * is 26. It can also answer UNKNOWN, and the call can be refused outright since
 * this app does not hold BLUETOOTH_CONNECT. All three of those are the same
 * thing to the user - the phone did not say - and all three must read "Not
 * reported".
 *
 * ## What must never happen
 *
 * [Signatures.isRandomBluetoothAddress] already exists and would cheerfully
 * answer this question for every device on every Android version. It must not
 * be used here. It is a lossy heuristic: the top two bits being 0b01 or 0b11 is
 * legal in a real IEEE registration, which is why it makes 48 of 117 maker
 * prefixes unreachable. That is acceptable for *withholding* a match, because
 * erring toward random errs toward silence. It is not acceptable as a printed
 * fact, because a guess on the detail page is indistinguishable from a
 * measurement. These tests pin that the displayed value tracks the platform
 * field and nothing else.
 */
class AddressTypeTest {

    @Test
    fun `public reads as public`() {
        assertEquals("Public", addressKindLabel(Signatures.BluetoothAddressKind.PUBLIC))
    }

    @Test
    fun `random reads as random`() {
        assertEquals("Random", addressKindLabel(Signatures.BluetoothAddressKind.RANDOM))
    }

    @Test
    fun `unknown reads as not reported, not as unknown or blank`() {
        val label = addressKindLabel(Signatures.BluetoothAddressKind.UNKNOWN)
        assertEquals("Not reported", label)
        // "Unknown" is already the word this app uses for an unrecognised
        // DEVICE. Reusing it for an unreported address type would read as a
        // finding about the device rather than a gap in what the phone said.
        assertNotEquals("Unknown", label)
        assertTrue(label.isNotBlank())
    }

    @Test
    fun `every kind has a distinct non-blank label`() {
        val labels = Signatures.BluetoothAddressKind.entries.map { addressKindLabel(it) }
        assertEquals(3, labels.size)
        assertEquals(3, labels.toSet().size)
        assertTrue(labels.none { it.isBlank() })
    }

    @Test
    fun `every kind has a distinct non-blank caption`() {
        val captions = Signatures.BluetoothAddressKind.entries.map { addressKindCaption(it) }
        assertEquals(3, captions.size)
        assertEquals(3, captions.toSet().size)
        assertTrue(captions.none { it.isBlank() })
    }

    @Test
    fun `the public caption says the address is fixed`() {
        val caption = addressKindCaption(Signatures.BluetoothAddressKind.PUBLIC).lowercase()
        assertTrue(caption.contains("fixed"))
        // The user-visible consequence, not just the classification.
        assertTrue(caption.contains("recognized again"))
    }

    @Test
    fun `the random caption warns the address rotates and names come loose`() {
        val caption = addressKindCaption(Signatures.BluetoothAddressKind.RANDOM).lowercase()
        assertTrue(caption.contains("rotates"))
        assertTrue(caption.contains("come loose"))
    }

    @Test
    fun `the not-reported caption blames the phone, not the device`() {
        val caption = addressKindCaption(Signatures.BluetoothAddressKind.UNKNOWN).lowercase()
        assertTrue(caption.contains("did not say"))
        // States plainly that Katydid declines to infer it.
        assertTrue(caption.contains("not guess"))
        // Must not imply the device is hiding something.
        assertFalse(caption.contains("hiding"))
        assertFalse(caption.contains("suspicious"))
    }

    @Test
    fun `a device defaults to not reported`() {
        // Classic Bluetooth, Wi-Fi and the Test probe all construct
        // DetectedDevice without an address type. The default has to be the
        // honest one, never PUBLIC.
        val device = device()
        assertEquals(Signatures.BluetoothAddressKind.UNKNOWN, device.addressKind)
        assertEquals("Not reported", addressKindLabel(device.addressKind))
    }

    @Test
    fun `a device carries the platform value through unchanged`() {
        assertEquals(
            Signatures.BluetoothAddressKind.PUBLIC,
            device(kind = Signatures.BluetoothAddressKind.PUBLIC).addressKind,
        )
        assertEquals(
            Signatures.BluetoothAddressKind.RANDOM,
            device(kind = Signatures.BluetoothAddressKind.RANDOM).addressKind,
        )
    }

    @Test
    fun `the displayed type is not derived from the address digits`() {
        // 00:25:DF is an IEEE registration whose first octet is 0b00000000, so
        // the bit heuristic calls it NOT random. A device at that address whose
        // type the platform never reported must still read "Not reported" - if
        // these two ever agree by construction, the heuristic has leaked into
        // the display.
        val address = "00:25:DF:3A:1B:7C"
        assertFalse(Signatures.isRandomBluetoothAddress(address))
        val heard = device(key = "bt:$address")
        assertEquals("Not reported", addressKindLabel(heard.addressKind))

        // And the mirror case: a locally-administered address the heuristic
        // calls random still reads "Not reported" when the platform was silent,
        // rather than being promoted to "Random".
        val localAddress = "02:11:22:33:44:55"
        assertTrue(Signatures.isRandomBluetoothAddress(localAddress))
        assertEquals("Not reported", addressKindLabel(device(key = "bt:$localAddress").addressKind))
    }

    @Test
    fun `a platform public verdict survives an address the heuristic calls random`() {
        // The whole reason the platform field is preferred: 0b11 and 0b01 top
        // bits are legal IEEE registrations. When the controller says PUBLIC
        // for such an address, the page says Public.
        val address = "C0:11:22:33:44:55"
        assertTrue(Signatures.isRandomBluetoothAddress(address))
        val heard = device(key = "bt:$address", kind = Signatures.BluetoothAddressKind.PUBLIC)
        assertEquals("Public", addressKindLabel(heard.addressKind))
    }

    private fun device(
        key: String = "bt:00:25:DF:3A:1B:7C",
        kind: Signatures.BluetoothAddressKind? = null,
    ): DetectedDevice {
        val base = DetectedDevice(
            key = key,
            kind = RadioKind.BLUETOOTH,
            shortId = "\u2026:1B:7C",
            name = null,
            rssi = -70,
            channel = null,
            match = null,
            lastSeenElapsed = 0L,
        )
        return if (kind == null) base else base.copy(addressKind = kind)
    }
}
