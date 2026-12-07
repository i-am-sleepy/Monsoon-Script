package com.monsoonscript.keyboard.translate

import com.monsoonscript.keyboard.clipboard.MiniJson
import java.net.URLEncoder

/**
 * The request to and the answer from Google Translate's free web endpoint (L18, D128): the same one the Translate website and many apps use, no account and no key.
 * It is NOT an official, supported API: Google may slow it down, block it or change it, which is why everything that touches it lives in this one file behind
 * [TranslateEngine] and shows an honest message when it fails. Pure functions, tested without a network.
 */
object GoogleTranslateApi {
    private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single"

    /** The address for one translation. Only [text] (what was typed into the translate box) leaves the phone; [from] may be "auto". */
    fun url(text: String, from: String, to: String): String =
        "$ENDPOINT?client=gtx&sl=${enc(from)}&tl=${enc(to)}&dt=t&ie=UTF-8&oe=UTF-8&q=${enc(text)}"

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** What came back: the translated [text] and the language the service recognised ([detected], null when it said nothing). */
    class Answer(val text: String, val detected: String?)

    /**
     * The answer is a nested array: `[[["translated chunk","source chunk",...],["chunk 2","source 2",...]],null,"bn",...]`. The chunks (one per sentence) are joined;
     * the third entry is the detected source language. Null when the body is not that shape or holds no text.
     */
    fun parse(body: String): Answer? {
        val parsed = try {
            MiniJson.parse(body) // the project's own pure JSON reader (it throws on damaged text)
        } catch (e: IllegalArgumentException) {
            return null
        }
        val root = parsed as? List<*> ?: return null
        val chunks = root.getOrNull(0) as? List<*> ?: return null
        val sb = StringBuilder()
        for (c in chunks) {
            val piece = (c as? List<*>)?.getOrNull(0) as? String ?: continue
            sb.append(piece)
        }
        if (sb.isEmpty()) return null
        return Answer(sb.toString(), root.getOrNull(2) as? String)
    }
}
