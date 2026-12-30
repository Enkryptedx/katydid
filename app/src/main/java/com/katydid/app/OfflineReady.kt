package com.katydid.app

/**
 * Is this phone ready to work with no internet?
 *
 * Four plain answers, and one button beside anything that is missing. Every
 * answer is read from the thing itself - the camera list that is actually
 * loaded, the state map files on disk, the location permission the system
 * reports, the Following record that exists or does not - and never from a
 * flag the app set earlier and might be wrong about.
 *
 * Pure, so each answer is tested without a phone.
 */
object OfflineReady {

    const val TITLE = "Offline ready"
    const val SUBTITLE = "What Katydid can do with no internet at all."

    /** The one action that fixes a missing piece. */
    enum class Fix {
        UPDATE_CAMERAS,
        GET_STATE_MAP,
        ALLOW_LOCATION,
        OPEN_LOCATION_SETTINGS,
        SET_UP_FOLLOWING,
    }

    data class Row(
        val title: String,
        val status: String,
        /** True when nothing needs doing. */
        val ready: Boolean,
        /** Null when there is nothing to fix, or nothing the app can do about it. */
        val fix: Fix? = null,
        val fixLabel: String? = null,
    )

    /**
     * What the screen read a moment ago, all of it from real files and the
     * real system state.
     */
    data class Facts(
        /** How many cameras are loaded right now; null when none are. */
        val cameraCount: Int?,
        /** The real date of the list in use, "2026-12-28". */
        val cameraDate: String?,
        /** True when that list is the copy built into the APK. */
        val cameraBuiltIn: Boolean,
        /** The state the phone worked out it is in, or null when it has no fix yet. */
        val stateCode: String?,
        val stateName: String?,
        /** True when that state's map file is on this phone. */
        val stateInstalled: Boolean,
        /** True when the state is one Katydid publishes a map for. */
        val statePublished: Boolean,
        val locationGranted: Boolean,
        val locationProviderEnabled: Boolean,
        /** True when a Following record exists as a file. */
        val followingSetUp: Boolean,
        /**
         * True when Following is actually switched ON.
         *
         * A record on disk only says it was set up once. Saying it "watches
         * for tags" while the switch is off is a claim about a thing that is
         * not running.
         */
        val followingOn: Boolean,
    )

    fun rows(facts: Facts): List<Row> = listOf(
        cameras(facts),
        stateMap(facts),
        alerts(facts),
        following(facts),
    )

    /** True when every row is ready. */
    fun allReady(facts: Facts): Boolean = rows(facts).all { it.ready }

    private fun cameras(f: Facts): Row {
        val count = f.cameraCount
        return if (count == null || count <= 0) {
            Row(
                title = "Camera list",
                status = "Not loaded yet",
                ready = false,
                fix = Fix.UPDATE_CAMERAS,
                fixLabel = "Load the list",
            )
        } else {
            val where = if (f.cameraBuiltIn) " (built in)" else ""
            val date = f.cameraDate?.let { ", $it" } ?: ""
            Row(
                title = "Camera list",
                status = "${"%,d".format(count)} cameras on this phone$date$where",
                ready = true,
            )
        }
    }

    private fun stateMap(f: Facts): Row = when {
        f.stateCode == null -> Row(
            title = "Street map for where you are",
            status = "Waiting for a location",
            ready = false,
        )
        f.stateInstalled -> Row(
            title = "Street map for where you are",
            status = "${f.stateName ?: f.stateCode} is on this phone",
            ready = true,
        )
        !f.statePublished -> Row(
            title = "Street map for where you are",
            status = "${f.stateName ?: f.stateCode} is not published yet",
            ready = false,
        )
        else -> Row(
            title = "Street map for where you are",
            status = "${f.stateName ?: f.stateCode} is not downloaded",
            ready = false,
            fix = Fix.GET_STATE_MAP,
            fixLabel = "Get the ${f.stateName ?: f.stateCode} map",
        )
    }

    private fun alerts(f: Facts): Row = when {
        !f.locationGranted -> Row(
            title = "Camera alerts",
            status = "Katydid needs permission to use your location",
            ready = false,
            fix = Fix.ALLOW_LOCATION,
            fixLabel = "Allow location",
        )
        !f.locationProviderEnabled -> Row(
            title = "Camera alerts",
            status = "Location is switched off on this phone",
            ready = false,
            fix = Fix.OPEN_LOCATION_SETTINGS,
            fixLabel = "Open location settings",
        )
        f.cameraCount == null || f.cameraCount <= 0 -> Row(
            title = "Camera alerts",
            status = "Waiting for the camera list",
            ready = false,
            fix = Fix.UPDATE_CAMERAS,
            fixLabel = "Load the list",
        )
        else -> Row(
            title = "Camera alerts",
            status = "On, and they work with no internet",
            ready = true,
        )
    }

    private fun following(f: Facts): Row = if (f.followingSetUp && f.followingOn) {
        Row(
            title = "Following",
            status = "Switched on, and it watches for tags with no internet",
            ready = true,
        )
    } else if (f.followingSetUp) {
        Row(
            title = "Following",
            status = "Set up, but switched off",
            ready = false,
            fix = Fix.SET_UP_FOLLOWING,
            fixLabel = "Open Following",
        )
    } else {
        Row(
            title = "Following",
            status = "Not set up",
            ready = false,
            fix = Fix.SET_UP_FOLLOWING,
            fixLabel = "Set up Following",
        )
    }
}
