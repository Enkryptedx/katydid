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
class StateMapStore(
    private val dir: File,
    /**
     * The real state shapes, for [offerFor]. A supplier rather than a value
     * so parsing the asset is lazy and a test can hand over the same file.
     */
    private val outlines: () -> StateOutlines? = { null },
) {

    constructor(context: Context) : this(
        File(context.noBackupFilesDir, DIR_NAME),
        { StateOutlines.load(context) },
    )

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

        /** A file that matched no published fingerprint when it was migrated or loaded. */
        val unknown: Boolean get() = versionDate == UNKNOWN_VERSION

        /** The published entry this file claims to be, when the catalog knows the version. */
        val entry: StateMapEntry? get() = StateMapCatalog.versionsOf(code).firstOrNull { it.versionDate == versionDate }
    }

    /**
     * Every archive on disk, every version, newest first per state. File
     * names are `<CODE>-<YYYYMMDD>.pmtiles` or `<CODE>-unknown.pmtiles`;
     * anything else in the directory is ignored (see [migrateLegacy] for how
     * a pre-versioning `<CODE>.pmtiles` gets its name).
     */
    fun installed(): List<Installed> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".pmtiles") && f.length() > 0L }
            ?.mapNotNull { f ->
                val m = FILE_PATTERN.matchEntire(f.name) ?: return@mapNotNull null
                Installed(m.groupValues[1], m.groupValues[2], f)
            }
            // Dated versions newest first; "unknown" sorts last.
            ?.sortedWith(compareBy<Installed> { it.code }.thenBy { it.unknown }.thenByDescending { it.versionDate })
            ?: emptyList()

    /** Versions on disk for one state, newest first. */
    fun versions(code: String): List<Installed> = installed().filter { it.code == code }

    /** Codes with at least one archive on disk, for the map to open. */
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

    // ---- versions known to be bad ----------------------------------------------
    //
    // A version that failed its fingerprint, or that the map could not open,
    // is written to `<CODE>.bad` (one version date per line). openable()
    // skips those on EVERY call - the hot path included - so what the map
    // draws and what the screen says are the same version. The file itself is
    // never deleted here; the user owns deletion. A version comes off the
    // list when the user picks it again and it passes.

    fun badVersions(code: String): Set<String> =
        File(dir, "$code.bad").takeIf { it.isFile }?.readLines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    fun markBad(code: String, versionDate: String) {
        runCatching { File(dir, "$code.bad").writeText((badVersions(code) + versionDate).joinToString("\n")) }
    }

    fun clearBad(code: String, versionDate: String) {
        runCatching {
            val rest = badVersions(code) - versionDate
            val f = File(dir, "$code.bad")
            if (rest.isEmpty()) f.delete() else f.writeText(rest.joinToString("\n"))
        }
    }

    /**
     * Full fingerprint check of one version. Slow (a second or two per
     * 100 MB), so callers run it off the main thread. Records the result in
     * the bad list either way. An unknown-version file has no fingerprint to
     * check and passes on existence alone.
     */
    fun verify(v: Installed): Boolean {
        val ok = v.file.isFile && v.file.length() > 0L &&
            (v.entry?.let { it.sizeBytes == v.file.length() && sha256(v.file) == it.sha256 } ?: true)
        if (ok) clearBad(v.code, v.versionDate) else markBad(v.code, v.versionDate)
        return ok
    }

    /**
     * The file the map opens for a state: the chosen version unless it is
     * missing, empty, or on the bad list - then the next good one, with the
     * skipped version reported so the screen can say so. Cheap: no hashing
     * here; the bad list is what [verify] and the map's own failure report
     * feed. Never deletes anything.
     */
    fun openable(code: String): Fallback? {
        val all = versions(code)
        if (all.isEmpty()) return null
        val bad = badVersions(code)
        val preferred = chosen(code) ?: all.first()
        val ordered = listOf(preferred) + all.filter { it.versionDate != preferred.versionDate }
        var skipped: Installed? = null
        for (candidate in ordered) {
            val ok = candidate.file.isFile && candidate.file.length() > 0L && candidate.versionDate !in bad
            if (ok) return Fallback(candidate, fellBackFrom = skipped)
            if (skipped == null) skipped = candidate
        }
        return null
    }

    /** What the map will open, and the version it passed over, if any. */
    data class Fallback(val using: Installed, val fellBackFrom: Installed?)

    /**
     * Does an installed, openable state map cover this point? Read from
     * each archive's PMTiles header (min/max lon/lat, e7 ints at bytes
     * 102-117), cached per file path. Used to keep the "No street detail
     * saved here" prompt off the new map where a whole state is on the phone.
     */
    fun covers(lat: Double, lon: Double): Boolean = coveringState(lat, lon) != null

    /**
     * The installed state whose archive really has street detail at this
     * point, or null. The header's bounding box is only the first cut -
     * Indiana's box reaches Louisville and slices of Illinois and Ohio
     * where the file has no streets - so the archive's directory is asked
     * for the street-zoom tile at that spot (see [PmTilesIndex]).
     */
    fun coveringState(lat: Double, lon: Double): String? =
        installedCodes().firstOrNull { code ->
            val f = openable(code)?.using?.file ?: return@firstOrNull false
            val b = boundsCache.getOrPut(f.absolutePath) { pmtilesBounds(f) ?: NO_BOUNDS }
            if (b === NO_BOUNDS || lat !in b[1]..b[3] || lon !in b[0]..b[2]) return@firstOrNull false
            val index = indexCache.getOrPut(f.absolutePath) { PmTilesIndex.open(f) ?: PmTilesIndex.EMPTY }
            index.hasTileAt(lat, lon, StateMapCatalog.MAX_ZOOM)
        }

    /**
     * A published state that would cover this point, when no installed one
     * does: the "Get the Kentucky map" offer. Null when none is published
     * there or the covering state is already installed.
     */
    fun offerFor(lat: Double, lon: Double): StateMapEntry? {
        // The REAL shape, not a box: boxes overlap at every state line, so
        // Cincinnati was offered Kentucky and Kansas City was offered
        // whichever of the two came first in the catalog.
        val code = outlines()?.stateAt(lat, lon) ?: return null
        if (code in installedCodes()) return null
        return StateMapCatalog.entry(code)
    }

    private val boundsCache = java.util.concurrent.ConcurrentHashMap<String, DoubleArray>()
    private val indexCache = java.util.concurrent.ConcurrentHashMap<String, PmTilesIndex>()

    /** Deletes ONE version. The user's own Delete; nothing else removes a map. */
    fun deleteVersion(code: String, versionDate: String): Boolean {
        val file = File(dir, "$code-$versionDate.pmtiles")
        File(dir, "$code-$versionDate.pmtiles.part").delete()
        clearBad(code, versionDate)
        return !file.exists() || file.delete()
    }

    // ---- migration from the un-versioned layout ----------------------------------

    /** What [migrateLegacy] did to one file, for the log and the test. */
    data class Migrated(val from: String, val to: String, val versionDate: String)

    /**
     * Renames pre-versioning files into the versioned layout. vc77 and
     * earlier saved `<CODE>.pmtiles` (and `<CODE>.pmtiles.part`); vc78 only
     * recognised `<CODE>-<date>.pmtiles`, so an existing Indiana map would
     * have vanished from the list and left 138 MB nobody could see or
     * delete. Each legacy file is matched to a published version by size
     * then fingerprint (slow - run off the main thread) and renamed to that
     * version; a file that matches nothing published is renamed to
     * `<CODE>-unknown.pmtiles` and listed as "Unknown version" with a Delete
     * button. Nothing is ever deleted here. Also sweeps leftover
     * `import-*.tmp` files from an interrupted Load a copy.
     */
    fun migrateLegacy(): List<Migrated> {
        val done = ArrayList<Migrated>()
        val files = dir.listFiles() ?: return done
        for (f in files) {
            if (!f.isFile) continue
            if (f.name.startsWith("import-") && f.name.endsWith(".tmp")) { f.delete(); continue }
            val m = LEGACY_PATTERN.matchEntire(f.name) ?: continue
            val code = m.groupValues[1]
            val part = m.groupValues[2].isNotEmpty()
            val version = if (part) {
                // A partial download resumes against the CURRENT version's URL.
                StateMapCatalog.entry(code)?.versionDate ?: UNKNOWN_VERSION
            } else {
                StateMapCatalog.versionsOf(code).firstOrNull { it.sizeBytes == f.length() && sha256(f) == it.sha256 }?.versionDate
                    ?: UNKNOWN_VERSION
            }
            val target = File(dir, "$code-$version.pmtiles" + if (part) ".part" else "")
            if (target.exists()) {
                // Both exist: keep both. The legacy one becomes "unknown" so nothing is lost.
                val alt = File(dir, "$code-$UNKNOWN_VERSION.pmtiles" + if (part) ".part" else "")
                if (!alt.exists() && f.renameTo(alt)) done += Migrated(f.name, alt.name, UNKNOWN_VERSION)
                continue
            }
            if (f.renameTo(target)) done += Migrated(f.name, target.name, version)
        }
        return done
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
    fun importCopy(input: java.io.InputStream, declaredBytes: Long? = null): ImportResult {
        // Before a byte is copied: is there room for the largest thing this
        // could legitimately be, plus the usual margin?
        val limit = StateMapCatalog.largestPublishedBytes
        // Android usually tells us the size of the file the user picked. Use
        // it: a 30 MB map should not be refused for want of room for the
        // biggest state there is. Without it, assume the worst case.
        if (declaredBytes != null && declaredBytes > limit) {
            return ImportResult.Refused(
                "This file is ${StateMapCatalog.sizeLabel(declaredBytes)}, larger than any map Katydid has published " +
                    "(the biggest is ${StateMapCatalog.sizeLabel(limit)}), so it was not loaded.",
            )
        }
        val room = (declaredBytes ?: limit) + StateMapPolicy.FREE_SPACE_MARGIN_BYTES
        if (usableBytes() < room) {
            return ImportResult.Refused(
                "Not enough free space to check a map file: needs ${StateMapCatalog.sizeLabel(room)} free.",
            )
        }
        val temp = File(dir, "import-${System.currentTimeMillis()}.tmp")
        return try {
            // Stream with a hard cap: the moment the file passes the largest
            // published size it cannot be a published map, so stop reading.
            // Stop at whichever is smaller: the size Android reported for the
            // picked file, or the biggest map there is to publish.
            val cap = minOf(declaredBytes ?: Long.MAX_VALUE, limit)
            var copied = 0L
            var tooBig = false
            temp.outputStream().use { out ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    copied += n
                    if (copied > cap) { tooBig = true; break }
                    out.write(buffer, 0, n)
                }
            }
            if (tooBig) {
                temp.delete()
                return ImportResult.Refused(
                    if (declaredBytes != null && cap == declaredBytes) {
                        "This file is bigger than the ${StateMapCatalog.sizeLabel(declaredBytes)} Android reported for it, so it was not loaded."
                    } else {
                        "This file is larger than any map Katydid has published (over ${StateMapCatalog.sizeLabel(limit)}), so it was not loaded."
                    },
                )
            }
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
            clearBad(entry.code, entry.versionDate)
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

        /** `<CODE>-<YYYYMMDD>.pmtiles` or `<CODE>-unknown.pmtiles` */
        val FILE_PATTERN = Regex("""^([A-Z]{2})-(\d{8}|unknown)\.pmtiles$""")

        /** The pre-versioning names: `<CODE>.pmtiles`, `<CODE>.pmtiles.part`. */
        val LEGACY_PATTERN = Regex("""^([A-Z]{2})\.pmtiles(\.part)?$""")

        /** The version label for a file that matched no published fingerprint. */
        const val UNKNOWN_VERSION = "unknown"

        /**
         * Whether a file can be opened as a PMTiles archive at all: the
         * 7-byte magic, the 127-byte header, and a root directory offset
         * that lies inside the file. MapLibre on Android gives no per-source
         * failure callback, so this is the open check: a truncated or
         * foreign file fails here, before the renderer ever sees it.
         */
        fun looksLikePmtiles(file: File): Boolean {
            if (!file.isFile || file.length() < 127L) return false
            return runCatching {
                java.io.RandomAccessFile(file, "r").use { raf ->
                    val head = ByteArray(127)
                    raf.readFully(head)
                    if (String(head, 0, 7, Charsets.US_ASCII) != "PMTiles") return false
                    if (head[7].toInt() != 3) return false
                    fun u64(off: Int): Long {
                        var v = 0L
                        for (i in 7 downTo 0) v = (v shl 8) or (head[off + i].toLong() and 0xff)
                        return v
                    }
                    val rootOffset = u64(8); val rootLength = u64(16)
                    rootOffset >= 127 && rootLength > 0 && rootOffset + rootLength <= file.length()
                }
            }.getOrDefault(false)
        }

        private val NO_BOUNDS = DoubleArray(0)

        /** [minLon, minLat, maxLon, maxLat] from a PMTiles v3 header, or null. */
        fun pmtilesBounds(file: File): DoubleArray? {
            if (!looksLikePmtiles(file)) return null
            return runCatching {
                java.io.RandomAccessFile(file, "r").use { raf ->
                    val head = ByteArray(127); raf.readFully(head)
                    fun i32(off: Int): Int =
                        (head[off].toInt() and 0xff) or ((head[off + 1].toInt() and 0xff) shl 8) or
                            ((head[off + 2].toInt() and 0xff) shl 16) or ((head[off + 3].toInt() and 0xff) shl 24)
                    doubleArrayOf(i32(102) / 1e7, i32(106) / 1e7, i32(110) / 1e7, i32(114) / 1e7)
                }
            }.getOrNull()
        }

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
