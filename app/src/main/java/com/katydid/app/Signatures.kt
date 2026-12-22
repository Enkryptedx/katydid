package com.katydid.app

import android.bluetooth.le.ScanRecord
import java.util.Locale

/**
 * The signature library: what a broadcast has to look like for Katydid to put
 * a name to it.
 *
 * ## This is a starting point, not an authority
 *
 * Every entry here is a published or widely-observed identifier, but matching
 * a signature is **a guess, not proof**:
 *
 * - Service UUIDs and company IDs are assigned to a *vendor*, not to a
 *   product. A vendor's earbuds and its body cameras can share both.
 * - Name patterns match what a device chose to call itself. Anything can call
 *   itself anything.
 * - Apple's Find My identifiers rotate, and much of the payload is encrypted,
 *   so tracker detection is explicitly best-effort.
 * - Absence of a match means nothing was recognised - not that nothing is
 *   there.
 *
 * Extend by adding entries to the tables below; the matching code does not
 * need to change. Keep the "why" in a comment next to anything added, and mark
 * anything unverified as [SignatureMatch.bestEffort] so the UI can hedge.
 */
object Signatures {

    // ---------------------------------------------------------------------
    // Bluetooth LE
    // ---------------------------------------------------------------------

    /**
     * Bluetooth SIG company identifiers, from the Assigned Numbers document.
     * These are the manufacturer-data keys, not UUIDs.
     */
    const val COMPANY_APPLE = 0x004C
    const val COMPANY_SAMSUNG = 0x0075
    const val COMPANY_TILE = 0x0157

    /**
     * First byte of Apple's manufacturer payload is a message type.
     *
     * `0x12` is offline finding - the Find My network beacon that AirTags and
     * other Find My items emit while separated from their owner. `0x07` is the
     * nearby/pairing advertisement an unpaired or just-opened item emits.
     *
     * The rest of the payload is a rotating, encrypted key, which is exactly
     * why this is best-effort: the same physical tag broadcasts a different
     * identifier later, so Katydid cannot tell "the same tag followed me" from
     * "two different tags".
     */
    const val APPLE_TYPE_OFFLINE_FINDING = 0x12
    const val APPLE_TYPE_NEARBY = 0x07

    /**
     * 16-bit service UUIDs, lowercase hex, as they appear in the advertisement.
     *
     * Sources: Bluetooth SIG 16-bit UUID assignments plus widely reproduced
     * observations of each product's advertisement.
     */
    private val SERVICE_UUIDS: Map<String, SignatureMatch> = mapOf(
        // Tile's two assigned UUIDs. FEED is the long-standing one; FEEC
        // appears on newer firmware.
        "feed" to SignatureMatch("Tracker", "Tile service UUID 0xFEED", true),
        "feec" to SignatureMatch("Tracker", "Tile service UUID 0xFEEC", true),
        // Samsung's SmartTag family advertises under these two.
        "fd5a" to SignatureMatch("Tracker", "Samsung SmartTag service UUID 0xFD5A", true),
        "fd59" to SignatureMatch("Tracker", "Samsung service UUID 0xFD59", true, bestEffort = true),
        // Chipolo's assigned UUID. Chipolo's Find My models advertise as Apple
        // Find My instead, and are caught by the manufacturer-data rule.
        "fe33" to SignatureMatch("Tracker", "Chipolo service UUID 0xFE33", true, bestEffort = true),
        // Google's Find My Device network beacon. Same best-effort caveat as
        // Apple's: rotating identifiers, encrypted payload.
        "feaa" to SignatureMatch(
            label = "Tracker",
            evidence = "Eddystone / Find My Device beacon (0xFEAA)",
            surveillance = true,
            bestEffort = true,
        ),
    )

    /**
     * Advertised-name patterns.
     *
     * Matched against `ScanRecord.getDeviceName()`, which is the name carried
     * in the public advertisement - NOT `BluetoothDevice.getName()`, which
     * would require BLUETOOTH_CONNECT.
     *
     * Deliberately *not* included: short model codes like "AB3"/"AB4" for Axon
     * Body 3/4. They are three characters long and would collide with
     * unrelated devices constantly; a false "body camera" alert is worse than
     * a miss, because it is the alert the user would act on.
     */
    private val NAME_PATTERNS: List<Pair<Regex, SignatureMatch>> = listOf(
        // Axon (formerly TASER) body-worn cameras and docks.
        Regex("\\bAXON\\b", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Possible body camera (Axon)",
            evidence = "advertised name contains \"AXON\"",
            surveillance = true,
        ),
        Regex("\\bTASER\\b", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Possible body camera (Axon/TASER)",
            evidence = "advertised name contains \"TASER\"",
            surveillance = true,
        ),
        // Generic body-worn camera naming, seen across several vendors.
        Regex("body.?cam|\\bBWC\\b", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Possible body camera",
            evidence = "advertised name looks like a body-worn camera",
            surveillance = true,
            bestEffort = true,
        ),
        // Recording glasses.
        Regex("ray.?ban|\\bmeta view\\b|\\bstories\\b", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Possible recording glasses (Meta)",
            evidence = "advertised name matches Meta smart glasses",
            surveillance = true,
            bestEffort = true,
        ),
        Regex("spectacles", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Possible recording glasses (Snap)",
            evidence = "advertised name contains \"Spectacles\"",
            surveillance = true,
            bestEffort = true,
        ),
        // Trackers that put their product name in the advertisement.
        Regex("airtag", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Tracker (AirTag)",
            evidence = "advertised name contains \"AirTag\"",
            surveillance = true,
        ),
        Regex("smarttag", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Tracker (Samsung SmartTag)",
            evidence = "advertised name contains \"SmartTag\"",
            surveillance = true,
        ),
        Regex("chipolo", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Tracker (Chipolo)",
            evidence = "advertised name contains \"Chipolo\"",
            surveillance = true,
        ),
        Regex("\\btile\\b", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Tracker (Tile)",
            evidence = "advertised name contains \"Tile\"",
            surveillance = true,
            bestEffort = true,
        ),
    )

    /**
     * Matches one Bluetooth advertisement, or returns null for "not
     * recognised" - which the UI must render as unknown, never as a guess.
     *
     * Order: manufacturer data first (hardest to spoof accidentally), then
     * service UUIDs, then the advertised name.
     */
    fun matchBluetooth(record: ScanRecord?, advertisedName: String?): SignatureMatch? {
        if (record != null) {
            matchManufacturerData(record)?.let { return it }

            record.serviceUuids?.forEach { parcelUuid ->
                val short = shortUuidOf(parcelUuid.uuid.toString())
                if (short != null) SERVICE_UUIDS[short]?.let { return it }
            }
            record.serviceData?.keys?.forEach { parcelUuid ->
                val short = shortUuidOf(parcelUuid.uuid.toString())
                if (short != null) SERVICE_UUIDS[short]?.let { return it }
            }
        }

        val name = advertisedName?.trim()
        if (!name.isNullOrEmpty()) {
            for ((pattern, signature) in NAME_PATTERNS) {
                if (pattern.containsMatchIn(name)) return signature
            }
        }
        return null
    }

    private fun matchManufacturerData(record: ScanRecord): SignatureMatch? {
        val data = record.manufacturerSpecificData ?: return null

        val apple = data.get(COMPANY_APPLE)
        if (apple != null && apple.isNotEmpty()) {
            when (apple[0].toInt() and 0xFF) {
                APPLE_TYPE_OFFLINE_FINDING -> return SignatureMatch(
                    label = "Tracker (Apple Find My)",
                    evidence = "Apple offline-finding beacon (0x004C type 0x12)",
                    surveillance = true,
                    // Rotating identifiers: see APPLE_TYPE_OFFLINE_FINDING.
                    bestEffort = true,
                )

                APPLE_TYPE_NEARBY -> return SignatureMatch(
                    label = "Possible tracker (Apple Find My, unpaired)",
                    evidence = "Apple nearby/pairing beacon (0x004C type 0x07)",
                    surveillance = true,
                    bestEffort = true,
                )
            }
        }

        if (data.get(COMPANY_TILE) != null) {
            return SignatureMatch(
                label = "Tracker (Tile)",
                evidence = "Tile company ID 0x0157 in manufacturer data",
                surveillance = true,
            )
        }

        return null
    }

    /**
     * Pulls the 16-bit short form out of a full 128-bit Bluetooth base UUID.
     *
     * `0000feed-0000-1000-8000-00805f9b34fb` -> `feed`. Returns null for a
     * genuinely custom 128-bit UUID, which by definition is not in the table.
     */
    private fun shortUuidOf(uuid: String): String? {
        val lower = uuid.lowercase(Locale.US)
        if (!lower.endsWith("-0000-1000-8000-00805f9b34fb")) return null
        return lower.substring(4, 8)
    }

    // ---------------------------------------------------------------------
    // WiFi
    // ---------------------------------------------------------------------

    /**
     * Vendors whose IEEE prefixes are effectively camera-only product lines,
     * versus white-label IoT module makers whose prefix says "smart device"
     * rather than "camera".
     *
     * Tuya in particular supplies the radio module inside thousands of
     * unrelated own-brand products - plugs, bulbs, doorbells, cameras - so a
     * Tuya prefix must not claim to be a camera. Google Nest and Ring ship
     * cameras and doorbells alongside thermostats and chimes, so they are
     * hedged the same way.
     */
    private val GENERIC_IOT_VENDORS = setOf("Tuya", "Google Nest", "Ring")

    /**
     * SSID patterns that look like a camera, DVR or vendor default.
     *
     * Word-boundary-ish on purpose: a bare `CAM` substring would match
     * "CAMPUS" and "CAMDEN" and flag half a neighbourhood.
     */
    private val SSID_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("(^|[^a-z])ipc(am)?([^a-z]|$)", RegexOption.IGNORE_CASE) to
            "network name uses IPC/IP-camera naming",
        Regex("(^|[^a-z])(cam|camera)([^a-z]|$)", RegexOption.IGNORE_CASE) to
            "network name contains \"cam\"",
        Regex("(^|[^a-z])(dvr|nvr|cctv)([^a-z]|$)", RegexOption.IGNORE_CASE) to
            "network name looks like a recorder (DVR/NVR/CCTV)",
        Regex(
            "hikvision|dahua|reolink|amcrest|ezviz|wyze|tapo|lorex|annke|foscam|" +
                "arlo|uniview|vivotek|swann|axis",
            RegexOption.IGNORE_CASE,
        ) to "network name contains a camera vendor name",
        Regex("smart.?life|tuya", RegexOption.IGNORE_CASE) to
            "network name matches a Tuya/SmartLife default",
    )

    /**
     * Matches one access point from the standard system scan.
     *
     * Only [ssid] and [bssid] are consulted, and only the OUI - the first
     * three bytes - of the BSSID is ever compared. Returns null for "not
     * recognised", which the UI renders as a plain WiFi network.
     *
     * Note what this cannot see: a camera joined to someone's existing WiFi is
     * a *client*, not an access point, so it broadcasts no beacon of its own
     * and appears in no scan result. This rule only catches cameras running
     * their own AP or setup hotspot.
     */
    fun matchWifi(ssid: String?, bssid: String?): SignatureMatch? {
        val prefix = bssid
            ?.replace(":", "")
            ?.uppercase(Locale.US)
            ?.takeIf { it.length >= 6 }
            ?.substring(0, 6)

        if (prefix != null) {
            WifiOuiTable.BY_PREFIX[prefix]?.let { vendor ->
                val generic = vendor in GENERIC_IOT_VENDORS
                return SignatureMatch(
                    label = if (generic) {
                        "Possible camera or smart-home device ($vendor)"
                    } else {
                        "Possible WiFi camera ($vendor)"
                    },
                    evidence = "BSSID prefix is registered to $vendor (IEEE OUI)",
                    surveillance = true,
                    // An OUI names the maker of the radio, not the product.
                    bestEffort = true,
                )
            }
        }

        val name = ssid?.trim()
        if (!name.isNullOrEmpty()) {
            for ((pattern, evidence) in SSID_PATTERNS) {
                if (pattern.containsMatchIn(name)) {
                    return SignatureMatch(
                        label = "Possible WiFi camera",
                        evidence = evidence,
                        surveillance = true,
                        // A name is self-reported and proves nothing.
                        bestEffort = true,
                    )
                }
            }
        }
        return null
    }

    /**
     * Centre frequency in MHz -> channel number.
     *
     * Read straight off the scan result; no inference, and nothing derived
     * from it beyond the channel shown in the UI.
     */
    fun channelForFrequency(frequencyMhz: Int): Int? = when (frequencyMhz) {
        2484 -> 14
        in 2412..2472 -> (frequencyMhz - 2407) / 5
        // 6 GHz (WiFi 6E): channel 2 sits alone below the main block.
        5935 -> 2
        in 5955..7115 -> (frequencyMhz - 5950) / 5
        in 5160..5885 -> (frequencyMhz - 5000) / 5
        else -> null
    }
}
