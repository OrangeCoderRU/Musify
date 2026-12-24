package max.sab.musify

import max.sab.musify.ui.components.formatDuration
import org.junit.Assert.assertEquals
import org.junit.Test

class FormattersTest {
    @Test
    fun formatsTrackDurationFromManifest() {
        assertEquals("3:54", formatDuration(234_000))
        assertEquals("1:01:01", formatDuration(3_661_000))
    }
}
