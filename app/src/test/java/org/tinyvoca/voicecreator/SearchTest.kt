package org.tinyvoca.voicecreator

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    private fun russian(search: String) = matches(search, "Russian", Language.RUSSIAN.otherNames)

    @Test
    fun findsNamesInAnyOrderAndCase() {
        for (search in listOf("", "  ", "rus", "SIAN", "русский russian ", "Русск")) assertTrue(search, russian(search))
        for (search in listOf("english", "russian english", "x")) assertFalse(search, russian(search))
    }
}
