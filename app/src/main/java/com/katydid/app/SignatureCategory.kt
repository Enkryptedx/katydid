package com.katydid.app

/**
 * How much weight a signature match deserves.
 *
 * Katydid's whole claim is that it says what it actually knows. A vendor
 * identifier is evidence of a *vendor*, never of a product and never of
 * behaviour, so the tier is what stops "matched a signature" being read as
 * "found a surveillance device".
 *
 * The tier is set per signature, in the library, next to the evidence - not
 * inferred later from the label text.
 */
enum class ConfidenceTier(val label: String, val caption: String) {
    /**
     * A vendor-specific identifier whose registrant makes effectively nothing
     * but the kind of device being named.
     *
     * Still not proof. It means "this radio was made by a company whose entire
     * product line is this", which is the strongest thing a passive scan can
     * ever say.
     */
    STRONG(
        label = "Strong",
        caption = "A vendor-specific identifier, registered to a maker whose " +
            "product line is this kind of device. Still says nothing about " +
            "whether it is recording.",
    ),

    /**
     * A vendor identifier whose registrant also makes plenty of unrelated
     * things, or a self-reported name that happens to be specific.
     */
    MODERATE(
        label = "Moderate",
        caption = "Points at the right vendor, but that vendor also makes " +
            "unrelated devices - so this could easily be one of those.",
    ),

    /**
     * Generic, shared, or self-reported. A match here is a hint and the UI
     * must not let it read as more.
     */
    WEAK(
        label = "Weak",
        caption = "Generic or shared identifier. Treat as a hint only - " +
            "ordinary consumer and workplace gear matches this too.",
    ),
}

/**
 * The surveillance-signature families the user can switch on and off.
 *
 * ## Why categories at all
 *
 * Before this, every match was one undifferentiated "matches a known
 * surveillance signature". That is fine when the library only knows trackers,
 * and dishonest once it knows six more things, because a Zebra label printer
 * and an Axon body camera are not the same news.
 *
 * ## Alerting is deliberately narrow
 *
 * [alerts] decides whether a match may raise the radio alert. Only two
 * families get it, and the reasoning is the same one that keeps the camera
 * proximity alert quiet for speed cameras: an alert that fires for ordinary
 * workplace equipment trains the user to ignore the alert that matters.
 *
 * - **Body cameras and recording glasses alert.** A recording device pointed
 *   at you, at close range, is the thing this app exists to surface.
 * - **Public-safety radios, mobile printers and home cameras do not.** They are
 *   listed, named and counted, but silent. A fire crew's radio, a shop's label
 *   printer and a neighbour's doorbell are all real and all unremarkable.
 */
enum class SignatureCategory(
    val label: String,
    val shortLabel: String,
    /** Whether a match in this family may raise the radio alert. */
    val alerts: Boolean,
    /** Whether the family's toggle starts switched on. */
    val enabledByDefault: Boolean = true,
    /**
     * Why this family ships switched off, shown in the UI beside its toggle.
     *
     * Non-null means Katydid cannot currently detect this family honestly. The
     * toggle still exists so the limitation is visible rather than hidden by
     * omission - a category silently missing from the list reads as "nothing
     * like that is out there".
     */
    val unavailableNote: String? = null,
) {
    /**
     * Body-worn and in-car police cameras.
     *
     * Strongest family in the library. Axon Enterprise is the renamed TASER
     * International, and both its Bluetooth SIG company ID (0x034D, still
     * registered under the old name) and its IEEE prefix belong to a company
     * whose product line is body cameras, dashcams, TASERs and their docks.
     * Digital Ally and WatchGuard Video are the same: in-car and body video,
     * nothing else.
     *
     * Alerts, because a police body camera within Bluetooth range is exactly
     * the situation a user asked this app about.
     */
    BODY_CAMERA(
        label = "Body camera",
        shortLabel = "body cams",
        alerts = true,
    ),

    /**
     * A sensor that reports when a handgun leaves its holster.
     *
     * Alerts, for the same reason a body camera does: if one is within
     * Bluetooth range, the wearer is almost certainly on duty beside you.
     *
     * What the match can and cannot say: Yardarm is the only registered maker
     * of a holster sensor, so the company ID narrows the product unusually
     * well - but it names whoever REGISTERED the identifier, and it says
     * nothing whatever about whether a weapon has been drawn. The card says
     * so in those words.
     */
    HOLSTER_SENSOR(
        label = "Possible gun holster sensor",
        shortLabel = "holster sensors",
        alerts = true,
    ),

    /**
     * Public-safety radio and vehicle gear.
     *
     * Informational, not an alert, and weak on purpose. Motorola Solutions is
     * the dominant public-safety radio vendor, but the same company ID and
     * prefixes cover commercial two-way radios carried by construction crews,
     * event staff, warehouse supervisors and hotel porters. A match says
     * "Motorola Solutions made this radio", which is a long way from "police".
     *
     * Note on L3Harris: there is **no** L3Harris registration in either
     * registry. The only related entries are pre-merger Harris Corporation
     * prefixes, which are included at [ConfidenceTier.WEAK]. The L-3
     * Communications prefixes are deliberately excluded - every one registers
     * to an avionics or infrared-imaging division (Geneva Aerospace, Aviation
     * Recorders, Display Systems, Infrared Products), none of which is
     * public-safety gear anyone encounters on a street.
     */
    /**
     * Speed-measuring radar.
     *
     * Listed, never alerted. The same three makers sell the radar in a patrol
     * car and the roadside sign that shows your speed back to you, and the
     * sign is far more common. A match says who made the radio, not which of
     * the two it is bolted to.
     */
    SPEED_RADAR(
        label = "Possible speed radar",
        shortLabel = "speed radar",
        alerts = false,
    ),

    /**
     * Automatic number-plate reader.
     *
     * Listed, never alerted - and the map is the better guide. Most fixed
     * plate readers have no radio a phone can hear at all, so silence here
     * means nothing either way.
     */
    PLATE_READER(
        label = "Possible plate reader",
        shortLabel = "plate readers",
        alerts = false,
    ),

    /** Acoustic gunshot detection. Listed, never alerted. */
    GUNSHOT_SENSOR(
        label = "Possible gunshot sensor",
        shortLabel = "gunshot sensors",
        alerts = false,
    ),

    /** A towable camera mast. Listed, never alerted. */
    SURVEILLANCE_TRAILER(
        label = "Possible surveillance trailer",
        shortLabel = "surveillance trailers",
        alerts = false,
    ),

    /**
     * A fingerprint scanner.
     *
     * Listed, never alerted. The same makers supply hospitals, banks and
     * building security as well as police booking rooms.
     */
    FINGERPRINT_SCANNER(
        label = "Possible fingerprint scanner",
        shortLabel = "fingerprint scanners",
        alerts = false,
    ),

    /**
     * Video recording built for vehicles or buildings.
     *
     * Listed, never alerted. These makers fit school buses, refuse trucks,
     * ambulances and shop ceilings at least as often as patrol cars.
     */
    FLEET_VIDEO(
        label = "Possible vehicle or building video",
        shortLabel = "vehicle video",
        alerts = false,
    ),

    /**
     * A router built into a vehicle.
     *
     * Listed, never alerted, and deliberately weak: ambulances, buses,
     * delivery vans and shop back rooms run exactly the same hardware.
     */
    VEHICLE_ROUTER(
        label = "Possible vehicle router",
        shortLabel = "vehicle routers",
        alerts = false,
    ),

    /**
     * A drone, matched by who made its radio.
     *
     * Separate from [DRONE_REMOTE_ID], which is the drone's own broadcast
     * under an open standard. This is only a vendor prefix.
     */
    DRONE_MAKER(
        label = "Possible drone",
        shortLabel = "drones",
        alerts = false,
    ),

    PUBLIC_SAFETY(
        label = "Public-safety vendor gear",
        shortLabel = "public-safety gear",
        alerts = false,
    ),

    /**
     * Mobile and label printers, including citation printers.
     *
     * The weakest family here, and it says so. Zebra and Brother both make
     * mobile printers used for roadside citations - and both make vastly more
     * label, receipt and shipping printers. Any given Zebra identifier in
     * range is far more likely a shop's label printer than a citation printer.
     *
     * Included because "the officer is printing something" is genuinely useful
     * context *when it is already clear you are in a stop* - and kept
     * informational, because on its own it is nearly meaningless.
     */
    MOBILE_PRINTER(
        label = "Mobile printer",
        shortLabel = "printers",
        alerts = false,
    ),

    /**
     * Camera glasses and headsets.
     *
     * Vuzix is the strong case: the company makes smart glasses and nothing
     * else. Meta and Snap are moderate - Meta Platforms Technologies is Reality
     * Labs, so the identifier covers Quest headsets as well as Ray-Ban glasses,
     * and Snap's company ID is registered to Snapchat Inc, the app company,
     * whose only hardware is Spectacles.
     *
     * Alerts, for the same reason body cameras do: a camera on someone's face
     * at conversational range is the thing worth knowing about.
     */
    RECORDING_GLASSES(
        label = "Recording glasses",
        shortLabel = "glasses",
        alerts = true,
    ),

    /**
     * Consumer and network cameras: doorbells, baby monitors, IP cameras.
     *
     * Informational. A doorbell camera on a house is not news, and a phone
     * that buzzed on every Ring prefix in a residential street would be
     * useless within one walk.
     *
     * **On "unless clearly hidden":** Katydid cannot tell a hidden camera from
     * a doorbell. Nothing in a BLE advertisement or a WiFi beacon says whether
     * the device is concealed - that is a property of where someone physically
     * put it, and no radio signature carries it. Rather than invent a
     * hidden-ness heuristic, this family stays informational and the UI says
     * what the match actually rests on. A confident "hidden camera detected"
     * built on a Tuya OUI would be exactly the false alarm that destroys trust.
     */
    HOME_CAMERA(
        label = "Home / network camera",
        shortLabel = "home cams",
        alerts = false,
    ),

    /**
     * Bluetooth card skimmers.
     *
     * **Off in the live scan, and reachable only in Deep scan.**
     *
     * The live scan is BLE, and the paragraphs below are still exactly true of
     * it: an LE scan can never return a Classic-only device, so leaving this
     * family on in the live list would be a permanently silent detector.
     *
     * Deep scan is the radio layer that reaches them - one deliberate
     * [android.bluetooth.BluetoothAdapter.startDiscovery] inquiry per tap, run
     * with the live BLE scan paused. This family is enabled **inside** that
     * mode and nowhere else, which is why the toggle here stays off and
     * unavailable: it describes what the *continuous* scan can honestly claim.
     *
     * See [ClassicBluetoothScanner] for the one remaining limit - the Serial
     * Port Profile UUID is still not checked, because confirming it needs an
     * SDP query, which is a connection this app promises never to make.
     *
     * The well-documented skimmer modules - HC-05, HC-06, HC-03, RN42, BT04-A -
     * are Bluetooth **Classic** (BR/EDR) serial modules, and the Serial Port
     * Profile UUID 0x1101 they expose is a Classic profile. Katydid scans with
     * [android.bluetooth.le.BluetoothLeScanner] only, and the manifest requires
     * `android.hardware.bluetooth_le`. A BLE scan never returns a Classic-only
     * device: they are different discovery mechanisms on the same radio.
     *
     * So the identifiers are public and reliable, and the radio layer cannot
     * reach them. Shipping this family switched on would produce a toggle that
     * is permanently silent in a petrol station forecourt full of skimmers -
     * which is worse than absent, because the user would read the silence as
     * "checked, nothing here".
     *
     * Enabling it honestly needs `BluetoothAdapter.startDiscovery()` - a
     * separate scan mode with its own battery cost, its own 12-second
     * inquiry cycle, and its own interference with the BLE scan. That is a
     * feature, not a table entry, and it is not in this stage.
     */
    CARD_SKIMMER(
        label = "Card skimmer",
        shortLabel = "skimmers",
        alerts = true,
        enabledByDefault = false,
        unavailableNote = "Not in the live scan: skimmer modules (HC-05/06, " +
            "RN42) are Bluetooth Classic, which the continuous BLE scan cannot " +
            "see at all. Use Deep scan to check for them on demand.",
    ),

    /**
     * Drones broadcasting Remote ID.
     *
     * Informational, never an alarm, and the reasoning is almost the inverse of
     * every other family here: a drone transmitting Remote ID is complying with
     * an open public standard that exists precisely so people on the ground can
     * see who is flying. It is the *opposite* of covert. Buzzing about it would
     * punish the compliant aircraft and say nothing about the one that stayed
     * silent.
     *
     * Which is the whole caveat: see [DRONE_SILENCE_NOTE]. Remote ID is what a
     * drone chooses to broadcast, so an empty list means nothing announced
     * itself, never that the sky is clear. And see [DRONE_SELF_REPORT_NOTE] -
     * the ID, the position and the operator location are all unverified
     * self-reports and can be fabricated.
     */
    DRONE_REMOTE_ID(
        label = "Drone (Remote ID)",
        shortLabel = "drones",
        alerts = false,
    ),

    /**
     * Trackers: the family that already existed.
     *
     * Listed here so it gets a toggle alongside the rest rather than being the
     * one un-switchable family, and so the counts read consistently.
     */
    TRACKER(
        label = "Tracker",
        shortLabel = "trackers",
        alerts = true,
    ),
    ;

    /** True when Katydid cannot currently detect this family at all. */
    val isUnavailable: Boolean get() = unavailableNote != null

    companion object {
        /** Families the user can meaningfully switch on, in display order. */
        val SELECTABLE: List<SignatureCategory> = entries.toList()

        /** Default enabled set, honouring [enabledByDefault]. */
        val DEFAULT_ENABLED: Set<SignatureCategory> =
            entries.filter { it.enabledByDefault }.toSet()
    }
}
