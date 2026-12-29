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

    /** One archive on disk: a state, a version, its file. */
    data class Installed(val code: String, val versionDate: String, val file: File) {
        val sizeBytes: Long get() = file.length()

        /** The published entry this file claims to be, when the catalog knows the version. */
        val entry: StateMapEntry? get() = StateMapCatalog.versionsOf(code).firstOrNull { it.versionDate == versionDate }
    }

    /**
     * Every verified archive on disk, every version, newest first per state.
     * File names are `<CODE>-<YYYYMMDD>.pmtiles`; anything else in the
     * directory is ignored.
     */
    fun installed(): List<Installed> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".pmtiles") && f.length() > 0L }
            ?.mapNotNull { f ->
                val m = FILE_PATTERN.matchEntire(f.name) ?: return@mapNotNull null
                Installed(m.groupValues[1], m.groupValues[2], f)
            }
            ?.sortedWith(compareBy<Installed> { it.code }.thenByDescending { it.versionDate })
            ?: emptyList()

    /** Versions on disk for one state, newest first. */
    fun versions(code: String): List<Installed> = installed().filter { it.code == code }

    /** Codes with at least one verified archive on disk, for the map to open. */
    fun installedCodes(): List<String> = installed().map { it.code }.distinct().sorted()

    /**
     * The version the map should open for a state: the one the user chose,
     * if it is still on disk, else the newest. Null when none is installed.
     * Choice is a tiny marker file per state, so it survives restarts.
     */
    fun chosen(code: String): Installed? {
        val all = versions(code)
        if (all.isEmpty()) return null
        val want = File(dir, "$code.chosen").takeIf { it.isFile }?.readText()?.trim()
        return all.firstOrNull { it.versionDate == want } ?: all.first()
    }

    fun choose(code: String, versionDate: String) {
        runCatching { File(dir, "$code.chosen").writeText(versionDate) }
    }

    /**
     * The file the map opens for a state, after a health check: the chosen
     * version must still exist, be non-empty, and - when its fingerprint is
     * known - hash to it. A version that fails is NOT deleted (the user owns
     * deletion); it is skipped, the next good one is used, and the caller is
     * told so it can say so on screen.
     *
     * Hashing a 100 MB file costs a second or two, so [verify] is false on
     * the hot path and true when the user picks a version or the map fails
     * to open it.
     */
    fun openable(code: String, verify: Boolean = false): Fallback? {
        val all = versions(code)
        if (all.isEmpty()) return null
        val preferred = chosen(code) ?: all.first()
        val ordered = listOf(preferred) + all.filter { it !== preferred && it.versionDate != preferred.versionDate }
        var skipped: Installed? = null
        for (candidate in ordered) {
            val ok = candidate.file.isFile && candidate.file.length() > 0L &&
                (!verify || candidate.entry?.let { sha256(candidate.file) == it.sha256 } ?: true)
            if (ok) return Fallback(candidate, fellBackFrom = skipped)
            if (skipped == null) skipped = candidate
        }
        return null
    }

    /** What the map will open, and the version it passed over, if any. */
    data class Fallback(val using: Installed, val fellBackFrom: Installed?)

    /** Deletes ONE version. The user's own Delete; nothing else removes a good map. */
    fun deleteVersion(code: String, versionDate: String): Boolean {
        val file = File(dir, "$code-$versionDate.pmtiles")
        File(dir, "$code-$versionDate.pmtiles.part").delete()
        return !file.exists() || file.delete()
    }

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
        // Same directory, so this is a rename, not a copy. The target is
        // THIS version's file name; an older version of the state has a
        // different name and is never touched by a newer download.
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

    /** The user's Delete for one published version. Removes that file and its partial. */
    fun delete(entry: StateMapEntry): Boolean = deleteVersion(entry.code, entry.versionDate)

    /**
     * Imports a copy the user picked. The bytes are streamed to a temp file,
     * hashed, matched against EVERY published fingerprint, and only then
     * installed under that entry's versioned name. Anything else is deleted
     * and refused with a plain reason. [input] is the picked document's
     * stream; the caller owns opening and closing it.
     */
    fun importCopy(input: java.io.InputStream): ImportResult {
        val temp = File(dir, "import-${System.currentTimeMillis()}.tmp")
        return try {
            temp.outputStream().use { out -> input.copyTo(out, 1 shl 16) }
            val digest = sha256(temp)
            val entry = StateMapCatalog.byFingerprint(digest)
                ?: return ImportResult.Refused(
                    "This file is not a map Katydid has published (its fingerprint matches none of them), so it was not loaded.",
                ).also { temp.delete() }
            if (temp.length() != entry.sizeBytes) {
                temp.delete()
                return ImportResult.Refused("The file's size does not match the published ${entry.name} map, so it was not loaded.")
            }
            val target = installedFile(entry)
            if (target.exists() && !target.delete()) {
                temp.delete()
                return ImportResult.Refused("Could not replace the copy already on this phone.")
            }
            if (!temp.renameTo(target)) {
                temp.delete()
                return ImportResult.Refused("Could not move the file into Katydid's storage.")
            }
            ImportResult.Loaded(entry)
        } catch (e: java.io.IOException) {
            temp.delete()
            ImportResult.Refused("Could not read the file.")
        }
    }

    sealed interface ImportResult {
        data class Loaded(val entry: StateMapEntry) : ImportResult
        data class Refused(val reason: String) : ImportResult
    }

    /** Streams an installed version out, for "Save a copy". */
    fun exportCopy(installed: Installed, output: java.io.OutputStream) {
        installed.file.inputStream().use { it.copyTo(output, 1 shl 16) }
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

        /** `<CODE>-<YYYYMMDD>.pmtiles` */
        val FILE_PATTERN = Regex("""^([A-Z]{2})-(\d{8})\.pmtiles$""")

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
