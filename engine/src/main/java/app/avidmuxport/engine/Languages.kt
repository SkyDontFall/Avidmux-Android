// SPDX-License-Identifier: GPL-3.0-or-later
package app.avidmuxport.engine

import java.util.Locale

/** The languages of ISO 639-2, by their three-letter codes. */
object Languages {
    data class Language(val code: String, val name: String)

    /** The standard has two codes for these. Files may use either; the second is the one for new files. */
    private val OTHER_CODES = mapOf(
        "alb" to "sqi", "arm" to "hye", "baq" to "eus", "bur" to "mya", "chi" to "zho", "cze" to "ces", "dut" to "nld",
        "fre" to "fra", "geo" to "kat", "ger" to "deu", "gre" to "ell", "ice" to "isl", "mac" to "mkd", "mao" to "mri",
        "may" to "msa", "per" to "fas", "rum" to "ron", "slo" to "slk", "tib" to "bod", "wel" to "cym",
    )

    /** Sorted by name, with "undetermined" first. */
    val all: List<Language> by lazy {
        listOf(Language(SoundTrack.UNKNOWN_LANGUAGE, "Undetermined")) + Locale.getISOLanguages()
            .mapNotNull { two ->
                val locale = Locale.forLanguageTag(two)
                val code = runCatching { locale.isO3Language }.getOrNull()?.takeIf { it.length == 3 } ?: return@mapNotNull null
                Language(code, locale.getDisplayLanguage(Locale.ENGLISH)).takeIf { it.name.length > 3 }
            }
            .distinctBy { it.code }.sortedBy { it.name }
    }

    fun nameOf(code: String): String {
        val usual = OTHER_CODES[code] ?: code
        return all.find { it.code == usual }?.name ?: code
    }

    /** What files like "film.en.srt" say about their language, if they do. */
    fun inFileName(name: String): String {
        val word = name.substringBeforeLast('.').substringAfterLast('.', "").lowercase()
        val code = if (word.length == 2) runCatching { Locale.forLanguageTag(word).isO3Language }.getOrDefault("") else OTHER_CODES[word] ?: word
        return all.find { it.code == code || it.name.lowercase() == word }?.code ?: SoundTrack.UNKNOWN_LANGUAGE
    }

    /** Those whose name or code contains the text. */
    fun search(text: String): List<Language> {
        val wanted = text.trim().lowercase()
        val usual = OTHER_CODES[wanted]
        return all.filter { wanted in it.name.lowercase() || it.code.startsWith(wanted) || it.code == usual }
            .sortedBy { !it.name.lowercase().startsWith(wanted) }
    }
}
