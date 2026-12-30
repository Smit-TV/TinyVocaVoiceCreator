package org.tinyvoca.voicecreator

import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** Uses GPU time: runs only with a real token in files/test-token and recordings in files/test-wavs. Leaves the voice, so that the end can be looked at. */
class CloneOnKaggleTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    @Test
    fun recordingsAreSentAndTheScriptStarts() {
        val token = File(app.activity.filesDir, "test-token")
        val wavs = File(app.activity.filesDir, "test-wavs")
        assumeTrue("no real token", token.exists() && wavs.exists())
        lateinit var voice: Voice
        app.runOnUiThread {
            KaggleKey(app.activity).set(token.readText())
            token.delete()
            voice = ViewModelProvider(app.activity)[Voices::class.java].add("Clone", Kind.CLONE, Language.ENGLISH_US, "")
            wavs.renameTo(File(app.activity.filesDir, "recordings/${voice.id}").apply { parentFile!!.mkdirs() })
        }
        app.onNodeWithText("Clone").performClick()
        app.onNodeWithText("Make test sentences").performScrollTo().performClick()
        app.onNodeWithText("Send").performClick()
        val cloner = ViewModelProvider(app.activity)[Cloner::class.java]
        app.waitUntil(400_000) { cloner.work(voice)?.step in listOf(Cloner.Step.WORKING, Cloner.Step.FAILED) }
        assertEquals("${cloner.work(voice)}", Cloner.Step.WORKING, cloner.work(voice)!!.step)
    }

    /** With a real token, and "user name-of-a-finished-script" in files/test-work: its log is shown and copied whole. */
    @Test
    fun theLogIsShownAndCopied() {
        val token = File(app.activity.filesDir, "test-token")
        val work = File(app.activity.filesDir, "test-work")
        assumeTrue("no real token", token.exists() && work.exists())
        val (user, slug) = work.readText().trim().split(' ')
        val voices = ViewModelProvider(app.activity)[Voices::class.java]
        val key = KaggleKey(app.activity)
        lateinit var voice: Voice
        try {
            app.runOnUiThread {
                key.set(token.readText())
                voice = voices.add("Clone", Kind.CLONE, Language.ENGLISH_US, "")
                app.activity.getSharedPreferences("clones", 0).edit().putString(voice.id, """{"step":"DONE","user":"$user","slug":"$slug","started":1}""").commit()
            }
            app.onNodeWithText("Kaggle").performClick()
            app.onNodeWithText("Logs: Clone").performScrollTo().performClick()
            app.waitUntil(40_000) { app.onAllNodesWithText("Copy logs").fetchSemanticsNodes().isNotEmpty() }
            app.onNodeWithText("Copy logs").performClick()
            app.onNodeWithText("The logs are copied.").assertExists()
            app.runOnUiThread {
                val lines = app.activity.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.lines()
                println("copied ${lines.size} lines, first ${lines.first().take(80)}, last ${lines.last().take(80)}")
                assertEquals(true, lines.size > 10)
            }
        } finally {
            token.delete(); work.delete(); key.set("")
            app.runOnUiThread { ViewModelProvider(app.activity)[Cloner::class.java].forget(voice); voices.delete(voice) }
        }
    }

    /** Uses GPU time. With a real token, and in files/test-clone the files of a finished clone and "user slug" of it in work. Leaves the voice. */
    @Test
    fun longRecordingsAreStarted() {
        val token = File(app.activity.filesDir, "test-token")
        val clone = File(app.activity.filesDir, "test-clone")
        assumeTrue("no real token", token.exists() && clone.exists())
        val (user, slug) = File(clone, "work").readText().trim().split(' ')
        val voices = ViewModelProvider(app.activity)[Voices::class.java]
        lateinit var voice: Voice
        app.runOnUiThread {
            KaggleKey(app.activity).set(token.readText())
            token.delete()
            Cloner.hours = 0.1
            voice = voices.add("Clone", Kind.CLONE, Language.ENGLISH_US, "")
            clone.renameTo(File(app.activity.filesDir, "clones/${voice.id}").apply { parentFile!!.mkdirs() })
            app.activity.getSharedPreferences("clones", 0).edit().putString(voice.id, """{"step":"DONE","user":"$user","slug":"$slug","started":1}""").commit()
        }
        app.onNodeWithText("Clone").performClick()
        app.onNodeWithText("Make the long recordings").performScrollTo().performClick()
        app.waitUntil(20_000) { app.onAllNodesWithText("Kaggle account: $user", substring = true).fetchSemanticsNodes().isNotEmpty() }
        app.onNodeWithText("Start").performClick()
        val cloner = ViewModelProvider(app.activity)[Cloner::class.java]
        app.waitUntil(60_000) { cloner.work(voice, Job.SPEECH)?.step in listOf(Cloner.Step.WORKING, Cloner.Step.FAILED) }
        assertEquals("${cloner.work(voice, Job.SPEECH)}", Cloner.Step.WORKING, cloner.work(voice, Job.SPEECH)!!.step)
        println("speech slug ${cloner.work(voice, Job.SPEECH)!!.slug}")
        app.onNodeWithText("The long recordings wait in Kaggle", substring = true).assertExists()
    }
}
