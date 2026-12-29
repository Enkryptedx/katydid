package com.katydid.app

import android.content.Context
import android.os.Debug
import java.io.File
import java.util.Locale

/**
 * The process's own memory, measured rather than guessed.
 *
 * Android closed vc72 in the foreground with reason LOW_MEMORY at rss
 * 4208 MB. The Java heap cannot reach that; something native can. So every
 * [INTERVAL_MS] this records [Debug.MemoryInfo] split by the categories
 * Android itself reports (Java heap, native heap, graphics, code, stack,
 * total PSS), the thread count, the open file-descriptor count, and the
 * sizes of the in-memory lists the scan keeps - and the last [KEEP] readings
 * (two hours) are kept on the phone, in the crash directory, so the next
 * "closed unexpectedly" card can show what memory was doing in the minutes
 * before.
 *
 * Nothing private: numbers only. No addresses, names, positions or payloads.
 */
class MemoryLog(private val dir: File) {

    constructor(context: Context) : this(File(context.noBackupFilesDir, CrashRecords.DIR_NAME))

    init {
        dir.mkdirs()
    }

    /** One reading. All sizes in KB except where named. */
    data class Sample(
        val wallMs: Long,
        val javaKb: Int,
        val nativeKb: Int,
        val graphicsKb: Int,
        val codeKb: Int,
        val stackKb: Int,
        val totalPssKb: Int,
        val threads: Int,
        val openFds: Int,
        /** Free-text list sizes, e.g. "devices=42 alerted=3". Numbers only. */
        val lists: String,
    ) {
        fun line(): String = String.format(
            Locale.US,
            "%s total=%dMB java=%dMB native=%dMB graphics=%dMB code=%dMB stack=%dMB threads=%d fds=%d %s",
            CrashRecords.iso(wallMs),
            totalPssKb / 1024, javaKb / 1024, nativeKb / 1024, graphicsKb / 1024, codeKb / 1024, stackKb / 1024,
            threads, openFds, lists,
        )

        fun csv(): String = listOf(
            wallMs, javaKb, nativeKb, graphicsKb, codeKb, stackKb, totalPssKb, threads, openFds, lists.replace(',', ';'),
        ).joinToString(",")

        companion object {
            fun fromCsv(line: String): Sample? {
                val p = line.split(',')
                if (p.size < 10) return null
                return runCatching {
                    Sample(
                        p[0].toLong(), p[1].toInt(), p[2].toInt(), p[3].toInt(), p[4].toInt(), p[5].toInt(),
                        p[6].toInt(), p[7].toInt(), p[8].toInt(), p.drop(9).joinToString(","),
                    )
                }.getOrNull()
            }
        }
    }

    /** Reads the process's memory now. Cheap enough for every 30 s. */
    fun sample(lists: String, nowMs: Long = System.currentTimeMillis()): Sample {
        val info = Debug.MemoryInfo()
        Debug.getMemoryInfo(info)
        fun stat(key: String): Int = info.getMemoryStat(key)?.toIntOrNull() ?: 0
        return Sample(
            wallMs = nowMs,
            javaKb = stat("summary.java-heap"),
            nativeKb = stat("summary.native-heap"),
            graphicsKb = stat("summary.graphics"),
            codeKb = stat("summary.code"),
            stackKb = stat("summary.stack"),
            totalPssKb = stat("summary.total-pss").takeIf { it > 0 } ?: info.totalPss,
            threads = Thread.activeCount(),
            openFds = File("/proc/self/fd").list()?.size ?: -1,
            lists = lists,
        )
    }

    /** Appends one reading and trims the file to the last [KEEP]. */
    fun append(sample: Sample) {
        runCatching {
            val file = File(dir, FILE)
            val lines = (if (file.isFile) file.readLines() else emptyList()) + sample.csv()
            file.writeText(lines.takeLast(KEEP).joinToString("\n") + "\n")
        }
    }

    fun readAll(): List<Sample> =
        File(dir, FILE).takeIf { it.isFile }?.readLines()?.mapNotNull { Sample.fromCsv(it) } ?: emptyList()

    /** The readings as the crash card shows them: newest last, bounded. */
    fun recentText(max: Int = 24): String {
        val all = readAll()
        if (all.isEmpty()) return "memory log: no readings yet"
        return buildString {
            append("memory log (last ").append(minOf(max, all.size)).append(" of ").append(all.size).append(" readings, 30 s apart):\n")
            for (s in all.takeLast(max)) append(s.line()).append('\n')
            trend(all)?.let { append(it).append('\n') }
        }
    }

    companion object {
        const val FILE = "memory.csv"
        const val INTERVAL_MS = 30_000L

        /** Two hours at 30 s. */
        const val KEEP = 240

        /**
         * One sentence about the slope, so the card does not need a chart:
         * total PSS at the first and last reading, and the per-hour rate.
         */
        fun trend(samples: List<Sample>): String? {
            if (samples.size < 2) return null
            val first = samples.first()
            val last = samples.last()
            val hours = (last.wallMs - first.wallMs) / 3_600_000.0
            if (hours <= 0.0) return null
            val deltaMb = (last.totalPssKb - first.totalPssKb) / 1024.0
            val nativeDeltaMb = (last.nativeKb - first.nativeKb) / 1024.0
            val graphicsDeltaMb = (last.graphicsKb - first.graphicsKb) / 1024.0
            return String.format(
                Locale.US,
                "trend: total %+.0f MB over %.1f h (%+.0f MB/h); native %+.0f MB, graphics %+.0f MB",
                deltaMb, hours, deltaMb / hours, nativeDeltaMb, graphicsDeltaMb,
            )
        }
    }
}
