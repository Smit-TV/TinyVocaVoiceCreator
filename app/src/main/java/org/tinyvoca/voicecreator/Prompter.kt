package org.tinyvoca.voicecreator

import android.content.Context
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.MissingResourceException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Reads a sentence aloud with the app Tiny Voca Fast, whatever the phone's own speech engine is. Used from the main thread. */
class Prompter(private val context: Context) {
    enum class Problem { NOT_INSTALLED, NO_VOICE, FAILED }

    private var engine: TextToSpeech? = null
    private var number = 0
    @Volatile private var waiting: Pair<String, CancellableContinuation<Boolean>>? = null

    private val connecting = Mutex()

    /** Starts the engine, which takes a while the first time, so that it is ready when it is asked. */
    suspend fun prepare() { if (installed()) connected() }

    private suspend fun connected() = connecting.withLock { engine ?: connect() }

    /** Comes back when the sentence has been read; null when all went well. */
    suspend fun speak(text: String, tag: String): Problem? {
        // Without this Android would quietly take another engine
        if (!installed()) { close(); return Problem.NOT_INSTALLED }
        val locale = Locale.forLanguageTag(tag)
        repeat(2) {  // the second time with a new connection: the engine may have been updated or stopped meanwhile
            val tts = connected() ?: return Problem.FAILED
            val voices = runCatching { tts.voices }.getOrNull()
            if (voices != null) {
                if (voices.none { iso(it.locale) == iso(locale) }) return Problem.NO_VOICE
                if (tts.setLanguage(locale) >= TextToSpeech.LANG_AVAILABLE && read(tts, text)) return null
            }
            close()
        }
        return Problem.FAILED
    }

    private suspend fun read(tts: TextToSpeech, text: String): Boolean = suspendCancellableCoroutine { going ->
        val id = "sentence-${++number}"
        waiting = id to going
        going.invokeOnCancellation { runCatching { tts.stop() } }
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) != TextToSpeech.SUCCESS) end(id, false)
    }

    private fun end(id: String?, read: Boolean) {
        val (current, going) = waiting ?: return
        if (current != id) return
        waiting = null
        if (going.isActive) going.resume(read)
    }

    private suspend fun connect(): TextToSpeech? {
        var tts: TextToSpeech? = null
        val ready = withTimeoutOrNull(45_000) {
            suspendCancellableCoroutine { going ->
                tts = TextToSpeech(context, { if (going.isActive) going.resume(it == TextToSpeech.SUCCESS) }, PACKAGE)
                going.invokeOnCancellation { tts?.shutdown() }
            }
        }
        if (ready != true) { tts?.shutdown(); return null }
        tts!!.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit
            override fun onDone(id: String?) = end(id, true)
            override fun onStop(id: String?, interrupted: Boolean) = end(id, true)
            @Deprecated("Deprecated in Java") override fun onError(id: String?) = end(id, false)
        })
        engine = tts
        return tts
    }

    private fun installed() = try {
        context.packageManager.getApplicationInfo(PACKAGE, 0).enabled
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private fun iso(locale: Locale) = try { locale.isO3Language } catch (_: MissingResourceException) { locale.language }

    fun close() {
        engine?.shutdown()
        engine = null
    }

    companion object {
        const val PACKAGE = "org.tinyvoca.fast"
        const val DOWNLOAD = "https://github.com/Smit-TV/TinyVocaAndroid/releases/latest"
    }
}
