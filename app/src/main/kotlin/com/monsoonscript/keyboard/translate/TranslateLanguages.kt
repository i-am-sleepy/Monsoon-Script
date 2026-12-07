package com.monsoonscript.keyboard.translate

/** One language the translate panel offers: [code] is what the translation service wants, [native] is how its speakers write its name. */
class TranslateLanguage(val code: String, val english: String, val native: String)

/** The languages of the translate panel (L18, D128). Bangla and English come first: they are what the owner types. */
object TranslateLanguages {
    /** "Detect the language": only as a source, the service finds it out. */
    const val AUTO = "auto"

    val all: List<TranslateLanguage> = listOf(
        TranslateLanguage("bn", "Bangla", "বাংলা"),
        TranslateLanguage("en", "English", "English"),
        TranslateLanguage("hi", "Hindi", "हिन्दी"),
        TranslateLanguage("ur", "Urdu", "اردو"),
        TranslateLanguage("ar", "Arabic", "العربية"),
        TranslateLanguage("ne", "Nepali", "नेपाली"),
        TranslateLanguage("ta", "Tamil", "தமிழ்"),
        TranslateLanguage("te", "Telugu", "తెలుగు"),
        TranslateLanguage("mr", "Marathi", "मराठी"),
        TranslateLanguage("gu", "Gujarati", "ગુજરાતી"),
        TranslateLanguage("pa", "Punjabi", "ਪੰਜਾਬੀ"),
        TranslateLanguage("kn", "Kannada", "ಕನ್ನಡ"),
        TranslateLanguage("ml", "Malayalam", "മലയാളം"),
        TranslateLanguage("si", "Sinhala", "සිංහල"),
        TranslateLanguage("fa", "Persian", "فارسی"),
        TranslateLanguage("tr", "Turkish", "Türkçe"),
        TranslateLanguage("id", "Indonesian", "Indonesia"),
        TranslateLanguage("ms", "Malay", "Melayu"),
        TranslateLanguage("th", "Thai", "ไทย"),
        TranslateLanguage("vi", "Vietnamese", "Tiếng Việt"),
        TranslateLanguage("zh-CN", "Chinese", "中文"),
        TranslateLanguage("ja", "Japanese", "日本語"),
        TranslateLanguage("ko", "Korean", "한국어"),
        TranslateLanguage("ru", "Russian", "Русский"),
        TranslateLanguage("es", "Spanish", "Español"),
        TranslateLanguage("fr", "French", "Français"),
        TranslateLanguage("de", "German", "Deutsch"),
        TranslateLanguage("pt", "Portuguese", "Português"),
        TranslateLanguage("it", "Italian", "Italiano"),
        TranslateLanguage("nl", "Dutch", "Nederlands"),
        TranslateLanguage("pl", "Polish", "Polski"),
    )

    private val byCode: Map<String, TranslateLanguage> = all.associateBy { it.code }

    fun find(code: String): TranslateLanguage? = byCode[code]

    /** A code the service knows (or "auto" for a source); anything else (an old or damaged saved value) is not usable. */
    fun isValid(code: String, asSource: Boolean): Boolean = (asSource && code == AUTO) || byCode.containsKey(code)

    /** The name shown on a chip: the language's own name, "Detect" for [AUTO]. */
    fun chipName(code: String, detectLabel: String): String = if (code == AUTO) detectLabel else byCode[code]?.native ?: code

    /** A language to put on the other side when both sides would be the same one. */
    private fun fallbackFor(code: String): String = if (code == "en") "bn" else "en"

    /**
     * A language was picked: the same language on both sides makes no sense, so the side that was NOT touched moves away
     * (to what the touched side was before when that is usable). Returns the pair to use.
     */
    fun resolve(oldFrom: String, oldTo: String, newFrom: String, newTo: String): Pair<String, String> {
        if (newFrom == AUTO || newFrom != newTo) return newFrom to newTo
        return if (newFrom != oldFrom) { // the source was picked
            newFrom to (if (oldFrom != AUTO && oldFrom != newFrom) oldFrom else fallbackFor(newFrom))
        } else { // the target was picked
            (if (oldTo != newTo) oldTo else fallbackFor(newTo)) to newTo
        }
    }

    /**
     * The swap button: source and target change places. With "detect" as the source the language the service found ([detected]) becomes the new target,
     * or English / Bangla when nothing was detected.
     */
    fun swap(from: String, to: String, detected: String?): Pair<String, String> {
        if (from != AUTO) return to to from
        val d = detected?.takeIf { byCode.containsKey(it) && it != to }
        return to to (d ?: fallbackFor(to))
    }

    /** The default target when nothing was chosen yet: a Bangla keyboard translates to English, any other keyboard to Bangla. */
    fun defaultTarget(typingBangla: Boolean): String = if (typingBangla) "en" else "bn"
}
