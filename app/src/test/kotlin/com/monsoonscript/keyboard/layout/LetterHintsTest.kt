package com.monsoonscript.keyboard.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The long-press hints of the English / Avro letters page (D14 digits on the top row, D132 the @ on a). */
class LetterHintsTest {
    private val letters = Layouts.pages[Layouts.PAGE_LETTERS]
    private fun key(t: String) = letters.flatMap { it.toList() }.first { it.kind == Kind.CHAR && it.text == t }

    @Test fun aLongPressOfATypesAtLikeInAnEmailAddress() {
        val a = key("a")
        assertEquals("@", a.hint)
        assertEquals("@", a.hintShifted) // the capital A keeps it too
    }

    @Test fun theTopRowKeepsItsDigitHints() {
        assertEquals(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), letters[0].map { it.hint })
    }

    @Test fun noTwoLetterKeysShareAHintAndTheOtherLettersHaveNone() {
        val hinted = letters.flatMap { it.toList() }.filter { it.kind == Kind.CHAR && it.hint != null }
        assertEquals("no hint twice", hinted.size, hinted.map { it.hint }.toSet().size)
        for (l in "sdfghjklzxcvbnm") assertNull("$l has no hint", key(l.toString()).hint)
        assertTrue(hinted.size == 11) // ten digits and the @
    }
}
