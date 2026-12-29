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

    /** What goes after the camera count in the alert banner. */
    fun ageSuffix(ageDays: Long?, usingBuiltIn: Boolean, date: String?): String = when {
        usingBuiltIn && date != null -> " \u00b7 built in, $date"
        ageDays == null -> ""
        ageDays <= 0L -> " \u00b7 updated today"
        ageDays == 1L -> " \u00b7 1 day old"
        else -> " \u00b7 $ageDays days old"
    }

    /** The Settings line: the real date, always, and where it came from. */
    fun settingsLine(ageDays: Long?, usingBuiltIn: Boolean, date: String?): String = when {
        date == null && ageDays == null -> "Camera list: none yet"
        usingBuiltIn && date != null -> "Camera list: $date (built in)"
        date != null -> "Camera list: $date" + when {
            ageDays == null -> ""
            ageDays <= 0L -> " (updated today)"
            ageDays == 1L -> " (1 day old)"
            else -> " ($ageDays days old)"
        }
        ageDays == null -> "Camera list: none yet"
        ageDays <= 0L -> "Camera list: updated today"
        ageDays == 1L -> "Camera list: 1 day old"
        else -> "Camera list: $ageDays days old"
    }

    /** Said when a downloaded list was damaged and the built-in copy took over. */
    fun fellBackLine(date: String?): String =
        "The downloaded camera list was damaged, so the built-in list" +
            (if (date != null) " from $date" else "") + " is in use. It will try again later."
}
