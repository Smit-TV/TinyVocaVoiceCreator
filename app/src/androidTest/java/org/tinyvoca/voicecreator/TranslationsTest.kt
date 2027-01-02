package org.tinyvoca.voicecreator

import android.app.LocaleManager
import android.os.LocaleList
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale

/** Opens the screens in every language of the app. */
class TranslationsTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    private val all = "ar be bg bn da de el en es fa fi fr gu he hi id it ja kk ko lg mg ml ne nl pl pt pt-PT ru sa si sr sw te th tr ur uz vi zh".split(' ')
    private val cut = mutableListOf<String>()

    private fun text(id: Int, vararg args: Any) = app.activity.getString(id, *args)

    private fun speak(tag: String) {
        app.runOnUiThread { app.activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag) }
        val wanted = Locale.forLanguageTag(tag).language.ifEmpty { InstrumentationLocale }
        app.waitUntil(10_000) { runCatching { app.activity.resources.configuration.locales[0].language == wanted && !app.activity.isDestroyed }.getOrDefault(false) }
        app.waitForIdle()
    }

    private fun tab(id: Int) = app.onNode(hasText(text(id)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).performClick()
    private fun title(id: Int) = app.onNode(hasText(text(id)) and isHeading()).assertExists()

    /** Remembers every text on the screen that does not fit in its place. */
    private fun look(tag: String, screen: String) {
        app.waitForIdle()
        app.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().forEach { node ->
            val found = mutableListOf<TextLayoutResult>()
            app.runOnUiThread { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(found) }
            for (it in found) {
                val words = it.layoutInput.text.text
                val lines = 0 until it.lineCount
                // In a line with two directions the space at its end is measured too, though nobody sees it
                val space = with(it.layoutInput.density) { it.layoutInput.style.fontSize.toPx() } / 2
                val outside = it.multiParagraph.height > it.size.height + 1 || lines.any { n -> it.getLineRight(n) - it.getLineLeft(n) > it.size.width + 1 + (if (words.getOrNull(it.getLineEnd(n) - 1) == ' ') space else 0f) || it.isLineEllipsized(n) }
                // These languages may break a line inside a word
                val broken = tag !in setOf("ja", "ko", "th", "zh") && lines.toList().dropLast(1).any { n -> it.getLineEnd(n).let { end -> words[end - 1].isLetter() && words[end].isLetter() } }
                if (outside || broken) cut += "$tag, $screen, ${if (outside) "outside" else "broken word"}: $words"
            }
        }
    }

    @After
    fun back() { app.activity.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.getEmptyLocaleList() }

    @Test
    fun everyLanguageOpensTheScreens() {
        assumeTrue(android.os.Build.VERSION.SDK_INT >= 33)
        val listed = android.app.LocaleConfig(app.activity).supportedLocales!!
        assertEquals(all.toSet(), (0 until listed.size()).map { listed[it].toLanguageTag() }.toSet())
        for (tag in all) {
            speak(tag)
            val rightToLeft = tag in setOf("ar", "fa", "he", "ur")
            assertEquals(tag, if (rightToLeft) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR, app.activity.resources.configuration.layoutDirection)
            assertEquals("$tag stays English", tag != "en", text(R.string.settings) != "Settings")
            for (count in listOf(0, 1, 2, 3, 5, 11, 21, 100)) for (field in R.plurals::class.java.fields) {
                val made = app.activity.resources.getQuantityString(field.getInt(null), count, count)
                assertTrue("$tag ${field.name}: $made", '%' !in made)
            }
            tab(R.string.kaggle); title(R.string.kaggle); look(tag, "Kaggle")
            tab(R.string.settings); title(R.string.settings); look(tag, "settings")
            app.onNodeWithText(text(R.string.about)).performScrollTo().performClick(); title(R.string.about); look(tag, "about")
            app.onNodeWithContentDescription(text(R.string.back)).performClick()
            tab(R.string.voices); look(tag, "voices")
            val voices = ViewModelProvider(app.activity)[Voices::class.java]
            for (kind in listOf(Kind.CLONE, Kind.DESCRIPTION, Kind.OLD)) {
                lateinit var voice: Voice
                app.runOnUiThread { voice = voices.add("Test $tag $kind", kind, Language.ENGLISH_US, "A calm man") }
                try {
                    app.onNodeWithText(voice.name).performScrollTo().performClick()
                    app.onNode(hasText(voice.name) and isHeading()).assertExists()
                    look(tag, "$kind")
                    if (kind == Kind.CLONE) {
                        app.onNodeWithText(text(R.string.start_recording)).performScrollTo().performClick(); look(tag, "recording")
                        app.onNodeWithContentDescription(text(R.string.back)).performClick()
                    }
                    app.onNodeWithContentDescription(text(R.string.back)).performClick()
                } finally { app.runOnUiThread { voices.delete(voice) } }
                app.waitForIdle()
            }
        }
        assertTrue(cut.joinToString("\n", "Does not fit:\n"), cut.isEmpty())
    }

    private companion object { val InstrumentationLocale: String = Locale.getDefault().language }
}
