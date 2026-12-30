package org.tinyvoca.voicecreator

import androidx.annotation.StringRes

/** How good the voice is to be: how many [sentences] are read. Each uses the first ones of the same list, so recordings stay when the choice changes. */
enum class Quality(val id: String, val sentences: Int, val minutes: Int, @StringRes val title: Int) {
    /** What a voice is cloned from. */
    CLONE("clone", 20, 1, R.string.quality_clone),
    /** To try the app: too little for a voice. */
    TEST("test", 20, 1, R.string.quality_test),
    LOW("low", 250, 15, R.string.quality_low),
    MEDIUM("medium", 1000, 60, R.string.quality_medium),
    HIGH("high", 2000, 120, R.string.quality_high),
}
