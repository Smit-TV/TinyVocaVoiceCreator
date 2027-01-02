package org.tinyvoca.voicecreator

import android.annotation.SuppressLint
import android.app.Application
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.ToneGenerator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Records and plays the sentences. Outlives a rotation; one thing happens at a time. */
class Recorder(app: Application) : AndroidViewModel(app) {
    enum class State { IDLE, GET_READY, RECORDING, PLAYING, SPEAKING }

    /** The recording that is played as it is, or its changed copy. */
    enum class Version { PROCESSED, ORIGINAL }

    var playing by mutableStateOf<Version?>(null); private set
    var state by mutableStateOf(State.IDLE); private set
    var failed by mutableStateOf(false); private set
    /** Goes up when a recording was made: what is read from the files has to be read again. */
    var changes by mutableIntStateOf(0); private set

    /** Why the sentence could not be read aloud, until the user has seen it. */
    var unread by mutableStateOf<Prompter.Problem?>(null)

    /** Another sound ended the last recording: the user has to know that it must be repeated. */
    var interrupted by mutableStateOf(false)

    private val prompter = Prompter(app)
    private val audioManager = app.getSystemService(AudioManager::class.java)
    private var focusRequest: AudioFocusRequest? = null
    private var job: Job? = null
    private var player: MediaPlayer? = null

    private fun requestFocus() {
        abandonFocus()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    // An alarm or a call would be heard in the recording, so it is thrown away; the one before it stays
                    val recording = state == State.GET_READY || state == State.RECORDING
                    stop()
                    interrupted = recording
                }
            }
            .build()
        focusRequest = req
        audioManager?.requestAudioFocus(req)
    }

    private fun abandonFocus() {
        focusRequest?.let { audioManager?.abandonAudioFocusRequest(it) }
        focusRequest = null
    }

    fun deleteRecording(file: File) {
        stop()
        if (file.exists()) file.delete()
        val files = originals.getStringSet("files", emptySet())!!
        if (name(file) in files) originals.edit().putStringSet("files", files - name(file)).apply()
        changes++
    }

    fun sentences(language: Language): List<String> =
        getApplication<Application>().assets.open("sentences/${language.tag}.txt").bufferedReader().use { it.readLines() }.filter { it.isNotBlank() }

    fun file(voice: Voice, sentence: Int) = File(getApplication<Application>().filesDir, "recordings/${voice.id}/%05d.wav".format(java.util.Locale.ROOT, sentence + 1))

    /** Sentences the user doesn't want to read. */
    fun skipped(voice: Voice): Set<Int> = skips.getStringSet(voice.id, emptySet())!!.mapTo(HashSet()) { it.toInt() }

    fun skip(voice: Voice, sentence: Int) {
        stop()
        skips.edit().putStringSet(voice.id, (skipped(voice) + sentence).mapTo(HashSet()) { it.toString() }).apply()
        changes++
    }

    /** After its voice was deleted. */
    fun forget(voice: Voice) {
        stop()
        skips.edit().remove(voice.id).apply()
        originals.edit().putStringSet("files", originals.getStringSet("files", emptySet())!!.filterTo(HashSet()) { !it.startsWith("${voice.id}/") }).apply()
        changes++
    }

    private val skips = app.getSharedPreferences("skipped", android.content.Context.MODE_PRIVATE)

    /** The beep comes after a moment, so that a screen reader has finished with the button; the recording starts after the beep. */
    @SuppressLint("MissingPermission")  // the screen asks for it before
    fun record(target: File) {
        stop()
        failed = false
        interrupted = false
        requestFocus()
        state = State.GET_READY
        val before = job
        job = viewModelScope.launch {
            before?.join()
            val part = File(target.path + ".part")
            var kept = false
            try {
                delay(1500)
                runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull()?.let {
                    it.startTone(ToneGenerator.TONE_PROP_BEEP, 120); delay(500); it.release()  // the microphone must not hear the beep
                }
                kept = withContext(Dispatchers.IO) { capture(part) { state = State.RECORDING } }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Logs.add("recording failed", e)
                failed = true
            } finally {
                if (kept && part.renameTo(target)) { choose(target, Version.PROCESSED); changes++ } else part.delete()
                if (job === coroutineContext[Job]) { abandonFocus(); state = State.IDLE }
            }
        }
    }

    /** Writes until [finish] is called; false when nothing was heard at all. */
    @SuppressLint("MissingPermission")
    private suspend fun capture(part: File, started: () -> Unit): Boolean {
        part.parentFile?.mkdirs()
        val size = maxOf(AudioRecord.getMinBufferSize(Wav.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), Wav.RATE / 5)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Wav.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size * 4)
        try {
            check(mic.state == AudioRecord.STATE_INITIALIZED)
            finishing = false
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
            withContext(Dispatchers.Main) { started() }
            val buffer = ByteArray(Wav.RATE / 10)  // 50 ms
            part.outputStream().buffered().use { out ->
                out.write(ByteArray(Wav.HEADER))
                var left = LONGEST * Wav.RATE * 2
                var emptyReads = 0
                while (!finishing && left > 0) {
                    if (!kotlin.coroutines.coroutineContext.isActive) return false
                    val n = mic.read(buffer, 0, buffer.size)
                    check(n >= 0) { "microphone: $n" }
                    if (n == 0) {
                        check(++emptyReads < 100) { "microphone returned no audio" }
                        delay(10)
                        continue
                    }
                    emptyReads = 0
                    out.write(buffer, 0, n); left -= n
                }
            }
        } finally {
            mic.release()
        }
        if (part.length() <= Wav.HEADER) return false
        Wav.finish(part)
        return true
    }

    @Volatile private var finishing = false

    /** Ends the recording and keeps it. */
    fun finish() { finishing = true }

    /** The version the user chose for the training; the changed one when there was no choice. */
    fun chosen(file: File) = if (name(file) in originals.getStringSet("files", emptySet())!!) Version.ORIGINAL else Version.PROCESSED

    fun choose(file: File, version: Version) {
        val files = originals.getStringSet("files", emptySet())!!
        originals.edit().putStringSet("files", if (version == Version.ORIGINAL) files + name(file) else files - name(file)).apply()
        choices++
    }

    /** Goes up with every choice. */
    var choices by mutableIntStateOf(0); private set
    private val originals = app.getSharedPreferences("originals", android.content.Context.MODE_PRIVATE)
    private fun name(file: File) = "${file.parentFile!!.name}/${file.name}"

    fun play(file: File, version: Version = chosen(file)) {
        stop()
        failed = false
        interrupted = false
        requestFocus()
        state = State.PLAYING
        playing = version
        job = viewModelScope.launch {
            try {
                val sound = if (version == Version.ORIGINAL) file else withContext(Dispatchers.IO) {
                    File(getApplication<Application>().cacheDir, "listen.wav").apply { writeBytes(Processor.process(file)) }
                }
                start(sound)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Logs.add("playing failed", e)
                stop()
                failed = true
            }
        }
    }

    /** Gets the voice ready before it is needed. */
    fun prepareVoice() { viewModelScope.launch { prompter.prepare() } }

    /** Reads the sentence aloud, so that nobody has to look for it or keep it in mind. */
    fun say(sentence: String, language: Language) {
        stop()
        failed = false
        interrupted = false
        unread = null
        requestFocus()
        state = State.SPEAKING
        job = viewModelScope.launch {
            try {
                unread = prompter.speak(sentence, language.tag)
                unread?.let { Logs.add("not read aloud: $it ${language.tag}") }
            } finally {
                if (job === coroutineContext[Job]) { abandonFocus(); state = State.IDLE }
            }
        }
    }

    private fun start(file: File) {
        val p = MediaPlayer()
        player = p
        p.setDataSource(file.path)
        p.setOnCompletionListener { if (player === p) stop() }
        p.setOnErrorListener { _, _, _ -> if (player === p) { stop(); failed = true }; true }
        p.prepare()
        p.start()
    }

    /** Ends everything; an unfinished recording is thrown away and the one before it stays. */
    fun stop() {
        job?.cancel()
        player?.release()
        player = null
        playing = null
        abandonFocus()
        state = State.IDLE
    }

    override fun onCleared() {
        stop()
        prompter.close()
        runCatching { File(getApplication<Application>().cacheDir, "listen.wav").delete() }
    }

    private companion object {
        const val LONGEST = 60  // seconds, for a button that was forgotten
    }
}
