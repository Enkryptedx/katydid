package com.katydid.app

/**
 * How the camera list's age is said out loud.
 *
 * The built-in copy is never "updated today", however fresh the build is:
 * it is as old as the data it was cut from, and its real date is shown
 * instead. A downloaded list keeps the relative wording, which is what a
 * person wants for something that refreshes.
 */
object DatasetWording {

    /** Which copy of the camera list to read. */
    enum class Use { BUILT_IN, DOWNLOAD }

    /**
     * Whichever is newer. A download only wins if its own timestamp beats
     * the date the built-in data was harvested, so a stale download on an
     * old phone does not hide a fresher built-in list after an update.
     */
    fun pick(builtInEpochMs: Long?, downloadEpochMs: Long?): Use = when {
        downloadEpochMs == null -> Use.BUILT_IN
        builtInEpochMs == null -> Use.DOWNLOAD
        downloadEpochMs > builtInEpochMs -> Use.DOWNLOAD
        else -> Use.BUILT_IN
    }

    /**
     * "2026-12-29" said as "Dec 29", for when a file arrived rather than when
     * the data was gathered.
     */
    fun shortDate(iso: String?): String? {
        val parts = iso?.split("-") ?: return null
        if (parts.size != 3) return null
        val month = MONTHS.getOrNull(parts[1].toIntOrNull()?.minus(1) ?: -1) ?: return null
        val day = parts[2].toIntOrNull() ?: return null
        return month + " " + day
    }

    private val MONTHS = listOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
    )

    /** When the list was last fetched, said as its own fact. */
    fun checkedSuffix(ageDays: Long?): String = when {
        ageDays == null -> ""
        ageDays <= 0L -> " \u00b7 checked today"
        ageDays == 1L -> " \u00b7 checked yesterday"
        else -> " \u00b7 checked " + ageDays + " days ago"
    }

    /** What goes after the camera count in the alert banner. */
    fun ageSuffix(
        ageDays: Long?,
        usingBuiltIn: Boolean,
        date: String?,
        downloadedOn: String? = null,
    ): String = when {
        usingBuiltIn && date != null -> " \u00b7 built in, $date"
        // A dated list says what the data is, and when it was last fetched.
        date != null -> " \u00b7 " + date + checkedSuffix(ageDays)
        // An undated download knows only the day it arrived, and says so
        // rather than passing that off as the date of the data.
        downloadedOn != null -> " \u00b7 downloaded " + shortDate(downloadedOn)
        ageDays == null -> ""
        ageDays <= 0L -> " \u00b7 updated today"
        ageDays == 1L -> " \u00b7 1 day old"
        else -> " \u00b7 $ageDays days old"
    }

    /**
     * The Settings line: what the data is, and when it was last fetched, kept
     * as two separate facts.
     */
    fun settingsLine(
        ageDays: Long?,
        usingBuiltIn: Boolean,
        date: String?,
        downloadedOn: String? = null,
    ): String = when {
        usingBuiltIn && date != null -> "Camera list: $date (built in)"
        date != null -> "Camera list: " + date + checkedSuffix(ageDays)
        // No date in the file at all: say when it arrived and claim nothing
        // about when the data was gathered.
        downloadedOn != null -> "Camera list: downloaded " + shortDate(downloadedOn)
        else -> "Camera list: none yet"
    }

    /** Said when a downloaded list was damaged and the built-in copy took over. */
    fun fellBackLine(date: String?): String =
        "The downloaded camera list was damaged, so the built-in list" +
            (if (date != null) " from $date" else "") + " is in use. It will try again later."
}
