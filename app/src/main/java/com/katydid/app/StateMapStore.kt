package com.katydid.app

import android.content.Context
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

/**
 * Where offline state maps live on the phone, and the rules for getting one
 * there safely.
 *
 * ## Location
 *
 * `noBackupFilesDir/state-maps/`. The no-backup directory is excluded from
 * Android Auto Backup and device-to-device transfer by the platform itself,
 * which is what keeps a hundred-megabyte archive out of the user's cloud
 * backup without a backup-rules file that a later stage could forget to
 * extend. Deleting the app deletes the directory, which the UI says plainly
 * before the first download.
 *
 * ## The promotion rule
 *
 * A download lands in `<CODE>.pmtiles.part`, BESIDE any installed
 * `<CODE>.pmtiles`, never over it. Only after the byte count matches the
 * catalog and the SHA-256 matches the fingerprint shipped in the APK is the
 * part renamed into place - an atomic rename on the same filesystem. A file
 * that fails either check is deleted and the installed map, if any, is left
 * exactly as it was. Nothing here deletes a verified map except [delete],
 * which only the user's own Delete reaches.
 */
class StateMapStore(private val dir: File) {

    constructor(context: Context) : this(File(context.noBackupFilesDir, DIR_NAME))

    init {
        dir.mkdirs()
    }

    val directory: File get() = dir

    fun installedFile(entry: StateMapEntry): File = File(dir, entry.fileName)

    fun partFile(entry: StateMapEntry): File = File(dir, entry.partFileName)

    fun isInstalled(entry: StateMapEntry): Boolean = installedFile(entry).let { it.isFile && it.length() > 0L }

    /** Codes with a verified archive on disk, for the map to open. */
    fun installedCodes(): List<String> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".pmtiles") && f.length() > 0L }
            ?.map { it.name.removeSuffix(".pmtiles") }
            ?.sorted()
            ?: emptyList()

    /** Bytes already on disk for a resumable download; 0 when none. */
    fun partialBytes(entry: StateMapEntry): Long = partFile(entry).takeIf { it.isFile }?.length() ?: 0L

    /** Free space on the volume the maps live on. */
    fun usableBytes(): Long = dir.usableSpace

    /**
     * Verifies the finished part and installs it, or deletes it.
     *
     * @return the verdict; on [Verdict.Installed] the installed file now holds
     *   the new bytes and the part is gone. On any other verdict the part is
     *   deleted and the previously installed file is untouched.
     */
    fun promote(entry: StateMapEntry): Verdict {
        val part = partFile(entry)
        if (!part.isFile) return Verdict.Missing
        val actual = part.length()
        if (actual != entry.sizeBytes) {
            part.delete()
            return Verdict.WrongSize(actual, entry.sizeBytes)
        }
        val digest = sha256(part)
        if (digest != entry.sha256) {
            part.delete()
            return Verdict.WrongHash(digest, entry.sha256)
        }
        val target = installedFile(entry)
        // Same directory, so this is a rename, not a copy: the old map is
        // replaced in one step and there is no moment with neither.
        if (!part.renameTo(target)) {
            // renameTo refuses on some filesystems when the target exists.
            // Fall back to delete-then-rename; the verified part still exists
            // if the rename fails, and the next promote() retries it.
            if (target.exists() && !target.delete()) return Verdict.IoFailure("could not replace the old map")
            if (!part.renameTo(target)) return Verdict.IoFailure("could not move the new map into place")
        }
        return Verdict.Installed
    }

    /** Throws the partial download away. Never touches the installed map. */
    fun discardPartial(entry: StateMapEntry) {
        partFile(entry).delete()
    }

    /** The user's Delete. Removes the installed map and any partial. */
    fun delete(entry: StateMapEntry): Boolean {
        discardPartial(entry)
        val file = installedFile(entry)
        return !file.exists() || file.delete()
    }

    sealed interface Verdict {
        data object Installed : Verdict
        data object Missing : Verdict
        data class WrongSize(val actual: Long, val expected: Long) : Verdict
        data class WrongHash(val actual: String, val expected: String) : Verdict
        data class IoFailure(val reason: String) : Verdict
    }

    companion object {
        const val DIR_NAME = "state-maps"

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    md.update(buffer, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * The decisions a download makes before and during the transfer, as pure
 * functions so they are tested without a network or a phone.
 */
object StateMapPolicy {

    /** Headroom kept free after a download, so the phone is not filled to the byte. */
    const val FREE_SPACE_MARGIN_BYTES = 200L * 1024 * 1024

    sealed interface StartCheck {
        data object Ok : StartCheck
        data class NotEnoughSpace(val neededBytes: Long, val freeBytes: Long) : StartCheck
        data object MeteredNetwork : StartCheck
        data object Offline : StartCheck
    }

    /**
     * Whether a download may begin.
     *
     * Space is checked against what is STILL needed (the archive minus the
     * resumable part) plus a margin. WiFi-only is the default; the user can
     * allow a metered network for one download, which is the only override.
     */
    fun startCheck(
        entry: StateMapEntry,
        partialBytes: Long,
        freeBytes: Long,
        online: Boolean,
        metered: Boolean,
        allowMetered: Boolean,
    ): StartCheck {
        if (!online) return StartCheck.Offline
        if (metered && !allowMetered) return StartCheck.MeteredNetwork
        val needed = (entry.sizeBytes - partialBytes).coerceAtLeast(0L) + FREE_SPACE_MARGIN_BYTES
        if (freeBytes < needed) return StartCheck.NotEnoughSpace(needed, freeBytes)
        return StartCheck.Ok
    }

    /**
     * Where to resume from, given the HTTP answer to a `Range: bytes=N-`.
     *
     * - 206 with a `Content-Range: bytes N-M/T` whose start equals N and
     *   whose total equals the catalog size: append from N.
     * - 200: the server ignored the range; start again from zero.
     * - Anything else: refuse - a mismatched start would silently splice two
     *   different byte streams, and the hash check would catch it only after
     *   the whole download.
     */
    sealed interface Resume {
        data class Append(val fromByte: Long) : Resume
        data object Restart : Resume
        data class Refuse(val reason: String) : Resume
    }

    fun resumeDecision(
        requestedFrom: Long,
        httpStatus: Int,
        contentRange: String?,
        contentLength: Long,
        expectedTotal: Long,
    ): Resume {
        if (httpStatus == 200) {
            return if (contentLength <= 0L || contentLength == expectedTotal) {
                Resume.Restart
            } else {
                Resume.Refuse("server offers $contentLength bytes, catalog says $expectedTotal")
            }
        }
        if (httpStatus != 206) return Resume.Refuse("HTTP $httpStatus")
        val match = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""").find(contentRange ?: "")
            ?: return Resume.Refuse("no Content-Range on a 206")
        val start = match.groupValues[1].toLong()
        val total = match.groupValues[3].toLongOrNull()
        if (start != requestedFrom) return Resume.Refuse("range starts at $start, asked for $requestedFrom")
        if (total != null && total != expectedTotal) return Resume.Refuse("server total $total, catalog says $expectedTotal")
        return Resume.Append(start)
    }

    /** Fraction done for the progress bar, clamped. */
    fun fraction(bytesOnDisk: Long, total: Long): Float =
        if (total <= 0L) 0f else (bytesOnDisk.toFloat() / total).coerceIn(0f, 1f)
}
