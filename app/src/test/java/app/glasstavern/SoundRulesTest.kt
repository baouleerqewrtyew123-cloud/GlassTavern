package app.glasstavern

import org.junit.Test
import org.junit.Assert.*

class SoundRulesTest {
    @Test fun extAndTitle() {
        assertEquals("mp3", SoundRules.ext("Wind.MP3"))
        assertNull(SoundRules.ext("virus.exe"))
        assertNull(SoundRules.ext("noext"))
        assertEquals("Wind", SoundRules.title("Wind.mp3"))
    }

    @Test fun clampHandlesNaN() {
        assertEquals(1f, SoundRules.clamp(5f), 0f)
        assertEquals(0f, SoundRules.clamp(-1f), 0f)
        assertEquals(0.5f, SoundRules.clamp(Float.NaN), 0f)
    }

    @Test fun nextAndPrev() {
        assertEquals(-1, SoundRules.next(0, 0, false, 1))
        assertEquals(0, SoundRules.next(-1, 3, false, 1))
        assertEquals(0, SoundRules.next(2, 3, false, 1))
        assertEquals(2, SoundRules.prev(0, 3))
        assertEquals(0, SoundRules.prev(1, 3))
        for (r in 0..20) assertNotEquals(1, SoundRules.next(1, 4, true, r))
    }

    @Test fun normalizeScalesToPercentile() {
        val loud = FloatArray(100) { if (it == 99) 10f else 1f }
        val out = SoundAnalyzer.normalize(listOf(loud, FloatArray(100)))!!
        assertEquals(1f, out[0][0], 0.001f)
        assertEquals(1f, out[0][99], 0.001f)
        assertEquals(0f, out[1][5], 0f)
        assertNull(SoundAnalyzer.normalize(listOf(FloatArray(2))))
    }
}
