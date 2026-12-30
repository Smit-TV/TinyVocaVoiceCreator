package org.tinyvoca.voicecreator

import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Makes a recording ready for training: rumble taken out, the pauses before and after the speech cut, and all recordings
 * equally loud. The noise in it is left alone, and so is the file: this gives a changed copy.
 */
object Processor {
    fun process(file: File): ByteArray {
        val sound = process(Wav.samples(file), Wav.RATE)
        return Wav.bytes(sound)
    }

    fun process(samples: ShortArray, rate: Int): ShortArray {
        val levels = SoundCheck.levels(samples, rate)
        val speech = SoundCheck.speech(levels) ?: return samples  // nothing to go by
        val frame = rate / 50
        // The more noise, the harder it is to say where quiet consonants end: then less is cut, or nothing
        val above = speech.level - speech.noise
        val kept = if (above >= 25) 12 else 25  // frames of 20 ms before and after the speech
        val from = if (above < 20) 0 else maxOf(speech.first - kept, speech.free.first, 0) * frame
        val to = if (above < 20) samples.size else minOf((minOf(speech.last + kept, speech.free.last) + 1) * frame, samples.size)
        val sound = withoutRumble(samples, rate, from, to)

        val peak = sound.maxOf { abs(it) }
        val gain = minOf(10f.pow((LOUDNESS - speech.level) / 20), 10f.pow(MOST / 20), if (peak > 0) PEAK / peak else 1f)
        val fade = rate / 200  // 5 ms, against a click where it was cut
        return ShortArray(sound.size) { i ->
            val edge = minOf(1f, (i + 1f) / fade, (sound.size - i).toFloat() / fade)
            (sound[i] * gain * edge).roundToInt().coerceIn(-32768, 32767).toShort()
        }
    }

    /** A second-order high-pass at 60 Hz: below the deepest voices. It starts at the beginning, to be settled where the kept part begins. */
    internal fun withoutRumble(x: ShortArray, rate: Int, from: Int, to: Int): FloatArray {
        val w = 2 * PI * 60 / rate
        val alpha = sin(w) / sqrt(2.0)
        val a0 = 1 + alpha
        val b0 = (1 + cos(w)) / 2 / a0; val b1 = -(1 + cos(w)) / a0
        val a1 = -2 * cos(w) / a0; val a2 = (1 - alpha) / a0
        val first = x.firstOrNull()?.toDouble() ?: 0.0  // as if it had been like this for ever: no click from a constant offset
        var x1 = first; var x2 = first; var y1 = 0.0; var y2 = 0.0
        val out = FloatArray(to - from)
        for (i in 0 until to) {
            val y = b0 * x[i] + b1 * x1 + b0 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x[i].toDouble(); y2 = y1; y1 = y
            if (i >= from) out[i - from] = y.toFloat()
        }
        return out
    }

    private const val LOUDNESS = -20f    // dB, the level SoundCheck calls "speech"
    private const val MOST = 24f         // dB
    private const val PEAK = 29200f      // 1 dB below the loudest possible sound
}
