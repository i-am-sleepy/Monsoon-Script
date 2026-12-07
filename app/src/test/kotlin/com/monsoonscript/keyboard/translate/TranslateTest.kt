package com.monsoonscript.keyboard.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure parts of translate (L18, D128): the language list, the service's request and answer, and the live-typing rhythm of the session. */
class TranslateTest {

    // ---- languages

    @Test fun languageCodesAreUniqueAndBanglaAndEnglishComeFirst() {
        val codes = TranslateLanguages.all.map { it.code }
        assertEquals(codes.size, codes.toSet().size)
        assertEquals("bn", codes[0])
        assertEquals("en", codes[1])
        assertFalse("auto is no language of its own", codes.contains(TranslateLanguages.AUTO))
    }

    @Test fun autoIsOnlyValidAsASource() {
        assertTrue(TranslateLanguages.isValid("auto", asSource = true))
        assertFalse(TranslateLanguages.isValid("auto", asSource = false))
        assertTrue(TranslateLanguages.isValid("bn", asSource = false))
        assertFalse(TranslateLanguages.isValid("xx", asSource = true))
        assertEquals("Detect", TranslateLanguages.chipName("auto", "Detect"))
        assertEquals("English", TranslateLanguages.chipName("en", "Detect"))
    }

    @Test fun defaultTargetFollowsTheKeyboard() {
        assertEquals("en", TranslateLanguages.defaultTarget(typingBangla = true))
        assertEquals("bn", TranslateLanguages.defaultTarget(typingBangla = false))
    }

    @Test fun pickingTheOtherSidesLanguageMakesThemChangePlaces() {
        // source bn, target en; the target is set to bn: the source moves to what the target was
        assertEquals("en" to "bn", TranslateLanguages.resolve("bn", "en", "bn", "bn"))
        // the source is set to en: the target moves to what the source was
        assertEquals("en" to "bn", TranslateLanguages.resolve("bn", "en", "en", "en"))
        // from detect: the target picks the language that was... nothing to fall back to, so English / Bangla
        assertEquals("en" to "bn", TranslateLanguages.resolve("auto", "bn", "en", "bn").let { it.first to it.second })
        assertEquals("bn" to "en", TranslateLanguages.resolve("auto", "en", "bn", "en"))
        // different languages: untouched
        assertEquals("auto" to "hi", TranslateLanguages.resolve("auto", "en", "auto", "hi"))
        assertEquals("hi" to "bn", TranslateLanguages.resolve("bn", "bn", "hi", "bn"))
    }

    @Test fun swapExchangesTheSidesAndUsesTheDetectedLanguageForDetect() {
        assertEquals("en" to "bn", TranslateLanguages.swap("bn", "en", null))
        assertEquals("en" to "bn", TranslateLanguages.swap("auto", "en", "bn"))
        assertEquals("en" to "bn", TranslateLanguages.swap("auto", "en", null)) // nothing detected: Bangla
        assertEquals("bn" to "en", TranslateLanguages.swap("auto", "bn", null))
        assertEquals("bn" to "en", TranslateLanguages.swap("auto", "bn", "bn")) // detected = target: not usable
        assertEquals("hi" to "en", TranslateLanguages.swap("auto", "hi", "en"))
        assertEquals("bn" to "en", TranslateLanguages.swap("auto", "bn", "zz")) // an unknown code is ignored
    }

    // ---- the service

    @Test fun requestCarriesOnlyTheTypedTextAndTheLanguages() {
        val u = GoogleTranslateApi.url("hello world", "auto", "bn")
        assertTrue(u.startsWith("https://translate.googleapis.com/translate_a/single?"))
        assertTrue(u.contains("sl=auto") && u.contains("tl=bn") && u.contains("dt=t"))
        assertTrue(u.endsWith("q=hello+world"))
    }

    @Test fun requestEscapesBanglaAndSpecialCharacters() {
        val u = GoogleTranslateApi.url("ক & খ=গ", "bn", "en")
        assertTrue(u.endsWith("q=%E0%A6%95+%26+%E0%A6%96%3D%E0%A6%97"))
        assertFalse("an & inside the text must not start a new parameter", u.substringAfter("q=").contains("&"))
    }

    @Test fun answerJoinsTheSentenceChunksAndReadsTheDetectedLanguage() {
        val body = """[[["আমি ভালো আছি। ","I am fine. ",null,null,10],["তুমি কেমন আছো?","How are you?",null,null,10]],null,"en",null,null,null,null,[]]"""
        val a = GoogleTranslateApi.parse(body)!!
        assertEquals("আমি ভালো আছি। তুমি কেমন আছো?", a.text)
        assertEquals("en", a.detected)
    }

    @Test fun answerReadsEscapedBanglaAndEmoji() {
        val a = GoogleTranslateApi.parse("[[[\"\\u09ac\\u09be\\u0982\\u09b2\\u09be \\ud83d\\ude00\",\"x\"]]]")!!
        assertEquals("বাংলা \uD83D\uDE00", a.text)
    }

    @Test fun damagedAnswersGiveNullNotAnException() {
        for (bad in listOf("", "[", "[[[\"x", "[[[1,2]]", "not json", "[[[\"a\"]]] extra")) {
            assertNull("[$bad]", GoogleTranslateApi.parse(bad))
        }
        assertNull(GoogleTranslateApi.parse("[".repeat(500)))
    }

    @Test fun answerWithoutTextOrInTheWrongShapeIsRefused() {
        assertNull(GoogleTranslateApi.parse("[]"))
        assertNull(GoogleTranslateApi.parse("[[]]"))
        assertNull(GoogleTranslateApi.parse("[null]"))
        assertNull(GoogleTranslateApi.parse("{\"error\":1}"))
        assertNull(GoogleTranslateApi.parse("<html>blocked</html>"))
        assertNotNull(GoogleTranslateApi.parse("""[[["x","y"]]]"""))
        assertNull(GoogleTranslateApi.parse("""[[["x","y"]]]""")!!.detected)
    }

    // ---- session

    private class Clock : TranslateClock {
        var now = 0L
        private class Item(val at: Long, val r: Runnable)
        private val items = ArrayList<Item>()
        override fun postDelayed(ms: Long, r: Runnable): Any = Item(now + ms, r).also { items.add(it) }
        override fun cancel(token: Any) {
            items.remove(token)
        }
        fun advance(ms: Long) {
            val end = now + ms
            while (true) {
                val next = items.filter { it.at <= end }.minByOrNull { it.at } ?: break
                items.remove(next)
                now = next.at
                next.r.run()
            }
            now = end
        }
        val pending: Int get() = items.size
    }

    private class Engine : TranslateEngine {
        class Req(val text: String, val from: String, val to: String, val done: (TranslateOutcome) -> Unit)
        val requests = ArrayList<Req>()
        override fun translate(text: String, from: String, to: String, done: (TranslateOutcome) -> Unit) {
            requests.add(Req(text, from, to, done))
        }
    }

    private class Listener : TranslateListener {
        val log = ArrayList<String>()
        override fun onBusy() { log.add("busy") }
        override fun onTranslated(text: String, detected: String?) { log.add("ok:$text:$detected") }
        override fun onFailed(kind: FailKind) { log.add("fail:$kind") }
        override fun onCleared() { log.add("clear") }
    }

    private class Rig(offline: Boolean = false) {
        val clock = Clock()
        val engine = Engine()
        val listener = Listener()
        var offline = offline
        val session = TranslateSession(engine, clock, listener) { this.offline }
    }

    @Test fun aLetterWaitsForTheNextOneThenTheTextIsTranslated() {
        val r = Rig()
        r.session.setSource("hel")
        r.clock.advance(TranslateSession.TYPE_MS - 1)
        assertTrue("nothing is sent while typing goes on", r.engine.requests.isEmpty())
        r.session.setSource("hell") // the timer starts over
        r.clock.advance(TranslateSession.TYPE_MS - 1)
        assertTrue(r.engine.requests.isEmpty())
        r.clock.advance(1)
        assertEquals(1, r.engine.requests.size)
        assertEquals("hell", r.engine.requests[0].text)
        r.engine.requests[0].done(TranslateOutcome.Ok("নরক", "en"))
        assertEquals(listOf("busy", "ok:নরক:en"), r.listener.log)
    }

    @Test fun aFinishedWordOrSentenceIsTranslatedSooner() {
        assertEquals(TranslateSession.FAST_MS, TranslateSession.delayFor("hello "))
        assertEquals(TranslateSession.FAST_MS, TranslateSession.delayFor("hello."))
        assertEquals(TranslateSession.FAST_MS, TranslateSession.delayFor("আমি ভালো আছি\u0964"))
        assertEquals(TranslateSession.TYPE_MS, TranslateSession.delayFor("hello"))
        assertEquals(TranslateSession.TYPE_MS, TranslateSession.delayFor(""))
        assertTrue(TranslateSession.FAST_MS < TranslateSession.TYPE_MS)
    }

    @Test fun onlyTheNewestAnswerCounts() {
        val r = Rig()
        r.session.setSource("one ")
        r.clock.advance(TranslateSession.FAST_MS)
        r.session.setSource("one two ")
        r.clock.advance(TranslateSession.FAST_MS)
        assertEquals(2, r.engine.requests.size)
        r.engine.requests[1].done(TranslateOutcome.Ok("B", null)) // the newer answer first
        r.engine.requests[0].done(TranslateOutcome.Ok("A", null)) // the old one arrives late
        assertEquals(listOf("busy", "busy", "ok:B:null"), r.listener.log)
    }

    @Test fun clearingTheTextDropsWhatIsOnItsWay() {
        val r = Rig()
        r.session.setSource("abc ")
        r.clock.advance(TranslateSession.FAST_MS)
        r.session.setSource("")
        r.engine.requests[0].done(TranslateOutcome.Ok("late", null))
        assertEquals(listOf("busy", "clear"), r.listener.log)
        r.session.setSource("   ")
        assertEquals("a blank box also clears", "clear", r.listener.log.last())
    }

    @Test fun offlineModeSendsNothingAtAll() {
        val r = Rig(offline = true)
        r.session.setSource("hello ")
        r.clock.advance(1000)
        assertTrue(r.engine.requests.isEmpty())
        assertEquals(listOf("fail:OFFLINE_MODE"), r.listener.log)
        r.session.languagesChanged()
        r.session.flush { }
        assertTrue(r.engine.requests.isEmpty())
    }

    @Test fun offlineModeSwitchedOnWhileTheBoxIsOpenStopsTheNextRequest() {
        val r = Rig()
        r.session.setSource("a ")
        r.clock.advance(TranslateSession.FAST_MS)
        r.engine.requests[0].done(TranslateOutcome.Ok("x", null))
        r.offline = true
        r.session.setSource("a b ")
        r.clock.advance(TranslateSession.FAST_MS)
        assertEquals(1, r.engine.requests.size)
        assertEquals("fail:OFFLINE_MODE", r.listener.log.last())
    }

    @Test fun theSameTextIsAnsweredFromMemory() {
        val r = Rig()
        r.session.setSource("hi ")
        r.clock.advance(TranslateSession.FAST_MS)
        r.engine.requests[0].done(TranslateOutcome.Ok("হাই", "en"))
        r.session.setSource("hi x")
        r.session.setSource("hi ") // back to the earlier text
        r.clock.advance(TranslateSession.FAST_MS)
        assertEquals("no second request", 1, r.engine.requests.size)
        assertEquals("ok:হাই:en", r.listener.log.last())
    }

    @Test fun anotherLanguagePairIsAnotherRequest() {
        val r = Rig()
        r.session.to = "bn"
        r.session.setSource("hi ")
        r.clock.advance(TranslateSession.FAST_MS)
        r.engine.requests[0].done(TranslateOutcome.Ok("হাই", "en"))
        r.session.to = "hi"
        r.session.languagesChanged() // at once, no timer
        assertEquals(2, r.engine.requests.size)
        assertEquals("hi", r.engine.requests[1].to)
        assertEquals("bn", r.engine.requests[0].to)
    }

    @Test fun aFailureIsReportedAndTheNextTryWorks() {
        val r = Rig()
        r.session.setSource("hi ")
        r.clock.advance(TranslateSession.FAST_MS)
        r.engine.requests[0].done(TranslateOutcome.Fail(FailKind.NO_NETWORK))
        assertEquals("fail:NO_NETWORK", r.listener.log.last())
        r.session.setSource("hi there ")
        r.clock.advance(TranslateSession.FAST_MS)
        assertEquals(2, r.engine.requests.size)
    }

    @Test fun flushWaitsForTheFinalAnswerThenContinues() {
        val r = Rig()
        r.session.setSource("send this")
        var done = 0
        r.session.flush { done++ }
        assertEquals("the request went out without waiting for the timer", 1, r.engine.requests.size)
        assertEquals(0, done)
        r.engine.requests[0].done(TranslateOutcome.Ok("T", null))
        assertEquals(1, done)
        r.session.flush { done++ } // already current
        assertEquals(2, done)
        assertEquals(1, r.engine.requests.size)
    }

    @Test fun flushAlsoContinuesAfterAFailureAndWhenThereIsNothing() {
        val r = Rig()
        var done = 0
        r.session.flush { done++ }
        assertEquals(1, done)
        r.session.setSource("x")
        r.session.flush { done++ }
        r.engine.requests[0].done(TranslateOutcome.Fail(FailKind.BLOCKED))
        assertEquals(2, done)
    }

    @Test fun resetForgetsEverythingAndStopsTheTimer() {
        val r = Rig()
        r.session.setSource("abc")
        r.session.reset()
        assertEquals(0, r.clock.pending)
        r.clock.advance(5000)
        assertTrue(r.engine.requests.isEmpty())
    }
}
