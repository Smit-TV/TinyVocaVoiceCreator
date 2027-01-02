package org.tinyvoca.voicecreator

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

/** The steps after the clone: the long recordings and the training. */
class FullVoiceTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()
    private val voices get() = ViewModelProvider(app.activity)[Voices::class.java]
    private val cloner get() = ViewModelProvider(app.activity)[Cloner::class.java]
    private var voice: Voice? = null

    private fun put(job: Job, step: String, result: String, user: String = "somebody", slug: String = "voice-creator-x") {
        val key = voice!!.id + job.suffix
        app.activity.getSharedPreferences("clones", 0).edit().putString(key, """{"step":"$step","user":"$user","slug":"$slug","started":1}""").commit()
        File(app.activity.filesDir, "clones/$key").apply { mkdirs() }.let { File(it, "result.json").writeText(result); File(it, "1.flac").writeText("x") }
    }
    private fun make(language: Language) = app.runOnUiThread { voice = voices.add("Full ${language.tag}", Kind.CLONE, language, "") }
    private fun see(text: String) = app.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()

    @After fun remove() { voice?.let { if (it.name != "Keep") app.runOnUiThread { cloner.forget(it); voices.delete(it) } } }

    private val sentence = """{"sample":["00001"],"hours":5.21,"sentences":[{"file":"1.flac","text":"%s"}]}"""

    @Test fun eachStepOpensTheNext() {
        make(Language.RUSSIAN)
        app.runOnUiThread { put(Job.CLONE, "DONE", sentence.format("Test")) }
        app.onNodeWithText(voice!!.name).performClick()
        see("Speech for the full voice"); see("Make the long recordings")
        app.onNodeWithText("Your Tiny Voca voice").assertDoesNotExist()
    }

    @Test fun theVoiceIsTrainedAndSaved() {
        make(Language.RUSSIAN)
        app.runOnUiThread {
            put(Job.CLONE, "DONE", sentence.format("Test")); put(Job.SPEECH, "DONE", sentence.format("Long")); put(Job.TRAINING, "DONE", sentence.format("Trained"))
            File(app.activity.filesDir, "clones/${voice!!.id}-training/voice.zip").writeText("zip")
        }
        app.onNodeWithText(voice!!.name).performClick()
        see("5.2 hours of good speech"); see("Your voice is ready!"); see("Trained"); see("Save the voice for Tiny Voca Fast"); see("Train the voice again")
        assertEquals("zip", cloner.trained(voice!!)!!.readText())
        app.runOnUiThread { cloner.forget(voice!!) }
        assertNull(cloner.trained(voice!!))
    }

    /** What the user reads before the training starts tells how long it takes in this language. */
    private fun trainingAsks(language: Language, words: String) {
        make(language)
        app.runOnUiThread { put(Job.CLONE, "DONE", sentence.format("Test")); put(Job.SPEECH, "DONE", sentence.format("Long")) }
        app.onNodeWithText(voice!!.name).performClick()
        see("Make the long recordings again"); see("Train the voice")
        assertNull(cloner.work(voice!!, Job.TRAINING))
        assertTrue(app.activity.getString(when (language) { Language.RUSSIAN -> R.string.training_question_about; in Cloner.BORROWED -> R.string.training_question_borrowed; else -> R.string.training_question_about }).contains(words))
    }

    @Test fun japaneseIsTrained() = trainingAsks(Language.JAPANESE, "steps. It takes about")
    @Test fun koreanIsTrained() = trainingAsks(Language.KOREAN, "from another language")

    @Test fun hoursAndStepsAreChosen() {
        make(Language.RUSSIAN)
        app.runOnUiThread { put(Job.CLONE, "DONE", sentence.format("Test")); put(Job.SPEECH, "DONE", sentence.format("Long")) }
        app.onNodeWithText(voice!!.name).performClick()
        app.onNodeWithText("Speech:", substring = true).performScrollTo().performClick()
        app.onNodeWithText("5 hours (usual)").performScrollTo().assertIsSelected()
        app.onNodeWithText("2 hours").performScrollTo().performClick()
        assertEquals(2, cloner.hoursWanted(voice!!))
        app.onNodeWithText("Training steps:", substring = true).performScrollTo().performClick()
        app.onNodeWithText("10,000 steps, about 3 to 5 hours (usual)").performScrollTo().assertIsSelected()
        app.onNodeWithText("3,000 steps, about", substring = true).performScrollTo().performClick()
        see("3,000 steps, about 1.5 to 2 hours")
        Cloner(app.activity.application).let { assertEquals(3000, it.stepsWanted(voice!!)); assertEquals(2, it.hoursWanted(voice!!)) }  // read again from the phone
        app.runOnUiThread { cloner.forget(voice!!) }
        assertEquals(10_000, cloner.stepsWanted(voice!!))
    }

    @Test fun amountsFitEveryLanguage() {
        for (language in Language.entries - Cloner.UNREAD) {
            assertTrue(Amounts.usualHours(language) in Amounts.hours(language)); assertTrue(Amounts.usualSteps(language) in Amounts.steps(language))
            for (steps in Amounts.steps(language)) assertTrue("${language.tag} $steps", Amounts.training(language, steps, 5.0).second <= Amounts.limit(language, steps, 5.0))
        }
    }

    /** Lines as they were in the log of a real script on Kaggle. */
    @Test fun testSentencesComeFromTheLog() {
        val log = org.json.JSONArray(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets.open("tests-log.json").bufferedReader().readText()).let { all -> List(all.length()) { all.getString(it) } }
        make(Language.ENGLISH_US)
        app.runOnUiThread { put(Job.CLONE, "DONE", sentence.format("Test")); put(Job.SPEECH, "DONE", sentence.format("Long")); put(Job.TRAINING, "WORKING", "{}") }
        cloner.keepTests(voice!!, log.dropLast(1))  // the end is not there yet
        assertEquals(5, cloner.tests(voice!!).size)
        cloner.keepTests(voice!!, log + "TEST {\"step\":1,\"file\":\"../../evil.ogg\",\"text\":\"x\",\"part\":0,\"of\":1,\"data\":\"AAAA\"}")
        val tests = cloner.tests(voice!!)
        assertEquals(listOf(10, 10, 10, 5, 5, 5), tests.map { it.step })
        for (test in tests) android.media.MediaPlayer().run { setDataSource(test.file.path); prepare(); assertTrue("$duration", duration > 500); release() }
        app.onNodeWithText(voice!!.name).performClick()
        see("Test sentences during the training"); see("10 steps, sentence 1"); see("5 steps, sentence 3")
        app.runOnUiThread { cloner.forget(voice!!) }
        assertTrue(cloner.tests(voice!!).isEmpty())
    }

    @Test fun theVoiceOfAnEarlierStepIsKept() {
        make(Language.RUSSIAN)
        app.runOnUiThread {
            put(Job.CLONE, "DONE", sentence.format("Test")); put(Job.SPEECH, "DONE", sentence.format("Long"))
            put(Job.TRAINING, "DONE", """{"sentences":[{"file":"1.flac","text":"End"}],"tests":[{"step":3000,"file":"test-3000-1.ogg","text":"Early"},{"step":6000,"file":"test-6000-1.ogg","text":"Later"}],"voices":{"3000":"voice-3000.zip","6000":"../x.zip"}}""")
            for (name in listOf("voice.zip", "voice-3000.zip", "test-3000-1.ogg", "test-6000-1.ogg")) File(app.activity.filesDir, "clones/${voice!!.id}-training/$name").writeText(name)
        }
        app.onNodeWithText(voice!!.name).performClick()
        see("6,000 steps, sentence 1: Later"); see("Save the voice of 3,000 steps")
        app.onNodeWithText("Save the voice of 6,000 steps").assertDoesNotExist()
        assertEquals(setOf(3000), cloner.keptSteps(voice!!))
        assertEquals("voice-3000.zip", kotlinx.coroutines.runBlocking { cloner.trainedAt(voice!!, 3000, "none") }.readText())  // there already: Kaggle is not asked
        // The same as the button does, when the phone is turned or the user goes away meanwhile; on its own page the phone would ask for a place
        app.onNodeWithContentDescription("Back").performClick(); app.waitForIdle()
        app.runOnUiThread { cloner.fetch(voice!!, 3000, "none"); app.activity.recreate() }
        app.waitUntil(5_000) { !cloner.fetching(voice!!, 3000) }
        assertTrue(cloner.fetched(voice!!, 3000)); assertEquals(null, cloner.savingMessage(voice!!, 3000))
        app.runOnUiThread { cloner.fetch(voice!!, 3000, "none"); cloner.notWanted(voice!!, 3000) }
        app.waitUntil(5_000) { !cloner.fetching(voice!!, 3000) }
        assertTrue(!cloner.fetched(voice!!, 3000))
        app.runOnUiThread { cloner.fetch(voice!!, 3000, null) }
        app.waitUntil(5_000) { !cloner.fetching(voice!!, 3000) }
        assertEquals(R.string.kaggle_wrong_token, cloner.savingMessage(voice!!, 3000))
    }

    @Test fun swedishHasOnlyTestSentences() {
        make(Language.SWEDISH)
        app.runOnUiThread { put(Job.CLONE, "DONE", sentence.format("Test")) }
        app.onNodeWithText(voice!!.name).performClick()
        see("Only test sentences can be made in this language.")
        app.onNodeWithText("Make the long recordings").assertDoesNotExist()
    }

    @Test fun everyTrainedLanguageHasItsFile() {
        for (language in Language.entries) {
            val there = runCatching { app.activity.assets.open(Cloner.pack(language)).use { it.readBytes().size } }.getOrDefault(0)
            assertEquals(language.tag, language !in Cloner.UNREAD && language != Language.RUSSIAN, there > 10_000)
        }
    }

    @Test fun aTestVoiceIsChosen() {
        app.runOnUiThread { voice = voices.add("Described", Kind.DESCRIPTION, Language.RUSSIAN, "a calm man") }
        app.onNodeWithText("Described").performClick()
        see("Make test voices")
        app.onNodeWithText("Speech for the full voice").assertDoesNotExist()
        app.onNodeWithContentDescription("Back").performClick()
        app.runOnUiThread {
            cloner.forget(voice!!)
            put(Job.CLONE, "DONE", """{"sentences":[{"file":"1.flac","text":"Hello"},{"file":"2.flac","text":"Hello"}]}""")
            File(app.activity.filesDir, "clones/${voice!!.id}/2.flac").writeText("x")
        }
        app.onNodeWithText("Described").performClick()
        see("They all say: Hello"); see("Voice 1"); see("No voice is chosen yet."); see("Make new test voices")
        app.onNodeWithText("Make the long recordings").assertDoesNotExist()
        app.onNodeWithContentDescription("Choose voice 2").performScrollTo().assertIsNotSelected().performClick().assertIsSelected()
        app.onNodeWithContentDescription("Choose voice 1").assertIsNotSelected()
        see("Voice 2 is chosen."); see("Make the long recordings")
        assertEquals("2.flac", cloner.chosen(voice!!))
        assertEquals("2.flac", Cloner(app.activity.application).chosen(voice!!))  // read again from the phone
        app.runOnUiThread { cloner.forget(voice!!) }
        assertNull(cloner.chosen(voice!!))
    }

    @Test fun everyLanguageHasATestText() {
        val recorder = ViewModelProvider(app.activity)[Recorder::class.java]
        for (language in Language.entries) {
            val text = Cloner.testText(language, recorder.sentences(language))
            org.junit.Assert.assertTrue("${language.tag} ${text.length}: $text", text.length in 30..260)
            println("test text ${language.tag} ${text.length}: $text")
        }
    }

    /** Uses GPU time: with a real token, and a description in files/test-description. Leaves the voice. */
    @Test fun testVoicesAreStarted() {
        val token = File(app.activity.filesDir, "test-token")
        val description = File(app.activity.filesDir, "test-description")
        assumeTrue("no real token", token.exists() && description.exists())
        app.runOnUiThread {
            KaggleKey(app.activity).set(token.readText()); token.delete()
            voice = voices.add("Keep", Kind.DESCRIPTION, Language.RUSSIAN, description.readText().trim()); description.delete()
        }
        app.onNodeWithText("Keep").performClick()
        app.onNodeWithText("Make test voices").performScrollTo().performClick()
        app.waitUntil(20_000) { app.onAllNodesWithText("Kaggle account: ", substring = true).fetchSemanticsNodes().isNotEmpty() }
        app.onNodeWithText("Start").performClick()
        app.waitUntil(60_000) { cloner.work(voice!!)?.step in listOf(Cloner.Step.WORKING, Cloner.Step.FAILED) }
        assertEquals("${cloner.work(voice!!)}", Cloner.Step.WORKING, cloner.work(voice!!)!!.step)
        println("design slug ${cloner.work(voice!!)!!.slug}")
    }

    /** With a real token, and "user slug" of a finished training in files/test-training. Uses no GPU time. */
    @Test fun anEarlierVoiceComesFromKaggle() {
        val token = File(app.activity.filesDir, "test-token")
        val training = File(app.activity.filesDir, "test-training")
        assumeTrue("no real token", token.exists() && training.exists())
        val (user, slug) = training.readText().trim().split(' ')
        val real = token.readText().trim(); token.delete(); training.delete()
        make(Language.ENGLISH_US)
        app.runOnUiThread { put(Job.CLONE, "DONE", sentence.format("Test"), user); put(Job.SPEECH, "DONE", sentence.format("Long"), user); put(Job.TRAINING, "WORKING", "{}", user, slug) }
        kotlinx.coroutines.runBlocking { cloner.look(voice!!, real, Job.TRAINING) }
        assertEquals("${cloner.work(voice!!, Job.TRAINING)}", Cloner.Step.DONE, cloner.work(voice!!, Job.TRAINING)!!.step)
        assertEquals(setOf(5, 10), cloner.keptSteps(voice!!)); assertEquals(6, cloner.tests(voice!!).size)
        val file = kotlinx.coroutines.runBlocking { cloner.trainedAt(voice!!, 5, real) }
        assertTrue(java.util.zip.ZipFile(file).use { zip -> listOf("model.onnx", "model.json").all { zip.getEntry(it) != null } })
        assertTrue(!file.readBytes().contentEquals(cloner.trained(voice!!)!!.readBytes()))
    }

    /** Uses GPU time: after testVoicesAreStarted, when Kaggle has made the voices. The token is in the app already. */
    @Test fun theChosenVoiceReads() {
        voice = voices.all.firstOrNull { it.name == "Keep" && it.kind == Kind.DESCRIPTION }
        assumeTrue("no voices from Kaggle", voice != null && KaggleKey(app.activity).isSet)
        app.runOnUiThread { Cloner.hours = 0.1 }
        app.onNodeWithText("Keep").performClick()
        app.waitUntil(90_000) { app.onAllNodesWithText("Voice 5").fetchSemanticsNodes().isNotEmpty() }
        app.onNodeWithContentDescription("Choose voice 1").performScrollTo().performClick()
        app.onNodeWithText("Make the long recordings").performScrollTo().performClick()
        app.onNodeWithText("Start").performClick()
        app.waitUntil(60_000) { cloner.work(voice!!, Job.SPEECH)?.step in listOf(Cloner.Step.WORKING, Cloner.Step.FAILED) }
        assertEquals("${cloner.work(voice!!, Job.SPEECH)}", Cloner.Step.WORKING, cloner.work(voice!!, Job.SPEECH)!!.step)
        println("speech slug ${cloner.work(voice!!, Job.SPEECH)!!.slug}")
    }

    /** Uses GPU time: with a real token, and "user slug" of a script with long recordings in files/test-speech. Leaves the voice. */
    @Test fun trainingIsStarted() {
        val token = File(app.activity.filesDir, "test-token")
        val speech = File(app.activity.filesDir, "test-speech")
        assumeTrue("no real token", token.exists() && speech.exists())
        val (user, slug) = speech.readText().trim().split(' ')
        app.runOnUiThread {
            KaggleKey(app.activity).set(token.readText()); token.delete(); speech.delete()
            Cloner.steps = 200
            voice = voices.add("Keep", Kind.CLONE, Language.RUSSIAN, "")
            put(Job.CLONE, "DONE", sentence.format("Test"), user); put(Job.SPEECH, "DONE", sentence.format("Long"), user, slug)
        }
        app.onNodeWithText("Keep").performClick()
        app.onNodeWithText("Train the voice").performScrollTo().performClick()
        app.waitUntil(20_000) { app.onAllNodesWithText("Kaggle account: $user", substring = true).fetchSemanticsNodes().isNotEmpty() }
        app.onNodeWithText("Start").performClick()
        app.waitUntil(60_000) { cloner.work(voice!!, Job.TRAINING)?.step in listOf(Cloner.Step.WORKING, Cloner.Step.FAILED) }
        assertEquals("${cloner.work(voice!!, Job.TRAINING)}", Cloner.Step.WORKING, cloner.work(voice!!, Job.TRAINING)!!.step)
        println("training slug ${cloner.work(voice!!, Job.TRAINING)!!.slug}")
    }
}
