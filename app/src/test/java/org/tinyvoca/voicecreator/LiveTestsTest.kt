package org.tinyvoca.voicecreator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTestsTest {
    @Test
    fun identifiesLiveAudioLines() {
        assertTrue(LiveTests.isSound("""TEST {"step":3000,"file":"test-3000-1.ogg","part":0,"of":1,"data":"AAAA"}"""))
        assertFalse(LiveTests.isSound("Step 3000 of 10000, about 45 minutes left"))
        assertFalse(LiveTests.isSound("TEST something else"))
        assertFalse(LiveTests.isSound(""))
    }

    @Test
    fun ignoresNonAudioLines() {
        assertTrue(LiveTests.read(listOf("ordinary log line", "Step 3000 of 10000", "")).isEmpty())
    }

    @Test
    fun wavHeaderHasExpectedStructureAndLength() {
        val pcmBytes = 96_000
        val header = Wav.header(pcmBytes)
        assertEquals(Wav.HEADER, header.size)
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVEfmt ", String(header, 8, 8, Charsets.US_ASCII))
        assertEquals("data", String(header, 36, 4, Charsets.US_ASCII))
    }
}
