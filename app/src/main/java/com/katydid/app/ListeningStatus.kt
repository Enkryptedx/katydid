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

    /**
     * Deliberately stopped while something else needs the radio.
     *
     * Only the Deep scan's Bluetooth Classic inquiry does this. Distinct from
     * NOT_LISTENING because nothing is broken and the user asked for it, and
     * distinct from LISTENING because - the whole point - nothing is being
     * received. The duty cycle does NOT reach this state; its 7 s rest phase
     * is still LISTENING, which is the lie this enum was created to kill.
     */
    PAUSED,
}

data class ListeningStatus(
    val kind: ListeningKind,
    /** One line, already written for the user. */
    val message: String,
) {
    /**
     * Whether anything is actually being received.
     *
     * PAUSED counts as NOT listening. It is deliberate and brief, but a
     * screen that treats it as listening is claiming coverage the radio is
     * not providing - and the Deep scan holds the Bluetooth radio, which is
     * where body cameras are found.
     */
    val listening: Boolean
        get() = kind == ListeningKind.LISTENING || kind == ListeningKind.PARTIAL

    /** The short form for the chip. */
    val chipLabel: String
        get() = when (kind) {
            ListeningKind.LISTENING -> "listening"
            ListeningKind.PARTIAL -> "partly listening"
            ListeningKind.NOT_LISTENING -> "not listening"
            ListeningKind.PAUSED -> "paused"
        }
}

/**
 * What one radio's availability is, from four facts about it.
 *
 * ## The order is the whole content of this function
 *
 * `hasResults` exists to beat the PERMISSION prediction: a radio that is
 * demonstrably producing devices must not sit under a "Permission needed - tap
 * to allow scanning" button while the list below it fills up.
 *
 * It was written above every other case, which quietly made it beat the
 * radio-off check too. Switching a radio off leaves the last results on screen
 * - they linger for RADIO_FORGET_MS and are not cleared until the next prune -
 * so the app went on reporting READY, and therefore "listening", over a radio
 * the user had just switched off. The one fault they can fix instantly was the
 * one it hid.
 *
 * Results prove a scan WAS working. Only the radio can say whether it still
 * is, so it is asked first.
 *
 * Extracted from the two scanner-specific resolvers so the order is reachable
 * in a unit test rather than only through a Composable holding two real radios.
 */
fun resolveRadioAvailability(
    supported: Boolean,
    enabled: Boolean,
    hasResults: Boolean,
    permitted: Boolean,
): RadioAvailability = when {
    !supported -> RadioAvailability.UNSUPPORTED
    // Off is off, whatever is still in the list.
    !enabled -> RadioAvailability.RADIO_OFF
    hasResults -> RadioAvailability.READY
    !permitted -> RadioAvailability.NEEDS_PERMISSION
    else -> RadioAvailability.READY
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
 * @param paused true while the live scan is deliberately stopped because
 *   something else needs the radio - today, only the Deep scan's Classic
 *   inquiry. Checked FIRST and reported as its own state: while it holds the
 *   radio nothing is being received, so "listening" would be false whatever
 *   the radios' own availability says.
 */
fun resolveListening(
    bluetooth: RadioAvailability,
    wifi: RadioAvailability,
    bluetoothFailed: Boolean = false,
    wifiFailed: Boolean = false,
    paused: Boolean = false,
): ListeningStatus {
    if (paused) {
        return ListeningStatus(
            kind = ListeningKind.PAUSED,
            // Says what stopped it and that it comes back on its own, so a
            // user who sees this is not sent hunting for a broken radio.
            message = "Paused while the deep scan uses the radio. " +
                "Listening resumes when it finishes.",
        )
    }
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
