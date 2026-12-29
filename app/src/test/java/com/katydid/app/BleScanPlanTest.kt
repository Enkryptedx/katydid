package com.katydid.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The Bluetooth scan asks for extended advertisements when the controller can
 * deliver them, and falls back to the legacy settings - the ones this app
 * always used - otherwise.
 *
 * ## Why this exists
 *
 * Android's `ScanSettings` default is `setLegacy(true)`, which drops every
 * Bluetooth 5 extended advertisement before the app sees it. Remote ID over
 * Long Range (Coded PHY) is exactly that, so a drone broadcasting its whole
 * message pack in one frame was invisible while a 4.x-style one appeared.
 *
 * ## The rules
 *
 * - Coded PHY supported: `setLegacy(false)` on all supported PHYs.
 * - Extended advertising but no Coded PHY: `setLegacy(false)` on the default
 *   PHY. Still reaches Bluetooth 5 drones on 1M.
 * - No extended advertising at all: legacy, with no failed attempt first - a
 *   refused start still counts against the 5-in-30-seconds budget.
 * - Once the platform refused a non-legacy scan: legacy for good, whatever
 *   the controller claims.
 */
class BleScanPlanTest {

    @Test
    fun `coded PHY gets every supported PHY`() {
        assertEquals(
            BleScanPlan.EXTENDED_ALL_PHYS,
            chooseBleScanPlan(
                extendedAdvertisingSupported = true,
                codedPhySupported = true,
                extendedRefused = false,
            ),
        )
    }

    @Test
    fun `extended without coded PHY still asks for extended`() {
        assertEquals(
            BleScanPlan.EXTENDED,
            chooseBleScanPlan(
                extendedAdvertisingSupported = true,
                codedPhySupported = false,
                extendedRefused = false,
            ),
        )
    }

    @Test
    fun `no extended advertising goes straight to legacy`() {
        assertEquals(
            BleScanPlan.LEGACY,
            chooseBleScanPlan(
                extendedAdvertisingSupported = false,
                codedPhySupported = false,
                extendedRefused = false,
            ),
        )
        // A controller claiming Coded PHY without extended advertising is
        // inconsistent; legacy is the only plan that cannot be refused.
        assertEquals(
            BleScanPlan.LEGACY,
            chooseBleScanPlan(
                extendedAdvertisingSupported = false,
                codedPhySupported = true,
                extendedRefused = false,
            ),
        )
    }

    @Test
    fun `a refusal wins over every capability claim`() {
        assertEquals(
            BleScanPlan.LEGACY,
            chooseBleScanPlan(
                extendedAdvertisingSupported = true,
                codedPhySupported = true,
                extendedRefused = true,
            ),
        )
    }
}
