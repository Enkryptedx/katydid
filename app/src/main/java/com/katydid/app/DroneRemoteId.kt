package com.katydid.app

/**
 * ASTM F3411 / ASD-STAN Remote ID parser.
 *
 * ## Where this comes from
 *
 * Remote ID is an **open public standard** (ASTM F3411, mirrored in Europe by
 * ASD-STAN prEN 4709-002). Every constant and byte offset below is derived from
 * that public specification as published in the reference implementation
 * `opendroneid/opendroneid-core-c` and its Android receiver, both of which are
 * **Apache-2.0** - the same licence as Katydid. Their licence was checked before
 * anything here was written.
 *
 * **Nothing here is derived from RF Sentinel or any GPL-licensed project.**
 * Copying a GPL implementation would relicense this tree.
 *
 * ## What Remote ID actually is
 *
 * A drone that implements Remote ID broadcasts, in clear, over ordinary
 * Bluetooth LE advertisements (and/or WiFi): its own identifier, its position,
 * and - in the System message - *the operator's position*. No pairing, no
 * connection, no decryption. Katydid just listens, the same as it does for
 * everything else.
 *
 * ## The two things this must never be read as
 *
 * 1. **Silence is not absence.** Remote ID is what a drone *chooses* to
 *    broadcast. Older aircraft, home-built ones, and anything with the feature
 *    disabled or removed broadcast nothing at all. An empty list means
 *    "nothing announced itself", and the UI never says it any other way - see
 *    [DRONE_FORBIDDEN_PHRASE].
 * 2. **A broadcast is a self-report.** None of it is authenticated by default,
 *    so an identifier, a position and an operator location can all be
 *    fabricated by whatever is transmitting. The ASTM Authentication message
 *    exists, is optional, and is not checked here.
 *
 * Both are stated in the UI, not only in this comment.
 */
object DroneRemoteId {

    /**
     * The 16-bit service UUID ASTM International holds for Remote ID, in the
     * usual 128-bit Bluetooth base form.
     *
     * Verified against the reference receiver, which sets exactly this UUID as
     * its scan filter and documents it as "Service Data - 16-bit UUID ... 0xFFFA
     * for ASTM International, ASTM Remote ID".
     */
    const val SERVICE_UUID_16 = "fffa"

    /** AD Application Code 0x0D = Open Drone ID, the first service-data byte. */
    const val APP_CODE = 0x0D

    /**
     * The WiFi Beacon transport: IEEE 802.11 Vendor Specific information
     * element, element ID 221 (0xDD).
     *
     * Layout of the element BODY, which is what Android's
     * `ScanResult.InformationElement.getBytes()` hands back (the ID and length
     * octets are already stripped):
     *
     * ```
     * [0..2]  OUI FA:0B:BC          (ASD-STAN)
     * [3]     OUI type 0x0D         (Open Drone ID)
     * [4]     message counter
     * [5..]   message pack          (or a single 25-byte message)
     * ```
     *
     * Verified against the Apache-2.0 reference implementation before this
     * was written, in two places:
     *
     * - `opendroneid-core-c`, `libopendroneid/wifi.c`,
     *   `odid_wifi_build_message_pack_beacon_frame()`: `asd_stan_oui[3] =
     *   { 0xFA, 0x0B, 0xBC }`, `vendor->element_id = IEEE80211_ELEMID_VENDOR`
     *   (0xDD), `vendor->oui_type = 0x0D`, then a one-byte
     *   `ODID_service_info.message_counter`, then `odid_message_build_pack()`.
     * - `receiver-android`, `.../bluetooth/WiFiBeaconScanner.java`:
     *   `DRI_CID = {0xFA, 0x0B, 0xBC}`, `VendorTypeValue = 0x0D`,
     *   `DriStartByteOffset = 4` (the counter), and it reads only elements
     *   whose `getId() == 221`.
     *
     * Bytes 3 onward are therefore the same `[application code][counter]
     * [message area]` shape as the Bluetooth service data, so one decoder
     * serves both transports.
     */
    const val WIFI_VENDOR_ELEMENT_ID = 221
    val WIFI_OUI: ByteArray = byteArrayOf(0xFA.toByte(), 0x0B, 0xBC.toByte())
    const val WIFI_OUI_TYPE = 0x0D

    /** Every ASTM message is exactly 25 bytes. */
    const val MESSAGE_SIZE = 25

    /** A message pack carries at most this many messages. */
    const val PACK_MAX_MESSAGES = 9

    // Message types, from the public spec's ODID_messagetype enum.
    const val TYPE_BASIC_ID = 0x0
    const val TYPE_LOCATION = 0x1
    const val TYPE_AUTH = 0x2
    const val TYPE_SELF_ID = 0x3
    const val TYPE_SYSTEM = 0x4
    const val TYPE_OPERATOR_ID = 0x5
    const val TYPE_PACKED = 0xF

    /**
     * Parses the service-data payload Android hands back for the ASTM UUID.
     *
     * `ScanRecord.getServiceData(ParcelUuid)` strips the UUID itself, so the
     * value starts at the application code:
     *
     * ```
     * [0]      application code (0x0D)
     * [1]      message counter
     * [2..26]  the 25-byte message   (Bluetooth 4 legacy: one message)
     * ```
     *
     * A Bluetooth 5 Long Range advertisement carries a **message pack** in that
     * message slot, which is a header plus several 25-byte messages, so one
     * advertisement can describe a drone completely.
     *
     * Returns an empty list for anything that is not Remote ID, rather than
     * guessing - a malformed payload must never become a drone on the map.
     */
    fun parseServiceData(data: ByteArray?): List<RemoteIdMessage> {
        if (data == null || data.size < 2 + MESSAGE_SIZE) return emptyList()
        if ((data[0].toInt() and 0xFF) != APP_CODE) return emptyList()
        // data[1] is the message counter; it carries no information about the
        // drone and is deliberately ignored rather than surfaced.
        return parseMessageArea(data, 2)
    }

    /**
     * Parses the body of a WiFi vendor-specific information element.
     *
     * Returns empty for every element that is not an Open Drone ID one - a
     * different OUI, a different OUI type, or too short to hold a single
     * message - and for anything the message decoder rejects. Every length is
     * checked before it is read; a malformed element must never become a
     * drone on the map.
     */
    fun parseWifiVendorElement(body: ByteArray?): List<RemoteIdMessage> {
        if (body == null) return emptyList()
        // OUI (3) + type (1) + counter (1) + at least one message.
        if (body.size < 5 + MESSAGE_SIZE) return emptyList()
        if (body[0] != WIFI_OUI[0] || body[1] != WIFI_OUI[1] || body[2] != WIFI_OUI[2]) {
            return emptyList()
        }
        if ((body[3].toInt() and 0xFF) != WIFI_OUI_TYPE) return emptyList()
        // body[4] is the message counter: ignored, as on Bluetooth.
        return parseMessageArea(body, 5)
    }

    /**
     * Parses one message, or unpacks a message pack, starting at [offset].
     */
    private fun parseMessageArea(data: ByteArray, offset: Int): List<RemoteIdMessage> {
        if (offset + MESSAGE_SIZE > data.size) return emptyList()
        val type = (data[offset].toInt() and 0xFF) shr 4

        if (type != TYPE_PACKED) {
            return listOfNotNull(parseMessage(data, offset))
        }

        // Message pack: [0] header, [1] single message size, [2] count,
        // then count * 25 bytes.
        val singleSize = data[offset + 1].toInt() and 0xFF
        val count = data[offset + 2].toInt() and 0xFF
        if (singleSize != MESSAGE_SIZE) return emptyList()
        if (count !in 1..PACK_MAX_MESSAGES) return emptyList()

        val out = ArrayList<RemoteIdMessage>(count)
        var cursor = offset + 3
        repeat(count) {
            if (cursor + MESSAGE_SIZE <= data.size) {
                parseMessage(data, cursor)?.let { out += it }
                cursor += MESSAGE_SIZE
            }
        }
        return out
    }

    /** One 25-byte message at [o]. Null for types this does not decode. */
    private fun parseMessage(data: ByteArray, o: Int): RemoteIdMessage? {
        if (o + MESSAGE_SIZE > data.size) return null
        val header = data[o].toInt() and 0xFF
        return when (header shr 4) {
            TYPE_BASIC_ID -> {
                val b = data[o + 1].toInt() and 0xFF
                RemoteIdMessage.BasicId(
                    idType = (b shr 4) and 0x0F,
                    uaType = b and 0x0F,
                    uasId = ascii(data, o + 2, 20),
                )
            }

            TYPE_OPERATOR_ID -> RemoteIdMessage.OperatorId(
                operatorId = ascii(data, o + 2, 20),
            )

            TYPE_SELF_ID -> RemoteIdMessage.SelfId(
                descriptionType = data[o + 1].toInt() and 0xFF,
                description = ascii(data, o + 2, 23),
            )

            TYPE_LOCATION -> {
                val flags = data[o + 1].toInt() and 0xFF
                val eastWest = (flags shr 1) and 0x01
                val speedMultiplier = flags and 0x01
                val rawDirection = data[o + 2].toInt() and 0xFF
                val rawSpeed = data[o + 3].toInt() and 0xFF
                RemoteIdMessage.Location(
                    status = (flags shr 4) and 0x0F,
                    // Direction is 0-179 plus a 180-degree segment flag, which
                    // is how a full circle fits in one byte.
                    trackDegrees = if (rawDirection <= 179) {
                        rawDirection + if (eastWest == 1) 180 else 0
                    } else {
                        null
                    },
                    speedMetersPerSecond = decodeSpeed(rawSpeed, speedMultiplier),
                    verticalSpeedMetersPerSecond = data[o + 4].toInt() * 0.5,
                    latitude = coordinate(int32(data, o + 5)),
                    longitude = coordinate(int32(data, o + 9)),
                    altitudeBaroMeters = altitude(uint16(data, o + 13)),
                    altitudeGeoMeters = altitude(uint16(data, o + 15)),
                    heightMeters = altitude(uint16(data, o + 17)),
                )
            }

            TYPE_SYSTEM -> {
                val flags = data[o + 1].toInt() and 0xFF
                RemoteIdMessage.System(
                    operatorLocationType = flags and 0x03,
                    operatorLatitude = coordinate(int32(data, o + 2)),
                    operatorLongitude = coordinate(int32(data, o + 6)),
                    operatorAltitudeGeoMeters = altitude(uint16(data, o + 18)),
                )
            }

            // Authentication is deliberately not decoded. Decoding it without
            // verifying it would be worse than ignoring it: it would put an
            // "authenticated" shaped field on screen that nothing had checked.
            else -> null
        }
    }

    /**
     * ASTM speed encoding: one byte plus a multiplier bit.
     *
     * Below the switchover the step is 0.25 m/s; above it the step is 0.75 m/s
     * starting from where the first range ended. Expressed with the constants
     * written out so the two branches are checkable against the spec.
     */
    private fun decodeSpeed(raw: Int, multiplier: Int): Double? {
        if (raw == 255) return null // 255 is the "unknown" value.
        return if (multiplier == 0) {
            raw * 0.25
        } else {
            raw * 0.75 + (255 * 0.25)
        }
    }

    /** 1e-7 degree fixed point. Zero means "not reported", not "the equator". */
    private fun coordinate(raw: Int): Double? =
        if (raw == 0) null else raw * 1e-7

    /** 0.5 m steps with a -1000 m offset. */
    private fun altitude(raw: Int): Double? =
        if (raw == 0) null else raw * 0.5 - 1000.0

    private fun int32(data: ByteArray, o: Int): Int =
        (data[o].toInt() and 0xFF) or
            ((data[o + 1].toInt() and 0xFF) shl 8) or
            ((data[o + 2].toInt() and 0xFF) shl 16) or
            ((data[o + 3].toInt() and 0xFF) shl 24)

    private fun uint16(data: ByteArray, o: Int): Int =
        (data[o].toInt() and 0xFF) or ((data[o + 1].toInt() and 0xFF) shl 8)

    /** Fixed-width ASCII field, null-padded in the spec. */
    private fun ascii(data: ByteArray, o: Int, length: Int): String {
        val end = minOf(o + length, data.size)
        if (o >= end) return ""
        val builder = StringBuilder(length)
        for (index in o until end) {
            val c = data[index].toInt() and 0xFF
            if (c == 0) break
            if (c in 0x20..0x7E) builder.append(c.toChar())
        }
        return builder.toString().trim()
    }

    /** Human label for the Unmanned Aircraft type, from the spec's enum. */
    fun uaTypeLabel(uaType: Int): String = when (uaType) {
        0 -> "unspecified type"
        1 -> "fixed-wing aeroplane"
        2 -> "helicopter or multirotor"
        3 -> "gyroplane"
        4 -> "hybrid lift"
        5 -> "ornithopter"
        6 -> "glider"
        7 -> "kite"
        8 -> "free balloon"
        9 -> "captive balloon"
        10 -> "airship"
        11 -> "parachute"
        12 -> "rocket"
        13 -> "tethered powered aircraft"
        14 -> "ground obstacle"
        15 -> "other"
        else -> "unknown type"
    }

    /** Human label for the identifier type, from the spec's enum. */
    fun idTypeLabel(idType: Int): String = when (idType) {
        0 -> "no ID"
        1 -> "serial number"
        2 -> "CAA registration ID"
        3 -> "UTM-assigned UUID"
        4 -> "session ID"
        else -> "unknown ID type"
    }

    /**
     * What the System message's operator-location field claims to be.
     *
     * Worth showing, because "takeoff location" and "live operator position"
     * are very different claims and the drone chooses which it sends.
     */
    fun operatorLocationTypeLabel(type: Int): String = when (type) {
        0 -> "takeoff location"
        1 -> "live operator position (dynamic)"
        2 -> "fixed operator position"
        else -> "unspecified source"
    }
}

/**
 * Encoders for the ASTM message layouts [DroneRemoteId] decodes.
 *
 * Exist for exactly two callers: the unit tests, which need a known full
 * message pack to prove the parser walks all of it, and the Test drone button,
 * which has to push a realistic frame through the REAL parser rather than
 * fabricate a sighting. Nothing here is ever transmitted - Katydid has no
 * advertising or beacon path at all - these bytes only ever travel into
 * [DroneRemoteId] in-process.
 *
 * Field positions mirror the decoder byte for byte; a drift between the two
 * fails the pack test.
 */
object RemoteIdFrames {

    /** Protocol version in the header's low nibble; 2 = ASTM F3411-22. */
    private const val VERSION = 2

    private fun frame(type: Int): ByteArray = ByteArray(DroneRemoteId.MESSAGE_SIZE).also {
        it[0] = ((type shl 4) or VERSION).toByte()
    }

    private fun ByteArray.putAscii(offset: Int, length: Int, text: String) {
        val bytes = text.toByteArray(Charsets.US_ASCII)
        for (index in 0 until length) {
            this[offset + index] = if (index < bytes.size) bytes[index] else 0
        }
    }

    private fun ByteArray.putInt32(offset: Int, value: Int) {
        this[offset] = (value and 0xFF).toByte()
        this[offset + 1] = ((value shr 8) and 0xFF).toByte()
        this[offset + 2] = ((value shr 16) and 0xFF).toByte()
        this[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun ByteArray.putUint16(offset: Int, value: Int) {
        this[offset] = (value and 0xFF).toByte()
        this[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }

    /** 1e-7 degree fixed point, the inverse of the decoder's `coordinate`. */
    private fun coordinate(degrees: Double): Int = Math.round(degrees * 1e7).toInt()

    /** 0.5 m steps from -1000 m, the inverse of the decoder's `altitude`. */
    private fun altitude(meters: Double): Int = Math.round((meters + 1000.0) * 2).toInt()

    fun basicId(idType: Int, uaType: Int, uasId: String): ByteArray =
        frame(DroneRemoteId.TYPE_BASIC_ID).also {
            it[1] = (((idType and 0x0F) shl 4) or (uaType and 0x0F)).toByte()
            it.putAscii(2, 20, uasId)
        }

    fun location(
        status: Int,
        trackDegrees: Int,
        speedMetersPerSecond: Double,
        latitude: Double,
        longitude: Double,
        altitudeGeoMeters: Double,
        heightMeters: Double,
    ): ByteArray = frame(DroneRemoteId.TYPE_LOCATION).also {
        val eastWest = if (trackDegrees >= 180) 1 else 0
        // Speeds under the switchover use the 0.25 m/s step, multiplier 0.
        val speedMultiplier = if (speedMetersPerSecond < 255 * 0.25) 0 else 1
        it[1] = (((status and 0x0F) shl 4) or (eastWest shl 1) or speedMultiplier).toByte()
        it[2] = (if (eastWest == 1) trackDegrees - 180 else trackDegrees).toByte()
        it[3] = if (speedMultiplier == 0) {
            Math.round(speedMetersPerSecond / 0.25).toInt().toByte()
        } else {
            Math.round((speedMetersPerSecond - 255 * 0.25) / 0.75).toInt().toByte()
        }
        it[4] = 0 // vertical speed: level
        it.putInt32(5, coordinate(latitude))
        it.putInt32(9, coordinate(longitude))
        it.putUint16(13, 0) // baro altitude: not reported
        it.putUint16(15, altitude(altitudeGeoMeters))
        it.putUint16(17, altitude(heightMeters))
    }

    fun system(
        operatorLocationType: Int,
        operatorLatitude: Double,
        operatorLongitude: Double,
        operatorAltitudeGeoMeters: Double,
    ): ByteArray = frame(DroneRemoteId.TYPE_SYSTEM).also {
        it[1] = (operatorLocationType and 0x03).toByte()
        it.putInt32(2, coordinate(operatorLatitude))
        it.putInt32(6, coordinate(operatorLongitude))
        it.putUint16(10, 1) // area count, default 1
        it.putUint16(18, altitude(operatorAltitudeGeoMeters))
    }

    fun operatorId(operatorId: String): ByteArray =
        frame(DroneRemoteId.TYPE_OPERATOR_ID).also { it.putAscii(2, 20, operatorId) }

    fun selfId(description: String): ByteArray =
        frame(DroneRemoteId.TYPE_SELF_ID).also {
            it[1] = 0 // ODID_DESC_TYPE_TEXT
            it.putAscii(2, 23, description)
        }

    /** An authentication page, which the decoder deliberately skips. */
    fun authPage(page: Int): ByteArray = frame(DroneRemoteId.TYPE_AUTH).also {
        it[1] = (page and 0x0F).toByte()
    }

    /**
     * A message pack: header, single-message size, count, then the messages.
     * The caller passes 1..[DroneRemoteId.PACK_MAX_MESSAGES] frames.
     */
    fun pack(messages: List<ByteArray>): ByteArray {
        require(messages.size in 1..DroneRemoteId.PACK_MAX_MESSAGES)
        require(messages.all { it.size == DroneRemoteId.MESSAGE_SIZE })
        val out = ByteArray(3 + messages.size * DroneRemoteId.MESSAGE_SIZE)
        out[0] = ((DroneRemoteId.TYPE_PACKED shl 4) or VERSION).toByte()
        out[1] = DroneRemoteId.MESSAGE_SIZE.toByte()
        out[2] = messages.size.toByte()
        var cursor = 3
        for (message in messages) {
            message.copyInto(out, cursor)
            cursor += DroneRemoteId.MESSAGE_SIZE
        }
        return out
    }

    /**
     * The Bluetooth service-data value as Android hands it to the app: the
     * application code, a counter, then the message (or pack).
     */
    fun bluetoothServiceData(messageArea: ByteArray, counter: Int = 0): ByteArray =
        byteArrayOf(DroneRemoteId.APP_CODE.toByte(), counter.toByte()) + messageArea

    /**
     * The body of a WiFi Beacon vendor element (ID 221) as Android hands it
     * to the app: OUI, OUI type, counter, then the message (or pack). See
     * [DroneRemoteId.WIFI_VENDOR_ELEMENT_ID] for the reference it mirrors.
     */
    fun wifiVendorElement(messageArea: ByteArray, counter: Int = 0): ByteArray =
        DroneRemoteId.WIFI_OUI +
            byteArrayOf(DroneRemoteId.WIFI_OUI_TYPE.toByte(), counter.toByte()) +
            messageArea
}

/** One decoded Remote ID message. */
sealed interface RemoteIdMessage {
    data class BasicId(val idType: Int, val uaType: Int, val uasId: String) : RemoteIdMessage
    data class OperatorId(val operatorId: String) : RemoteIdMessage
    data class SelfId(val descriptionType: Int, val description: String) : RemoteIdMessage

    data class Location(
        val status: Int,
        val trackDegrees: Int?,
        val speedMetersPerSecond: Double?,
        val verticalSpeedMetersPerSecond: Double?,
        val latitude: Double?,
        val longitude: Double?,
        val altitudeBaroMeters: Double?,
        val altitudeGeoMeters: Double?,
        val heightMeters: Double?,
    ) : RemoteIdMessage

    data class System(
        val operatorLocationType: Int,
        val operatorLatitude: Double?,
        val operatorLongitude: Double?,
        val operatorAltitudeGeoMeters: Double?,
    ) : RemoteIdMessage
}

/**
 * Everything heard from one drone, accumulated across messages.
 *
 * Remote ID arrives as separate messages, so a drone is only fully described
 * after several advertisements (or one Bluetooth 5 message pack). Every field
 * is nullable because at any moment some of them genuinely have not arrived -
 * and a missing field is shown as missing, never as a zero.
 */
data class DroneSighting(
    /** BLE address, held only to group messages. Never shown in full. */
    val key: String,
    val uasId: String? = null,
    val idType: Int? = null,
    val uaType: Int? = null,
    val operatorId: String? = null,
    val selfDescription: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeGeoMeters: Double? = null,
    val heightMeters: Double? = null,
    val speedMetersPerSecond: Double? = null,
    val trackDegrees: Int? = null,
    val operatorLatitude: Double? = null,
    val operatorLongitude: Double? = null,
    val operatorLocationType: Int? = null,
    val rssi: Int? = null,
    val lastSeenElapsed: Long = 0L,
    /** Heard in a WiFi beacon at least once, so the UI can say. */
    val viaWifi: Boolean = false,
    /** Heard in a Bluetooth advertisement at least once. */
    val viaBluetooth: Boolean = false,
    /**
     * When the last WiFi beacon for this drone was read.
     *
     * Kept apart from [lastSeenElapsed] because WiFi scans complete roughly
     * every 35 s, so a position that arrived over WiFi can be that old while
     * the Bluetooth side is fresh - and the card shows the age rather than
     * letting a half-minute-old fix read as live.
     */
    val wifiLastSeenElapsed: Long? = null,
    /**
     * When the last Location message arrived over WiFi, null if the drone's
     * position has only ever come over Bluetooth.
     */
    val wifiPositionElapsed: Long? = null,
    /** A Test drone frame: labelled as such everywhere, never logged. */
    val isTest: Boolean = false,
) {
    val shortId: String get() = key.takeLast(5)

    /** True once the drone has told us where it is. */
    val hasDroneLocation: Boolean get() = latitude != null && longitude != null

    /** True once the drone has told us where its operator claims to be. */
    val hasOperatorLocation: Boolean
        get() = operatorLatitude != null && operatorLongitude != null

    /** Folds one message in, returning the updated sighting. */
    fun with(message: RemoteIdMessage): DroneSighting = when (message) {
        is RemoteIdMessage.BasicId -> copy(
            uasId = message.uasId.ifEmpty { uasId },
            idType = message.idType,
            uaType = message.uaType,
        )

        is RemoteIdMessage.OperatorId -> copy(
            operatorId = message.operatorId.ifEmpty { operatorId },
        )

        is RemoteIdMessage.SelfId -> copy(
            selfDescription = message.description.ifEmpty { selfDescription },
        )

        is RemoteIdMessage.Location -> copy(
            latitude = message.latitude ?: latitude,
            longitude = message.longitude ?: longitude,
            altitudeGeoMeters = message.altitudeGeoMeters ?: altitudeGeoMeters,
            heightMeters = message.heightMeters ?: heightMeters,
            speedMetersPerSecond = message.speedMetersPerSecond ?: speedMetersPerSecond,
            trackDegrees = message.trackDegrees ?: trackDegrees,
        )

        is RemoteIdMessage.System -> copy(
            operatorLatitude = message.operatorLatitude ?: operatorLatitude,
            operatorLongitude = message.operatorLongitude ?: operatorLongitude,
            operatorLocationType = message.operatorLocationType,
        )
    }
}

/**
 * The two sentences that must appear wherever drone results are shown.
 *
 * Kept as constants so the wording cannot drift between the list, the empty
 * state and the map callout.
 */
const val DRONE_SILENCE_NOTE: String =
    "Remote ID is what a drone chooses to broadcast. Older drones, home-built " +
        "ones, and any with it switched off send nothing at all \u2014 so an " +
        "empty list means nothing announced itself, NOT that the sky is clear."

const val DRONE_SELF_REPORT_NOTE: String =
    "Everything a drone sends is its own claim and is not verified. The " +
        "ID, its position and the operator location can all be spoofed by " +
        "whatever is transmitting."

/**
 * The phrase this feature must never print.
 *
 * "No drones" (or "no drone detected") is the one reading of an empty list that
 * is false, and it is the one people reach for. Every string on the drone card
 * is checked against this in DroneWordingTest.
 */
const val DRONE_FORBIDDEN_PHRASE: String = "no drone"

/**
 * The card's own one-line account of how old a WiFi-delivered position is.
 *
 * WiFi scans complete roughly every [Tuning.WIFI_SCAN_INTERVAL_MS], so a
 * position that came in a beacon can be that old while the row otherwise looks
 * live. Said in seconds, because that is the scale of the problem; a drone at
 * 20 m/s has moved 700 m in the longest gap.
 */
fun wifiPositionAgeLabel(ageMs: Long): String {
    val seconds = (ageMs.coerceAtLeast(0L) / 1000L).toInt()
    return when {
        seconds < 2 -> "WiFi position \u00b7 just read"
        else -> "WiFi position \u00b7 $seconds s old"
    }
}

/** Which radios have carried this drone, as the row says it. */
fun droneTransportLabel(viaBluetooth: Boolean, viaWifi: Boolean): String = when {
    viaBluetooth && viaWifi -> "heard on Bluetooth and WiFi"
    viaWifi -> "heard on WiFi"
    else -> "heard on Bluetooth"
}
