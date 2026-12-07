package com.monsoonscript.keyboard.translate

/** Why a translation did not come: Offline mode is on (nothing was sent), no connection, the service refused us, or the answer was not understood. */
enum class FailKind { OFFLINE_MODE, NO_NETWORK, BLOCKED, BAD_ANSWER }

sealed class TranslateOutcome {
    class Ok(val text: String, val detected: String?) : TranslateOutcome()
    class Fail(val kind: FailKind) : TranslateOutcome()
}

/** Whatever does one translation (L18, D128): today Google's free web endpoint, tomorrow maybe an offline engine. [done] is called exactly once, on the main thread. */
interface TranslateEngine {
    fun translate(text: String, from: String, to: String, done: (TranslateOutcome) -> Unit)
}

/** The timer of the session (a Handler on the phone, a fake in the tests). */
interface TranslateClock {
    fun postDelayed(ms: Long, r: Runnable): Any
    fun cancel(token: Any)
}

/** What the panel and the keyboard service show: a translation arrived, one is on its way, it failed, or there is nothing to translate any more. */
interface TranslateListener {
    fun onBusy()
    fun onTranslated(text: String, detected: String?)
    fun onFailed(kind: FailKind)
    fun onCleared()
}

/**
 * The live translation of the translate box (L18, D128): every change of the source text restarts a short timer, when it runs out the text is translated, and only the
 * answer of the newest request counts (an older one that arrives late is dropped). Equal requests are answered from a small memory. In Offline mode ([isOffline]) nothing
 * is ever sent. Pure Kotlin: the clock, the engine and the listener are handed in, so the rhythm and the dropping of old answers are tested without a phone.
 */
class TranslateSession(
    private val engine: TranslateEngine,
    private val clock: TranslateClock,
    private val listener: TranslateListener,
    private val isOffline: () -> Boolean,
) {
    companion object {
        /** Wait after a letter: the next one may follow. */
        const val TYPE_MS = 450L

        /** Wait after a space or a mark: a word or a sentence just ended, so the answer is wanted now. */
        const val FAST_MS = 120L
        private const val CACHE_MAX = 40
        private const val MARKS = ".!?,;:\u0964\u061F\u3002" // . ! ? , ; : danda, Arabic question mark, ideographic full stop

        fun delayFor(text: String): Long {
            val last = text.lastOrNull() ?: return TYPE_MS
            return if (last.isWhitespace() || MARKS.indexOf(last) >= 0) FAST_MS else TYPE_MS
        }
    }

    /** The source language ("auto" = let the service find out) and the target language. Change them with [languagesChanged]. */
    var from: String = TranslateLanguages.AUTO
    var to: String = "en"

    private var latest = ""
    private var applied: String? = null // the source text the listener holds a translation of
    private var inFlight: String? = null // the source text of the request on its way
    private var seq = 0
    private var timer: Any? = null
    private val waiting = ArrayList<() -> Unit>()
    private val cache = object : LinkedHashMap<String, TranslateOutcome.Ok>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TranslateOutcome.Ok>?): Boolean = size > CACHE_MAX
    }

    private fun key(text: String) = "$from|$to|$text"

    /** The source text changed (a letter typed, a word finished, deleted, cleared). */
    fun setSource(text: String) {
        latest = text
        cancelTimer()
        if (text.isBlank()) {
            seq++ // whatever is on its way is not wanted any more
            inFlight = null
            applied = null
            listener.onCleared()
            finishWaiting()
            return
        }
        timer = clock.postDelayed(delayFor(text), Runnable {
            timer = null
            start()
        })
    }

    /** The source or target language was changed: translate again at once. */
    fun languagesChanged() {
        cancelTimer()
        applied = null
        inFlight = null
        seq++
        if (latest.isNotBlank()) start()
    }

    /** Runs [done] when the translation of the current source text is in (at once if it already is, or if there is nothing to translate); also after a failure. */
    fun flush(done: () -> Unit) {
        if (latest.isBlank() || (applied == latest && timer == null)) {
            done()
            return
        }
        waiting.add(done)
        if (inFlight == latest) return // its answer is coming
        cancelTimer()
        start()
    }

    /** Forget the text and anything on its way (the panel was closed or the box cleared by the app). */
    fun reset() {
        cancelTimer()
        seq++
        latest = ""
        applied = null
        inFlight = null
        finishWaiting()
    }

    private fun start() {
        val text = latest
        if (text.isBlank()) return
        if (isOffline()) { // D10: Offline mode sends nothing, ever
            applied = null
            inFlight = null
            listener.onFailed(FailKind.OFFLINE_MODE)
            finishWaiting()
            return
        }
        val k = key(text)
        val hit = cache[k]
        if (hit != null) {
            seq++
            inFlight = null
            deliver(text, hit)
            return
        }
        val mine = ++seq
        inFlight = text
        listener.onBusy()
        engine.translate(text, from, to) { outcome ->
            if (mine != seq) return@translate // a newer request or a clear came after this one: its answer is old news
            inFlight = null
            when (outcome) {
                is TranslateOutcome.Ok -> {
                    cache[k] = outcome
                    deliver(text, outcome)
                }
                is TranslateOutcome.Fail -> {
                    listener.onFailed(outcome.kind)
                    finishWaiting()
                }
            }
        }
    }

    private fun deliver(text: String, ok: TranslateOutcome.Ok) {
        applied = text
        listener.onTranslated(ok.text, ok.detected)
        if (text == latest) {
            finishWaiting()
        } else if (waiting.isNotEmpty()) { // the text moved on while someone waits for the final answer: get that one
            cancelTimer()
            start()
        }
    }

    private fun cancelTimer() {
        timer?.let { clock.cancel(it) }
        timer = null
    }

    private fun finishWaiting() {
        if (waiting.isEmpty()) return
        val copy = ArrayList(waiting)
        waiting.clear()
        for (w in copy) w()
    }
}
