package com.katydid.screentest

/** How a step listens. */
enum class ScanKind {
    /** An ordinary BLE scan with no filter at all. */
    BLE_UNFILTERED,

    /** A BLE scan with filters, results delivered to a callback in-process. */
    BLE_FILTERED,

    /** The same filters, delivered by PendingIntent instead of a callback. */
    BLE_FILTERED_PENDING_INTENT,

    /** WiFi scan results. */
    WIFI,
}

/** What the screen has to be doing for a step to mean anything. */
enum class ScreenNeed {
    /** The screen is on and the person is looking at it. */
    ON,

    /** The step only starts once the screen is really off. */
    OFF,

    /** On, but turned as dim as the phone allows. */
    DIM,
}

/**
 * One measurement.
 *
 * @param picksTracker true only for step 1, which chooses the device that the
 *   rest of the run calls "your tracker".
 */
data class TestStep(
    val number: Int,
    val title: String,
    val screen: ScreenNeed,
    val kind: ScanKind,
    val durationMs: Long,
)

/**
 * The six steps, in the order they run.
 *
 * The order is not arbitrary. Step 1 is the only one with the screen on and no
 * filter, so it is the one that can see everything and therefore the only one
 * that can choose the tracker; every later step is scored against what it
 * found. The screen-off steps then go from least to most specialised -
 * unfiltered, filtered, filtered by PendingIntent - so that if a later one
 * hears less, the step before it is the control. Step 6 is last because it
 * needs the screen back, which ends the quiet part of the run.
 */
object TestPlan {

    private const val MINUTE = 60_000L

    val steps: List<TestStep> = listOf(
        TestStep(1, "Screen on, no filter", ScreenNeed.ON, ScanKind.BLE_UNFILTERED, 1 * MINUTE),
        TestStep(2, "Screen off, no filter", ScreenNeed.OFF, ScanKind.BLE_UNFILTERED, 2 * MINUTE),
        TestStep(3, "Screen off, filtered", ScreenNeed.OFF, ScanKind.BLE_FILTERED, 2 * MINUTE),
        TestStep(
            4, "Screen off, filtered by PendingIntent",
            ScreenNeed.OFF, ScanKind.BLE_FILTERED_PENDING_INTENT, 2 * MINUTE,
        ),
        TestStep(5, "Screen off, WiFi", ScreenNeed.OFF, ScanKind.WIFI, 4 * MINUTE),
        TestStep(6, "Screen dimmed, no filter", ScreenNeed.DIM, ScanKind.BLE_UNFILTERED, 2 * MINUTE),
    )

    /** The step that chooses the tracker: the first one, and only that one. */
    val trackerPickingStep: TestStep get() = steps.first()

    /** Total listening time, not counting however long it waits for the screen. */
    val totalListeningMs: Long get() = steps.sumOf { it.durationMs }

    /** Steps that cannot start until the screen is genuinely off. */
    val screenOffSteps: List<TestStep> get() = steps.filter { it.screen == ScreenNeed.OFF }
}

/**
 * The filters used by steps 3 and 4.
 *
 * Published 16-bit service UUIDs and company IDs for the common trackers, plus
 * whatever the chosen tracker itself advertises. They are held here as plain
 * numbers rather than read from the Katydid app: this module does not depend on
 * it, and must not drag its tables - or its permissions - along.
 */
object Filters {

    /** Tile's two assigned service UUIDs. */
    const val TILE_FEED = "FEED"
    const val TILE_FEEC = "FEEC"

    /** Samsung SmartTag. */
    const val SAMSUNG_FD5A = "FD5A"

    /** Chipolo. */
    const val CHIPOLO_FE33 = "FE33"

    /** Google's Find My Device / Eddystone UUID. */
    const val GOOGLE_FEAA = "FEAA"

    /** Apple, whose Find My payload rides on the company ID. */
    const val APPLE_COMPANY = 0x004C

    /** Axon, for body cameras. */
    const val AXON_COMPANY = 0x034D

    val serviceUuids: List<String> =
        listOf(TILE_FEED, TILE_FEEC, SAMSUNG_FD5A, CHIPOLO_FE33, GOOGLE_FEAA)

    val companyIds: List<Int> = listOf(APPLE_COMPANY, AXON_COMPANY)

    /**
     * The full filter set for a run: the fixed list above plus anything the
     * chosen tracker advertises.
     *
     * A tracker that advertises neither a service UUID nor company data cannot
     * be filtered for at all. That is reported rather than hidden, because
     * otherwise steps 3 and 4 would read as "filtering loses the tracker" when
     * the truth is "there was nothing to filter on".
     */
    fun forRun(tracker: TrackerFingerprint?): FilterSet {
        val uuids = (serviceUuids + (tracker?.serviceUuids ?: emptyList())).distinct()
        val companies = (companyIds + listOfNotNull(tracker?.companyId)).distinct()
        return FilterSet(
            serviceUuids = uuids,
            companyIds = companies,
            trackerIsFilterable = tracker != null &&
                (tracker.serviceUuids.isNotEmpty() || tracker.companyId != null),
        )
    }
}

/** What steps 3 and 4 actually hand to the scanner. */
data class FilterSet(
    val serviceUuids: List<String>,
    val companyIds: List<Int>,
    /**
     * False when the chosen tracker advertises nothing a filter can match, so
     * the results page can say so instead of letting steps 3 and 4 be misread.
     */
    val trackerIsFilterable: Boolean,
)
