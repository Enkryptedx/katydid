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
     * `0x12` is offline finding (Find My). `0x07` is the nearby/handoff
     * advertisement, which ordinary Apple devices emit constantly.
     *
     * The rest of the payload is a rotating, encrypted key, which is exactly
     * why this is best-effort: the same physical tag broadcasts a different
     * identifier later, so Katydid cannot tell "the same tag followed me" from
     * "two different tags".
     */
    const val APPLE_TYPE_OFFLINE_FINDING = 0x12
    const val APPLE_TYPE_NEARBY = 0x07

    /**
     * Second byte of an offline-finding payload is its length, and that length
     * is what separates "lost" from "with its owner".
     *
     * `0x19` (25) is the full payload: a status byte, 22 bytes of rotating
     * P-224 public key, the key's leading bits and a hint. A device only sends
     * this when it is **separated** from its owner and asking passing iPhones
     * to report where it is. That is the state an AirTag enters when it is
     * away from the person it belongs to - which is the state worth warning
     * about.
     *
     * The short form (`0x02`) is the owner-connected "nearby" beacon that
     * every ordinary iPhone, iPad and Mac broadcasts all day long. Matching it
     * is why a hotel lobby used to read "13 flagged".
     *
     * Sources: the advertisement template in OpenHaystack's firmware
     * (`0x4c 0x00 0x12 0x19 <state> <key...>`, seemoo-lab/openhaystack), and
     * AirGuard - the same lab's Android tracker detector - whose
     * `getConnectionState` reads length `0x19` as `OVERMATURE_OFFLINE` and
     * anything else as `CONNECTED`.
     */
    const val APPLE_OF_SEPARATED_LENGTH = 0x19

    /**
     * Bits 3-4 of the offline-finding status byte say what kind of thing is
     * advertising, which is how an AirTag is told apart from an iPhone or a
     * pair of AirPods that are also separated from their owner.
     *
     * Taken from AirGuard's scan filters, which match manufacturer data
     * `0x12, 0x19, <status>` under mask `0xFF, 0x00, 0x18`:
     * `0x10` for an AirTag and for a third-party Find My accessory, `0x18`
     * for AirPods, `0x00` for a plain Apple device. The same byte carries the
     * battery level in bits 6-7, which is why only bits 3-4 are compared.
     */
    const val APPLE_OF_CATEGORY_MASK = 0x18
    const val APPLE_OF_CATEGORY_APPLE_DEVICE = 0x00
    const val APPLE_OF_CATEGORY_TRACKER = 0x10
    const val APPLE_OF_CATEGORY_AIRPODS = 0x18

    /**
     * 16-bit service UUIDs, lowercase hex, as they appear in the advertisement.
     *
     * Sources: Bluetooth SIG 16-bit UUID assignments plus widely reproduced
     * observations of each product's advertisement.
     */
    private val SERVICE_UUIDS: Map<String, SignatureMatch> = mapOf(
        // Tile's two assigned UUIDs. FEED is the long-standing one; FEEC
        // appears on newer firmware.
        "feed" to SignatureMatch(
            "Tracker", "Tile service UUID 0xFEED", true,
            trackerType = TrackerType.TILE,
        ),
        "feec" to SignatureMatch(
            "Tracker", "Tile service UUID 0xFEEC", true,
            trackerType = TrackerType.TILE,
        ),
        // Samsung's SmartTag family advertises under these two.
        "fd5a" to SignatureMatch(
            "Tracker", "Samsung SmartTag service UUID 0xFD5A", true,
            trackerType = TrackerType.SMARTTAG,
        ),
        "fd59" to SignatureMatch(
            "Tracker", "Samsung service UUID 0xFD59", true, bestEffort = true,
            trackerType = TrackerType.SMARTTAG,
        ),
        // Chipolo's assigned UUID. Chipolo's Find My models advertise as Apple
        // Find My instead, and are caught by the manufacturer-data rule.
        "fe33" to SignatureMatch(
            "Tracker", "Chipolo service UUID 0xFE33", true, bestEffort = true,
            trackerType = TrackerType.CHIPOLO,
        ),
        // Google's Find My Device network beacon. Same best-effort caveat as
        // Apple's: rotating identifiers, encrypted payload.
        //
        // Deliberately NO trackerType: this one is flagged on the Nearby screen
        // but never followed. Eddystone is an open standard shared with retail
        // beacons and conference badges, and the Find My Device identifier
        // rotates, so counting sighting windows against it would produce noise
        // shaped like evidence. See TrackerType's note.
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
        //
        // None of these four carry a trackerType, even though they name the
        // same four families the follow log accepts. An advertised name is
        // self-reported: anything can call itself "AirTag", and a device that
        // does is the *least* likely to be a real one. The follow log is fed
        // only by the protocol-level rules below - manufacturer data and
        // assigned service UUIDs - so a row saying "may be following you" never
        // rests on a string a stranger's device chose for itself.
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
        if (apple != null && apple.size >= 2) {
            when (apple[0].toInt() and 0xFF) {
                APPLE_TYPE_OFFLINE_FINDING -> return matchAppleOfflineFinding(apple)

                // Handoff / continuity / pairing chatter. Every Apple device
                // in the room emits this; it says nothing about tracking, so
                // it is named but never flagged.
                APPLE_TYPE_NEARBY -> return SignatureMatch(
                    label = "Apple device (nearby beacon)",
                    evidence = "Apple nearby/handoff beacon (0x004C type 0x07)",
                    surveillance = false,
                )
            }
        }

        if (data.get(COMPANY_TILE) != null) {
            return SignatureMatch(
                label = "Tracker (Tile)",
                evidence = "Tile company ID 0x0157 in manufacturer data",
                surveillance = true,
                trackerType = TrackerType.TILE,
            )
        }

        return null
    }

    /**
     * Decide what an Apple offline-finding (Find My) beacon actually is.
     *
     * Only one case earns a flag: a **separated** beacon whose status byte
     * says it is a tag rather than a phone or a pair of earbuds. Everything
     * else here is an ordinary Apple device taking part in the Find My
     * network, which is almost every Apple device ever sold, and is named
     * without being flagged.
     *
     * This is the fix for over-counting. Matching every `type 0x12` beacon
     * meant a room full of iPhones read as a room full of trackers.
     */
    private fun matchAppleOfflineFinding(apple: ByteArray): SignatureMatch {
        val length = apple[1].toInt() and 0xFF
        if (length != APPLE_OF_SEPARATED_LENGTH) {
            // Short form: the owner is with it. Not a tracking concern.
            return SignatureMatch(
                label = "Apple device (Find My network)",
                evidence = "Apple Find My beacon, owner-connected form " +
                    "(type 0x12, length 0x${length.toString(16).uppercase()})",
                surveillance = false,
            )
        }

        // Separated form. Now: separated *what*?
        val status = if (apple.size >= 3) apple[2].toInt() and 0xFF else 0
        return when (status and APPLE_OF_CATEGORY_MASK) {
            APPLE_OF_CATEGORY_TRACKER -> SignatureMatch(
                label = "Tracker (Apple Find My, separated)",
                evidence = "Apple Find My tag broadcasting the separated " +
                    "\"findable\" payload (type 0x12, length 0x19, status " +
                    "0x${status.toString(16).uppercase()})",
                surveillance = true,
                // Rotating identifiers: see APPLE_TYPE_OFFLINE_FINDING. Still
                // cannot prove intent - a separated tag is as likely to be
                // somebody's lost keys as anything aimed at you.
                bestEffort = true,
                // Followable *because* it is separated. The 15-minute rotation
                // in APPLE_TYPE_OFFLINE_FINDING's note applies to a tag that is
                // with its owner; once separated it holds one key for roughly a
                // day, which is what makes it findable and what makes a window
                // count against it mean anything. The short-form branch above
                // gets no trackerType, so only the separated state is followed.
                trackerType = TrackerType.APPLE_FIND_MY,
            )

            APPLE_OF_CATEGORY_AIRPODS -> SignatureMatch(
                label = "Apple earbuds (Find My)",
                evidence = "Apple Find My beacon, AirPods category " +
                    "(type 0x12, length 0x19, status " +
                    "0x${status.toString(16).uppercase()})",
                surveillance = false,
            )

            APPLE_OF_CATEGORY_APPLE_DEVICE -> SignatureMatch(
                label = "Apple device (Find My, offline)",
                evidence = "Apple Find My beacon, plain-device category " +
                    "(type 0x12, length 0x19, status " +
                    "0x${status.toString(16).uppercase()})",
                surveillance = false,
            )

            else -> SignatureMatch(
                label = "Apple Find My beacon",
                evidence = "Apple Find My beacon, unrecognised category " +
                    "(type 0x12, length 0x19, status " +
                    "0x${status.toString(16).uppercase()})",
                surveillance = false,
            )
        }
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
