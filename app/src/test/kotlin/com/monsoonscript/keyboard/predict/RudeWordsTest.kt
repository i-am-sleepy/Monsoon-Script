package com.monsoonscript.keyboard.predict

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The runtime rude-word list (L19, D130): the reader, and a sanity check of the real asset so that ordinary words are never hidden by mistake. */
class RudeWordsTest {
    private fun assetText(): String {
        val candidates = listOf("src/main/assets/predict/rude_words.txt", "app/src/main/assets/predict/rude_words.txt", "../app/src/main/assets/predict/rude_words.txt")
        val f = candidates.map { File(it) }.firstOrNull { it.isFile } ?: error("rude_words.txt not found from ${File(".").absolutePath}")
        return f.readText(Charsets.UTF_8)
    }

    @Test fun oneWordPerLineBlankLinesAndSpacesAreIgnored() {
        val r = RudeWords.parse("fuck\n  shit \n\n\r\nদুই\n")
        assertEquals(3, r.size)
        assertTrue(r.isRude("fuck") && r.isRude("shit") && r.isRude("দুই"))
        assertFalse(r.isRude("hello"))
        assertFalse(r.isRude(""))
    }

    @Test fun anEmptyListHidesNothing() {
        assertFalse(RudeWords.NONE.isRude("fuck"))
        assertEquals(0, RudeWords.NONE.size)
    }

    @Test fun theAssetIsASortedUniqueListOfLookupFormWords() {
        val words = assetText().lines().filter { it.isNotEmpty() }
        assertTrue("a few hundred words, not a crude 8000", words.size in 300..2000)
        assertEquals("no word twice", words.size, words.toSet().size)
        for (w in words) {
            assertEquals("$w is in lookup form", TextNorm.key(w), w)
            assertEquals("$w has no spaces", w.trim(), w)
        }
        assertTrue("it ends with a newline and has no blank line inside", assetText().endsWith("\n") && !assetText().contains("\n\n"))
    }

    @Test fun realProfanityAndSlursAreOnTheList() {
        val r = RudeWords.parse(assetText())
        for (w in listOf("fuck", "fucking", "shit", "bullshit", "bitch", "cunt", "nigger", "faggot", "wanker", "bollocks", "motherfucker", "slut", "whore", "damn")) {
            assertTrue("$w must be hidden", r.isRude(w))
        }
        assertTrue("a Bangla word too", r.isRude("\u09B6\u09C1\u09AF\u09BC\u09CB\u09B0".let { TextNorm.key(it) }))
    }

    @Test fun ordinaryWordsThatTheCrudeUpstreamListCatchAreNotHidden() {
        val r = RudeWords.parse(assetText())
        for (w in listOf("welfare", "asian", "canadian", "teen", "liberal", "com", "abc", "abbreviation", "sex", "rape", "idiot", "moron", "loser", "blind", "hell", "kid", "church",
            "porn", "penis", "fart", "nazi", "jew", "weed", "gross", "nasty", "cocktail", "cockpit", "peacock", "dickens", "scunthorpe", "class", "assassin", "bass", "hello", "world")) {
            assertFalse("$w is an ordinary word and must stay visible", r.isRude(w))
        }
    }
}
