package org.tinyvoca.voicecreator

import android.app.Application
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** The ways to create a voice. */
enum class Kind(@StringRes val title: Int, @StringRes val about: Int, @StringRes val short: Int) {
    CLONE(R.string.kind_clone, R.string.kind_clone_about, R.string.kind_clone_short),
    DESCRIPTION(R.string.kind_description, R.string.kind_description_about, R.string.kind_description_short),
    /** From recordings that exist already, for somebody who cannot read sentences any more. */
    OLD(R.string.kind_old, R.string.kind_old_about, R.string.kind_old_short),
    /** Not offered in this version; voices from before keep it. */
    RECORDINGS(R.string.kind_recordings, R.string.kind_recordings_about, R.string.kind_recordings_short);

    companion object { val offered = listOf(CLONE, OLD, DESCRIPTION) }
}

/** A voice the user creates. [id] also names the folder of its recordings. */
data class Voice(val id: String, val name: String, val kind: Kind, val language: Language, val description: String = "")

/** The user's voices, newest first. */
class Voices(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("voices", Context.MODE_PRIVATE)
    private val recordings = File(app.filesDir, "recordings")

    /** Entries this version cannot read; they are written back with the others, so that nothing is lost. */
    private val unread = ArrayList<Any>()

    var all by mutableStateOf(load()); private set

    operator fun get(id: String) = all.firstOrNull { it.id == id }

    fun add(name: String, kind: Kind, language: Language, description: String): Voice {
        val voice = Voice("v${System.currentTimeMillis()}", name.trim(), kind, language, description.trim())
        store(listOf(voice) + all)
        Logs.add("voice added: $kind ${language.tag}")
        return voice
    }

    fun change(voice: Voice) = store(all.map { if (it.id == voice.id) voice else it })

    /** Deletes its recordings too; [Recorder.forget] deletes what is remembered about them. */
    fun delete(voice: Voice) {
        File(recordings, voice.id).deleteRecursively()
        store(all - voice)
        Logs.add("voice deleted: ${voice.kind}")
    }

    private fun store(voices: List<Voice>) {
        all = voices
        prefs.edit().putString("all", JSONArray(voices.map {
            JSONObject().put("id", it.id).put("name", it.name).put("kind", it.kind.name).put("language", it.language.tag).put("description", it.description)
        } + unread).toString()).apply()
    }

    private fun load(): List<Voice> {
        val text = prefs.getString("all", null) ?: return before()
        val array = runCatching { JSONArray(text) }.getOrElse {
            Logs.add("voices could not be read", it)
            prefs.edit().putString("damaged-${System.currentTimeMillis()}", text).apply()  // the next change writes over the list
            return emptyList()
        }
        return (0 until array.length()).mapNotNull { i ->
            runCatching {
                val v = array.getJSONObject(i)
                Voice(
                    v.getString("id"),
                    v.getString("name"),
                    Kind.valueOf(v.getString("kind")),
                    Language.entries.first { it.tag == v.getString("language") },
                    v.optString("description"),
                )
            }.onFailure { Logs.add("voice entry skipped", it); unread += array.get(i) }.getOrNull()
        }
    }

    /** Up to version 0.7.0 there was one set of recordings for each language, in a folder with the language's name: each becomes a voice. */
    private fun before(): List<Voice> = Language.entries.filter { !File(recordings, it.tag).list().isNullOrEmpty() }.map {
        val app = getApplication<Application>()
        Voice(it.tag, app.getString(R.string.voice_from_before, app.getString(it.title)), Kind.RECORDINGS, it)
    }
}
