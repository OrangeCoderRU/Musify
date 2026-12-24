package max.sab.musify

import max.sab.musify.ui.viewmodel.averageBitrate
import max.sab.musify.ui.viewmodel.formatBitrate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioBitrateTest {
    @Test
    fun calculatesAverageBitrateFromFileSizeAndDuration() {
        assertEquals(1_411_200, averageBitrate(sizeBytes = 35_280_000, durationMs = 200_000))
    }

    @Test
    fun returnsNullWhenBitrateCannotBeCalculated() {
        assertNull(averageBitrate(sizeBytes = 0, durationMs = 200_000))
        assertNull(averageBitrate(sizeBytes = 35_280_000, durationMs = 0))
    }

    @Test
    fun formatsBitrateAsRoundedKilobitsPerSecond() {
        assertEquals("320 кбит/с", formatBitrate(320_000))
        assertEquals("1411 кбит/с", formatBitrate(1_411_200))
    }
}
