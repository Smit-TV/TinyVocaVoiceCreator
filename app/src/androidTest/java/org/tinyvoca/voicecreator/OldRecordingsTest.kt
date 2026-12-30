package org.tinyvoca.voicecreator

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.zip.ZipFile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Voices from recordings that exist already. */
class OldRecordingsTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()
    private val voices get() = ViewModelProvider(app.activity)[Voices::class.java]
    private val cloner get() = ViewModelProvider(app.activity)[Cloner::class.java]
    private val old get() = ViewModelProvider(app.activity)[OldRecordings::class.java]
    private val recorder get() = ViewModelProvider(app.activity)[Recorder::class.java]
    private var voice: Voice? = null

    private fun see(text: String) = app.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()
    private fun click(text: String) = app.onNodeWithText(text).performScrollTo().performClick()
    private fun make() { app.runOnUiThread { voice = voices.add("Old", Kind.OLD, Language.ENGLISH_US, "") }; app.onNodeWithText("Old").performClick() }
    private fun given(name: String) = File(app.activity.cacheDir, name).also { to ->
        InstrumentationRegistry.getInstrumentation().context.assets.open("old/$name").use { from -> to.outputStream().use { from.copyTo(it) } }
    }

    @After fun remove() { voice?.let { app.runOnUiThread { recorder.forget(it); cloner.forget(it); voices.delete(it) } } }

    @Test fun itIsMadeWithoutReading() {
        app.onAllNodesWithText("Create a voice")[0].performClick()
        app.onNodeWithText("Clone a voice from old recordings").performClick()
        app.onAllNodes(hasSetTextAction())[0].performTextInput("Old")
        click("Continue"); see("Please confirm that you are allowed")
        click("This is my own voice, or the voice of a person who allowed me to clone it.")
        click("Continue")
        app.runOnUiThread { voice = voices.all.first { it.name == "Old" } }
        assertEquals(Kind.OLD, voice!!.kind)
        app.onNodeWithText("Choose recordings").performScrollTo().assertIsDisplayed(); see("Choose recordings where only this person speaks.")
        app.onNodeWithText("How to record").assertDoesNotExist()
        app.onNodeWithText("Test sentences").assertDoesNotExist()
        click("Find the clear speech"); see("Please choose recordings first.")
    }

    @Test fun filesAreAddedAndRemoved() {
        make()
        val given = listOf("message.opus", "video.mp4", "silent.mp4", "broken.mp4").map(::given)
        app.runOnUiThread { old.add(voice!!, given.map(Uri::fromFile)) }
        app.waitUntil(20_000) { !old.adding }
        val list = old.list(voice!!)
        println("old files ${list.map { "${it.file.name} ${it.file.length()} ${it.seconds}" }} refused ${old.refused}")
        // broken.mp4 is only a name here: what cannot be read is left to Kaggle, as long as it is not known to be a video
        assertEquals(6, list[0].seconds); assertEquals(8, list[1].seconds)
        assertTrue(list[1].file.length() < given[1].length())  // no picture any more
        val video = android.media.MediaExtractor().apply { setDataSource(list[1].file.path) }
        assertEquals(1, video.trackCount); assertTrue(video.getTrackFormat(0).getString("mime")!!.startsWith("audio/")); video.release()
        assertEquals(R.string.old_no_sound, old.refused.single().why)
        see("There is no sound in it.")
        val zip = File(app.activity.cacheDir, "old-test.zip")
        OldRecordings.write(zip, list)
        ZipFile(zip).use { z -> assertEquals(list.map { "old/${it.file.name}" }, z.entries().toList().map { it.name }); assertEquals(list[0].file.length(), z.getEntry("old/001.${list[0].file.extension}").size) }
        assertEquals(list, OldRecordings(app.activity.application).list(voice!!))  // read again from the phone
        app.runOnUiThread { list.drop(1).forEach { old.remove(voice!!, it) } }
        see("1 old recording. Together 0:06.")
        app.onNodeWithContentDescription("Remove Recording").performScrollTo().performClick()
        assertTrue(old.list(voice!!).isEmpty()); assertFalse(list[0].file.exists())
        click("Choose recordings".also { app.onNodeWithText("Add more recordings").assertDoesNotExist() }.let { "Find the clear speech" })
        see("Please choose recordings first.")
        given.forEach { it.delete() }; zip.delete()
    }

    @Test fun piecesAreHeardAndLeftOut() {
        app.runOnUiThread {
            voice = voices.add("Old", Kind.OLD, Language.ENGLISH_US, "")
            val key = voice!!.id + Job.CUT.suffix
            app.activity.getSharedPreferences("clones", 0).edit().putString(key, """{"step":"DONE","user":"somebody","slug":"voice-creator-x","started":1}""").commit()
            File(app.activity.filesDir, "clones/$key").apply { mkdirs() }.let {
                File(it, "result.json").writeText("""{"sentences":[{"file":"00001.wav","text":"First words","seconds":6.2,"noise":0},{"file":"00002.wav","text":"Second words","seconds":3.0,"noise":2}]}""")
                given("piece.wav").copyTo(File(it, "00001.wav")); File(it, "00002.wav").writeText("x")
            }
        }
        app.onNodeWithText("Old").performClick()
        see("Piece 1, 6 seconds, clear: First words"); see("Piece 2, 3 seconds, much noise: Second words"); see("2 of 2 pieces are used, 9 seconds.")
        click("Piece 1, 6 seconds, clear: First words")
        app.waitUntil(5_000) { recorder.state == Recorder.State.PLAYING }
        app.waitUntil(8_000) { recorder.state == Recorder.State.IDLE }
        assertFalse(recorder.failed)
        app.onNodeWithContentDescription("Use piece 1").performScrollTo().assertIsOn().performClick().assertIsOff()
        see("1 of 2 pieces are used, 3 seconds.")
        assertEquals(listOf("Second words"), Cloner(app.activity.application).pieces(voice!!).map { it.text })
        click("Make test sentences"); see("Please use pieces with at least 5 seconds together")
        app.onNodeWithContentDescription("Use piece 1").performScrollTo().performClick().assertIsOn()
        app.onNodeWithText("Please use pieces with at least", substring = true).assertDoesNotExist()
        app.runOnUiThread { cloner.forget(voice!!) }
        assertTrue(cloner.pieces(voice!!).isEmpty())
    }

    @Test fun everyLanguageHasTestSentences() {
        for (language in Language.entries) assertEquals(language.tag, Cloner.TAKES, Cloner.testTexts(recorder.sentences(language)).size)
    }
}
