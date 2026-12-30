package org.tinyvoca.voicecreator

import androidx.annotation.StringRes
import java.util.Locale

/** The languages of VoxCPM2; those of Qwen3-TTS are among them. [tag] also names the file with the sentences to read. */
enum class Language(val tag: String, @StringRes val title: Int) {
    ARABIC("ar", R.string.arabic), BURMESE("my", R.string.burmese), CHINESE("zh-CN", R.string.chinese), DANISH("da", R.string.danish),
    DUTCH("nl", R.string.dutch), ENGLISH_US("en-US", R.string.english), FINNISH("fi", R.string.finnish), FRENCH("fr", R.string.french),
    GERMAN("de", R.string.german), GREEK("el", R.string.greek), HEBREW("he", R.string.hebrew), HINDI("hi", R.string.hindi),
    INDONESIAN("id", R.string.indonesian), ITALIAN("it", R.string.italian), JAPANESE("ja", R.string.japanese), KHMER("km", R.string.khmer),
    KOREAN("ko", R.string.korean), LAO("lo", R.string.lao), MALAY("ms", R.string.malay), NORWEGIAN("nb", R.string.norwegian),
    POLISH("pl", R.string.polish), PORTUGUESE("pt-BR", R.string.portuguese), RUSSIAN("ru-RU", R.string.russian), SPANISH("es", R.string.spanish),
    SWAHILI("sw", R.string.swahili), SWEDISH("sv", R.string.swedish), TAGALOG("fil", R.string.tagalog), THAI("th", R.string.thai),
    TURKISH("tr", R.string.turkish), VIETNAMESE("vi", R.string.vietnamese);

    /** What the search finds besides [title]: how its speakers call it, and its name in the phone's language. */
    val otherNames: String get() = Locale.forLanguageTag(tag).let { "${it.getDisplayLanguage(it)} ${it.displayLanguage} ${it.getDisplayLanguage(Locale.ENGLISH)}" }

    companion object {
        /** The phone's language, or English. */
        fun ofPhone() = entries.firstOrNull { Locale.forLanguageTag(it.tag).language == Locale.getDefault().language } ?: ENGLISH_US
    }
}

/** Whether every word of the search is in one of the names, wherever it stands; an empty search finds everything. */
fun matches(search: String, vararg names: String): Boolean {
    val all = names.joinToString(" ")
    return search.trim().split(Regex("\\s+")).all { all.contains(it, ignoreCase = true) }
}
