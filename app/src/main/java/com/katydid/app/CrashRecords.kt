package com.katydid.app

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * What Katydid keeps about its own unexpected closes, and the rules for
 * keeping it.
 *
 * ## Where
 *
 * `noBackupFilesDir/crash/`, so a crash record never rides into a cloud
 * backup. Nothing here is sent anywhere: the only way a record leaves the
 * phone is the user tapping Copy and pasting it somewhere themselves.
 *
 * ## What is NEVER written
 *
 * No location, no device addresses, no network names, no tracker data. A
 * stack trace is class names and line numbers, which is fine; the exception
 * MESSAGE is free text that a library may have filled with anything, so it
 * goes through [Scrub] first. Frames (`at …(File.kt:12)`) are kept whole
 * because they are code, not data.
 *
 * ## Why two sources
 *
 * Our own handler catches Java exceptions. It cannot catch a kill: Android
 * removing the process for memory, an ANR, a native crash. For those the
 * platform keeps [ApplicationExitInfo] (API 30+), read on the next start by
 * [ExitReasons]. The notice draws on both and says which it was.
 */
class CrashRecords(private val dir: File) {

    constructor(context: Context) : this(File(context.noBackupFilesDir, DIR_NAME))

    init {
        dir.mkdirs()
    }

    data class Record(val timestampMs: Long, val text: String, val file: File)

    /** Writes one record and trims to [KEEP]. Safe to call from a dying thread. */
    fun record(thread: Thread, throwable: Throwable, nowMs: Long = System.currentTimeMillis()): File? {
        return runCatching {
            val text = buildString {
                append("Katydid closed unexpectedly\n")
                append("time: ").append(iso(nowMs)).append('\n')
                append("thread: ").append(Scrub.text(thread.name)).append('\n')
                append("version: ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.VERSION_CODE).append(")\n")
                append("android: ").append(Build.VERSION.SDK_INT).append('\n')
                append('\n')
                append(Scrub.stackTrace(throwable))
            }
            val file = File(dir, "crash-$nowMs.txt")
            file.writeText(text)
            trim()
            file
        }.getOrNull()
    }

    /** Newest first. */
    fun list(): List<Record> = dir.listFiles { f -> f.isFile && f.name.startsWith("crash-") && f.name.endsWith(".txt") }
        ?.mapNotNull { f ->
            f.name.removePrefix("crash-").removeSuffix(".txt").toLongOrNull()?.let { ts -> Record(ts, f.readText(), f) }
        }
        ?.sortedByDescending { it.timestampMs }
        ?: emptyList()

    fun latest(): Record? = list().firstOrNull()

    /** The user has seen the notice for everything up to this time. */
    fun seenUpTo(): Long = File(dir, SEEN).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() ?: 0L

    fun markSeen(upToMs: Long) {
        runCatching { File(dir, SEEN).writeText(upToMs.toString()) }
    }

    /**
     * The scan loop's pulse: written every [HEARTBEAT_MS] while listening.
     * The notice uses it as the "not listening from" time when the platform
     * has no exit record and no exception was caught (API < 30 kills).
     */
    fun heartbeat(nowMs: Long = System.currentTimeMillis()) {
        runCatching { File(dir, ALIVE).writeText(nowMs.toString()) }
    }

    fun lastAlive(): Long? = File(dir, ALIVE).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()

    private fun trim() {
        val all = list()
        for (old in all.drop(KEEP)) old.file.delete()
    }

    companion object {
        const val DIR_NAME = "crash"
        const val KEEP = 10
        const val HEARTBEAT_MS = 30_000L
        private const val SEEN = "seen.txt"
        private const val ALIVE = "alive.txt"

        fun iso(ms: Long): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(ms))

        /**
         * Installs the uncaught-exception handler once per process. Writes the
         * record, then hands the throwable to whatever Android had installed,
         * so the system still shows its own dialog and records the exit.
         */
        fun install(context: Context) {
            val records = CrashRecords(context)
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            if (previous is Handler) return
            Thread.setDefaultUncaughtExceptionHandler(Handler(records, previous))
        }

        private class Handler(
            private val records: CrashRecords,
            private val previous: Thread.UncaughtExceptionHandler?,
        ) : Thread.UncaughtExceptionHandler {
            override fun uncaughtException(t: Thread, e: Throwable) {
                records.record(t, e)
                previous?.uncaughtException(t, e) ?: Runtime.getRuntime().exit(10)
            }
        }
    }
}

/**
 * Redacts anything in free text that could be the user's data.
 *
 * Applied to exception messages, thread names and the platform's exit
 * descriptions - never to stack frames, which are code. Conservative on
 * purpose: a false redaction costs a word of a message; a missed one is the
 * one thing this file promises not to do.
 */
object Scrub {
    private val MAC = Regex("""\b([0-9A-Fa-f]{2}[:\-]){5}[0-9A-Fa-f]{2}\b""")
    private val DEVICE_KEY = Regex("""\b(bt|wifi|classic)(:test)?:[^\s,;)\]]+""")
    private val COORD = Regex("""-?\d{1,3}\.\d{4,}""")
    private val QUOTED = Regex(""""[^"\n]*"|'[^'\n]*'""")
    private val NAMED = Regex("""\b(ssid|bssid|name|address|operator|uasId|serial)\s*[=:]\s*[^\s,;)\]]+""", RegexOption.IGNORE_CASE)
    private val IPV4 = Regex("""\b\d{1,3}(\.\d{1,3}){3}\b""")

    /**
     * A bare serial or session identifier: 12+ upper-case letters and digits
     * with at least one of each (a Remote ID UAS ID, a tracker's stable ID).
     * Class names are mixed case and hashes are hex-only, so neither matches.
     */
    private val ID_TOKEN = Regex("""\b(?=[A-Z0-9]*\d)(?=[A-Z0-9]*[A-Z])[A-Z0-9\-]{12,}\b""")

    fun text(s: String?): String {
        if (s == null) return ""
        var out = s
        out = MAC.replace(out, "[addr]")
        out = DEVICE_KEY.replace(out, "[device]")
        out = NAMED.replace(out) { m -> m.groupValues[1] + "=[redacted]" }
        out = QUOTED.replace(out, "[quoted]")
        out = COORD.replace(out, "[coord]")
        out = IPV4.replace(out, "[ip]")
        out = ID_TOKEN.replace(out, "[id]")
        return out
    }

    /**
     * A stack trace with every message line scrubbed and every frame kept.
     * Causes are walked the way `printStackTrace` prints them.
     */
    fun stackTrace(throwable: Throwable): String {
        val raw = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
        return raw.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trimStart()
            if (trimmed.startsWith("at ") || trimmed.startsWith("... ")) line else text(line)
        }
    }
}

/**
 * The platform's own account of why the process last died (API 30+).
 *
 * `ActivityManager.getHistoricalProcessExitReasons` needs no permission and
 * covers what our handler cannot: low-memory kills, ANRs, native crashes,
 * excessive resource use. The description is the platform's free text and is
 * scrubbed like any other message. The ANR trace, when Android kept one, is
 * read and kept to a bounded excerpt.
 */
object ExitReasons {

    data class ExitRecord(
        val reason: Int,
        val reasonLabel: String,
        val description: String,
        val timestampMs: Long,
        val pssKb: Long,
        val rssKb: Long,
        val importance: Int,
        val status: Int,
        val traceExcerpt: String?,
    ) {
        /**
         * True for an exit worth a card: a reason that means the user did
         * not close the app themselves, AND the app was in the foreground.
         * Android trimming Katydid from the background is routine and is
         * never reported as a crash - importance says which it was.
         */
        val unexpected: Boolean get() = isUnexpected(reason, importance)

        fun asText(): String = buildString {
            append("Android closed Katydid\n")
            append("time: ").append(CrashRecords.iso(timestampMs)).append('\n')
            append("reason: ").append(reasonLabel).append(" (").append(reason).append(')').append('\n')
            if (description.isNotEmpty()) append("description: ").append(description).append('\n')
            append("memory: pss ").append(pssKb / 1024).append(" MB, rss ").append(rssKb / 1024).append(" MB\n")
            append("importance: ").append(importance).append(", status: ").append(status).append('\n')
            traceExcerpt?.let { append('\n').append("trace:\n").append(it).append('\n') }
        }
    }

    /** Labels from the ApplicationExitInfo constants, readable to a person. */
    fun label(reason: Int): String = when (reason) {
        0 -> "unknown"
        1 -> "exit self"
        2 -> "signaled"
        3 -> "low memory"
        4 -> "crash (Java)"
        5 -> "crash (native)"
        6 -> "not responding (ANR)"
        7 -> "initialization failure"
        8 -> "permission change"
        9 -> "excessive resource usage"
        10 -> "user requested"
        11 -> "user stopped"
        12 -> "dependency died"
        13 -> "other"
        14 -> "freezer"
        15 -> "package state change"
        16 -> "package updated"
        else -> "reason $reason"
    }

    /**
     * Which exits are worth a notice. User-requested, user-stopped, package
     * update and permission change are the user's own doing or the system
     * housekeeping an update causes; everything else means Katydid stopped
     * listening without being asked to.
     */
    fun isUnexpected(reason: Int): Boolean = reason !in setOf(1, 8, 10, 11, 15, 16)

    /**
     * `RunningAppProcessInfo.IMPORTANCE_FOREGROUND` is 100 and
     * `IMPORTANCE_FOREGROUND_SERVICE` 125; anything numerically above those
     * was behind another app or cached. A kill at importance > 125 is Android
     * reclaiming a background process, which is normal and must not read as
     * "closed unexpectedly".
     */
    const val IMPORTANCE_FOREGROUND_MAX = 125

    fun wasForeground(importance: Int): Boolean = importance in 1..IMPORTANCE_FOREGROUND_MAX

    fun isUnexpected(reason: Int, importance: Int): Boolean = isUnexpected(reason) && wasForeground(importance)

    fun read(context: Context, max: Int = 10): List<ExitRecord> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return emptyList()
        val infos = runCatching { am.getHistoricalProcessExitReasons(null, 0, max) }.getOrNull() ?: return emptyList()
        return infos.map { info -> from(info) }
    }

    private fun from(info: ApplicationExitInfo): ExitRecord {
        val trace = if (info.reason == ApplicationExitInfo.REASON_ANR || info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
            runCatching {
                info.traceInputStream?.use { input ->
                    val bytes = input.readBytes()
                    val text = String(bytes, Charsets.UTF_8)
                    Scrub.text(text.take(TRACE_EXCERPT_CHARS))
                }
            }.getOrNull()
        } else {
            null
        }
        return ExitRecord(
            reason = info.reason,
            reasonLabel = label(info.reason),
            description = Scrub.text(info.description),
            timestampMs = info.timestamp,
            pssKb = info.pss,
            rssKb = info.rss,
            importance = info.importance,
            status = info.status,
            traceExcerpt = trace,
        )
    }

    const val TRACE_EXCERPT_CHARS = 12_000
}

/**
 * The notice shown on the next open: what closed Katydid, when, and the gap
 * in listening. Pure, so the sentences are tested.
 */
data class UnexpectedClose(
    val closedAtMs: Long,
    val reopenedAtMs: Long,
    val headline: String,
    val details: String,
) {
    fun gapLabel(zone: TimeZone = TimeZone.getDefault()): String = gapSentence(closedAtMs, reopenedAtMs, zone)

    companion object {
        /**
         * Picks the newest unexpected event not yet seen, from either source.
         * [lastAlive] stands in for the close time when the platform gave an
         * exit record without a timestamp we trust, or none at all.
         */
        fun resolve(
            crash: CrashRecords.Record?,
            exits: List<ExitReasons.ExitRecord>,
            seenUpTo: Long,
            lastAlive: Long?,
            nowMs: Long,
            /** Every record we hold, for the Details list. Newest first. */
            allCrashes: List<CrashRecords.Record> = listOfNotNull(crash),
            /** The memory log's recent readings, appended to Details. */
            memoryText: String? = null,
        ): UnexpectedClose? {
            val exit = exits.filter { it.unexpected && it.timestampMs > seenUpTo }.maxByOrNull { it.timestampMs }
            val ourCrash = crash?.takeIf { it.timestampMs > seenUpTo }
            val headline = "Katydid closed unexpectedly"
            val history = historyText(allCrashes, exits)
            val tail = buildString {
                if (history.isNotEmpty()) append("\n\n").append(history)
                if (!memoryText.isNullOrEmpty()) append("\n\n").append(memoryText)
            }
            return when {
                ourCrash != null && (exit == null || ourCrash.timestampMs >= exit.timestampMs - 5_000L) ->
                    UnexpectedClose(
                        closedAtMs = ourCrash.timestampMs,
                        reopenedAtMs = nowMs,
                        headline = headline,
                        details = ourCrash.text + (exit?.let { "\n\n" + it.asText() } ?: "") + tail,
                    )
                exit != null -> UnexpectedClose(
                    closedAtMs = if (exit.timestampMs > 0L) exit.timestampMs else (lastAlive ?: nowMs),
                    reopenedAtMs = nowMs,
                    headline = headline,
                    details = exit.asText() + tail,
                )
                else -> null
            }
        }

        /**
         * Every recent close, one line each, newest first: the platform's
         * exit records (all of them, foreground or not, labelled) and our own
         * crash records. The card's Details carries this so a pattern - the
         * same reason three evenings running - is visible without pasting.
         */
        fun historyText(crashes: List<CrashRecords.Record>, exits: List<ExitReasons.ExitRecord>): String {
            if (crashes.isEmpty() && exits.isEmpty()) return ""
            val lines = ArrayList<Pair<Long, String>>()
            for (e in exits) {
                val where = if (ExitReasons.wasForeground(e.importance)) "foreground" else "background"
                val mem = if (e.rssKb > 0) " rss ${e.rssKb / 1024} MB" else ""
                lines += e.timestampMs to "${CrashRecords.iso(e.timestampMs)}  android: ${e.reasonLabel} ($where, importance ${e.importance})$mem"
            }
            for (c in crashes) {
                val first = c.text.lineSequence().firstOrNull { it.isNotBlank() && !it.startsWith("Katydid") && !it.startsWith("time:") && !it.startsWith("thread:") && !it.startsWith("version:") && !it.startsWith("android:") } ?: "exception"
                lines += c.timestampMs to "${CrashRecords.iso(c.timestampMs)}  katydid: ${first.take(100)}"
            }
            return "recent closes:\n" + lines.sortedByDescending { it.first }.joinToString("\n") { it.second }
        }

        private fun clock(ms: Long, zone: TimeZone, withAmPm: Boolean): String {
            val f = SimpleDateFormat(if (withAmPm) "h:mm a" else "h:mm", Locale.US)
            f.timeZone = zone
            return f.format(Date(ms))
        }

        private fun day(ms: Long, zone: TimeZone): String {
            val f = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            f.timeZone = zone
            return f.format(Date(ms))
        }

        private fun amPm(ms: Long, zone: TimeZone): String {
            val f = SimpleDateFormat("a", Locale.US)
            f.timeZone = zone
            return f.format(Date(ms))
        }

        /**
         * "Not listening from 6:44 to 6:52 PM". The first time drops its
         * AM/PM when both share it; a gap across midnight or days names the
         * dates.
         */
        fun gapSentence(fromMs: Long, toMs: Long, zone: TimeZone): String {
            val sameDay = day(fromMs, zone) == day(toMs, zone)
            if (!sameDay) {
                val f = SimpleDateFormat("MMM d, h:mm a", Locale.US).also { it.timeZone = zone }
                return "Not listening from ${f.format(Date(fromMs))} to ${f.format(Date(toMs))}"
            }
            val sameHalf = amPm(fromMs, zone) == amPm(toMs, zone)
            val from = clock(fromMs, zone, withAmPm = !sameHalf)
            val to = clock(toMs, zone, withAmPm = true)
            return "Not listening from $from to $to"
        }

        fun timeLabel(ms: Long, zone: TimeZone = TimeZone.getDefault()): String {
            val f = SimpleDateFormat("EEE h:mm a", Locale.US).also { it.timeZone = zone }
            return f.format(Date(ms))
        }
    }
}
