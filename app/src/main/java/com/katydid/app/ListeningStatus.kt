package com.katydid.app

/**
 * Whether the app is actually listening, and if not, exactly why.
 *
 * ## Why this exists
 *
 * The Scan screen used to decide this from `RadioScanState.scanning`, which
 * follows the 8 s on / 7 s off duty cycle. That produced two opposite lies in
 * the same build:
 *
 *  - "Scanning is paused" for seven seconds in every fifteen, on a scan that
 *    was working perfectly;
 *  - then, once that branch was removed, an unconditional "Listening." that
 *    kept claiming to listen with Bluetooth switched off, permission denied,
 *    or the scan refused by the platform.
 *
 * Neither the duty cycle nor a blanket string can answer the question. The
 * answer depends on the *radios*, so it is derived from them here, once, and
 * the subline, the chip and the icon all read this single value. They cannot
 * disagree because there is nothing left to disagree with.
 *
 * Pure logic on purpose: no Compose, no Android, no scanner. Every case below
 * is reachable in a unit test.
 */
enum class ListeningKind {
    /** Both radios are usable. The rest phase of the duty cycle is still this. */
    LISTENING,

    /** One radio is usable and the other is not. The message names which. */
    PARTIAL,

    /** Nothing is being received at all. */
    NOT_LISTENING,
}

data class ListeningStatus(
    val kind: ListeningKind,
    /** One line, already written for the user. */
    val message: String,
) {
    val listening: Boolean get() = kind != ListeningKind.NOT_LISTENING

    /** The short form for the chip. */
    val chipLabel: String
        get() = when (kind) {
            ListeningKind.LISTENING -> "listening"
            ListeningKind.PARTIAL -> "partly listening"
            ListeningKind.NOT_LISTENING -> "not listening"
        }
}

/**
 * Why one radio cannot be used, in words, or null when it can.
 *
 * [radio] is the user-facing name, so the caller passes "Bluetooth" or "WiFi"
 * rather than this guessing from an enum.
 */
internal fun radioFault(radio: String, availability: RadioAvailability, failed: Boolean): String? =
    when {
        availability == RadioAvailability.UNSUPPORTED -> "this phone has no $radio scanner"
        availability == RadioAvailability.NEEDS_PERMISSION -> "$radio permission is denied"
        availability == RadioAvailability.RADIO_OFF -> "$radio is off"
        // A refusal from the platform. Distinct from the rest phase: this is
        // start() coming back false, not the gap between windows.
        failed -> "the $radio scan was refused"
        else -> null
    }

/**
 * The single listening signal.
 *
 * @param bluetoothFailed true when the platform refused the Bluetooth scan,
 *   which is NOT the same as the rest phase between scan windows.
 */
fun resolveListening(
    bluetooth: RadioAvailability,
    wifi: RadioAvailability,
    bluetoothFailed: Boolean = false,
    wifiFailed: Boolean = false,
): ListeningStatus {
    val bluetoothProblem = radioFault("Bluetooth", bluetooth, bluetoothFailed)
    val wifiProblem = radioFault("WiFi", wifi, wifiFailed)

    return when {
        bluetoothProblem == null && wifiProblem == null -> ListeningStatus(
            kind = ListeningKind.LISTENING,
            // The caveat rides along even when everything works, because
            // "listening" is not "nothing is there".
            message = "Listening. Some devices stay silent or can't be identified.",
        )

        // Both broken: say BOTH, always.
        //
        // There is deliberately no de-duplication here. Each fault names its
        // own radio ("Bluetooth is off", "WiFi is off"), so two faults are
        // never the same string even when they are the same kind of problem -
        // and collapsing them to one would hide a whole radio. Fixing one
        // still leaves the user half deaf, and body cameras are found over
        // Bluetooth, so which radio is dead is the part that matters.
        bluetoothProblem != null && wifiProblem != null -> ListeningStatus(
            kind = ListeningKind.NOT_LISTENING,
            message = "Not listening: $bluetoothProblem, and $wifiProblem",
        )

        // Exactly one works. Name the one that does AND the one that does
        // not: "listening" alone would hide a whole radio's worth of blind
        // spot, and body cameras are found over Bluetooth.
        bluetoothProblem != null -> ListeningStatus(
            kind = ListeningKind.PARTIAL,
            message = "Listening on WiFi only: $bluetoothProblem.",
        )

        else -> ListeningStatus(
            kind = ListeningKind.PARTIAL,
            message = "Listening on Bluetooth only: $wifiProblem.",
        )
    }
}
