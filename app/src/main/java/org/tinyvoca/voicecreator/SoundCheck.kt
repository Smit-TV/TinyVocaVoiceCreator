package org.tinyvoca.voicecreator

import java.io.File
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/** Whether a recording is good enough to learn a voice from. Only the sound is measured: not whether the right words were said. */
object SoundCheck {
    /** [again]: the recording should be made again; the others are only hints. */
    enum class Problem(val again: Boolean) {
        NO_SPEECH(true), TOO_QUIET(true), TOO_LOUD(true), NOISY(true), SOME_NOISE(false),
        START_CUT(true), END_CUT(true), TOO_SHORT(true), TOO_LONG(false),
    }

    /** Levels in dB below the loudest possible sound; [length]: seconds from the first to the last sound of the speech. */
    class Result(val speech: Float, val noise: Float, val length: Float, val problems: List<Problem>)

    /** Where the speech is, in frames of 20 ms; [free]: what is around it up to a tap on the screen, or to the ends. */
    class Speech(val level: Float, val noise: Float, val border: Float, val first: Int, val last: Int, val free: IntRange)

    /** null when there is none. */
    fun speech(levels: FloatArray): Speech? {
        if (levels.size < 5) return null
        val sorted = levels.sortedArray()
        val noise = sorted[sorted.size / 20]           // the quietest moments: pauses, and the closed lips of a "p"
        val level = sorted[sorted.size * 9 / 10]
        if (level < -55) return null
        val border = noise + .4f * (level - noise)
        val sounds = ArrayList<IntRange>()
        for (i in levels.indices) if (levels[i] > border) {
            if (sounds.isNotEmpty() && sounds.last().last == i - 1) sounds[sounds.lastIndex] = sounds.last().first..i else sounds.add(i..i)
        }
        // A short sound far from the others, at the beginning or the end, is a finger on the screen
        fun tap(sound: IntRange, gap: Int) = sound.last - sound.first < 4 && gap >= 8
        var free = levels.indices
        while (sounds.size > 1 && tap(sounds[0], sounds[1].first - sounds[0].last)) free = sounds.removeAt(0).last + 2..free.last
        while (sounds.size > 1 && tap(sounds.last(), sounds.last().first - sounds[sounds.size - 2].last)) free = free.first..sounds.removeAt(sounds.lastIndex).first - 2
        return if (sounds.isEmpty()) null else Speech(level, noise, border, sounds.first().first, sounds.last().last, free)
    }

    fun check(file: File, text: String): Result = check(Wav.samples(file), Wav.RATE, text)

    fun check(samples: ShortArray, rate: Int, text: String): Result {
        val levels = levels(samples, rate)
        val found = speech(levels) ?: return Result(SILENCE, SILENCE, 0f, listOf(Problem.NO_SPEECH))
        val speech = found.level
        val noise = found.noise
        val border = found.border
        val length = (found.last - found.first + 1) * .02f
        fun mostlySpeech(part: List<Float>) = part.count { it > border } >= part.size * .7f  // a tap on the screen is shorter
        val letters = text.count { it.isLetterOrDigit() } + text.count { it in '\u3040'..'\u9fff' || it in '\uac00'..'\ud7a3' }  // a Chinese, Japanese or Korean sign takes longer
        val above = speech - noise
        val problems = buildList {
            if (speech < -45) add(Problem.TOO_QUIET)
            if (cutTops(samples) >= 10) add(Problem.TOO_LOUD)
            if (above < 15) add(Problem.NOISY) else if (above < 25) add(Problem.SOME_NOISE)
            if (above >= 15) {  // in loud noise nobody knows where the speech is
                if (mostlySpeech(levels.take(5))) add(Problem.START_CUT)
                if (mostlySpeech(levels.takeLast(10))) add(Problem.END_CUT)
                if (length < letters / 30f) add(Problem.TOO_SHORT)
                if (length > letters / 5f + 3) add(Problem.TOO_LONG)
            }
        }
        return Result(speech, noise, length, problems)
    }

    /** The level of every 20 ms, without the rumble that phones pick up from the hand: [Processor] takes that out. */
    fun levels(samples: ShortArray, rate: Int): FloatArray {
        val frame = rate / 50
        val sound = Processor.withoutRumble(samples, rate, 0, samples.size)
        return FloatArray(samples.size / frame) { f ->
            var sum = 0.0
            for (i in f * frame until (f + 1) * frame) sum += sound[i] * sound[i]
            (20 * log10(sqrt(sum / frame) / 32768 + 1e-6)).toFloat()
        }
    }

    /** How often the sound was louder than the microphone can record: several samples in a row at the very top. */
    private fun cutTops(samples: ShortArray): Int {
        var tops = 0
        var row = 0
        for (s in samples) {
            row = if (abs(s.toInt()) >= 32400) row + 1 else 0
            if (row == 3) tops++
        }
        return tops
    }

    private const val SILENCE = -120f
}
