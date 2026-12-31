package org.tinyvoca.voicecreator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClonerAmountsTest {
    @Test
    fun amountsAreConsistentForEveryTrainableLanguage() {
        for (language in Language.entries - Cloner.UNREAD) {
            val hours = Amounts.hours(language)
            val steps = Amounts.steps(language)
            assertTrue(language.tag, hours.isNotEmpty() && Amounts.usualHours(language) in hours)
            assertTrue(language.tag, steps.isNotEmpty() && Amounts.usualSteps(language) in steps)
            for (step in steps) {
                val (minH, maxH) = Amounts.training(language, step, Amounts.usualHours(language).toDouble())
                assertTrue("${language.tag} $step: $minH > $maxH", minH <= maxH)
                val limit = Amounts.limit(language, step, Amounts.usualHours(language).toDouble())
                assertTrue("${language.tag} $step: $limit", limit in 2.0..11.0)
            }
        }
    }

    @Test
    fun packPathMatchesAssetsConvention() {
        assertEquals("languages/en.xz", Cloner.pack(Language.ENGLISH_US))
        assertEquals("languages/pt-BR.xz", Cloner.pack(Language.PORTUGUESE))
        assertEquals("languages/zh-CN.xz", Cloner.pack(Language.CHINESE))
        assertEquals("languages/ar.xz", Cloner.pack(Language.ARABIC))
    }

    @Test
    fun testTextsFiltersLengthAndCapsAtTakes() {
        val sample = listOf(
            "Hi.",
            "This is a reasonably sized sentence for testing voice cloning.",
            "Here is another good sentence that should definitely be included.",
            "A third well balanced sentence that fits comfortably in the range.",
            "A fourth clear sentence for evaluating the synthesized speech output.",
            "A fifth clean sentence to fill out the requested sample takes.",
            "A sixth sentence that should not be included because of the cap.",
        )
        val picked = Cloner.testTexts(sample)
        assertEquals(Cloner.TAKES, picked.size)
        assertTrue(picked.none { it == "Hi." })
    }
}
