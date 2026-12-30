package com.katydid.app

import android.bluetooth.BluetoothClass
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
            category = SignatureCategory.TRACKER, tier = ConfidenceTier.STRONG,
        ),
        "feec" to SignatureMatch(
            "Tracker", "Tile service UUID 0xFEEC", true,
            trackerType = TrackerType.TILE,
            category = SignatureCategory.TRACKER, tier = ConfidenceTier.STRONG,
        ),
        // Samsung's SmartTag family advertises under these two.
        "fd5a" to SignatureMatch(
            "Tracker", "Samsung SmartTag service UUID 0xFD5A", true,
            trackerType = TrackerType.SMARTTAG,
            category = SignatureCategory.TRACKER, tier = ConfidenceTier.STRONG,
        ),
        "fd59" to SignatureMatch(
            "Tracker", "Samsung service UUID 0xFD59", true, bestEffort = true,
            trackerType = TrackerType.SMARTTAG,
            category = SignatureCategory.TRACKER, tier = ConfidenceTier.MODERATE,
        ),
        // Chipolo's assigned UUID. Chipolo's Find My models advertise as Apple
        // Find My instead, and are caught by the manufacturer-data rule.
        "fe33" to SignatureMatch(
            "Tracker", "Chipolo service UUID 0xFE33", true, bestEffort = true,
            trackerType = TrackerType.CHIPOLO,
            category = SignatureCategory.TRACKER, tier = ConfidenceTier.MODERATE,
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
            category = SignatureCategory.TRACKER,
            tier = ConfidenceTier.WEAK,
        ),
    )

    /**
     * Bluetooth SIG company identifiers for the six signature families added
     * alongside trackers, keyed by the manufacturer-data company ID.
     *
     * Every ID here comes out of the **Bluetooth SIG's own assigned-numbers
     * list**, cross-checked against the Nordic mirror of that list, and is
     * emitted into [SignatureTables] by
     * `tools/build-signature-tables/build_signature_tables.py`. None of it is
     * recalled from memory and none of it is derived from any GPL-licensed
     * project - Katydid is Apache-2.0 and copying a GPL table would relicense
     * this tree.
     *
     * **A company ID names the registrant, not the product.** That is the whole
     * reason [ConfidenceTier] exists: Zebra registered 0x01F1 and puts it on
     * warehouse label printers far more often than on citation printers, and
     * Meta's Reality Labs ID covers Quest headsets as well as camera glasses.
     * The tier on each entry is the honest read of how far the identifier gets
     * you, and the evidence string names the exact number matched so the user
     * can judge it themselves.
     */
    /**
     * The match for a Bluetooth company ID, from the same table the real
     * advertisement path consults.
     *
     * Exposed so the debug feed can present a chosen company ID through the
     * real matcher instead of a hand-built stub; a scripted device and a real
     * one then get identical treatment.
     */
    internal fun matchCompanyId(id: Int): SignatureMatch? = COMPANY_SIGNATURES[id]

    /**
     * Look up a 16-bit service UUID, given either as "feed" or in full
     * 128-bit form.
     *
     * Exists so the debug feed can present a tracker without a second copy of
     * [SERVICE_UUIDS] drifting out of step with this one. A tracker is matched
     * by service UUID or by Apple's offline-finding payload, never by company
     * ID alone, so a feed carrying only company IDs could not script one at
     * all - which is why the body-camera-then-tracker drive could not run.
     */
    internal fun matchServiceUuid(uuid: String): SignatureMatch? {
        val trimmed = uuid.trim().lowercase(Locale.US)
        if (trimmed.isEmpty()) return null
        val short = if (trimmed.length <= 4) trimmed else shortUuidOf(trimmed)
        return short?.let { SERVICE_UUIDS[it] }
    }

    private val COMPANY_SIGNATURES: Map<Int, SignatureMatch> = buildMap {
        // ---- Body cameras -------------------------------------------------
        // Axon Enterprise is the renamed TASER International; the SIG entry is
        // still filed under the old name. Axon's entire product line is
        // body cameras, dashcams, TASERs and their docks, so the identifier
        // genuinely does narrow to "public-safety recording gear".
        for ((id, registrant) in SignatureTables.SIG_AXON) {
            put(
                id,
                SignatureMatch(
                    label = "Body camera (Axon)",
                    evidence = "Bluetooth company ID 0x${hex4(id)} — $registrant " +
                        "(Axon Enterprise, formerly TASER)",
                    surveillance = true,
                    category = SignatureCategory.BODY_CAMERA,
                    tier = ConfidenceTier.STRONG,
                    maker = registrant,
                ),
            )
        }

        // ---- Gun holster sensor -------------------------------------------
        // Yardarm is the only registered maker of a holster sensor, so the ID
        // narrows the product unusually well. It still names the registrant
        // rather than the product, and says nothing about a drawn weapon.
        for ((id, registrant) in SignatureTables.SIG_YARDARM) {
            put(
                id,
                SignatureMatch(
                    label = SignatureCategory.HOLSTER_SENSOR.label,
                    evidence = "Bluetooth company ID 0x${hex4(id)} \u2014 $registrant. " +
                        "Yardarm makes holster sensors that report when a handgun is " +
                        "drawn. The identifier names who registered it, not what the " +
                        "device is doing: it does not mean a weapon has been drawn. " +
                        "It could also be one of their fleet-telematics units.",
                    surveillance = true,
                    bestEffort = true,
                    category = SignatureCategory.HOLSTER_SENSOR,
                    tier = ConfidenceTier.STRONG,
                    maker = registrant,
                ),
            )
        }

        // ---- Tait radios, by company ID -----------------------------------
        // Weak for the same reason as the OUI: utilities, mines and taxi
        // fleets carry Tait sets alongside police and fire crews.
        for ((id, registrant) in SignatureTables.SIG_TAIT) {
            put(
                id,
                SignatureMatch(
                    label = "Public-safety vendor gear (Tait)",
                    evidence = "Bluetooth company ID 0x${hex4(id)} \u2014 $registrant. " +
                        "Tait makes two-way radios for police and fire crews, and also " +
                        "for utilities, mines, cab fleets and event staff, so this may " +
                        "be any of those.",
                    surveillance = true,
                    bestEffort = true,
                    category = SignatureCategory.PUBLIC_SAFETY,
                    tier = ConfidenceTier.WEAK,
                    maker = registrant,
                ),
            )
        }

        // ---- Public-safety vendor gear ------------------------------------
        // Weak on purpose. The same ID covers the commercial two-way radios
        // carried by construction crews, event staff and hotel porters.
        for ((id, registrant) in SignatureTables.SIG_MOTOROLA_SOLUTIONS) {
            put(
                id,
                SignatureMatch(
                    label = "Public-safety vendor radio (Motorola Solutions)",
                    evidence = "Bluetooth company ID 0x${hex4(id)} — $registrant. " +
                        "The same ID is used on commercial two-way radios.",
                    surveillance = true,
                    bestEffort = true,
                    category = SignatureCategory.PUBLIC_SAFETY,
                    tier = ConfidenceTier.WEAK,
                    maker = registrant,
                ),
            )
        }

        // ---- Mobile printers ----------------------------------------------
        for ((id, registrant) in SignatureTables.SIG_ZEBRA + SignatureTables.SIG_BROTHER) {
            put(
                id,
                SignatureMatch(
                    label = "Mobile printer ($registrant)",
                    evidence = "Bluetooth company ID 0x${hex4(id)} — $registrant. " +
                        "Far more often a label or receipt printer than a citation printer.",
                    surveillance = true,
                    bestEffort = true,
                    category = SignatureCategory.MOBILE_PRINTER,
                    tier = ConfidenceTier.WEAK,
                    maker = registrant,
                ),
            )
        }

        // ---- Recording glasses ---------------------------------------------
        // Vuzix is the one strong case: the company makes smart glasses and
        // essentially nothing else.
        for ((id, registrant) in SignatureTables.SIG_VUZIX) {
            put(
                id,
                SignatureMatch(
                    label = "Recording glasses (Vuzix)",
                    evidence = "Bluetooth company ID 0x${hex4(id)} — $registrant",
                    surveillance = true,
                    category = SignatureCategory.RECORDING_GLASSES,
                    tier = ConfidenceTier.STRONG,
                    maker = registrant,
                ),
            )
        }
        for ((id, registrant) in SignatureTables.SIG_META) {
            put(
                id,
                SignatureMatch(
                    label = "Meta device (glasses or headset)",
                    evidence = "Bluetooth company ID 0x${hex4(id)} — $registrant. " +
                        "Covers Quest headsets as well as Ray-Ban camera glasses.",
                    surveillance = true,
                    bestEffort = true,
                    category = SignatureCategory.RECORDING_GLASSES,
                    tier = ConfidenceTier.MODERATE,
                    maker = registrant,
                ),
            )
        }
        for ((id, registrant) in SignatureTables.SIG_SNAP) {
            put(
                id,
                SignatureMatch(
                    label = "Possible recording glasses (Snap)",
                    evidence = "Bluetooth company ID 0x${hex4(id)} — $registrant. " +
                        "Registered to the app company; its only hardware is Spectacles.",
                    surveillance = true,
                    bestEffort = true,
                    category = SignatureCategory.RECORDING_GLASSES,
                    tier = ConfidenceTier.MODERATE,
                    maker = registrant,
                ),
            )
        }

        // ---- Home / network cameras ----------------------------------------
        // Tuya especially: it supplies the radio module inside thousands of
        // unrelated own-brand products, so this can only ever be a hint.
        for ((id, registrant) in SignatureTables.SIG_HOME_CAMERA) {
            put(
                id,
                SignatureMatch(
                    label = "Home camera or smart-home device",
                    evidence = "Bluetooth company ID 0x${hex4(id)} — $registrant",
                    surveillance = true,
                    bestEffort = true,
                    category = SignatureCategory.HOME_CAMERA,
                    tier = ConfidenceTier.WEAK,
                    maker = registrant,
                ),
            )
        }
    }

    private fun hex4(value: Int): String =
        value.toString(16).uppercase(Locale.US).padStart(4, '0')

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
            category = SignatureCategory.BODY_CAMERA,
            // A name is self-reported, so it never rates STRONG however
            // specific it looks - the company ID rule above is the strong one.
            tier = ConfidenceTier.MODERATE,
        ),
        Regex("\\bTASER\\b", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Possible body camera (Axon/TASER)",
            evidence = "advertised name contains \"TASER\"",
            surveillance = true,
            category = SignatureCategory.BODY_CAMERA,
            tier = ConfidenceTier.MODERATE,
        ),
        // Generic body-worn camera naming, seen across several vendors.
        Regex("body.?cam|\\bBWC\\b", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Possible body camera",
            evidence = "advertised name looks like a body-worn camera",
            surveillance = true,
            bestEffort = true,
            category = SignatureCategory.BODY_CAMERA,
            tier = ConfidenceTier.WEAK,
        ),
        // Recording glasses.
        Regex("ray.?ban|\\bmeta view\\b|\\bstories\\b", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Possible recording glasses (Meta)",
            evidence = "advertised name matches Meta smart glasses",
            surveillance = true,
            bestEffort = true,
            category = SignatureCategory.RECORDING_GLASSES,
            tier = ConfidenceTier.MODERATE,
        ),
        Regex("spectacles", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Possible recording glasses (Snap)",
            evidence = "advertised name contains \"Spectacles\"",
            surveillance = true,
            bestEffort = true,
            category = SignatureCategory.RECORDING_GLASSES,
            tier = ConfidenceTier.MODERATE,
        ),
        Regex("\\bvuzix\\b|\\bblade\\s*\\d", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Possible recording glasses (Vuzix)",
            evidence = "advertised name matches Vuzix smart glasses",
            surveillance = true,
            bestEffort = true,
            category = SignatureCategory.RECORDING_GLASSES,
            tier = ConfidenceTier.MODERATE,
        ),
        // Mobile printers. Named from the model prefixes Zebra and Brother
        // put in the advertisement; both are weak, because the overwhelming
        // majority of these in the wild are retail and warehouse printers.
        //
        // Deliberately NOT matching a bare "ZQ" or "RJ": two letters collide
        // with everything. The digits are required.
        Regex("\\bZQ\\d{3}\\b|\\bZD\\d{3}\\b|\\bZT\\d{3}\\b", RegexOption.IGNORE_CASE) to
            SignatureMatch(
                label = "Mobile printer (Zebra)",
                evidence = "advertised name matches a Zebra printer model code",
                surveillance = true,
                bestEffort = true,
                category = SignatureCategory.MOBILE_PRINTER,
                tier = ConfidenceTier.WEAK,
            ),
        Regex("\\bRJ-?\\d{3,4}\\b|\\bQL-?\\d{3,4}\\b|\\bPJ-?\\d{3,4}\\b", RegexOption.IGNORE_CASE) to
            SignatureMatch(
                label = "Mobile printer (Brother)",
                evidence = "advertised name matches a Brother mobile printer model code",
                surveillance = true,
                bestEffort = true,
                category = SignatureCategory.MOBILE_PRINTER,
                tier = ConfidenceTier.WEAK,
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
        //
        // They DO all carry a category, and the distinction matters. A null
        // trackerType is a decision about evidence: this is not good enough to
        // follow across time. A null CATEGORY is not a decision about anything -
        // it means the match belongs to no family, so no toggle governs it, no
        // category-filtered screen counts it, and `mayAlert` treats it as
        // allowed to alert because of its `?: true` fallback. These four used to
        // be in that state, exactly like the separated Apple branch: loud on the
        // Map, dropped by Scan. Found by the coverage test, not by a report.
        Regex("airtag", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Tracker (AirTag)",
            evidence = "advertised name contains \"AirTag\"",
            surveillance = true,
            category = SignatureCategory.TRACKER,
        ),
        Regex("smarttag", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Tracker (Samsung SmartTag)",
            evidence = "advertised name contains \"SmartTag\"",
            surveillance = true,
            category = SignatureCategory.TRACKER,
        ),
        Regex("chipolo", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Tracker (Chipolo)",
            evidence = "advertised name contains \"Chipolo\"",
            surveillance = true,
            category = SignatureCategory.TRACKER,
        ),
        Regex("\\btile\\b", RegexOption.IGNORE_CASE) to SignatureMatch(
            label = "Tracker (Tile)",
            evidence = "advertised name contains \"Tile\"",
            surveillance = true,
            bestEffort = true,
            category = SignatureCategory.TRACKER,
        ),
    )

    /**
     * Matches one Bluetooth advertisement, or returns null for "not
     * recognized" - which the UI must render as unknown, never as a guess.
     *
     * Order: manufacturer data first (hardest to spoof accidentally), then
     * service UUIDs, then the advertised name.
     */
    fun matchBluetooth(
        record: ScanRecord?,
        advertisedName: String?,
        /**
         * The device's Bluetooth address.
         *
         * Without this an Axon body camera advertising from its public
         * 00:25:DF address, with no company ID and no name, matched nothing
         * and was listed as unknown - no buzz, no banner, nothing.
         */
        address: String? = null,
        /**
         * What the platform reports about [address], when it reports
         * anything. Defaults to UNKNOWN so every existing caller keeps the
         * old, conservative behaviour.
         */
        addressKind: BluetoothAddressKind = BluetoothAddressKind.UNKNOWN,
    ): SignatureMatch? {
        // Flock's battery pack announces itself by name. Weak: a Bluetooth
        // name is typed by whoever configured the device.
        if (advertisedName?.trim() == FLOCK_BT_NAME) {
            return SignatureMatch(
                label = "Possible plate reader (Flock Safety)",
                evidence = "Bluetooth name is exactly \"$FLOCK_BT_NAME\", which is what " +
                    "Flock Safety calls their external battery pack. A Bluetooth name " +
                    "can be typed by anyone, so this is a guess from a label rather " +
                    "than from the radio itself.",
                surveillance = true,
                bestEffort = true,
                category = SignatureCategory.PLATE_READER,
                tier = ConfidenceTier.WEAK,
                maker = "Flock Safety",
            )
        }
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

        // The device address, before the name heuristics: an IEEE
        // registration is registry-backed evidence, while NAME_PATTERNS is a
        // regex over whatever the device chose to call itself. Anything that
        // already matched by company ID or service UUID returned above, so
        // this only ever adds matches that previously came back null.
        matchBluetoothAddress(address, addressKind)?.let { return it }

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
                category = SignatureCategory.TRACKER,
                tier = ConfidenceTier.STRONG,
            )
        }

        // The six families added on top of trackers, all keyed by company ID.
        // Checked after Apple and Tile so the tracker rules - which read the
        // payload, not just the key - always get first refusal.
        for (index in 0 until data.size()) {
            COMPANY_SIGNATURES[data.keyAt(index)]?.let { return it }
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
                // WITHOUT THIS, SCAN DROPS IT ENTIRELY.
                //
                // This was the one match in the library that set a trackerType
                // and no category. The Map reads the flagged list directly and
                // warned correctly; Scan filters that same list by the user's
                // enabled CATEGORIES, and a null category is in no category, so
                // the real separated Apple tag Charlie's phone heard was
                // filtered out of the count while its own card sat underneath
                // the words "Nothing recognized so far".
                //
                // The category is also what decides whether a match may alert
                // at all - see SignatureCategory.alerts - so leaving it null
                // silently opted the most common consumer tracker in the world
                // out of the family it plainly belongs to.
                //
                // bestEffort stays true: naming the family is not the same as
                // being sure about intent, and a separated tag is still as
                // likely to be somebody's lost keys as anything aimed at you.
                category = SignatureCategory.TRACKER,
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
                evidence = "Apple Find My beacon, unrecognized category " +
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
    // Bluetooth Classic (BR/EDR) - deep scan only
    // ---------------------------------------------------------------------

    /**
     * Serial-module names associated with Bluetooth card skimmers.
     *
     * ## These are hobby parts, and that is the whole point
     *
     * Every module here is a commodity Bluetooth-to-serial bridge sold for a
     * few dollars and used in a vast number of legitimate projects - robots,
     * sensor loggers, model railways, student electronics. Published skimmer
     * research (notably the USENIX Security work characterising Bluetooth
     * skimmers found in filling-station pumps) documents these same modules
     * because they are the cheapest way to get serial data off a stolen
     * magnetic-stripe read, not because the module is itself incriminating.
     *
     * So a match here means **"something nearby is using a module that
     * skimmers commonly use"**. It does not mean a skimmer is present, and the
     * label, tier and UI copy all say so. The tier never exceeds MODERATE for
     * this family, no matter how exact the module name is.
     *
     * Names are the only thing matchable here. Confirming the Serial Port
     * Profile (UUID 0x1101) would need an SDP query, which is a connection in
     * all but name - see ClassicBluetoothScanner.
     */
    private val SKIMMER_NAME_PATTERNS: List<Pair<Regex, String>> = listOf(
        // The HC family. Hyphen optional because firmware and clones differ.
        Regex("\\bHC-?0[3456]\\b", RegexOption.IGNORE_CASE) to "HC-03/04/05/06",
        // Microchip/Roving Networks RN-42.
        Regex("\\bRN-?42\\b", RegexOption.IGNORE_CASE) to "RN-42",
        // BT04 and the -A variant.
        Regex("\\bBT-?04(-?A)?\\b", RegexOption.IGNORE_CASE) to "BT04-A",
        // "linvor" is the long-standing default name flashed onto HC-06 clones
        // and is widely documented as such.
        Regex("\\blinvor\\b", RegexOption.IGNORE_CASE) to "linvor (HC-06 clone default)",
        // JDY-3x series, another commodity SPP bridge.
        Regex("\\bJDY-?3\\d\\b", RegexOption.IGNORE_CASE) to "JDY-3x",
        // A recurring factory default on SPP modules.
        Regex("\\bSPP-?CA\\b", RegexOption.IGNORE_CASE) to "SPP-CA",
    )

    /**
     * Matches one device heard during a Classic inquiry.
     *
     * [deviceClass] is read for *context only* and never creates a match on its
     * own: the Class of Device on these modules is routinely "Uncategorized",
     * which is also what a large share of ordinary Bluetooth hardware reports.
     * Matching on it would flag half a parking lot.
     */
    fun matchClassic(name: String?, deviceClass: BluetoothClass?): SignatureMatch? {
        val trimmed = name?.trim()
        if (trimmed.isNullOrEmpty()) return null

        for ((pattern, module) in SKIMMER_NAME_PATTERNS) {
            if (!pattern.containsMatchIn(trimmed)) continue
            val context = describeClass(deviceClass)
            return SignatureMatch(
                // Deliberately describes the MODULE, not a verdict. "Card
                // skimmer" as a label would be a claim this cannot support.
                label = "Device using a skimmer-common module",
                evidence = "advertised Classic name matches $module, a generic " +
                    "Bluetooth serial module commonly used in skimmers " +
                    "(and in ordinary hobby electronics)$context",
                surveillance = true,
                bestEffort = true,
                category = SignatureCategory.CARD_SKIMMER,
                // Never STRONG. The module is commodity hardware; an exact
                // name match still cannot distinguish a skimmer from a
                // student's robot.
                tier = ConfidenceTier.MODERATE,
            )
        }
        return null
    }

    /** Human-readable Class of Device, appended to the evidence as context. */
    private fun describeClass(deviceClass: BluetoothClass?): String {
        val major = deviceClass?.majorDeviceClass ?: return ""
        val name = when (major) {
            BluetoothClass.Device.Major.UNCATEGORIZED -> "uncategorized"
            BluetoothClass.Device.Major.PHONE -> "phone"
            BluetoothClass.Device.Major.COMPUTER -> "computer"
            BluetoothClass.Device.Major.AUDIO_VIDEO -> "audio/video"
            BluetoothClass.Device.Major.PERIPHERAL -> "peripheral"
            BluetoothClass.Device.Major.WEARABLE -> "wearable"
            BluetoothClass.Device.Major.IMAGING -> "imaging"
            BluetoothClass.Device.Major.HEALTH -> "health"
            BluetoothClass.Device.Major.TOY -> "toy"
            BluetoothClass.Device.Major.NETWORKING -> "networking"
            else -> null
        } ?: return ""
        return ". Reported device class: $name"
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
     * recognized", which the UI renders as a plain WiFi network.
     *
     * Note what this cannot see: a camera joined to someone's existing WiFi is
     * a *client*, not an access point, so it broadcasts no beacon of its own
     * and appears in no scan result. This rule only catches cameras running
     * their own AP or setup hotspot.
     */
    /**
     * IEEE OUI prefixes for the new families, flattened once at class init.
     *
     * Checked BEFORE [WifiOuiTable], because these are the more specific
     * claims: a prefix registered to Axon Enterprise should read as a body
     * camera, not fall through to the generic camera-vendor rule.
     *
     * Every prefix comes from the IEEE MA-L registry via
     * `tools/build-signature-tables/build_signature_tables.py`. An OUI names
     * who made the radio and nothing more, which is why the strongest tier here
     * is reserved for vendors with a single-purpose product line.
     */
    /**
     * The maker tables, generated once per transport.
     *
     * These were WiFi-only, and that was the bug behind a police body camera
     * sitting beside the owner at a light with no alert: an Axon device
     * advertising from its public 00:25:DF address, carrying no company ID and
     * no name, matched nothing at all and was listed as unknown. The prefixes
     * were right there in the table - [matchBluetooth] simply never consulted
     * it, and never even received the address.
     *
     * One definition, two wordings, so a Bluetooth match says it matched the
     * ADDRESS rather than claiming a BSSID. Every family keeps its own alert
     * setting and confidence tier; nothing is promoted or demoted by being
     * seen over a different radio.
     */
    /** Hex digits of an address, no separators, upper case. */
    private fun hexOf(address: String?): String? = address
        ?.replace(":", "")
        ?.replace("-", "")
        ?.uppercase(Locale.US)
        ?.takeIf { it.length >= 6 && it.all { c -> c in '0'..'9' || c in 'A'..'F' } }

    /**
     * Longest registered prefix wins: 9 hex digits (MA-S), then 7 (MA-M),
     * then 6 (MA-L).
     *
     * Some makers own a 28- or 36-bit block rather than a whole 24-bit one.
     * Their first six digits are an IEEE container shared with thousands of
     * unrelated firms - 70:B3:D5 alone covers over four thousand - so a maker
     * that owns a longer block is NEVER matched on six digits. That falls out
     * of keying each entry by its full registered length: a nine-digit entry
     * is simply absent from the six-digit lookup, and [SignatureTables.CONTAINER_PREFIXES]
     * stops the generic vendor table from naming the container instead.
     */
    private fun longestPrefixMatch(
        table: Map<String, SignatureMatch>,
        hex: String,
    ): SignatureMatch? {
        for (length in PREFIX_LENGTHS) {
            if (hex.length < length) continue
            table[hex.substring(0, length)]?.let { return it }
        }
        return null
    }

    /** Longest first; see [longestPrefixMatch]. */
    private val PREFIX_LENGTHS = intArrayOf(9, 7, 6)

    /**
     * Flock Safety's own network name: exactly "Flock", or "Flock-" and
     * anything after it, in any case.
     *
     * Deliberately anchored at both ends. "Flocknet", "The Flock" and
     * "Flock of Seagulls" are somebody else's network and must not be called
     * a plate reader.
     */
    private val FLOCK_SSID = Regex("^flock(-.*)?$", RegexOption.IGNORE_CASE)

    /** The advertised name of Flock's external battery pack, exactly. */
    private const val FLOCK_BT_NAME = "FS Ext Battery"

    private fun buildOuiSignatures(transport: String): Map<String, SignatureMatch> = buildMap {
        fun add(
            prefixes: Set<String>,
            label: String,
            vendor: String,
            category: SignatureCategory,
            tier: ConfidenceTier,
            caveat: String = "",
        ) {
            for (prefix in prefixes) {
                put(
                    prefix,
                    SignatureMatch(
                        label = label,
                        evidence = "$transport prefix $prefix is registered to $vendor " +
                            "(IEEE OUI)$caveat",
                        surveillance = true,
                        // An OUI is never proof of a product, so every one of
                        // these hedges in the UI.
                        bestEffort = true,
                        category = category,
                        tier = tier,
                        maker = vendor,
                    ),
                )
            }
        }

        add(
            SignatureTables.OUI_AXON, "Body camera (Axon)", "Axon Enterprise",
            SignatureCategory.BODY_CAMERA, ConfidenceTier.STRONG,
        )
        add(
            SignatureTables.OUI_BODYCAM_OTHER, "Body / in-car camera",
            "a body and in-car video vendor (Digital Ally / WatchGuard Video)",
            SignatureCategory.BODY_CAMERA, ConfidenceTier.STRONG,
        )
        add(
            SignatureTables.OUI_VIEVU, "Possible body camera (VIEVU)", "VIEVU",
            SignatureCategory.BODY_CAMERA, ConfidenceTier.STRONG,
            caveat = ". VIEVU made body cameras, mostly for police, so little else " +
                "carries this prefix; it could still be a spare unit, a dock " +
                "or a camera in storage rather than one recording you.",
        )
        add(
            SignatureTables.OUI_UTILITY_BODYCAM, "Possible body or in-car camera (Utility)",
            "Utility, Inc", SignatureCategory.BODY_CAMERA, ConfidenceTier.STRONG,
            caveat = ". Utility makes the BodyWorn camera and Rocket in-car " +
                "system; the same prefix covers their in-vehicle routers and " +
                "docks, so it may be a parked patrol car rather than a camera.",
        )
        add(
            SignatureTables.OUI_ICOP, "Possible in-car camera (ICOP Digital)", "ICOP Digital",
            SignatureCategory.BODY_CAMERA, ConfidenceTier.STRONG,
            caveat = ". ICOP made in-car video for police; the company is long " +
                "gone, so a match is likely older equipment still in service.",
        )
        add(
            SignatureTables.OUI_L3_MOBILEVISION, "Possible in-car camera (L-3 Mobile-Vision)",
            "L-3 Communications Mobile-Vision, Inc.", SignatureCategory.BODY_CAMERA,
            ConfidenceTier.STRONG,
            caveat = ". Mobile-Vision makes in-car video systems for police. It " +
                "could also be a dock, a spare unit or a parked patrol car " +
                "rather than a camera pointed at you. This is a 28-bit " +
                "assignment: the three bytes above it belong to IEEE and are " +
                "shared with other companies, so only the full " +
                "block counts as a match.",
        )
        add(
            SignatureTables.OUI_APPLIED_CONCEPTS, "Possible speed radar (Stalker)",
            "Applied Concepts, Inc.", SignatureCategory.SPEED_RADAR, ConfidenceTier.MODERATE,
            caveat = ". Applied Concepts, Kustom Signals and Decatur all sell both the radar in a patrol car and the roadside sign that shows drivers their own speed, and the sign is the more common of the two, so this may well be a speed sign",
        )
        add(
            SignatureTables.OUI_KUSTOM_SIGNALS, "Possible speed radar (Kustom Signals)",
            "KUSTOM SIGNALS INC", SignatureCategory.SPEED_RADAR, ConfidenceTier.MODERATE,
            caveat = ". Applied Concepts, Kustom Signals and Decatur all sell both the radar in a patrol car and the roadside sign that shows drivers their own speed, and the sign is the more common of the two, so this may well be a speed sign",
        )
        add(
            SignatureTables.OUI_DECATUR, "Possible speed radar (Decatur)",
            "Decatur Electronics", SignatureCategory.SPEED_RADAR, ConfidenceTier.MODERATE,
            caveat = ". Applied Concepts, Kustom Signals and Decatur all sell both the radar in a patrol car and the roadside sign that shows drivers their own speed, and the sign is the more common of the two, so this may well be a speed sign",
        )
        add(
            SignatureTables.OUI_SELEX_ES, "Possible plate reader (ELSAG)",
            "Selex ES Inc.", SignatureCategory.PLATE_READER, ConfidenceTier.MODERATE,
            caveat = ". Selex ES makes the ELSAG plate readers. Most fixed plate readers send no signal a phone can hear, so the map of known cameras is the better guide; this could also be a mobile unit on a patrol car",
        )
        add(
            SignatureTables.OUI_GENETEC, "Possible plate reader (Genetec)",
            "Genetec Inc.", SignatureCategory.PLATE_READER, ConfidenceTier.MODERATE,
            caveat = ". Genetec makes plate readers and also ordinary building security systems, so this may be a door controller or a parking lot camera",
        )
        add(
            SignatureTables.OUI_NEOLOGY, "Possible plate reader (Neology)",
            "Neology", SignatureCategory.PLATE_READER, ConfidenceTier.MODERATE,
            caveat = ". Neology makes plate readers and electronic tolling gear, so this may be a toll reader rather than anything to do with police",
        )
        add(
            SignatureTables.OUI_FLOCK_SAFETY, "Possible plate reader (Flock Safety)",
            "Flock Safety", SignatureCategory.PLATE_READER, ConfidenceTier.MODERATE,
            caveat = ". Most Flock cameras no longer send a signal a phone can hear, so the map of known cameras is the better guide; hearing nothing means nothing either way",
        )
        add(
            SignatureTables.OUI_SHOTSPOTTER, "Possible gunshot sensor (ShotSpotter)",
            "ShotSpotter, Inc.", SignatureCategory.GUNSHOT_SENSOR, ConfidenceTier.MODERATE,
            caveat = ". ShotSpotter sensors sit high on poles and buildings and listen for gunfire. It could also be one of their service or test units",
        )
        add(
            SignatureTables.OUI_LVT, "Possible surveillance trailer (LVT)",
            "LVT", SignatureCategory.SURVEILLANCE_TRAILER, ConfidenceTier.MODERATE,
            caveat = ". LVT makes towable camera masts, which are parked at construction sites and parking lots as well as by police",
        )
        add(
            SignatureTables.OUI_CROSSMATCH, "Possible fingerprint scanner (Cross Match)",
            "Cross Match Technologies / HID Global", SignatureCategory.FINGERPRINT_SCANNER, ConfidenceTier.MODERATE,
            caveat = ". The same scanners are used by hospitals, banks and building security as well as police booking rooms",
        )
        add(
            SignatureTables.OUI_TAIT, "Public-safety vendor gear (Tait)",
            "Tait Electronics / TAIT Global", SignatureCategory.PUBLIC_SAFETY, ConfidenceTier.WEAK,
            caveat = ". Tait radios are carried by police and fire crews, and also by utilities, mines, cab fleets and event staff",
        )
        add(
            SignatureTables.OUI_EF_JOHNSON, "Public-safety vendor gear (E.F. Johnson)",
            "E.F. Johnson", SignatureCategory.PUBLIC_SAFETY, ConfidenceTier.WEAK,
            caveat = ". E.F. Johnson radios are mostly public-safety, but the same prefix covers their commercial and industrial sets",
        )
        add(
            SignatureTables.OUI_BK_TECHNOLOGIES, "Public-safety vendor gear (BK Technologies)",
            "BK Technologies", SignatureCategory.PUBLIC_SAFETY, ConfidenceTier.WEAK,
            caveat = ". BK radios are common with fire crews and forestry, and also with park services and private security",
        )
        add(
            SignatureTables.OUI_SAFETY_VISION, "Possible vehicle or building video (Safety Vision)",
            "Safety Vision, LLC", SignatureCategory.FLEET_VIDEO, ConfidenceTier.WEAK,
            caveat = ". Safety Vision fits school buses, garbage trucks and ambulances at least as often as patrol cars",
        )
        add(
            SignatureTables.OUI_PRO_VISION, "Possible vehicle or building video (Pro-Vision)",
            "PRO-VISION, Inc.", SignatureCategory.FLEET_VIDEO, ConfidenceTier.WEAK,
            caveat = ". Pro-Vision fits buses, work trucks and delivery fleets as well as police vehicles",
        )
        add(
            SignatureTables.OUI_IPRO, "Possible vehicle or building video (i-PRO)",
            "i-PRO Co., Ltd.", SignatureCategory.FLEET_VIDEO, ConfidenceTier.WEAK,
            caveat = ". i-PRO, formerly Panasonic Security, makes body cameras and also a great many ordinary building cameras, so this is most likely a fixed camera",
        )
        add(
            SignatureTables.OUI_CRADLEPOINT, "Possible vehicle router (Cradlepoint)",
            "CradlePoint, Inc", SignatureCategory.VEHICLE_ROUTER, ConfidenceTier.WEAK,
            caveat = ". Ambulances, buses, delivery vans and stores run the same routers, so this is as likely to be any of those as a patrol car",
        )
        add(
            SignatureTables.OUI_SIERRA_WIRELESS, "Possible vehicle router (Sierra Wireless)",
            "Sierra Wireless, ULC", SignatureCategory.VEHICLE_ROUTER, ConfidenceTier.WEAK,
            caveat = ". Ambulances, buses, delivery vans and stores run the same routers, so this is as likely to be any of those as a patrol car",
        )
        add(
            SignatureTables.OUI_PEPLINK, "Possible vehicle router (Peplink)",
            "Peplink International Ltd.", SignatureCategory.VEHICLE_ROUTER, ConfidenceTier.WEAK,
            caveat = ". Ambulances, buses, delivery vans and stores run the same routers, so this is as likely to be any of those as a patrol car",
        )
        add(
            SignatureTables.OUI_PEPWAVE, "Possible vehicle router (Pepwave)",
            "Pepwave Limited / PePWave Ltd", SignatureCategory.VEHICLE_ROUTER, ConfidenceTier.WEAK,
            caveat = ". Ambulances, buses, delivery vans and stores run the same routers, so this is as likely to be any of those as a patrol car",
        )
        add(
            SignatureTables.OUI_SKYDIO, "Possible drone (Skydio)",
            "Skydio Inc.", SignatureCategory.DRONE_MAKER, ConfidenceTier.MODERATE,
            caveat = ". Skydio drones are flown by police, by surveyors and by hobbyists. A drone broadcasting Remote ID is reported separately, from its own broadcast",
        )
        add(
            SignatureTables.OUI_MOTOROLA_SOLUTIONS, "Public-safety vendor gear",
            "Motorola Solutions", SignatureCategory.PUBLIC_SAFETY, ConfidenceTier.WEAK,
            caveat = ". The same prefixes cover commercial two-way radios.",
        )
        add(
            SignatureTables.OUI_HARRIS, "Public-safety vendor gear", "Harris Corporation",
            SignatureCategory.PUBLIC_SAFETY, ConfidenceTier.WEAK,
            caveat = ". Pre-2019 registration; Harris also made broadcast and " +
                "avionics equipment, and there is no L3Harris registration at all.",
        )
        add(
            SignatureTables.OUI_ZEBRA, "Mobile printer (Zebra)", "Zebra Technologies",
            SignatureCategory.MOBILE_PRINTER, ConfidenceTier.WEAK,
            caveat = ". Far more often a label or receipt printer.",
        )
        add(
            SignatureTables.OUI_BROTHER, "Mobile printer (Brother)", "Brother Industries",
            SignatureCategory.MOBILE_PRINTER, ConfidenceTier.WEAK,
            caveat = ". Far more often an office or label printer.",
        )
        add(
            SignatureTables.OUI_VUZIX, "Recording glasses (Vuzix)", "Vuzix",
            SignatureCategory.RECORDING_GLASSES, ConfidenceTier.STRONG,
        )
        add(
            SignatureTables.OUI_META, "Meta device (glasses or headset)", "Meta Platforms",
            SignatureCategory.RECORDING_GLASSES, ConfidenceTier.MODERATE,
            caveat = ". Covers Quest headsets as well as Ray-Ban camera glasses.",
        )
        add(
            SignatureTables.OUI_HOME_CAMERA, "Home camera or smart-home device",
            "a consumer camera vendor (Ring / Wyze / Amcrest / Tuya)",
            SignatureCategory.HOME_CAMERA, ConfidenceTier.WEAK,
            caveat = ". Tuya in particular supplies modules for thousands of " +
                "unrelated own-brand products.",
        )
    }

    private val OUI_SIGNATURES: Map<String, SignatureMatch> = buildOuiSignatures("BSSID")

    /** Same families, worded for a Bluetooth device address. */
    private val OUI_SIGNATURES_BT: Map<String, SignatureMatch> =
        buildOuiSignatures("Bluetooth address")

    /**
     * Whether an address is KNOWN to be a random BLE identifier.
     *
     * A random address carries no vendor information, so matching it against
     * the IEEE registry would be meaningless - and occasionally libellous,
     * since a rotating phone address could collide with a body-camera prefix.
     *
     * Conservative on purpose. Non-resolvable private addresses (top bits
     * 0b00) are indistinguishable from public ones, so they are NOT excluded:
     * checking the prefix there costs nothing, because colliding with one of
     * these registered prefixes by chance is roughly one in sixteen million,
     * while refusing to check would reinstate exactly the miss this fixes.
     *
     * A missing address returns true - we cannot check what we do not have,
     * and must not pretend otherwise.
     */
    /**
     * What the platform says about an address, when it says anything.
     *
     * [PUBLIC] means the controller reported an IEEE-assigned address, so the
     * maker tables apply directly. [RANDOM] covers random and anonymous
     * addresses, which carry no vendor information at all. [UNKNOWN] is both
     * "older Android" and "API 35 declined to say", and falls back to the bit
     * test.
     */
    enum class BluetoothAddressKind { PUBLIC, RANDOM, UNKNOWN }

    /**
     * The bit-test fallback. ONLY sound when the platform will not tell us.
     *
     * It is a heuristic, and a lossy one: the top two bits being 0b01 or 0b11
     * is perfectly legal in an IEEE-assigned address, so treating those as
     * random excludes real registrations. Measured against our own tables,
     * this test alone makes 48 of 117 maker prefixes unreachable over
     * Bluetooth - Meta 8 of 13, home cameras 30 of 65, Zebra 8 of 17, Vuzix
     * 1 of 2, Motorola Solutions 1 of 7.
     *
     * Body-camera prefixes happen to be unaffected (00:25:DF, 00:1D:96,
     * 00:23:BD all begin 0b00), which is the only reason the police-car miss
     * was fixed by the previous change at all.
     *
     * Kept because on a phone that reports no address type it is better than
     * nothing, and erring toward "random" errs toward silence rather than
     * toward calling a stranger's phone a body camera.
     */
    internal fun isRandomBluetoothAddress(address: String?): Boolean {
        val firstOctet = address
            ?.replace(":", "")
            ?.uppercase(Locale.US)
            ?.takeIf { it.length >= 2 }
            ?.substring(0, 2)
            ?.toIntOrNull(16)
            ?: return true
        // The locally-administered bit is never set on an IEEE-registered OUI.
        if (firstOctet and 0x02 != 0) return true
        // BLE random address types live in the top two bits of the MSB:
        // 0b11 random static, 0b01 resolvable private.
        return when (firstOctet and 0xC0) {
            0xC0, 0x40 -> true
            else -> false
        }
    }

    /** Maker-table lookup for a Bluetooth device address, or null. */
    private fun matchBluetoothAddress(
        address: String?,
        kind: BluetoothAddressKind,
    ): SignatureMatch? {
        when (kind) {
            // The controller says it is IEEE-assigned, so the registry
            // applies and the bit heuristic must NOT second-guess it. This is
            // what reaches the 48 prefixes the bit test cannot.
            BluetoothAddressKind.PUBLIC -> Unit
            // Random or anonymous: no vendor information exists to look up.
            BluetoothAddressKind.RANDOM -> return null
            // No answer from the platform - fall back to the heuristic.
            BluetoothAddressKind.UNKNOWN ->
                if (isRandomBluetoothAddress(address)) return null
        }
        val hex = hexOf(address) ?: return null
        return longestPrefixMatch(OUI_SIGNATURES_BT, hex)
    }

    /**
     * The row label for a device heard broadcasting ASTM F3411 Remote ID.
     *
     * Not a signature lookup: the evidence is the decoded standard itself,
     * which is as strong as a passive match gets - and it is the drone's own
     * self-report, so the label says what was heard, not what was verified.
     * Informational: the family never alerts, never flags, never buzzes. The
     * same label on both radios is what lets a drone heard on Bluetooth and
     * WiFi read as one thing on the Scan list and on the drone card.
     */
    fun droneRemoteId(kind: RadioKind): SignatureMatch = SignatureMatch(
        label = SignatureCategory.DRONE_REMOTE_ID.label,
        evidence = when (kind) {
            RadioKind.BLUETOOTH -> "Bluetooth LE advertisement carries ASTM F3411 Remote ID service data (UUID 0xFFFA)"
            RadioKind.WIFI -> "WiFi beacon carries the ASTM F3411 Remote ID vendor element (OUI FA:0B:BC)"
        },
        // A drone announcing itself under an open standard is the opposite of
        // covert; it is listed, not flagged.
        surveillance = false,
        category = SignatureCategory.DRONE_REMOTE_ID,
        tier = ConfidenceTier.STRONG,
    )

    fun matchWifi(ssid: String?, bssid: String?): SignatureMatch? {
        val hex = hexOf(bssid)
        val prefix = hex?.substring(0, 6)
        val name = ssid?.trim()?.takeIf { it.isNotEmpty() }

        if (hex != null) {
            // More specific families first; see OUI_SIGNATURES. Longest
            // registered prefix wins, so a 36-bit maker is not mistaken for
            // whoever else shares its first six digits.
            longestPrefixMatch(OUI_SIGNATURES, hex)?.let { return it }
        }

        // Flock's own network name, BEFORE the generic maker table. Flock
        // cameras use ordinary WiFi chips, so the vendor table would call one
        // a smart-home device and bury the thing the user actually wants to
        // know. A name is typed by whoever set the device up, so this is weak
        // however exact the spelling.
        if (name != null && FLOCK_SSID.matches(name)) {
            return SignatureMatch(
                label = "Possible plate reader (Flock Safety)",
                evidence = "WiFi network name is \"$name\". Flock Safety names their " +
                    "cameras this way, but a network name can be typed by anyone, so " +
                    "this is a guess from a label rather than from the radio itself. " +
                    "Most Flock cameras no longer send a signal a phone can hear, so " +
                    "the map of known cameras is the better guide.",
                surveillance = true,
                bestEffort = true,
                category = SignatureCategory.PLATE_READER,
                tier = ConfidenceTier.WEAK,
                maker = "Flock Safety",
            )
        }

        // The generic vendor table is 24-bit only, so it must refuse the
        // containers: naming "IEEE Registration Authority" as the maker of a
        // camera would be a guess dressed as a fact.
        if (prefix != null && prefix !in SignatureTables.CONTAINER_PREFIXES) {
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
                    category = SignatureCategory.HOME_CAMERA,
                    tier = if (generic) ConfidenceTier.WEAK else ConfidenceTier.MODERATE,
                )
            }
        }

        if (name != null) {
            for ((pattern, evidence) in SSID_PATTERNS) {
                if (pattern.containsMatchIn(name)) {
                    return SignatureMatch(
                        label = "Possible WiFi camera",
                        evidence = evidence,
                        surveillance = true,
                        // A name is self-reported and proves nothing.
                        bestEffort = true,
                        category = SignatureCategory.HOME_CAMERA,
                        tier = ConfidenceTier.WEAK,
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

    /**
     * Every [SignatureMatch] this library can return, for invariant checks.
     *
     * ## Why this is here rather than in the test
     *
     * A separated Apple tag shipped with a [TrackerType] and no
     * [SignatureCategory]. Because `mayAlert` treats a null category as "may
     * alert" - `category?.alerts ?: true` - the match stayed loud on the Map
     * while Scan, which filters by category, dropped it entirely. One missing
     * field, two screens disagreeing, no test that could see it.
     *
     * The only way to test "no match that can alert is missing its category" is
     * to be able to look at every match, and the tables are private. So the
     * enumeration lives next to them, built from THE SAME table references the
     * matcher reads, which is the part that matters: adding an entry to any
     * table below is automatically covered, with no second list to remember.
     *
     * ## What it does not cover
     *
     * A brand-new table, or a new computed branch, still has to be added here.
     * That is a real gap and it is left visible rather than papered over: the
     * test that drives this asserts a minimum size, so a table that silently
     * stops being enumerated shows up as a count that fell.
     */
    internal fun allDeclaredMatches(): List<SignatureMatch> = buildList {
        addAll(SERVICE_UUIDS.values)
        addAll(COMPANY_SIGNATURES.values)
        addAll(NAME_PATTERNS.map { it.second })
        addAll(OUI_SIGNATURES.values)
        addAll(OUI_SIGNATURES_BT.values)

        // Computed, not tabulated: the Apple offline-finding branch builds its
        // match from the status byte, so every category value it can read is
        // exercised rather than assumed. This is the branch the bug was in.
        for (status in 0..0xFF) {
            val separated = byteArrayOf(
                APPLE_TYPE_OFFLINE_FINDING.toByte(),
                APPLE_OF_SEPARATED_LENGTH.toByte(),
                status.toByte(),
            )
            add(matchAppleOfflineFinding(separated))
        }
        // And the owner-connected short form, which must stay unflagged.
        add(matchAppleOfflineFinding(byteArrayOf(APPLE_TYPE_OFFLINE_FINDING.toByte(), 0x02, 0x00)))

        // The Bluetooth Classic skimmer family, likewise computed from a name.
        for ((pattern, _) in SKIMMER_NAME_PATTERNS) {
            matchClassic(exampleFor(pattern), null)?.let { add(it) }
        }

        // Wi-Fi: the SSID patterns build their match inline.
        for ((pattern, _) in SSID_PATTERNS) {
            matchWifi(exampleFor(pattern), null)?.let { add(it) }
        }
    }

    /**
     * A string that satisfies [pattern], for driving a computed branch.
     *
     * Regexes here are simple alternations of literals, so the first literal
     * run in the pattern is a valid example. Returns the raw pattern when it
     * cannot find one, which fails to match and is simply skipped - better than
     * inventing a string that quietly matches nothing and reports coverage it
     * does not have.
     */
    private fun exampleFor(pattern: Regex): String =
        Regex("[A-Za-z0-9_-]{3,}").find(pattern.pattern)?.value ?: pattern.pattern
}
