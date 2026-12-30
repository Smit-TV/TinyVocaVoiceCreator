package org.tinyvoca.voicecreator

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import org.junit.Rule
import org.junit.Test

class ScreensTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val microphone: androidx.test.rule.GrantPermissionRule = androidx.test.rule.GrantPermissionRule.grant(android.Manifest.permission.RECORD_AUDIO)

    private fun title(text: String) = app.onNode(hasText(text) and isHeading())

    private val voices get() = androidx.lifecycle.ViewModelProvider(app.activity)[Voices::class.java]
    private val recorder get() = androidx.lifecycle.ViewModelProvider(app.activity)[Recorder::class.java]
    private fun tab(name: String) = app.onNode(hasText(name) and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Selected)).performClick()

    private fun make(kind: Kind, language: Language): Voice {
        lateinit var voice: Voice
        app.runOnUiThread { voice = voices.add("Test ${language.tag}", kind, language, "") }
        app.onNodeWithText(voice.name).performClick()
        title(voice.name).assertIsDisplayed()
        return voice
    }
    private fun delete(voice: Voice) = app.runOnUiThread { recorder.forget(voice); voices.delete(voice) }

    @Test
    fun theFourButtonsLead() {
        title("Tiny Voca Voice Creator").assertIsDisplayed()
        tab("Kaggle"); title("Kaggle").assertIsDisplayed()
        app.activityRule.scenario.recreate()  // as when the phone is turned
        title("Kaggle").assertIsDisplayed()
        tab("Settings"); title("Settings").assertIsDisplayed()
        for (name in listOf("Kaggle token", "Export logs", "Share logs with the developer", "Telegram channel", "Project on GitHub")) app.onNodeWithText(name).assertExists()
        click("Copy logs"); app.onNodeWithText("The logs are copied.").assertExists()
        app.runOnUiThread {
            val copied = app.activity.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text
            org.junit.Assert.assertTrue("$copied", "Tiny Voca Voice Creator ${BuildConfig.VERSION_NAME}" in copied && "started, version" in copied)
        }
        click("About"); title("About").assertIsDisplayed()
        app.onNodeWithText("Version: ${BuildConfig.VERSION_NAME}").assertIsDisplayed()
        app.onNodeWithContentDescription("Back").performClick(); title("Settings").assertIsDisplayed()
        tab("Create a voice"); app.onNodeWithText("Choose how you would like to create a voice").assertIsDisplayed()
        for (kind in listOf("Clone your own voice", "Clone a voice from old recordings", "Create a voice from a description")) app.onNodeWithText(kind).assertIsDisplayed()
        app.onNodeWithText("Record all sentences yourself").assertDoesNotExist()
        val menu = app.onNodeWithText("Clone your own voice").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("$menu", menu.width > .95f * app.activity.resources.displayMetrics.widthPixels)
        app.onNodeWithText("Cancel").performClick(); title("Settings").assertIsDisplayed()
        app.runOnUiThread { app.activity.onBackPressedDispatcher.onBackPressed() }
        title("Tiny Voca Voice Creator").assertIsDisplayed()
    }

    @Test
    fun aVoiceIsDescribedChangedKeptAndDeleted() {
        org.junit.Assume.assumeTrue("there are voices", voices.all.isEmpty())
        app.onNodeWithText("You have no voices yet.").assertIsDisplayed()
        tab("Voices")
        val middle = app.onAllNodesWithText("Create a voice")[0].fetchSemanticsNode().boundsInRoot.center.y / app.onNode(androidx.compose.ui.test.isRoot()).fetchSemanticsNode().boundsInRoot.height
        org.junit.Assert.assertTrue("$middle", middle in .4f..(.6f))
        app.onAllNodesWithText("Create a voice")[0].performClick()  // the large button
        app.onNodeWithText("Create a voice from a description").performClick()
        click("Save"); app.onNodeWithText("Please enter a name.").assertExists()
        app.onAllNodes(hasSetTextAction())[0].performTextInput("Narrator")
        click("Save"); app.onNodeWithText("Please enter a description.").assertExists()
        app.onAllNodes(hasSetTextAction())[1].performTextInput("A calm man")
        click("Language:")
        val search = app.onNode(hasSetTextAction() and hasText("Search languages"))
        app.onNodeWithText("Arabic").assertIsDisplayed()
        search.performTextInput("xyz"); app.onNodeWithText("No languages found").assertIsDisplayed()
        app.onNodeWithContentDescription("Clear search").performClick()
        search.performTextInput("русск"); app.onNodeWithText("Arabic").assertDoesNotExist()
        app.onNodeWithText("Russian").performClick()
        app.onNodeWithText("Russian", substring = true).assertIsDisplayed()
        click("Save")
        title("Narrator").assertIsDisplayed()
        app.onNodeWithText("A calm man").assertIsDisplayed()
        click("Change the description")
        app.onAllNodes(hasSetTextAction())[1].performTextInput("Soft. ")
        click("Save")
        val voice = voices.all.single()
        org.junit.Assert.assertTrue(voice.description, "Soft." in voice.description && "A calm man" in voice.description)
        org.junit.Assert.assertEquals(listOf(voice), Voices(app.activity.application).all)  // read again from the phone
        app.onNodeWithContentDescription("Back").performClick()
        app.onNodeWithText("From a description, Russian. Description saved.").assertIsDisplayed()
        app.onNodeWithText("Narrator").performClick()
        app.onNodeWithText("Delete this voice").assertDoesNotExist()
        press("More options"); app.onNodeWithText("Delete this voice").performClick(); app.onNodeWithText("Delete Narrator?").assertIsDisplayed()
        app.onNodeWithText("Delete").performClick()
        app.onNodeWithText("You have no voices yet.").assertIsDisplayed()
    }

    @Test
    fun cloningNeedsConsentAndHasTwentySentences() {
        val before = voices.all
        try {
            tab("Create a voice"); app.onNodeWithText("Clone your own voice").performClick()
            app.onNode(hasSetTextAction()).performTextInput("Me")
            click("Continue"); app.onNodeWithText("Please confirm that you are allowed", substring = true).assertExists()
            org.junit.Assert.assertEquals(before, voices.all)
            click("This is my own voice, or the voice of a person who allowed me to clone it."); click("Continue")
            title("Me").assertIsDisplayed()
            fun top(text: String) = app.onNodeWithText(text, substring = true).fetchSemanticsNode().positionInRoot.y
            org.junit.Assert.assertTrue(top("6. If you make a mistake") < top("0 of 20 sentences recorded.") && top("0 of 20 sentences recorded.") < top("Record the sentences"))
            click("Record the sentences")
            app.onNodeWithText("0/20 sentences are recorded").assertExists()
        } finally {
            (voices.all - before.toSet()).forEach(::delete)
        }
    }

    @Test
    fun aLongPressEditsAndDeletes() {
        val before = voices.all
        try {
            lateinit var voice: Voice
            app.runOnUiThread { voice = voices.add("Pressed", Kind.CLONE, Language.ENGLISH_US, "") }
            fun press() = app.onNodeWithText(voices[voice.id]!!.name).performTouchInput { longClick() }
            val action = app.onNodeWithText("Pressed").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnLongClick]
            org.junit.Assert.assertEquals("edit or delete", action.label)  // TalkBack says it
            press(); title("Pressed").assertIsDisplayed()
            app.onNodeWithText("Cancel").performClick(); title("Tiny Voca Voice Creator").assertIsDisplayed()
            press(); app.onNodeWithText("Edit").performClick(); title("Edit Pressed").assertIsDisplayed()
            app.onNode(hasSetTextAction()).performTextReplacement("Renamed")
            click("Language:"); app.onNodeWithText("Arabic").performClick(); click("Save")
            title("Tiny Voca Voice Creator").assertIsDisplayed()
            org.junit.Assert.assertEquals(voice.copy(name = "Renamed", language = Language.entries.first { it.tag.startsWith("ar") }), voices[voice.id])
            java.io.File(app.activity.filesDir, "recordings/${voice.id}").apply { mkdirs() }.let { java.io.File(it, "00001.wav").writeBytes(ByteArray(100)) }
            press(); app.onNodeWithText("Edit").performClick()
            app.onNodeWithText("The language cannot be changed any more", substring = true).assertIsDisplayed()
            app.onNodeWithContentDescription("Back").performClick(); title("Tiny Voca Voice Creator").assertIsDisplayed()
            press(); app.onNodeWithText("Delete").performClick(); app.onNodeWithText("Delete Renamed?").assertIsDisplayed()
            app.onNodeWithText("Cancel").performClick(); org.junit.Assert.assertNotNull(voices[voice.id])
            press(); app.onNodeWithText("Delete").performClick(); app.onNodeWithText("Delete").performClick()
            app.onNodeWithText("Renamed").assertDoesNotExist()
            org.junit.Assert.assertEquals(before, voices.all)
            org.junit.Assert.assertFalse(java.io.File(app.activity.filesDir, "recordings/${voice.id}").exists())
        } finally {
            (voices.all - before.toSet()).forEach(::delete)
        }
    }

    @Test
    fun everyLanguageHasItsSentences() {
        org.junit.Assert.assertEquals(30, Language.entries.size)
        for (language in Language.entries) org.junit.Assert.assertTrue(language.tag, recorder.sentences(language).toSet().size >= Quality.CLONE.sentences)
    }

    @Test
    fun recordingsFromBeforeBecomeAVoice() {
        val prefs = app.activity.getSharedPreferences("voices", 0)
        org.junit.Assume.assumeTrue("there are voices", voices.all.isEmpty())
        val file = java.io.File(app.activity.filesDir, "recordings/ru-RU/00001.wav")
        try {
            prefs.edit().clear().commit()
            file.parentFile!!.mkdirs(); file.writeBytes(ByteArray(100))
            val voice = Voices(app.activity.application).all.single()
            org.junit.Assert.assertEquals("My Russian voice", voice.name)
            org.junit.Assert.assertEquals(file, recorder.file(voice, 0))
        } finally {
            file.parentFile!!.deleteRecursively()
        }
    }

    @Test
    fun kaggleAsksForATokenAndRefusesAWrongOne() {
        val key = KaggleKey(app.activity)
        org.junit.Assume.assumeTrue("there is a token", !key.isSet)
        try {
            tab("Kaggle")
            app.onNodeWithText("Please add a Kaggle token first.").assertIsDisplayed()
            title("Status").assertIsDisplayed()
            app.onNodeWithText("Add a token").performClick()
            app.onNode(hasSetTextAction()).performTextInput("KGAT_wrong")
            app.onNodeWithText("Save").performClick()
            app.waitUntil(40_000) { app.onAllNodesWithText("Asking Kaggle…").fetchSemanticsNodes().isEmpty() }
            app.onNodeWithText("Kaggle did not accept the token. Please check it in the settings.").assertIsDisplayed()
            org.junit.Assert.assertFalse("KGAT" in Logs.text())
            org.junit.Assert.assertTrue(Logs.text(), "kaggle GetAcceleratorQuotaStatistics: 401" in Logs.text())
        } finally {
            key.set("")
        }
    }

    private fun click(text: String) = app.onNodeWithText(text).performScrollTo().performClick()
    private fun wait(text: String, part: Boolean = false) = app.waitUntil(8000) { app.onAllNodesWithText(text, substring = part).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theKaggleKeyIsKeptAndRemoved() {
        val key = KaggleKey(app.activity)
        val before = key.get()
        try {
            key.set("")
            tab("Settings")
            title("Settings").assertIsDisplayed()
            app.onNodeWithText("No token is saved.", substring = true).performClick()
            app.onNode(hasSetTextAction()).performTextInput(" KGAT_test ")
            app.onNodeWithText("Save").performClick()
            app.onNodeWithText("A token is saved.", substring = true).assertIsDisplayed()
            org.junit.Assert.assertEquals("KGAT_test", key.get())
            val stored = app.activity.getSharedPreferences("kaggle", 0).getString("key", "")!!
            org.junit.Assert.assertFalse("KGAT" in stored)
            app.onNodeWithText("A token is saved.", substring = true).performClick()
            app.onNodeWithText("Remove").performClick()
            app.onNodeWithText("No token is saved.", substring = true).assertIsDisplayed()
        } finally {
            key.set(before ?: "")
        }
    }

    /** Only with a real token in files/test-token, which is put there by hand and deleted here. */
    @Test
    fun kaggleTellsTheHours() {
        val file = java.io.File(app.activity.filesDir, "test-token")
        org.junit.Assume.assumeTrue("no real token", file.exists())
        val key = KaggleKey(app.activity)
        try {
            app.runOnUiThread { key.set(file.readText()) }
            tab("Kaggle")
            app.waitUntil(40_000) { app.onAllNodesWithText("Asking Kaggle…").fetchSemanticsNodes().isEmpty() }
            app.onNodeWithText("hours left this week.", substring = true).assertIsDisplayed()
            app.waitUntil(20_000) { app.onAllNodesWithText("Kaggle account: ", substring = true).fetchSemanticsNodes().isNotEmpty() }
            tab("Settings")
            app.waitUntil(20_000) { app.onAllNodesWithText("Kaggle account: ", substring = true).fetchSemanticsNodes().isNotEmpty() }
            println(app.onNodeWithText("Kaggle account: ", substring = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text])
            tab("Kaggle"); app.waitUntil(20_000) { app.onAllNodesWithText("hours left this week.", substring = true).fetchSemanticsNodes().isNotEmpty() }
            println(app.onNodeWithText("hours left this week.", substring = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text])
        } finally {
            key.set(""); file.delete()
        }
    }

    private fun press(button: String) = app.onNodeWithContentDescription(button).performClick()
    private fun enabled(button: String, yes: Boolean) = app.onNodeWithContentDescription(button).run { if (yes) assertIsEnabled() else assertIsNotEnabled() }

    @Test
    fun aSentenceIsRecordedPlayedAndSkipped() {
        val voice = make(Kind.RECORDINGS, Language.ENGLISH_US)
        val folder = java.io.File(app.activity.filesDir, "recordings/${voice.id}")
        val sentences = app.activity.assets.open("sentences/en-US.txt").bufferedReader().readLines()
        try {
            click("Test")
            app.onNodeWithText("0/20 sentences are recorded").assertIsDisplayed()
            app.onNodeWithContentDescription("Back").performClick()
            click("Low")
            title("Voice creator").assertIsDisplayed()
            app.onNodeWithText("${voice.name}, English").assertIsDisplayed()
            app.onNodeWithText("0/250 sentences are recorded").assertIsDisplayed()
            app.onNodeWithText(sentences[0]).assertIsDisplayed()
            enabled("Back to the previous sentence", false); enabled("Listen", false); enabled("Next", false); enabled("Skip this sentence", true)
            press("Record"); wait("Speak after the beep"); press("Stop")  // too early: nothing is kept
            app.onNodeWithText("Not recorded").assertExists()
            press("Record"); wait("Recording"); Thread.sleep(1000); press("Stop"); wait("1/250 sentences are recorded")
            val file = java.io.File(folder, "00001.wav")
            wait("Sound check", true)
            org.junit.Assert.assertTrue("${Wav.seconds(file)} s", Wav.seconds(file) in 0.7f..4f)
            org.junit.Assert.assertEquals(listOf("00001.wav"), folder.list()!!.toList())
            enabled("Skip this sentence", false)
            press("Listen"); wait("Playing"); app.waitUntil(8000) { app.onAllNodesWithText("Playing").fetchSemanticsNodes().isEmpty() }
            val length = file.length()
            click("Compare versions")
            for (which in listOf("processed", "original")) {
                app.onNodeWithText("Listen to $which").performClick()
                wait("Stop"); app.waitUntil(8000) { recorder.state == Recorder.State.IDLE }
                org.junit.Assert.assertFalse(recorder.failed)
            }
            app.onNodeWithText("Original").performScrollTo().performClick()
            app.onNodeWithText("Original").assertIsSelected()
            org.junit.Assert.assertEquals(Recorder.Version.ORIGINAL, recorder.chosen(file))
            app.onNodeWithText("Processed").performClick()
            org.junit.Assert.assertEquals(Recorder.Version.PROCESSED, recorder.chosen(file))
            app.onNodeWithText("Done").performClick()
            press("Record again"); wait("Recording"); press("Next")
            app.onNodeWithText(sentences[1]).assertIsDisplayed()
            Thread.sleep(300)
            org.junit.Assert.assertEquals("an unfinished recording replaced the finished one", length, file.length())
            org.junit.Assert.assertEquals(1, folder.list()!!.size)
            press("Skip this sentence")
            app.onNodeWithText(sentences[2]).assertIsDisplayed()
            press("Back to the previous sentence")
            app.onNodeWithText("Skipped").assertIsDisplayed()
            enabled("Next", true)
            app.onNodeWithContentDescription("Back").performClick()
            title(voice.name).assertIsDisplayed()
            click("Medium")
            app.onNodeWithText("1/1000 sentences are recorded").assertExists()
            app.onNodeWithText(sentences[2]).assertIsDisplayed()  // goes on after the recorded and the skipped one
        } finally {
            delete(voice)
        }
    }

    /** With Tiny Voca Fast: both languages are read, stopped, and never heard in a recording. Without it: the way to get it is shown. */
    @Test
    fun theSentenceIsReadAloud() {
        val installed = runCatching { app.activity.packageManager.getApplicationInfo(Prompter.PACKAGE, 0) }.isSuccess
        for (language in listOf(Language.ENGLISH_US, Language.RUSSIAN)) {
            val voice = make(Kind.RECORDINGS, language)
            try {
            click("Test")
            val button = app.onNodeWithText("Listen to the sentence")
            button.assertIsDisplayed()
            val bounds = button.fetchSemanticsNode().boundsInRoot
            val screen = app.onNode(androidx.compose.ui.test.isRoot()).fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue("not over the full width: $bounds of $screen", bounds.width > .85f * screen.width)
            button.performClick()
            if (installed) {
                val from = System.currentTimeMillis()
                app.waitUntil(60_000) { recorder.state == Recorder.State.IDLE }
                org.junit.Assert.assertNull(language.tag, recorder.unread)
                org.junit.Assert.assertTrue("too short: ${System.currentTimeMillis() - from} ms", System.currentTimeMillis() - from > 700)
                button.performClick()
                wait("Reading the sentence aloud")
                button.performClick()  // stops
                org.junit.Assert.assertEquals(Recorder.State.IDLE, recorder.state)
                button.performClick()
                wait("Reading the sentence aloud")
                press("Record"); wait("Speak after the beep")  // recording silences the voice
                button.assertIsNotEnabled()
                press("Stop")
                button.assertIsEnabled()
            } else {
                wait("Sentences are read by the app Tiny Voca Fast", true)
                app.onNodeWithText("Download Tiny Voca Fast").assertIsDisplayed()
                app.onNodeWithText("Close").performClick()
                org.junit.Assert.assertEquals(Recorder.State.IDLE, recorder.state)
            }
            app.onNodeWithContentDescription("Back").performClick()
            app.onNodeWithContentDescription("Back").performClick()
            } finally {
                delete(voice)
            }
        }
    }

    @Test
    fun finishComesWhenAllIsRecordedOrSkipped() {
        val voice = make(Kind.RECORDINGS, Language.RUSSIAN)
        val folder = java.io.File(app.activity.filesDir, "recordings/${voice.id}")
        try {
            folder.mkdirs()
            for (i in 1..18) java.io.File(folder, "%05d.wav".format(java.util.Locale.ROOT, i)).writeBytes(Wav.header(Wav.RATE * 8) + ByteArray(Wav.RATE * 8))  // 4 s
            click("Test")
            app.onNodeWithText("18/20 sentences are recorded").assertIsDisplayed()
            app.onNodeWithText("Sound check", substring = true).assertDoesNotExist()  // sentence 19 has no recording
            press("Back to the previous sentence")
            wait("Sound check: please record this sentence again.\nNo speech was heard.", true)  // silence
            press("Next")
            app.onNodeWithText("Finish").assertDoesNotExist()
            press("Record"); wait("Recording"); Thread.sleep(500); press("Stop"); wait("19/20 sentences are recorded")
            app.onNodeWithText("Finish").assertDoesNotExist()
            press("Next"); press("Skip this sentence")  // the last one
            app.onNodeWithText("All sentences are done. Press Finish.").assertExists()
            app.onNodeWithText("Finish").performClick()
            title("Finish").assertIsDisplayed()
            app.onNodeWithText("Recorded sentences: 19. Length with pauses: 1 min 12 s.").assertIsDisplayed()
            app.onNodeWithText("Skipped sentences: 1.", substring = true).assertIsDisplayed()
            app.onNodeWithText("Save as a ZIP file").assertIsEnabled()
            app.onNodeWithContentDescription("Back").performClick()
            title("Voice creator").assertIsDisplayed()
        } finally {
            delete(voice)
        }
    }
}
