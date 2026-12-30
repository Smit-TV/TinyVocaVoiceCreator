package org.tinyvoca.voicecreator

import java.util.Base64
import org.json.JSONObject

/** Kaggle gives a script's files out only when it ends, so test sentences come in lines of its log: `TEST {step, file, text, part, of, data}`. */
object LiveTests {
    class Found(val step: Int, val text: String, val file: String, val sound: ByteArray)

    private const val MARK = "TEST {"
    private val NAME = Regex("test-\\d+-\\d+\\.ogg")  // the name becomes a file on the phone

    /** Such lines are nothing to read. */
    fun isSound(line: String) = line.startsWith(MARK)

    /** Only sentences whose parts are all there; the end of a log may still be on its way. */
    fun read(lines: List<String>): List<Found> =
        lines.filter(::isSound).mapNotNull { runCatching { JSONObject(it.substring(MARK.length - 1)) }.getOrNull() }.groupBy { it.optString("file") }.mapNotNull { (file, parts) ->
            runCatching {
                val all = parts.associateBy { it.getInt("part") }
                val first = parts.first()
                check(NAME.matches(file))
                Found(first.getInt("step"), first.getString("text"), file, Base64.getDecoder().decode((0 until first.getInt("of")).joinToString("") { all.getValue(it).getString("data") }))
            }.getOrNull()
        }
}
