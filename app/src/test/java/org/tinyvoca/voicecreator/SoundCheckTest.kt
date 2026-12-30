package org.tinyvoca.voicecreator

import java.io.File
import java.util.Random
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.tinyvoca.voicecreator.SoundCheck.Problem

class SoundCheckTest {
    private val text = "Она подошла к окну и долго смотрела на дождь."

    /** Something like speech: a tone in syllables, with silence around it, in noise. Levels in dB. */
    private fun speech(level: Double = -25.0, noise: Double = -65.0, lead: Double = .5, tail: Double = .5, seconds: Double = 2.6): ShortArray {
        val random = Random(1)
        return ShortArray(((lead + seconds + tail) * Wav.RATE).toInt()) { i ->
            val t = i / Wav.RATE.toDouble() - lead
            val on = t in 0.0..seconds && t % .25 < .2
            val x = (if (on) sin(2 * PI * 200 * t) * 1.414 * 10.0.pow(level / 20) else 0.0) + random.nextGaussian() * 10.0.pow(noise / 20)
            (x * 32768).coerceIn(-32768.0, 32767.0).toInt().toShort()
        }
    }

    private fun problems(samples: ShortArray, read: String = text) = SoundCheck.check(samples, Wav.RATE, read).problems

    @Test
    fun findsWhatIsWrong() {
        assertEquals(emptyList<Problem>(), problems(speech()))
        assertEquals(listOf(Problem.NO_SPEECH), problems(ShortArray(0)))
        assertEquals(listOf(Problem.NO_SPEECH), problems(ShortArray(Wav.RATE * 2)))
        assertEquals(listOf(Problem.NO_SPEECH), problems(speech(level = -90.0)))
        assertEquals(listOf(Problem.TOO_QUIET), problems(speech(level = -50.0, noise = -85.0)))
        assertEquals(listOf(Problem.TOO_LOUD), problems(speech(level = 3.0)))
        assertEquals(listOf(Problem.NOISY), problems(speech(noise = -35.0)))
        assertEquals(listOf(Problem.SOME_NOISE), problems(speech(noise = -45.0)))
        assertEquals(listOf(Problem.START_CUT), problems(speech(lead = 0.0)))
        assertEquals(listOf(Problem.END_CUT), problems(speech(tail = 0.0, seconds = 2.7)))
        assertEquals(listOf(Problem.TOO_SHORT), problems(speech(seconds = .7)))
        assertEquals(listOf(Problem.TOO_LONG), problems(speech(seconds = 13.0)))
        assertEquals(emptyList<Problem>(), problems(speech(seconds = .2), "Б."))
    }

    @Test
    fun aTapAtTheEndIsNoSpeech() {
        val sound = speech()
        for (i in sound.size - 2000 until sound.size - 800) sound[i] = 9000
        assertEquals(emptyList<Problem>(), problems(sound))
    }

    /** Real recordings, for setting the limits. Only when asked: CHECK_SAMPLES=a folder with name.wav (16 bit, 48 kHz, 44 bytes of header) and name.txt */
    @Test
    fun realRecordings() {
        val folder = System.getenv("CHECK_SAMPLES")
        assumeTrue(folder != null)
        val out = File(folder!!, "result.tsv").printWriter()
        val cuts = File(folder, "cuts.tsv").printWriter()
        for (f in File(folder).listFiles()!!.filter { it.extension == "wav" }.sorted()) {
            val r = SoundCheck.check(f, File(f.path.removeSuffix("wav") + "txt").readText())
            val all = Wav.samples(f); val speech = SoundCheck.speech(SoundCheck.levels(all, Wav.RATE))
            val p = Processor.process(all, Wav.RATE); val after = SoundCheck.speech(SoundCheck.levels(p, Wav.RATE))
            if (speech != null) cuts.println("${f.nameWithoutExtension}\t${(maxOf(speech.first - 12, speech.free.first, 0)) * .02}\t${(all.size - p.size) / 48000.0}\t${speech.level}\t${after?.level}\t${p.maxOf { kotlin.math.abs(it.toInt()) }}")
            out.println("${f.nameWithoutExtension}\t${r.speech}\t${r.noise}\t${r.length}\t${r.problems.joinToString(" ")}")
        }
        cuts.close()
        out.close()
        assertTrue(true)
    }

    @Test
    fun processingCutsPausesAndTapsAndEvensTheLoudness() {
        fun level(x: ShortArray) = SoundCheck.speech(SoundCheck.levels(x, Wav.RATE))!!.level
        for (loud in listOf(-40.0, -25.0, -14.0)) {
            val sound = speech(level = loud, noise = -75.0, lead = 1.5, tail = 2.0)
            for (i in 0 until 4000) sound[sound.size - 24000 + i] = (20000 * kotlin.math.exp(-i / 300.0) * sin(2 * PI * 1000 * i / Wav.RATE)).toInt().toShort()  // the finger on Stop
            for (i in sound.indices) sound[i] = (sound[i] + 400 * sin(2 * PI * 15 * i / Wav.RATE)).toInt().coerceIn(-32768, 32767).toShort()  // rumble
            val done = Processor.process(sound, Wav.RATE)
            assertEquals(2.6 + .48, done.size / Wav.RATE.toDouble(), .1)
            assertEquals(-20f, level(done), 1.5f)
            assertTrue(done.maxOf { kotlin.math.abs(it.toInt()) } <= 29300)
            assertTrue("rumble is left", done.take(4800).drop(500).all { kotlin.math.abs(it.toInt()) < 60 * 10.0.pow((-20 - loud) / 20) })
        }
        val silence = ShortArray(Wav.RATE)
        assertTrue(Processor.process(silence, Wav.RATE).contentEquals(silence))
        assertEquals(0, Processor.process(ShortArray(0), Wav.RATE).size)
    }
}
