package com.katydid.maptest

/**
 * The camera families, copied EXACTLY from the real app.
 *
 * Labels, order and colours are transcribed from
 * `app/src/main/java/com/katydid/app/CameraData.kt` and `Tuning.kt` on
 * `stage1-compose-scaffold`, read with `git show` rather than from memory. If
 * the prototype rendered different colours or merged two families, Charlie
 * would be judging a map that does not match the app it is meant to inform.
 *
 * `alerts` is carried across for completeness even though this prototype never
 * alerts - it is here so the enum is a faithful copy rather than a lookalike.
 *
 * Colours as ARGB ints rather than Compose `Color`, because this module has no
 * Compose dependency.
 */
enum class CameraKind(
    val label: String,
    val shortLabel: String,
    val colorArgb: Int,
    val alerts: Boolean = true,
) {
    ALPR("Plate reader (ALPR)", "plate readers", 0xFFFFB020.toInt()),
    CAMERA("Camera", "cameras", 0xFF22D3EE.toInt()),
    GUNSHOT("Gunshot detector", "gunshot detectors", 0xFFF472B6.toInt()),
    SPEED("Speed camera", "speed cameras", 0xFF8B5CF6.toInt(), alerts = false),
    RED_LIGHT("Red-light camera", "red-light cameras", 0xFFA3E635.toInt(), alerts = false),
    TRAFFIC("Traffic / road-monitoring camera", "traffic cams", 0xFF5B7A99.toInt(), alerts = false),
    OTHER("Other / unspecified", "other", 0xFFB9C2CC.toInt()),
    ;

    /** `#RRGGBB` for style JSON and layer properties. */
    val colorHex: String get() = String.format("#%06X", colorArgb and 0xFFFFFF)
}

/**
 * Sorts one raw `type` string into a [CameraKind].
 *
 * **This is a verbatim copy of `classifyCameraType` from the real app**, read
 * off `stage1-compose-scaffold`. The rule order is load-bearing and is
 * reproduced exactly:
 *
 *  - plate-reader and gunshot tests run BEFORE the generic camera test, because
 *    `ALPR;camera` is a plate reader that also happens to be a camera;
 *  - the three reserved strings (`red_light_camera`, `speed_camera`,
 *    `traffic_monitoring_camera`) are tested before the generic `camera` rule,
 *    because each contains the word "camera" and would otherwise be swallowed;
 *  - `traffic_monitoring_camera` is matched with `contains`, so the state-source
 *    suffix form (`traffic_monitoring_camera:KYTC`) also lands in TRAFFIC.
 *
 * Do not "tidy" this into a `when`: the overlapping substrings mean order is
 * the logic.
 */
fun classifyCameraType(type: String?): CameraKind {
    val value = type?.lowercase()?.trim()
    if (value.isNullOrEmpty()) return CameraKind.OTHER
    if (value.contains("alpr") || value.contains("alrp") || value.contains("anpr")) {
        return CameraKind.ALPR
    }
    if (value.contains("gunshot") || value.contains("gun_shot") ||
        value.contains("gun shot") || value.contains("gun-shot") ||
        value.contains("shotspotter") || value.contains("shot_spotter") ||
        value.contains("shot spotter") || value.contains("gunfire") ||
        value.contains("acoustic_detection")
    ) {
        return CameraKind.GUNSHOT
    }
    if (value.contains("red_light_camera")) return CameraKind.RED_LIGHT
    if (value.contains("speed_camera")) return CameraKind.SPEED
    if (value.contains("traffic_monitoring_camera")) return CameraKind.TRAFFIC
    if (value.contains("camera") || value.contains("webcam") ||
        value.contains("ptz") || value.contains("pan tilt zoom") ||
        value.contains("red_light") || value.contains("traffic")
    ) {
        return CameraKind.CAMERA
    }
    return CameraKind.OTHER
}
