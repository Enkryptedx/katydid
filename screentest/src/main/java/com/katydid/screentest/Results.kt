package com.katydid.screentest

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** How a step ended. */
enum class StepOutcome {
    /** Ran for its full length under the conditions it asked for. */
    COMPLETED,

    /** The screen came back on during a screen-off step. */
    INTERRUPTED,

    /** Could not run at all - a permission, a radio switched off, a refusal. */
    FAILED,

    /** Not reached, because the run was stopped. */
    NOT_RUN,
}

/** One row of the results table. */
data class StepResult(
    val number: Int,
    val title: String,
    val outcome: StepOutcome,
    val results: Int,
    val trackerResults: Int,
    val distinctDevices: Int,
    val longestSilentGapSeconds: Long,
    /**
     * Same advertised IDs and a similar signal, but a different address -
     * most likely the tracker after an address change. Kept apart from
     * [trackerResults] rather than folded in, so neither number is a guess.
     */
    val sameTypeResults: Int = 0,
    /** Set when something refused: a permission, a radio, a throttle. */
    val note: String? = null,
) {
    /** Plain words for a step that heard nothing, rather than a bare zero. */
    val heardNothing: Boolean get() = results == 0
}

/** Everything one run produced. */
data class RunResults(
    val finishedAtMs: Long,
    val androidRelease: String,
    val sdkInt: Int,
    val phoneModel: String,
    val batterySaverOn: Boolean,
    val batteryUsedPercent: Int,
    val trackerChosen: Boolean,
    val trackerIsFilterable: Boolean,
    val trackerSightings: Int,
    /** "Tile type", "Apple type"... never which device. */
    val trackerTypeLabel: String,
    val trackerRssi: Int,
    val trackerTooWeak: Boolean,
    val steps: List<StepResult>,
) {

    /**
     * The one line that answers the question the run was asked.
     *
     * Built only from the numbers above - nothing here is a judgement about
     * what they mean. Filtered is steps 3 and 4 together; unfiltered is step
     * 2; both are screen-off, which is the comparison that matters.
     */
    val summary: String
        get() {
            val filtered = steps.filter { it.number == 3 || it.number == 4 }.sumOf { it.trackerResults }
            val unfiltered = steps.filter { it.number == 2 }.sumOf { it.trackerResults }
            if (!trackerChosen) {
                val heard = steps.filter { it.number in 2..5 }.sumOf { it.results }
                return if (heard == 0) {
                    "With the screen off, this phone heard nothing at all."
                } else {
                    "No tracker was picked, but with the screen off this phone heard " +
                        "$heard results from other devices."
                }
            }
            return "With the screen off, this phone heard your tracker $filtered " +
                "${times(filtered)} with a filter and $unfiltered ${times(unfiltered)} without."
        }

    private fun times(n: Int) = if (n == 1) "time" else "times"
    /**
     * The sentence the results page needs when the tracker advertises nothing
     * a filter can match, so steps 3 and 4 are not read as "filtering loses
     * the tracker".
     */
    val filterCaveat: String?
        get() = when {
            !trackerChosen ->
                "No tracker was picked in step 1, so no step could count results from one. " +
                    "Steps 3 and 4 filtered for the common trackers only."
            !trackerIsFilterable ->
                "Your tracker advertised no service ID and no company ID, so it cannot be " +
                    "filtered for at all. Steps 3 and 4 could never hear it, whatever the " +
                    "screen was doing - read them as a test of the filters, not of your tracker."
            else -> null
        }
}

/**
 * Keeps the last run across a restart.
 *
 * Counts, model and version only - the same things already on the screen.
 * Nothing device-identifying is written: no addresses, no names, no network
 * names, no position. The salt and the hashes it made are not saved either, so
 * a stored run cannot be matched up with a later one.
 */
object ResultsStore {

    private const val PREFS = "screen_test_results"
    private const val KEY_LAST = "last_run"

    fun save(context: Context, run: RunResults) {
        val steps = JSONArray()
        run.steps.forEach { step ->
            steps.put(
                JSONObject()
                    .put("number", step.number)
                    .put("title", step.title)
                    .put("outcome", step.outcome.name)
                    .put("results", step.results)
                    .put("trackerResults", step.trackerResults)
                    .put("distinctDevices", step.distinctDevices)
                    .put("gap", step.longestSilentGapSeconds)
                    .put("sameType", step.sameTypeResults)
                    .put("note", step.note ?: JSONObject.NULL),
            )
        }
        val json = JSONObject()
            .put("finishedAtMs", run.finishedAtMs)
            .put("androidRelease", run.androidRelease)
            .put("sdkInt", run.sdkInt)
            .put("phoneModel", run.phoneModel)
            .put("batterySaverOn", run.batterySaverOn)
            .put("batteryUsedPercent", run.batteryUsedPercent)
            .put("trackerChosen", run.trackerChosen)
            .put("trackerIsFilterable", run.trackerIsFilterable)
            .put("trackerSightings", run.trackerSightings)
            .put("trackerTypeLabel", run.trackerTypeLabel)
            .put("trackerRssi", run.trackerRssi)
            .put("trackerTooWeak", run.trackerTooWeak)
            .put("steps", steps)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LAST, json.toString()).apply()
    }

    fun load(context: Context): RunResults? = runCatching {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LAST, null) ?: return null
        parse(raw)
    }.getOrNull()

    /** Split out so the shape can be tested without a device. */
    fun parse(raw: String): RunResults {
        val json = JSONObject(raw)
        val array = json.optJSONArray("steps") ?: JSONArray()
        val steps = (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            StepResult(
                number = o.getInt("number"),
                title = o.getString("title"),
                outcome = runCatching { StepOutcome.valueOf(o.getString("outcome")) }
                    .getOrDefault(StepOutcome.NOT_RUN),
                results = o.getInt("results"),
                trackerResults = o.getInt("trackerResults"),
                distinctDevices = o.getInt("distinctDevices"),
                longestSilentGapSeconds = o.getLong("gap"),
                sameTypeResults = o.optInt("sameType", 0),
                note = if (o.isNull("note")) null else o.getString("note"),
            )
        }
        return RunResults(
            finishedAtMs = json.getLong("finishedAtMs"),
            androidRelease = json.optString("androidRelease", "?"),
            sdkInt = json.optInt("sdkInt", 0),
            phoneModel = json.optString("phoneModel", "?"),
            batterySaverOn = json.optBoolean("batterySaverOn", false),
            batteryUsedPercent = json.optInt("batteryUsedPercent", 0),
            trackerChosen = json.optBoolean("trackerChosen", false),
            trackerIsFilterable = json.optBoolean("trackerIsFilterable", false),
            trackerSightings = json.optInt("trackerSightings", 0),
            trackerTypeLabel = json.optString("trackerTypeLabel", TrackerType.UNKNOWN.label),
            trackerRssi = json.optInt("trackerRssi", 0),
            trackerTooWeak = json.optBoolean("trackerTooWeak", false),
            steps = steps,
        )
    }
}
