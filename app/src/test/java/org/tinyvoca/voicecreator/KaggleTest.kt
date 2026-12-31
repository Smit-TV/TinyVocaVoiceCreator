package org.tinyvoca.voicecreator

import org.junit.Assert.assertEquals
import org.junit.Test

class KaggleTest {
    @Test
    fun parsesValidQuotaDurations() {
        assertEquals(0.0, Kaggle.toHours("0s"), 1e-9)
        assertEquals(1.5, Kaggle.toHours("5400s"), 1e-9)
        assertEquals(30.0, Kaggle.toHours("108000s"), 1e-9)
        assertEquals(0.25, Kaggle.toHours("900.0s"), 1e-9)
    }

    @Test(expected = NumberFormatException::class)
    fun rejectsMalformedQuotaDuration() {
        Kaggle.toHours("not-a-number")
    }

    @Test(expected = NumberFormatException::class)
    fun rejectsNegativeQuotaDuration() {
        Kaggle.toHours("-10s")
    }

    @Test(expected = NumberFormatException::class)
    fun rejectsNonFiniteQuotaDuration() {
        Kaggle.toHours("NaNs")
    }
}
