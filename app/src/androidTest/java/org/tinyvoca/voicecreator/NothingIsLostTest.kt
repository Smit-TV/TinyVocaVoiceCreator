package org.tinyvoca.voicecreator

import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class NothingIsLostTest {
    @get:Rule val app = createAndroidComposeRule<MainActivity>()
    @get:Rule val microphone: androidx.test.rule.GrantPermissionRule = androidx.test.rule.GrantPermissionRule.grant(android.Manifest.permission.RECORD_AUDIO)

    /** An alarm or a call must not throw away what was recorded. */
    @Test fun anotherSoundDoesNotEndTheRecording() {
        val voices = ViewModelProvider(app.activity)[Voices::class.java]
        val recorder = ViewModelProvider(app.activity)[Recorder::class.java]
        val manager = app.activity.getSystemService(AudioManager::class.java)
        lateinit var voice: Voice
        app.runOnUiThread { voice = voices.add("Alarm", Kind.CLONE, Language.ENGLISH_US, "") }
        val other = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setOnAudioFocusChangeListener {}.build()
        try {
            val file = recorder.file(voice, 0)
            app.runOnUiThread { recorder.record(file) }
            app.waitUntil(10_000) { recorder.state == Recorder.State.RECORDING }
            Thread.sleep(500)
            assertEquals(AudioManager.AUDIOFOCUS_REQUEST_GRANTED, manager.requestAudioFocus(other))
            Thread.sleep(700)
            assertEquals(Recorder.State.RECORDING, recorder.state)
            app.runOnUiThread { recorder.finish() }
            app.waitUntil(5_000) { recorder.state == Recorder.State.IDLE }
            assertTrue(file.exists() && Wav.seconds(file) > 1)
        } finally {
            manager.abandonAudioFocusRequest(other)
            app.runOnUiThread { recorder.forget(voice); voices.delete(voice) }
        }
    }

    /** What cannot be read stays saved, also after the next change. */
    @Test fun unreadableVoicesStaySaved() {
        val context = app.activity.application
        val prefs = context.getSharedPreferences("voices", 0)
        val before = prefs.all.mapValues { it.value as String }
        val good = """{"id":"g","name":"Good","kind":"CLONE","language":"en-US","description":""}"""
        try {
            fun change(text: String): String {
                prefs.edit().clear().putString("all", text).commit()
                app.runOnUiThread { Voices(context).add("New", Kind.CLONE, Language.ENGLISH_US, "") }
                return prefs.getString("all", "")!!
            }
            val saved = change("""[$good,{"id":"b","name":"Later","kind":"NEW_KIND","language":"en-US"},"?"]""")
            assertTrue(saved, listOf("New", "Good", "Later", "NEW_KIND", "\"?\"").all { it in saved })
            app.runOnUiThread { assertEquals(listOf("New", "Good"), Voices(context).all.map { it.name }) }
            change("[$good,")
            assertEquals(listOf("[$good,"), prefs.all.filterKeys { it.startsWith("damaged-") }.values.toList())
        } finally {
            prefs.edit().clear().apply { before.forEach { (key, value) -> putString(key, value) } }.commit()
        }
    }
}
