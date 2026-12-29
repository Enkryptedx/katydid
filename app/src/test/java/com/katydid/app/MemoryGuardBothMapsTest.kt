package com.katydid.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The memory guard releases BOTH maps and never touches the scan. */
class MemoryGuardBothMapsTest {

    @Test
    fun `the release handler drops the new map and re-keys the old one`() {
        val main = File("src/main/java/com/katydid/app/MainActivity.kt").readText()
        val handler = main.substring(main.indexOf("LaunchedEffect(radio.memoryPressureNotice)"))
            .let { it.substring(0, it.indexOf("\n    }\n") + 7) }
        // The new map is dropped for the session (mapFellBack), never by flipping the setting.
        assertTrue(handler.contains("mapFellBack = \"the memory guard released it\""))
        assertTrue(handler.contains("mapRelease++"))
        assertTrue(handler.contains("clearBitmapPool()"))
        // Nothing in the handler touches the radio scan.
        assertTrue(!handler.contains("bluetooth.stop") && !handler.contains("running =") && !handler.contains("scan"))
        // And the whole OsmMap composable is keyed on the release counter,
        // so its AndroidView and DisposableEffects are torn down and rebuilt.
        assertTrue(main.contains("androidx.compose.runtime.key(mapRelease) {"))
    }
}
