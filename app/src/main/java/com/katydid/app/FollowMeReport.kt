package com.katydid.app

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Turns the decrypted log into a document the user can hand to somebody else.
 *
 * ## What this is for
 *
 * Everything else in "Following me" is for the user's own eyes: short rows, a
 * count, a hedge. This file is the opposite — it is read by a police officer, a
 * lawyer or a support worker who has never heard of Katydid, will not be in the
 * room when it is opened, and cannot ask what "3 windows" meant. So the report
 * explains itself from the first line, states what it does and does not prove,
 * and puts the raw timestamps in so the reader can check them against anything
 * else they have.
 *
 * ## Why a PDF rather than a text file
 *
 * It had to be whichever of the two was legible without effort on the far end,
 * and a PDF wins on the thing that actually matters here: it arrives looking
 * the same everywhere. A `.txt` attachment opens in whatever the recipient's
 * mail client decides, loses its column alignment in a proportional font, and
 * is trivially editable in a way that invites the question "was this edited?".
 * The PDF is drawn with [PdfDocument], which is in the Android framework, so
 * choosing it added no dependency and no permission.
 *
 * It is not a signed or notarised document and this file does not pretend
 * otherwise — see the "what this does not prove" section, which says so in the
 * report itself rather than leaving the reader to assume.
 *
 * ## What it reads, and what it leaves behind
 *
 * The records come from memory — [FollowMeEngine] holds the decrypted set from
 * the last read, so generating a report re-reads nothing and decrypts nothing
 * again. The only thing written is the PDF itself, into app-private **cache**
 * under `evidence/`, because `ACTION_SEND` needs a file a `content://` URI can
 * point at. That directory is emptied before each new report and again on the
 * next unlock, the URI grant is read-only and one-shot, and no other app can
 * reach the file without it.
 *
 * Everything in the report is already inside the encrypted log. Nothing new is
 * derived about the user and nothing is sent anywhere by this app: the share
 * sheet hands the file to whichever app the user picks, and Katydid never
 * learns which one that was.
 */
object FollowMeReport {

    /** Where the one temporary share file lives, under app-private cache. */
    private const val CACHE_DIR = "evidence"

    /** Must match the authority declared for the provider in the manifest. */
    private const val AUTHORITY_SUFFIX = ".evidence"

    /**
     * One flagged tracker, with every occasion behind it.
     *
     * The Kotlin field keeps the storage layer's name ([FollowMeLog.Record.Sighting])
     * because that is what the records are called on disk. Everything the
     * report *prints* says "occasion", which is the term the document defines.
     *
     * Built by the caller from the same records the watch list is summarised
     * from, so the document and the screen can never disagree.
     */
    data class Subject(
        val tracker: WatchedTracker,
        val sightings: List<FollowMeLog.Record.Sighting>,
    )

    /**
     * Builds the PDF and returns a share intent for it, or null if the file
     * could not be written.
     *
     * Call off the main thread: this draws a document and writes to disk.
     */
    fun buildShareIntent(
        context: Context,
        subjects: List<Subject>,
        otherTrackersSeen: Int,
        consentAtMs: Long?,
        nowMs: Long,
    ): Intent? {
        val file = writePdf(context, subjects, otherTrackersSeen, consentAtMs, nowMs) ?: return null
        val uri = runCatching {
            FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
        }.getOrNull() ?: return null

        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Tracker record from the Katydid app")
            putExtra(Intent.EXTRA_TEXT, SHARE_BODY)
            // Read-only, and only for the app the user picks in the sheet.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Send this record somewhere safe")
    }

    /**
     * Starts the chooser from the hosting Activity when there is one.
     *
     * An `ACTION_SEND` chooser launched on the application context needs
     * `FLAG_ACTIVITY_NEW_TASK` and then lands in its own task, which leaves the
     * user outside Katydid when they come back. Unwrapping to the Activity
     * keeps the share inside this task, so dismissing the sheet returns to the
     * unlocked section they were already on.
     */
    fun launch(context: Context, chooser: Intent): Boolean = runCatching {
        val activity = context.findActivity()
        if (activity != null) {
            activity.startActivity(chooser)
        } else {
            context.startActivity(chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        true
    }.getOrDefault(false)

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

    /**
     * Empties the share directory.
     *
     * Called before writing a new report and again on each unlock, rather than
     * straight after the share: the receiving app reads the file *after* the
     * chooser returns, so deleting it on the way out would hand Messages or
     * Gmail an attachment that has already gone.
     */
    fun clearCache(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, CACHE_DIR)
            dir.listFiles()?.forEach { it.delete() }
        }
    }

    private fun writePdf(
        context: Context,
        subjects: List<Subject>,
        otherTrackersSeen: Int,
        consentAtMs: Long?,
        nowMs: Long,
    ): File? = runCatching {
        clearCache(context)
        val dir = File(context.cacheDir, CACHE_DIR)
        if (!dir.exists() && !dir.mkdirs()) return null

        val file = File(dir, fileNameFor(nowMs))
        val lines = layout(subjects, otherTrackersSeen, consentAtMs, nowMs)
        val document = PdfDocument()
        try {
            renderPages(document, lines)
            file.outputStream().buffered().use { document.writeTo(it) }
        } finally {
            document.close()
        }
        file
    }.getOrNull()

    private fun fileNameFor(nowMs: Long): String =
        "Katydid-tracker-record-" +
            SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).format(Date(nowMs)) +
            ".pdf"

    // ---------------------------------------------------------------- layout

    /** How a line is drawn. Sizes are PDF points, which are 1/72 inch. */
    private enum class Style(val size: Float, val bold: Boolean, val mono: Boolean) {
        TITLE(15f, true, false),
        SUBTITLE(9.5f, false, false),
        HEADING(11f, true, false),
        BODY(9.5f, false, false),
        BULLET(9.5f, false, false),
        DATA(9f, false, true),
        FOOTNOTE(8f, false, false),
        ;

        fun paint(): Paint = Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.BLACK
            textSize = size
            typeface = Typeface.create(
                if (mono) Typeface.MONOSPACE else Typeface.SERIF,
                if (bold) Typeface.BOLD else Typeface.NORMAL,
            )
        }
    }

    private data class Line(
        val text: String,
        val style: Style,
        val spaceBefore: Float = 0f,
        /** Left inset, for bullets and the occasion table. */
        val indent: Float = 0f,
        /** True for a heading that must not be stranded at a page foot. */
        val keepWithNext: Boolean = false,
    )

    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN_X = 54f
    private const val MARGIN_TOP = 56f
    private const val MARGIN_BOTTOM = 62f

    private val CONTENT_W = PAGE_W - (MARGIN_X * 2)

    /**
     * Builds every line of the document, wrapped to the page width.
     *
     * Laying the whole thing out before drawing a single page is what makes
     * "Page 2 of 4" possible: [PdfDocument] finishes pages in order and cannot
     * be sent back to stamp a total it did not know yet.
     */
    private fun layout(
        subjects: List<Subject>,
        otherTrackersSeen: Int,
        consentAtMs: Long?,
        nowMs: Long,
    ): List<Line> {
        val out = mutableListOf<Line>()

        fun para(text: String, style: Style = Style.BODY, space: Float = 9f) {
            out += wrap(text, style, space, 0f)
        }

        fun bullet(text: String) {
            out += wrap("\u2022  $text", Style.BULLET, 5f, 10f)
        }

        fun heading(text: String, space: Float = 18f) {
            out += Line(text, Style.HEADING, space, keepWithNext = true)
        }

        out += Line("Record of a tracker following this phone", Style.TITLE, 0f)
        out += Line("Created by the Katydid app", Style.SUBTITLE, 6f)

        heading("What this document is", space = 20f)
        para(
            "This is a record created by the Katydid app, running on a mobile " +
                "phone, showing a tracker that repeatedly appeared near this phone " +
                "over time.",
        )
        para(
            "A tracker here means a small item-finding tag \u2014 an Apple AirTag or " +
                "other Find My tag, a Tile, a Samsung SmartTag, or a Chipolo. These " +
                "are sold to help people find lost keys, bags and cars. They can " +
                "also be hidden in someone's belongings or vehicle to follow where " +
                "that person goes.",
        )
        para(
            "Each of these tags constantly broadcasts a short radio signal that any " +
                "nearby phone can hear. Katydid listens for those signals and writes " +
                "down when it hears the same tag near this phone again. It does not " +
                "connect to the tag, and the tag is not told it was heard.",
        )
        para(
            "The phone's owner chose to keep this record, and chose to send this " +
                "copy. The record is stored encrypted on the phone and is not " +
                "uploaded anywhere by the app.",
        )

        heading("Summary")
        out += stampLines("Report created:", nowMs, SUMMARY_PAD, 9f)
        out += Line(
            "Trackers listed in this report: " + subjects.size,
            Style.DATA,
            3f,
        )
        if (otherTrackersSeen > 0) {
            out += Line(
                "Other trackers heard but not listed: " + otherTrackersSeen +
                    " (below the repeat threshold)",
                Style.DATA,
                3f,
            )
        }
        if (consentAtMs != null && consentAtMs > 0L) {
            out += stampLines("Recording was switched on:", consentAtMs, SUMMARY_PAD, 3f)
        }
        out += wrap(
            "Every time in this report is given twice: the phone's own clock with " +
                "its offset from UTC, and the same instant in UTC beneath it. UTC is " +
                "the anchor — if the phone's time zone was set incorrectly, the local " +
                "line will be wrong but the UTC line is still right, so read UTC when " +
                "the two need reconciling against anything else. The record only keeps " +
                "the last 24 hours of occasions; anything older has already been " +
                "deleted automatically.",
            Style.FOOTNOTE,
            8f,
            0f,
        )

        heading("How to read the entries")
        bullet(
            "Occasions is the number of separate times the tag was heard, not the " +
                "number of radio signals. A tag broadcasts several times a second, " +
                "so Katydid counts at most one occasion per " +
                "${minutes(Tuning.FOLLOW_WINDOW_MS)}-minute period. \"4 occasions\" " +
                "means four separate periods, which is a fact about the day rather " +
                "than about radio.",
        )
        bullet(
            "Identifier is the last part of the tag's broadcast address, which is " +
                "how Katydid tells one tag from another. The full address is held " +
                "in the record on the phone but is deliberately not printed here.",
        )
        bullet(
            "Location is where THIS PHONE was when the tag was heard \u2014 not where " +
                "the tag was. The two are within Bluetooth range of each other, " +
                (if (Units.metric) "normally a few metres up to roughly 100 metres outdoors." else "normally a few feet up to roughly 300 feet outdoors."),
        )
        bullet(
            "A blank location means the phone had no position fix at that moment. " +
                "The occasion still happened; only the place is unknown.",
        )
        bullet(
            "Every time appears as both local and UTC. The phone's clock is only as " +
                "correct as whoever set it; UTC is computed from the same instant and " +
                "does not depend on the time zone being right, so it is the column to " +
                "check a timeline against.",
        )
        bullet(
            "A tag is listed in this report once it has been heard on " +
                "${Tuning.FOLLOW_MIN_WINDOWS} or more separate occasions spanning at " +
                "least ${minutes(Tuning.FOLLOW_MIN_SPAN_MS)} minutes.",
        )

        heading("What this record does and does not show")
        para(
            "It shows that a tag broadcasting a particular identifier was within " +
                "radio range of this phone at the times listed, and where the phone " +
                "was at those times.",
        )
        para("It does not show, and must not be read as showing:")
        bullet("Who owns the tag, or who placed it. The broadcast carries no owner.")
        bullet(
            "That the tag was deliberately following this phone. A tag can recur " +
                "innocently \u2014 a neighbour on the same commute, a tag in someone " +
                "else's bag on the same bus, a tag in a shared or hire vehicle.",
        )
        bullet(
            "Everything that was near the phone. Katydid only listens while the app " +
                "is open on screen. Gaps in the times below are periods when the app " +
                "was closed, not periods when nothing was there.",
        )
        para(
            "This document is an export from an app on a phone. It is not signed, " +
                "notarised or independently witnessed, and the app's author has no " +
                "copy of it. Treated as evidence it is a starting point for enquiry " +
                "\u2014 the underlying encrypted record is still on the phone and can " +
                "be examined there.",
            Style.FOOTNOTE,
        )

        if (subjects.isEmpty()) {
            heading("Trackers")
            para("No tracker in this record has met the repeat threshold.")
        }

        subjects.forEachIndexed { index, subject ->
            val tracker = subject.tracker
            heading("Tracker ${index + 1} of ${subjects.size}: ${tracker.type.label}", space = 22f)

            out += Line("Type:                 " + tracker.type.label, Style.DATA, 9f)
            out += Line("Identifier:           " + tracker.shortId, Style.DATA, 3f)
            // "Occasions" and nothing else. This used to print the same number
            // twice under two names - "Separate occasions" and "Recorded
            // sightings" - which invited the reader to hunt for a distinction
            // that does not exist, in a document whose whole job is to be
            // unambiguous to someone seeing it for the first time.
            out += Line("Occasions:            " + tracker.windows, Style.DATA, 3f)
            out += stampLines("First heard:", tracker.firstSeenMs, TRACKER_PAD, 3f)
            out += stampLines("Last heard:", tracker.lastSeenMs, TRACKER_PAD, 3f)
            out += Line("Period covered:       " + spanText(tracker.spanMs), Style.DATA, 3f)

            out += Line(
                "Every occasion this tracker was heard",
                Style.HEADING,
                14f,
                keepWithNext = true,
            )
            out += Line(
                "  #   " + "Local time".padEnd(COLUMN, ' ') + "UTC".padEnd(COLUMN, ' ') +
                    "Where this phone was",
                Style.DATA,
                7f,
                keepWithNext = true,
            )
            subject.sightings.sortedBy { it.atMs }.forEachIndexed { i, sighting ->
                out += Line(
                    rowText(i + 1, sighting),
                    Style.DATA,
                    2f,
                )
            }
        }

        heading("How Katydid decided to list these")
        para(
            "Katydid only compares tags whose broadcast identifier holds still long " +
                "enough to be compared at all. Most Bluetooth devices change their " +
                "address every few minutes, which makes one device look like many " +
                "and defeats this kind of check entirely. The tag families listed in " +
                "this report are the ones that hold an identifier long enough for " +
                "\"this is the same tag again\" to be a meaningful statement.",
        )
        para(
            "The consequence is that this record under-reports rather than " +
                "over-reports. A tag that changed its identifier part-way through " +
                "appears as two tags, each below the threshold, and so may not be " +
                "listed at all. The absence of a tag from this report is not " +
                "evidence that nothing was there.",
            Style.FOOTNOTE,
        )

        return out
    }

    private fun rowText(number: Int, sighting: FollowMeLog.Record.Sighting): String =
        buildString {
            append(number.toString().padStart(3, ' '))
            append("   ")
            append(localShort(sighting.atMs).padEnd(COLUMN, ' '))
            append(utcShort(sighting.atMs).padEnd(COLUMN, ' '))
            append(position(sighting.latitude, sighting.longitude))
        }

    private fun position(lat: Double?, lon: Double?): String =
        if (lat == null || lon == null) {
            "no position fix"
        } else {
            String.format(Locale.US, "%.6f, %.6f", lat, lon)
        }

    /**
     * Breaks one paragraph into drawable lines at the content width.
     *
     * Word-by-word against [Paint.measureText] rather than `StaticLayout`,
     * because the text is being measured for a PDF canvas at point sizes, and a
     * `StaticLayout` would drag in density conversion for no gain on a
     * left-aligned block of prose.
     */
    private fun wrap(text: String, style: Style, spaceBefore: Float, indent: Float): List<Line> {
        val paint = style.paint()
        val width = CONTENT_W - indent
        val words = text.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()

        val lines = mutableListOf<Line>()
        var current = StringBuilder()
        // A wrapped bullet's later lines sit under its text, not under its dot.
        val hangingIndent = if (indent > 0f) indent else 0f

        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= width || current.isEmpty()) {
                current = StringBuilder(candidate)
            } else {
                lines += Line(
                    current.toString(),
                    style,
                    if (lines.isEmpty()) spaceBefore else 0f,
                    if (lines.isEmpty()) 0f else hangingIndent,
                )
                current = StringBuilder(word)
            }
        }
        if (current.isNotEmpty()) {
            lines += Line(
                current.toString(),
                style,
                if (lines.isEmpty()) spaceBefore else 0f,
                if (lines.isEmpty()) 0f else hangingIndent,
            )
        }
        return lines
    }

    // --------------------------------------------------------------- drawing

    private fun renderPages(document: PdfDocument, lines: List<Line>) {
        val pages = paginate(lines)
        val footerPaint = Style.FOOTNOTE.paint().apply {
            color = android.graphics.Color.rgb(90, 90, 90)
        }

        pages.forEachIndexed { index, pageLines ->
            val info = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, index + 1).create()
            val page = document.startPage(info)
            val canvas = page.canvas
            var y = MARGIN_TOP

            for (line in pageLines) {
                val paint = line.style.paint()
                y += line.spaceBefore + lineHeight(line.style)
                canvas.drawText(line.text, MARGIN_X + line.indent, y, paint)
            }

            canvas.drawText(
                "Katydid tracker record  \u2014  page ${index + 1} of ${pages.size}",
                MARGIN_X,
                PAGE_H - 34f,
                footerPaint,
            )
            document.finishPage(page)
        }
    }

    /** Line box height: the glyph size plus a little leading. */
    private fun lineHeight(style: Style): Float = style.size * 1.42f

    private fun paginate(lines: List<Line>): List<List<Line>> {
        val limit = PAGE_H - MARGIN_BOTTOM
        val pages = mutableListOf<List<Line>>()
        var current = mutableListOf<Line>()
        var y = MARGIN_TOP

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val advance = line.spaceBefore + lineHeight(line.style)

            // A heading alone at the foot of a page reads as a section with
            // nothing in it, so it travels with the line after it.
            val stranded = line.keepWithNext &&
                i + 1 < lines.size &&
                y + advance + lines[i + 1].spaceBefore +
                lineHeight(lines[i + 1].style) > limit

            if ((y + advance > limit || stranded) && current.isNotEmpty()) {
                pages += current
                current = mutableListOf()
                y = MARGIN_TOP
                // Drop a run-on paragraph's leading gap at the top of a page.
                val reset = line.copy(spaceBefore = 0f)
                current += reset
                y += lineHeight(reset.style)
                i++
                continue
            }

            current += line
            y += advance
            i++
        }
        if (current.isNotEmpty()) pages += current
        return pages
    }

    // ------------------------------------------------------------ formatting

    /** Label column widths, so the two-line stamps align under their labels. */
    private const val SUMMARY_PAD = 28
    private const val TRACKER_PAD = 22

    /** Width of the local and UTC columns in the occasion table. */
    private const val COLUMN = 25

    private val UTC: TimeZone = TimeZone.getTimeZone("UTC")

    /**
     * The phone's offset from UTC at a given instant, written once, explicitly.
     *
     * Hand-formatted rather than left to a pattern letter, because the obvious
     * ones are each wrong in a way that matters here. `z` prints a zone
     * *abbreviation* - "EST", "SST" - which tells a reader in another country
     * nothing about the offset. `XXX` collapses a zero offset to the bare
     * letter "Z", which would render as "UTCZ" on a phone set to UTC. This
     * always prints a sign and four digits.
     *
     * The report previously printed `z (ZZZZZ)`, which rendered the offset
     * twice - "GMT-11:00 (-11:00)" - and still left the reader to work out
     * what the real instant was.
     */
    private fun offsetLabel(atMs: Long): String {
        val minutes = TimeZone.getDefault().getOffset(atMs) / 60_000
        val sign = if (minutes < 0) "-" else "+"
        val size = abs(minutes)
        return String.format(Locale.US, "UTC%s%02d:%02d", sign, size / 60, size % 60)
    }

    /**
     * One labelled time, as two lines: local with its offset, then UTC.
     *
     * Two lines rather than one because the pair runs to about 75 characters
     * and the monospace data style fits roughly 90 across the page - a single
     * line would fit today and silently overflow the moment a label grew.
     */
    private fun stampLines(label: String, atMs: Long, pad: Int, space: Float): List<Line> =
        listOf(
            Line(label.padEnd(pad, ' ') + localLong(atMs), Style.DATA, space),
            Line(" ".repeat(pad) + "= " + utcLong(atMs), Style.DATA, 1f),
        )

    private fun localLong(atMs: Long): String =
        SimpleDateFormat("EEEE d MMMM yyyy, HH:mm:ss", Locale.US).format(Date(atMs)) +
            " (" + offsetLabel(atMs) + ")"

    private fun utcLong(atMs: Long): String = utcShort(atMs) + " UTC"

    private fun localShort(atMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(atMs))

    private fun utcShort(atMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            .apply { timeZone = UTC }
            .format(Date(atMs))

    private fun minutes(millis: Long): Long = TimeUnit.MILLISECONDS.toMinutes(millis)

    private fun spanText(millis: Long): String {
        val mins = TimeUnit.MILLISECONDS.toMinutes(millis)
        if (mins < 60) return "$mins minutes"
        val hours = mins / 60
        val rest = mins % 60
        val head = if (hours == 1L) "1 hour" else "$hours hours"
        return if (rest == 0L) head else "$head $rest minutes"
    }

    /**
     * The covering note that rides along in the message or email body.
     *
     * Short on purpose: the document explains itself, and a long body is the
     * part that gets trimmed by whichever app the user picked.
     */
    private val SHARE_BODY = """
        Attached is a record from the Katydid app on my phone. It lists a tracker tag that was repeatedly heard near me, with the times and where I was.

        The document explains what it is and what it does and does not prove, starting on the first page.
    """.trimIndent()
}
