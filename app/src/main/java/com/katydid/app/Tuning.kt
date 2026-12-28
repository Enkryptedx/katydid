package com.katydid.app

import androidx.compose.ui.graphics.Color

/**
 * The single tuning block for Katydid's proximity behaviour.
 *
 * Every distance threshold, banner colour, network setting and haptic pattern
 * lives here. Nothing elsewhere in the app should hard-code a metre value or a
 * colour — if you want to retune the alert, this is the only file to touch.
 *
 * Note what is deliberately NOT here any more: Overpass. As of Stage 4 the app
 * performs no per-location query of any kind. The only URL it knows is
 * [DATASET_URL], which is byte-identical for every user and carries nothing
 * about where they are. Overpass now lives exclusively in the build-time
 * harvester at `tools/build-camera-dataset/`.
 */
object Tuning {

    // ---- Proximity thresholds (metres to the NEAREST mapped camera) ----
    /** At or inside this distance the banner goes RED. */
    const val RED_METERS = 50.0

    /** At or inside this distance (but outside RED) the banner goes AMBER. */
    const val AMBER_METERS = 200.0

    // ---- Banner colours ----
    val RedBanner = Color(0xFFC62828)
    val AmberBanner = Color(0xFFE08A00)
    val GreenBanner = Color(0xFF1B8E3C)

    /** Neutral grey: used when we genuinely do not know. Never reassuring. */
    val UnknownBanner = Color(0xFF5B6166)
    val BannerText = Color.White

    // ---- Camera marker, drawn deliberately unlike the blue "you" marker ----
    val MarkerHalo = Color(0xFFFFFFFF)

    /**
     * The dark centre, which reads as the lens of a camera.
     *
     * This used to be the *body* colour, with the per-kind colour confined to
     * a 2.2dp dot inside it - about a tenth of the marker's area, roughly a
     * dozen pixels across on this phone. Every pin therefore looked like the
     * same white-and-navy dot whatever it was, and telling a blue camera from
     * an orange plate reader meant squinting at the very middle of a 14dp
     * circle. The kind colour now paints the body and this is the small core,
     * so the colour carries about half the marker's area instead.
     */
    val MarkerLensCore = Color(0xFF0F172A)

    const val MARKER_HALO_DP = 7.0f

    /** The per-kind colour. Grown slightly now that it is the readable part. */
    const val MARKER_BODY_DP = 5.6f

    /** The dark core inside it. */
    const val MARKER_LENS_DP = 2.4f

    /**
     * One colour per kind, so the filter toggles are legible on the map
     * itself rather than only in the menu. All four stay clear of the blue
     * "you are here" dot.
     */
    val LensAlpr = Color(0xFFFFB020)
    val LensCamera = Color(0xFF22D3EE)
    val LensGunshot = Color(0xFFF472B6)
    val LensOther = Color(0xFFB9C2CC)

    /**
     * Speed and red-light cameras.
     *
     * Picked for hue distance from the three that were already here, which are
     * orange [LensAlpr] (~38 degrees), cyan [LensCamera] (~188) and pink
     * [LensGunshot] (~330). Violet sits ~70 degrees clear of both cyan and
     * pink; lime sits in the one wide gap left, and the two are ~176 degrees
     * apart from each other, which is the property that matters most since
     * they are the pair most likely to appear side by side at a junction.
     *
     * Known closest neighbours, stated rather than hidden: lime is ~44 degrees
     * from the plate-reader orange (it is far lighter and yellower, so they
     * separate well at pin size) and ~60 degrees from the green "you" dot,
     * which is a different shape and carries a halo.
     */
    val LensSpeed = Color(0xFF8B5CF6)
    val LensRedLight = Color(0xFFA3E635)

    /**
     * Traffic / road-monitoring cameras.
     *
     * A muted, desaturated slate. The brief it has to satisfy is narrow:
     * **"noted, lowest concern" - not "safe".**
     *
     * This started as a green (`0xFF34C759`), chosen by hue distance because it
     * sat in the one wide gap in the palette. Charlie rejected it, and he was
     * right: green is already load-bearing in Katydid's language. It is the
     * clear banner, it is "this one's mine", it is the calm end of every
     * reading the app gives. A green pin on a road camera would not have read
     * as "a camera that does not raise an alert" - it would have read as
     * "nothing to note here", which is a claim this app has no business making
     * about a government camera pointed at a public road. Hue distance was the
     * wrong metric; what the colour *says* outranks where it sits on the wheel.
     *
     * A neutral is the honest answer. Road-monitoring cameras are the
     * least-alarming category of real surveillance in the dataset, and a
     * desaturated slate is what "real, logged, bottom of the list" looks like
     * without either alarming or reassuring.
     *
     * Kept clear of the one neutral already in the palette, because they share
     * the map, the legend and the filter panel:
     *
     * - [LensOther] (`0xFFB9C2CC`), the "other / unspecified" slate, is hue
     *   ~212 / sat ~14% / **lightness ~76%**. This is hue ~210 / sat ~25% /
     *   **lightness ~48%**. Nearly the same hue family on purpose - both are
     *   deliberately unexcited - but separated by ~28 points of lightness and
     *   ~11 of saturation. Between two near-neutrals, lightness is the only
     *   axis that actually separates them; hue distance would be measuring
     *   noise, since neither has much hue to compare.
     * - [LocateCold] (`0xFF3E7FA6`) is a similar lightness but roughly twice
     *   the saturation, and it is a meter gradient that never appears as a pin.
     * - [LocationDotFill] (`0xFF1D7FF2`), the "you are here" blue, is far
     *   brighter and fully saturated, and carries its own halo and shape.
     *
     * It stays legible against [MarkerLensCore] (`0xFF0F172A`, lightness ~11%),
     * which is the dark core drawn inside it, and the white [MarkerHalo] frames
     * it on light and dark tiles alike.
     */
    val LensTraffic = Color(0xFF5B7A99)

    /**
     * Drones broadcasting Remote ID, and the operator location they report.
     *
     * Non-alarm by design, like the traffic slate: a drone announcing itself
     * over an open public standard is the *opposite* of covert, and the pin
     * should read as "something is up there and it said so" rather than as a
     * threat.
     *
     * Picked by what was actually left. Measured against every pin colour
     * already shipped - orange [LensAlpr] (~38), lime [LensRedLight] (~82),
     * cyan [LensCamera] (~188), the two near-neutral slates [LensTraffic]
     * (~210) and [LensOther] (~212), violet [LensSpeed] (~258) and pink
     * [LensGunshot] (~330) - the one genuinely free band is the magenta region
     * around 290.
     *
     * Nearest neighbours, stated rather than hidden, because this palette is
     * now crowded and "clearly different" is Charlie's call:
     *
     * - [LensSpeed] violet, ~33 degrees. This is far more saturated and reads
     *   pink-purple against violet's blue-purple.
     * - [LensGunshot] pink, ~39 degrees, and that pink is softer and lighter.
     * - Clear of both slates and of the blue "you are here" dot by ~80 degrees,
     *   which matters most: the operator pin is drawn on the same map as the
     *   user's own position and the two must never be confused.
     */
    val LensDrone = Color(0xFFE040FB)

    /** Ring drawn around the camera whose info popup is open. */
    val MarkerSelected = Color(0xFFFFFFFF)
    const val MARKER_SELECTED_RING_DP = 11.0f
    const val MARKER_SELECTED_STROKE_DP = 2.0f

    /** Finger-sized tap target around a dot, independent of the drawn radius. */
    const val MARKER_TAP_SLOP_DP = 22.0f

    /**
     * Target on-screen size of one cluster cell.
     *
     * Converted to a geographic cell at the current zoom, so clustering
     * happens on a *latitude/longitude* grid rather than a pixel grid. That
     * choice is what stops cluster counts flickering: a pixel grid moves with
     * the viewport origin, so panning re-partitioned the same points and the
     * badges bounced. A geographic grid is anchored to the world, so a cluster
     * keeps its members and its number until the zoom step changes.
     */
    const val CLUSTER_CELL_DP = 46.0f

    /**
     * Hard cap on distinct clusters built from one viewport scan. Past this
     * the scan keeps counting (so the in-view total stays true) but stops
     * creating new cells.
     */
    const val CLUSTER_MAX = 1200

    /**
     * A cell whose members span less than this in both axes is treated as a
     * stack of coincident pins rather than a cluster: drawn as a normal
     * per-type pin with a small "N here" badge, exactly as before. Roughly 17m.
     */
    const val STACK_SPREAD_DEG = 0.00015

    /** How far tapping a cluster zooms in. */
    const val CLUSTER_TAP_ZOOM_STEP = 2.0

    // ---- Cluster bubble: deliberately unlike a single pin ----
    /**
     * Slightly translucent, so states, coastlines and water read through the
     * bubbles instead of being hidden by them. Kept dark and opaque enough
     * that the white bold label on top stays high-contrast.
     */
    val ClusterFill = Color(0xCC143041)
    val ClusterStroke = Color(0xFFFFFFFF)
    val ClusterText = Color(0xFFFFFFFF)

    /**
     * The bubble is sized from its **label**, not from a fixed radius.
     *
     * It used to be `13dp + 4.6dp * log10(count)`, which gave a one-digit
     * cluster a 35dp-wide circle to hold a 6dp glyph. At low zoom those fixed
     * circles overlapped into a solid mass that hid the base map entirely.
     *
     * Now the label is measured with the real text paint and these paddings
     * are added around it, so a "9" is a small circle and an "8,459" is only
     * as wide as its digits need. [CLUSTER_GROWTH_DP] keeps a gentle nod to
     * magnitude without letting a big number swallow the screen.
     */
    const val CLUSTER_PADDING_X_DP = 5.5f
    const val CLUSTER_PADDING_Y_DP = 3.5f

    /** Extra padding per power of ten. Deliberately small: subtle, not scaling. */
    const val CLUSTER_GROWTH_DP = 0.9f

    /** Floor, so a single digit still reads as a tappable bubble. */
    const val CLUSTER_MIN_RADIUS_DP = 9.0f

    /** Thinner than before, to match the smaller bubbles. */
    const val CLUSTER_STROKE_DP = 1.2f
    const val CLUSTER_TEXT_DP = 11.0f

    /** The little numeric badge on a stacked pin. */
    val MarkerBadgeFill = Color(0xFF101418)
    val MarkerBadgeText = Color(0xFFFFFFFF)
    const val MARKER_BADGE_RADIUS_DP = 7.0f
    const val MARKER_BADGE_TEXT_DP = 9.0f
    const val MARKER_BADGE_STROKE_DP = 1.2f

    // ---- "You are here" dot: a filled blue circle with a thin white outline ----
    val LocationDotFill = Color(0xFF1D7FF2)
    val LocationDotOutline = Color(0xFFFFFFFF)

    /** Accuracy circle, drawn by the overlay underneath the dot. */
    val LocationAccuracy = Color(0xFF1D7FF2)
    /**
     * Fastest rate the shared location feed asks the platform for a fix.
     *
     * Matches what the map overlay was already doing, so moving location out
     * of the map changes where fixes arrive, not how often.
     */
    /**
     * Past this age, a position fix is no longer evidence about where the
     * user is now, so the banner refuses to draw a verdict from it.
     *
     * 60 s is about a mile at highway speed. Shorter would flap on a phone
     * that is simply indoors; longer would let "Clear" stand on a position
     * the user has visibly left.
     */
    const val FIX_STALE_AFTER_MS = 60_000L

    const val LOCATION_MIN_INTERVAL_MS = 2_000L

    /**
     * Metres of movement before the platform need send another fix.
     *
     * ZERO, deliberately. At 2.0 the platform is entitled to send nothing at
     * all while the phone is not moving, so a parked car - or a phone on a
     * table - stops receiving fixes, the held position ages past
     * [FIX_STALE_AFTER_MS], and the banner goes grey claiming the location is
     * stale when it is perfectly accurate and the user has simply stopped.
     *
     * That is the staleness guard firing on exactly the case it should not.
     * The guard is for a phone that has LOST its fix, not one that is
     * standing still.
     *
     * The cost is bounded by [LOCATION_MIN_INTERVAL_MS], which still caps the
     * rate: 0 metres means "do not filter by distance", not "send constantly".
     */
    const val LOCATION_MIN_DISTANCE_M = 0.0f

    const val LOCATION_DOT_RADIUS_DP = 7.0f
    const val LOCATION_DOT_OUTLINE_DP = 2.5f

    /** Soft drop shadow, so the dot reads on light and dark tiles alike. */
    const val LOCATION_DOT_SHADOW_DP = 3.0f

    // ---- Viewport-driven markers and the "cameras in view" count ----
    /**
     * Map moves arrive continuously while a finger is down; coalesce them so
     * the dataset is scanned once per gesture rather than once per frame.
     */
    const val VIEWPORT_DEBOUNCE_MS = 220L

    /**
     * Grace period after a programmatic re-centre before the viewport is
     * re-read, so the count reflects where the animation landed.
     */
    const val VIEWPORT_SETTLE_MS = 300L

    // ---- On-device dataset ----
    /**
     * The static camera dataset. The same URL for every install, requested
     * with no parameters, no body and no identifying header — so the request
     * reveals nothing beyond "somebody fetched the public dataset".
     *
     * Points at the repository's default branch, not a feature branch, so the
     * data source survives feature branches being deleted.
     */
    const val DATASET_URL =
        "https://raw.githubusercontent.com/Enkryptedx/katydid/stage1-compose-scaffold/data/cameras-us.json"

    /** Cached inside app-private storage (`filesDir`), never external storage. */
    const val DATASET_FILENAME = "cameras-us.json"

    /** Re-download once the cached copy is older than this. */
    const val DATASET_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L

    /** Refuse an implausibly small body rather than caching an error page. */
    const val DATASET_MIN_BYTES = 2048L

    // ---- Local matching ----
    /**
     * How far out the nearest-camera search looks. Anything beyond this is
     * reported as "no camera nearby" rather than a precise large distance,
     * which keeps the bounding-box prefilter small.
     */
    const val NEAREST_SEARCH_METERS = 5000.0


    /** Re-run the local match only after the user has moved this far. */
    const val REMATCH_AFTER_MOVE_METERS = 25.0

    // ---- Network (dataset download only) ----
    const val CONNECT_TIMEOUT_MS = 15_000
    const val READ_TIMEOUT_MS = 60_000

    // ---- Map motion and bounds ----
    const val RECENTER_ZOOM = 17.0
    const val INITIAL_ZOOM = 4.0

    /**
     * One animated move (pan + zoom together) rather than a snap then a pan.
     */
    const val RECENTER_ANIMATION_MS = 900L

    /**
     * Floor the zoom so the viewport can never be wider than one world. Below
     * roughly this level osmdroid would otherwise show stacked copies of the
     * map, which is both confusing and makes camera dots appear to duplicate.
     */
    const val MIN_ZOOM = 3.0

    // ---- Haptics: fired only on escalation, never continuously ----
    /** Entering AMBER: one short pulse. */
    val AMBER_PATTERN = longArrayOf(0L, 60L)
    val AMBER_AMPLITUDES = intArrayOf(0, 110)

    /** Entering RED: a stronger double pulse. */
    val RED_PATTERN = longArrayOf(0L, 140L, 90L, 180L)
    val RED_AMPLITUDES = intArrayOf(0, 255, 0, 255)

    /**
     * A newly detected device matching a known surveillance signature. One
     * short double tick, distinct from the camera-proximity patterns so the
     * two alerts are tellable apart without looking.
     */
    val RADIO_PATTERN = longArrayOf(0L, 45L, 70L, 45L)
    val RADIO_AMPLITUDES = intArrayOf(0, 180, 0, 180)

    /**
     * One Locate-mode tick. Deliberately the gentlest thing in the file: it
     * repeats for as long as the user is hunting, so it has to be a nudge
     * rather than an alert. Everything expressive about it is the *interval*
     * between ticks, not the tick itself — see [LOCATE_HAPTIC_SLOWEST_MS].
     */
    val LOCATE_TICK_PATTERN = longArrayOf(0L, 16L)
    val LOCATE_TICK_AMPLITUDES = intArrayOf(0, 85)

    // ---- "Identify my device": movement correlation ----
    //
    // Solves "which of these identical Apple Find My rows is mine" by asking
    // the user to move the device and watching which signal follows the move.
    // Bluetooth only: the platform throttles WiFi scans to roughly one per 30s,
    // so a WiFi device cannot produce enough samples inside a two-phase move to
    // correlate anything - the UI says so rather than quietly excluding it.

    /** Phase 1: device held against the phone. */
    const val IDENTIFY_HOLD_MS = 6_000L

    /** Phase 2: device carried away. Longer, because walking takes longer. */
    const val IDENTIFY_AWAY_MS = 9_000L

    /**
     * How strong a signal must get while held against the phone to be a
     * candidate at all.
     *
     * A device touching the phone is typically well above this; the threshold
     * exists to throw out everything across the room before the drop is even
     * considered, which is what stops a distant device's noise from winning on
     * a lucky fade.
     */
    const val IDENTIFY_HOLD_MIN_DBM = -60

    /**
     * How far the smoothed signal must fall between phase 1 and phase 2.
     *
     * Walking a tag across an average room costs far more than this. It is set
     * well above the few-dB wobble a stationary device shows so that "it
     * dropped" means the move, not the noise.
     */
    const val IDENTIFY_MIN_DROP_DB = 12

    /**
     * How far the best candidate's drop must exceed the runner-up's before
     * Katydid will name one device.
     *
     * This is the anti-guess rule and the most important number here. Two
     * devices that both fell by a similar amount are not distinguishable by
     * this method - the honest output is "couldn't single one out", not a coin
     * flip presented as an identification.
     */
    const val IDENTIFY_MARGIN_DB = 6

    /**
     * Minimum advertisements needed in EACH phase before a device may be
     * judged.
     *
     * A device heard twice has no trend, and picking it would be reading noise.
     * Anything below this is reported as "not heard enough to judge".
     */
    const val IDENTIFY_MIN_SAMPLES = 4

    // ---- Deep scan: one-shot Bluetooth Classic inquiry ----
    //
    // On demand only. A Classic inquiry is noisy, higher-power, and degrades
    // the concurrent LE scan, which is exactly why it is not the default scan
    // mode - see ClassicBluetoothScanner.

    /**
     * Backstop for one inquiry.
     *
     * A Classic inquiry is ~12 seconds of the platform's own choosing;
     * `ACTION_DISCOVERY_FINISHED` is the normal end. This is only the guard for
     * the broadcast never arriving - radio switched off mid-inquiry, or the
     * platform dropping it - so the UI cannot sit on a spinner forever. Set
     * comfortably above the real inquiry length so it never pre-empts a
     * healthy scan and report a short result as complete.
     */
    const val DEEP_SCAN_TIMEOUT_MS = 20_000L

    /**
     * Nominal inquiry length, used only to drive the progress indicator.
     *
     * The platform does not publish progress, so the bar is an honest estimate
     * of elapsed-against-expected rather than a measurement. It is capped short
     * of full so it never claims to be finished while the radio is still going.
     */
    const val DEEP_SCAN_NOMINAL_MS = 12_000L

    // ---- Stage 5: passive radio detection ----
    /**
     * Duty cycle. Scanning is a radio cost and a battery cost, so it runs in
     * windows rather than continuously, and only while the Nearby tab is open
     * and the app is in the foreground.
     */
    const val RADIO_SCAN_WINDOW_MS = 8_000L
    const val RADIO_SCAN_REST_MS = 7_000L

    /**
     * Android throttles WifiManager.startScan() hard (4 calls per 2 minutes on
     * API 29+). Asking faster than this just gets refused, so the WiFi cycle
     * is paced separately from Bluetooth rather than sharing its window.
     */
    const val WIFI_SCAN_INTERVAL_MS = 35_000L

    /**
     * Drop a device from the list once it has not been heard from for this
     * long. Nothing is kept beyond it - this is also the retention limit, and
     * the only store is the in-memory map.
     */
    const val RADIO_FORGET_MS = 60_000L

    /**
     * Floor between two alert buzzes, whatever triggered them.
     *
     * The per-device de-dupe alone is not enough, because BLE addresses
     * rotate: in a crowd a single tag reappears under a fresh address every
     * few minutes and reads as "genuinely new" each time. Without this floor a
     * busy hotel lobby machine-guns the phone. One buzz a minute at worst.
     */
    const val ALERT_COOLDOWN_MS = 60_000L

    /**
     * How long a body camera must go UNHEARD before it may buzz again.
     *
     * One buzz per session is right for a tracker in a bag: it is the same
     * object, it has not done anything new, and buzzing on every reappearance
     * is most of why the alerts used to feel constant.
     *
     * A body camera is the opposite case. It leaving and coming back is a
     * genuinely new event - an officer walked away and returned, or a second
     * car arrived on the same hardware address - and the whole reason this app
     * exists is to tell someone that. The session-long mute meant a camera
     * that drifted out of range and back gave no buzz for the rest of the day.
     *
     * Five minutes is a deliberate compromise: long enough that the 7 s rest
     * phase, a pocket, a passing lorry or a 60 s retention drop can never
     * manufacture a "return", short enough that a real departure and return
     * is reported while it still matters. Measured from the LAST sighting,
     * not the last buzz, so a camera sitting beside you for an hour stays at
     * one buzz however long it stays.
     */
    const val BODY_CAMERA_REBUZZ_MS = 300_000L

    /**
     * Cap on remembered "already buzzed" addresses.
     *
     * The set is in-memory only and dropped with the rest of the scan state,
     * but a long session in a dense area would otherwise grow it without
     * bound. Past this the eldest entry is dropped, which at worst lets a very
     * old address buzz once more.
     */
    const val ALERTED_MAX = 4_096

    /**
     * RSSI cut-offs for Near / Medium / Far, in dBm.
     *
     * Deliberately three coarse buckets. RSSI is not a distance: it swings
     * tens of dB with orientation, bodies, walls and transmit power, so any
     * metre figure derived from it would be invented precision. The UI says
     * "approximate" for the same reason.
     */
    const val RSSI_NEAR_DBM = -62
    const val RSSI_MEDIUM_DBM = -80

    /**
     * Cut-offs for the 1-4 signal bars shown on each card, in dBm.
     *
     * Finer-grained than Near/Medium/Far so the bars still convey something
     * once two devices share a bucket, but equally approximate - see the RSSI
     * note above.
     */
    const val BARS_4_DBM = -55
    const val BARS_3_DBM = -70
    const val BARS_2_DBM = -85

    /**
     * How often the device lists are republished to the UI.
     *
     * Scan callbacks arrive many times a second. Pushing each one into Compose
     * state re-rendered the list continuously, which is what made rows move
     * under a reading finger. Sightings are now recorded into the store as
     * they arrive and the UI is refreshed on this interval instead, so the
     * numbers inside a card settle rather than strobe - and the
     * "Nearby - N flagged" tab count, being derived from the same lists, is
     * throttled by exactly the same tick.
     */
    const val UI_REFRESH_MS = 1_500L

    /**
     * Minimum time a device stays listed after it was last heard.
     *
     * Debounces removal so an intermittent advertiser does not flicker out of
     * the list between beacons. [RADIO_FORGET_MS] is the real retention limit
     * and is far longer, so this is a floor rather than a competing timeout.
     */
    const val DEVICE_LINGER_MS = 5_000L

    // ---- Home-in Locate mode ----
    //
    // A strength meter, never a direction finder. See LocateDevice.kt for why
    // a phone radio cannot supply a bearing and what this does instead.

    /**
     * How often the Locate view republishes its reading.
     *
     * Much faster than [UI_REFRESH_MS], and safely so: this publishes a single
     * smoothed number for one device rather than re-ordering three lists, so
     * there is no row underneath it that could move while being read.
     */
    const val LOCATE_REFRESH_MS = 200L

    /**
     * Time constant of the fast average — the meter itself.
     *
     * Roughly a second of memory: long enough that multipath jitter averages
     * out, short enough that a step forward shows up while the foot is still
     * down.
     */
    const val LOCATE_FAST_TAU_MS = 1_000.0

    /** Time constant of the slow baseline the trend is measured against. */
    const val LOCATE_SLOW_TAU_MS = 4_000.0

    /**
     * Cap on the gap one sample may be weighted by.
     *
     * Without this, two WiFi samples 30s apart would each snap both averages
     * to the same value and the trend could only ever read "holding". Past the
     * cap, consecutive samples are treated as consecutive observations.
     */
    const val LOCATE_ALPHA_CAP_MS = 1_200.0

    /**
     * How far the fast average must sit from the baseline before the trend is
     * called warmer or colder. Inside this band the honest answer is "holding",
     * and saying so beats a coin flip dressed up as a reading.
     */
    const val LOCATE_TREND_DB = 2.5

    /** Readings needed before claiming any direction of travel at all. */
    const val LOCATE_TREND_MIN_SAMPLES = 4

    /**
     * The usable RSSI span of the meter, in dBm. Clamped at both ends: below
     * the floor and above the ceiling the radio stops discriminating usefully,
     * so stretching the bar past them would be inventing resolution.
     */
    const val LOCATE_METER_FLOOR_DBM = -100
    const val LOCATE_METER_CEILING_DBM = -35

    /**
     * Past this with no advertisement, the reading is called stale: the meter
     * freezes where it was and the trend reverts to "settling". The bar is
     * deliberately NOT dropped to the floor — that would read as "the device
     * went far away", when what happened is we stopped hearing it.
     */
    const val LOCATE_STALE_MS = 6_000L

    /**
     * How long "Snooze 1 hour" suppresses one device.
     *
     * An hour rather than a day: a snooze is for "I am dealing with this right
     * now and do not need reminding", and a suppression the user has forgotten
     * about is indistinguishable from a detector that is not working. Anything
     * longer should be a deliberate "This one's mine", which is visible in a
     * list and removable.
     */
    const val SNOOZE_MS = 60L * 60L * 1000L

    /**
     * Re-arm interval for the Locate-mode Bluetooth scan.
     *
     * Locate (and the on-power scan) run one continuous scan rather than the
     * windowed duty cycle, because the meter wants every advertisement and
     * because restarting a scan repeatedly trips the platform's
     * 5-starts-per-30s limit. This tick re-arms a scan the platform dropped
     * underneath us (a refusal calls onScanFailed, which clears it) and
     * drives the [CONTINUOUS_SCAN_MAX_AGE_MS] / [CONTINUOUS_SCAN_SILENCE_MS]
     * restarts below, so it has to be short enough that neither deadline is
     * overshot by much.
     */
    const val LOCATE_REARM_MS = 1_000L

    /**
     * How long one continuous Bluetooth scan is allowed to run before it is
     * stopped and started again.
     *
     * Android downgrades a long-running unfiltered scan to opportunistic: it
     * still reports as active and no onScanFailed is sent, but nothing is
     * delivered any more. AOSP's threshold is 10 minutes from Android 14 and
     * 30 before that, and some vendors use 5. A scan never older than two
     * minutes stays well under every one of those, and at one restart per two
     * minutes the start budget is barely touched.
     */
    const val CONTINUOUS_SCAN_MAX_AGE_MS = 120_000L

    /**
     * The watchdog: a continuous scan that has delivered no Bluetooth result
     * for this long is restarted once, early. Silence alone is not a fault -
     * an empty car park is silent - so this never shows an error; it just
     * makes sure a deaf scan does not wait out the whole two minutes.
     */
    const val CONTINUOUS_SCAN_SILENCE_MS = 60_000L

    /**
     * WiFi scan interval while locating.
     *
     * The platform's foreground limit is 4 scans per 2 minutes on API 29+, so
     * 30s is the floor — asking faster is simply refused. The Locate view says
     * this out loud rather than pretending the WiFi meter is live.
     */
    const val LOCATE_WIFI_SCAN_INTERVAL_MS = 30_000L

    // ---- Locate haptics: pulse rate carries the signal, not pulse strength ----
    /** Interval at the cold end of the meter. */
    const val LOCATE_HAPTIC_SLOWEST_MS = 1_500L

    /** Interval at the hot end. Fast enough to feel urgent, not a buzz. */
    const val LOCATE_HAPTIC_FASTEST_MS = 220L

    /**
     * Below this fill the ticking stays at its slowest and a stale reading
     * stops it entirely, so a device that has gone quiet does not keep
     * tapping out a signal it no longer has.
     */
    const val LOCATE_HAPTIC_MIN_LEVEL = 0.25f

    /**
     * How long the smoothed trend must stay WARMER before the phone buzzes.
     *
     * The fix for the meter's worst habit. Haptics used to be paced purely by
     * absolute signal strength, so standing still beside a strong device
     * buzzed every 220 ms indefinitely - the user was being congratulated for
     * not moving. Worse, RSSI swings +/-10-20 dBm from multipath and body
     * blocking alone, so a single reflection off a passing car read as
     * "warmer" and earned a pulse.
     *
     * Requiring the trend to hold for this long means a pulse is always
     * evidence of a sustained approach rather than one lucky sample: long
     * enough that noise cannot fake it, short enough that the feedback still
     * feels connected to walking.
     *
     * Tuned by walking around with a tag, in both directions:
     *
     * - 2.0 s measured as part of a ~20 s wait before the first buzz and felt
     *   dead.
     * - 1.2 s was snappy but let a wall reflection buzz "warmer" while
     *   walking *away* from the tag - the spike held the full 1.2 s.
     * - 1.5 s is the settled value.
     *
     * This is the **primary anti-jitter guard**, because the averages are fast
     * (1 s / 4 s) and the trend threshold is only [LOCATE_TREND_DB]. It is the
     * last of these numbers that should be cut again: a reflection off a wall
     * comfortably lasts a second, which is exactly how the 1.2 s setting got
     * caught out.
     */
    const val LOCATE_HAPTIC_WARM_HOLD_MS = 1_500L

    /**
     * Hard floor between pulses, whatever the pacing maths asks for.
     *
     * Rate limiting that cannot be overridden by a strong signal. Without it
     * the "faster as it gets hotter" curve runs into a continuous rattle at
     * close range, which stops being information and becomes noise the user
     * silences by putting the phone away.
     */
    const val LOCATE_HAPTIC_MIN_GAP_MS = 450L

    /** How often the haptic loop re-reads the trend. */
    const val LOCATE_HAPTIC_POLL_MS = 150L

    /**
     * How much stronger the smoothed signal must be than when this warming run
     * began, before a pulse is allowed.
     *
     * The structural guard, as opposed to the two thresholds either side of it.
     * [LOCATE_TREND_DB] and [LOCATE_HAPTIC_WARM_HOLD_MS] both ask "is the fast
     * average above the slow one, and has it stayed there?" - a comparison
     * between two averages, which says nothing about where the run started. A
     * long enough reflection satisfies both while the user is walking *away*,
     * because the averages can be separated and falling at the same time. That
     * is the exact false "getting warmer" this is here to stop.
     *
     * Measured in dBm against the smoothed value, deliberately not against the
     * meter fill: the fill clamps at [LOCATE_METER_CEILING_DBM], so a
     * level-based check would go blind in the last few feet - precisely where
     * the user needs the pulse most.
     *
     * 2 dB is about what a pace and a half of real approach buys at room
     * range, so a genuine walk-in clears it inside the hold window while a
     * reflection that leaves the user no closer cannot clear it at all.
     */
    const val LOCATE_HAPTIC_WARM_GAIN_DB = 2

    /**
     * Signal-lost timeout for WiFi targets.
     *
     * Separate from [LOCATE_STALE_MS] because the two radios are not
     * comparable: BLE advertises several times a second, while a WiFi scan is
     * throttled by the platform to roughly [LOCATE_WIFI_SCAN_INTERVAL_MS]. A
     * six-second timeout applied to WiFi would report "signal lost" for almost
     * the entire gap between two perfectly good scans, which is how an honest
     * timeout turns into a permanent lie.
     */
    const val LOCATE_STALE_WIFI_MS = 45_000L

    // ---- Find direction (sweep): compass + body shielding ----
    // See SweepDirection.kt for why a turn through a full circle contains
    // direction information that the radio on its own does not. Every value
    // below is a starting point: the feel of this feature can only be settled
    // by walking around a real tag, so each one is named and sits here alone.

    /**
     * Heading buckets the circle is divided into.
     *
     * Sixteen gives 22.5-degree buckets: fine enough that the 1-2-1 smoothing
     * in [SweepRecorder] has neighbours worth averaging, coarse enough that a
     * normal-speed turn drops several readings in each one. Raising this makes
     * every bucket emptier rather than the answer sharper, because the limit
     * here is the width of the body's radio shadow, not the bucket width.
     */
    const val SWEEP_BINS = 16

    /**
     * Fraction of the buckets that must have a reading before a direction is
     * claimed at all.
     *
     * Not 1.0: insisting on every bucket means one awkward bucket - a pause, a
     * dropped advertisement - throws away an otherwise good sweep, and the user
     * is asked to turn in circles again for nothing. Three quarters of the
     * circle still contains the front/back contrast the method rests on.
     */
    const val SWEEP_MIN_COVERAGE = 0.75f

    /**
     * Smoothed strength the peak bucket must reach before any direction is
     * reported, in dBm.
     *
     * Below this the few dB a human torso removes from a 2.4 GHz signal is
     * inside the radio's own noise, so a peak is a coin flip with a compass
     * attached. This is the gate behind the "get closer and sweep again"
     * refusal, and it is deliberately well above the meter's -100 dBm floor.
     */
    const val SWEEP_MIN_PEAK_DBM = -85.0

    /**
     * How far the peak bucket must stand above the median bucket, in dB,
     * before the sweep is allowed to name a direction.
     *
     * This is the single most important honesty constant in the feature. Body
     * shielding at 2.4 GHz is typically 5-15 dB front to back, while multipath
     * swings the same signal 10-20 dB on its own, so a threshold set too low
     * turns room echoes into confident arrows. Four dB is a deliberately
     * cautious opening value: expect it to need raising rather than lowering
     * once it has been walked around, and prefer a "can't tell" to a guess.
     */
    const val SWEEP_MIN_CONTRAST_DB = 4.0

    /**
     * How often a reading is folded into a heading bucket during a sweep.
     *
     * Faster than the Locate meter's own republish rate would add nothing: the
     * value being binned is the smoother's output, which only moves as fast as
     * [LOCATE_REFRESH_MS] publishes it.
     */
    const val SWEEP_SAMPLE_MS = 200L

    /**
     * Total readings a sweep needs before it may conclude anything.
     *
     * Separate from coverage: a user who whips round in two seconds can touch
     * every bucket while leaving one or two readings in each, which is not
     * enough for a bucket mean to be a mean of anything.
     */
    const val SWEEP_MIN_SAMPLES = 24

    /**
     * Hard stop on one sweep.
     *
     * A user who has not covered the circle in this long is not going to, and
     * a recording session with no end reads as the app having hung. The
     * timeout evaluates with whatever was collected, which normally means the
     * honest "didn't get all the way round".
     */
    const val SWEEP_TIMEOUT_MS = 75_000L

    /**
     * Low-pass weight on the compass heading, per sensor sample.
     *
     * Only removes hand-shake from the arrow. Set low enough that the arrow
     * does not lag a real turn, since the user is judging the arrow against the
     * room while moving.
     */
    const val SWEEP_HEADING_ALPHA = 0.18

    // ---- Find direction colours ----
    /** The bearing arrow. Distinct from the meter's hot/cold ramp on purpose. */
    val SweepArrow = Color(0xFF6FE3C4)
    val SweepDial = Color(0xFF16201C)
    val SweepDialEdge = Color(0x2EFFFFFF)

    // ---- Locate meter colours: hot (close) to cold (far) ----
    val LocateHot = Color(0xFFFF4B3A)
    val LocateWarm = Color(0xFFFFA62B)
    val LocateCold = Color(0xFF3E7FA6)

    /** The unfilled part of the bar, and the frame around it. */
    val LocateTrack = Color(0xFF1B232B)
    val LocateTrackEdge = Color(0x33FFFFFF)

    // ---- Stage A: "Following me" ----
    //
    // THE ONE PLACE the follow-detection thresholds live. Changing how
    // suspicious Katydid is about a repeat sighting means changing a number
    // here and nothing else; FollowMeEngine reads all four and hard-codes
    // none of them.

    /**
     * Width of one sighting window.
     *
     * Sightings are bucketed into windows of this length rather than counted
     * individually, because a tracker three feet away in a bag advertises
     * several times a second. Un-bucketed, "seen 400 times" would mean "seen
     * once, for seven minutes" - and 400 would look like evidence. One window
     * is one *occasion*, which is the thing actually worth counting, and it is
     * also what bounds the write rate: at most one record per tracker per
     * window, however loudly the tracker shouts.
     */
    const val FOLLOW_WINDOW_MS = 5L * 60L * 1000L

    /**
     * Distinct windows a tracker must appear in before it may be flagged.
     *
     * Three, not two: two windows is the signature of walking past the same
     * parked car twice, or of one tracker heard either side of a single rest
     * in the duty cycle.
     */
    const val FOLLOW_MIN_WINDOWS = 3

    /**
     * Minimum first-to-last span before a flag is allowed, independent of the
     * window count.
     *
     * [FOLLOW_MIN_WINDOWS] alone can be satisfied in about eleven minutes,
     * which a single long wait at one bus stop would produce from any tracker
     * sitting in a nearby handbag. Requiring real elapsed time as well is what
     * separates "was near me for a while" from "was near me, then still near me
     * much later" - and the second is the only one that looks like following.
     */
    const val FOLLOW_MIN_SPAN_MS = 30L * 60L * 1000L

    /**
     * How long a sighting stays in the log before it is pruned on the next
     * write.
     *
     * A ceiling on retention, not a target: the user can wipe the log at any
     * time, and turning the feature off wipes it immediately. Anything older
     * than this is of no use to a "is it following me *today*" question and is
     * only a liability sitting on the disk.
     */
    const val FOLLOW_RETENTION_MS = 24L * 60L * 60L * 1000L

    /**
     * Hard cap on records held in the log, enforced oldest-first.
     *
     * At one record per tracker per 5-minute window, a dense city day cannot
     * realistically reach this - which is the point. It exists so a pathological
     * environment cannot grow the file without bound.
     */
    const val FOLLOW_MAX_RECORDS = 5_000

    /**
     * Debounce between flushes of newly buffered sightings to the encrypted
     * file.
     *
     * Writes are batched because each record is separately sealed and appended;
     * flushing per sighting would mean a Keystore operation and a file append
     * inside a Bluetooth callback. Buffered sightings are also flushed when the
     * app leaves the foreground, so this delay cannot cost the user data.
     */
    const val FOLLOW_FLUSH_MS = 10_000L

    /** Row accents for the watched list: flagged, and merely watched. */
    val FollowFlagged = Color(0xFFC62828)
    val FollowWatching = Color(0xFF5B6166)

    // ---- Stage C: sending a copy somewhere safe ----

    /**
     * The send button and the reminder prompt.
     *
     * Deliberately not [FollowFlagged] red and not [RedBanner]: every other red
     * surface in this section is a destructive action or an alarm, and sending
     * a copy of your own record to your own lawyer is neither. A calm blue-green
     * reads as the safe, constructive thing on a screen whose other buttons
     * delete things.
     */
    val FollowSend = Color(0xFF2E9C8E)

    /** The nudge card's background, a shade up from the panel behind it. */
    val FollowNudgeFill = Color(0xFF14262A)

    // ---- Stage B: the lock on "Following me" ----
    //
    // THE ONE PLACE the lock's cost and patience live. FollowMeSecret reads
    // all of these and hard-codes none of them.

    /**
     * PBKDF2-HMAC-SHA512 iterations for deriving the key-encryption key from
     * the user's code or safe word.
     *
     * OWASP's floor for PBKDF2-HMAC-SHA512 is 210,000; this sits above it.
     * The number is a cost paid on the *phone*, once per unlock attempt, and
     * is deliberately high enough to feel like a fraction of a second of work
     * rather than free — because the only place an attacker can guess is on
     * this phone, through this app. See FollowMeSecret on why the envelope,
     * not the iteration count, is what makes a 4-digit code survivable.
     *
     * Stored in the lock file alongside the salt, so raising it later does not
     * strand an existing lock: an old envelope is still opened with the count
     * it was written at.
     */
    const val FOLLOW_KDF_ITERATIONS = 310_000

    /** Length of the numeric option. Four, because Charlie asked for four. */
    const val FOLLOW_PIN_DIGITS = 4

    /**
     * Floor on a safe word.
     *
     * Not a strength meter and not a character-class rule: those train people
     * to pick `Passw0rd!`. A length floor and the setup screen's advice —
     * something the person you are worried about would not guess — is the
     * honest extent of what this screen can usefully enforce.
     */
    const val FOLLOW_PHRASE_MIN_CHARS = 8

    /**
     * Failure count to delay, ascending, applied from the most recent failure.
     *
     * The steepness is the point: five fat-fingered attempts cost nothing a
     * real user would notice, and the twentieth costs a day. Nothing here ever
     * wipes the record — see FollowMeSecret on why a wrong-guess limit that
     * destroys data is a weapon pointed at the user.
     *
     * At the top tier a 4-digit code's 10,000 candidates would take about 27
     * years to exhaust. At the tamper-floor tier below, which is the fastest
     * an attacker can force by deleting the counter, it is still well over a
     * year.
     */
    val FOLLOW_LOCK_TIERS: List<Pair<Int, Long>> = listOf(
        5 to 30L * 1000L,
        10 to 5L * 60L * 1000L,
        15 to 60L * 60L * 1000L,
        20 to 24L * 60L * 60L * 1000L,
    )

    /**
     * The failure count a missing attempt counter is treated as.
     *
     * Deleting the counter file is the only edit to it that does not fail GCM's
     * tag, so a counter that has gone missing while the lock is still there is
     * read as tampering and penalised at this tier rather than reset to zero.
     * Set to the 1-hour tier rather than the 24-hour one on purpose: an
     * attacker cannot get below it, and a user whose files were restored oddly
     * loses an hour instead of a day.
     */
    const val FOLLOW_LOCK_TAMPER_FAILS = 15

    /**
     * Cap on sightings buffered in memory while the log is locked.
     *
     * A locked session still *hears* trackers — the radios are unchanged — but
     * it cannot seal anything, because the key to do that is behind the user's
     * secret. Rather than deafen the feature until someone unlocks, sightings
     * wait in memory and land on disk at the next flush after an unlock. The
     * buffer is ordinary zero-retention app memory, dies with the process, and
     * is bounded here so a phone left open all day in a dense area cannot grow
     * it without limit.
     */
    const val FOLLOW_LOCKED_BUFFER_MAX = 2_000
}
