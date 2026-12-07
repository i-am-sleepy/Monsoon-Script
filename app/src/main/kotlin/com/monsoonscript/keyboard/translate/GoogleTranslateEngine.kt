package com.monsoonscript.keyboard.translate

import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * The one place of the keyboard that sends typed text over the internet (L18, D128, which relaxes D10 for this single button): the text of the translate box, nothing else,
 * only after the owner typed it there, never from a password field (the panel does not open there) and never in Offline mode ([TranslateSession] asks first).
 * HTTPS only, no cookies, no account, no identifier of the phone. Two small background threads so a slow answer never freezes typing; answers are handed back on the main thread.
 */
class GoogleTranslateEngine : TranslateEngine {
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2) { r -> Thread(r, "translate").apply { isDaemon = true } }

    override fun translate(text: String, from: String, to: String, done: (TranslateOutcome) -> Unit) {
        pool.execute {
            val outcome = fetch(text, from, to)
            main.post { done(outcome) }
        }
    }

    private fun fetch(text: String, from: String, to: String): TranslateOutcome {
        var conn: HttpURLConnection? = null
        return try {
            val c = URL(GoogleTranslateApi.url(text, from, to)).openConnection() as HttpURLConnection
            conn = c
            c.requestMethod = "GET"
            c.connectTimeout = CONNECT_MS
            c.readTimeout = READ_MS
            c.instanceFollowRedirects = false // a redirect would be a login or consent page, not an answer
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MonsoonScript")
            c.setRequestProperty("Accept", "application/json")
            when (val code = c.responseCode) {
                200 -> {
                    val body = c.inputStream.use { read(it) }
                    val answer = if (body == null) null else GoogleTranslateApi.parse(body)
                    if (answer == null) TranslateOutcome.Fail(FailKind.BAD_ANSWER) else TranslateOutcome.Ok(answer.text, answer.detected)
                }
                403, 429, 503 -> TranslateOutcome.Fail(FailKind.BLOCKED)
                else -> TranslateOutcome.Fail(if (code in 500..599) FailKind.BLOCKED else FailKind.BAD_ANSWER)
            }
        } catch (e: IOException) {
            TranslateOutcome.Fail(FailKind.NO_NETWORK) // no connection, a timeout or a broken one
        } catch (e: SecurityException) {
            TranslateOutcome.Fail(FailKind.NO_NETWORK)
        } finally {
            conn?.disconnect()
        }
    }

    /** The answer as text, or null when it is bigger than any translation of a few hundred letters can be. */
    private fun read(input: InputStream): String? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private companion object {
        const val CONNECT_MS = 5000
        const val READ_MS = 8000
        const val MAX_BYTES = 256 * 1024
    }
}
