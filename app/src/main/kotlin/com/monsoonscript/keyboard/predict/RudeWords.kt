package com.monsoonscript.keyboard.predict

/**
 * The runtime list of rude words (L19, D130): real profanity, slurs and vulgar slang, a few hundred words from `assets/predict/rude_words.txt`
 * (written by `tools/pack_rude_words.py`; the dictionary packs never contain them anyway, D42). With the setting "Hide rude words" on (default) the prediction
 * worker keeps these words out of the suggestions and out of typo fixes even when the owner has typed them himself (learned words). The word the owner is typing
 * right now is never touched: it is his text. Words are in [TextNorm.key] form. Pure Kotlin, tested.
 */
class RudeWords(private val words: Set<String>) {
    val size: Int get() = words.size

    fun isRude(key: String): Boolean = words.contains(key)

    companion object {
        const val ASSET = "predict/rude_words.txt"

        /** One word per line; blank lines and spaces around a word are ignored. */
        fun parse(text: String): RudeWords {
            val set = HashSet<String>()
            for (line in text.lineSequence()) {
                val w = line.trim()
                if (w.isNotEmpty()) set.add(w)
            }
            return RudeWords(set)
        }

        val NONE = RudeWords(emptySet())
    }
}
