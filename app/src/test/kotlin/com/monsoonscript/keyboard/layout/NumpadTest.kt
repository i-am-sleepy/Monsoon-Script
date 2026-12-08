package com.monsoonscript.keyboard.layout

import android.text.InputType
import com.monsoonscript.keyboard.lang.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NumpadTest {
    private fun keys(page: Int, language: Language = Language.ENGLISH) = Layouts.pages(language)[page].flatMap { it.asList() }

    @Test fun numberPhoneAndDateFieldsGetTheirNumpad() {
        assertEquals(Layouts.PAGE_NUMPAD_WHOLE, NumpadFields.pageFor(InputType.TYPE_CLASS_NUMBER))
        assertEquals(Layouts.PAGE_NUMPAD, NumpadFields.pageFor(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED))
        assertEquals(Layouts.PAGE_NUMPAD_PHONE, NumpadFields.pageFor(InputType.TYPE_CLASS_PHONE))
        assertEquals(Layouts.PAGE_NUMPAD_DATE, NumpadFields.pageFor(InputType.TYPE_CLASS_DATETIME))
        assertEquals(Layouts.PAGE_NUMPAD_DATE, NumpadFields.pageFor(InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME))
    }

    @Test fun aPinFieldGetsTheDigitsOnlyNumpad() {
        assertEquals(Layouts.PAGE_NUMPAD_WHOLE, NumpadFields.pageFor(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
    }

    @Test fun aNumberFieldGetsOnlyTheKeysItWillAccept() {
        val n = InputType.TYPE_CLASS_NUMBER
        assertEquals(Layouts.PAGE_NUMPAD_WHOLE, NumpadFields.pageFor(n))
        assertEquals(Layouts.PAGE_NUMPAD_SIGNED, NumpadFields.pageFor(n or InputType.TYPE_NUMBER_FLAG_SIGNED))
        assertEquals(Layouts.PAGE_NUMPAD_DECIMAL, NumpadFields.pageFor(n or InputType.TYPE_NUMBER_FLAG_DECIMAL))
        assertEquals(Layouts.PAGE_NUMPAD, NumpadFields.pageFor(n or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL))
        // a PIN that is also flagged decimal or signed still follows the flags
        assertEquals(Layouts.PAGE_NUMPAD_WHOLE, NumpadFields.pageFor(n or InputType.TYPE_NUMBER_VARIATION_PASSWORD))
    }

    @Test fun theDigitsOnlyNumpadHasNoMinusPointOrComma() {
        val typed = keys(Layouts.PAGE_NUMPAD_WHOLE).filter { it.code == Codes.CHAR }.map { it.text }
        assertEquals((0..9).map { it.toString() }.toSet(), typed.toSet())
        assertTrue("no long-press plus either", keys(Layouts.PAGE_NUMPAD_WHOLE).none { it.hint != null })
    }

    @Test fun theSignedAndDecimalNumpadsKeepJustTheirOwnSigns() {
        val signed = keys(Layouts.PAGE_NUMPAD_SIGNED).filter { it.code == Codes.CHAR }.map { it.text }
        assertTrue("-" in signed)
        assertFalse("." in signed || "," in signed)
        val decimal = keys(Layouts.PAGE_NUMPAD_DECIMAL).filter { it.code == Codes.CHAR }.map { it.text }
        assertTrue("." in decimal && "," in decimal)
        assertFalse("-" in decimal)
    }

    @Test fun aMissingKeyIsAnInertGapAndTheDigitsStayWhereTheyWere() {
        for (p in listOf(Layouts.PAGE_NUMPAD_WHOLE, Layouts.PAGE_NUMPAD_SIGNED, Layouts.PAGE_NUMPAD_DECIMAL)) {
            for (k in keys(p).filter { it.kind == Kind.GAP }) assertEquals(Codes.NONE, k.code)
            assertTrue("a gap, never a vanishing spacer: the split keyboard needs it", keys(p).none { it.kind == Kind.SPACER })
            for (row in 0 until 4) for (col in 0 until 3) {
                val a = Layouts.pages[Layouts.PAGE_NUMPAD][row][col]
                val b = Layouts.pages[p][row][col]
                if (a.kind == Kind.CHAR && a.text[0].isDigit()) assertEquals("digit at row $row col $col", a.text, b.text)
            }
        }
    }

    @Test fun textAndUnknownFieldsKeepTheLetters() {
        assertEquals(NumpadFields.NONE, NumpadFields.pageFor(InputType.TYPE_CLASS_TEXT))
        assertEquals(NumpadFields.NONE, NumpadFields.pageFor(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertEquals(NumpadFields.NONE, NumpadFields.pageFor(InputType.TYPE_NULL))
    }

    @Test fun everyNumpadHasFourRowsOfWeightTenAndTheBasicKeys() {
        for (p in Layouts.PAGE_NUMPAD until Layouts.PAGE_COUNT) {
            assertTrue(Layouts.isNumpad(p))
            val rows = Layouts.pages[p]
            assertEquals(4, rows.size)
            for (row in rows) assertEquals(10f, row.sumOf { it.weight.toDouble() }.toFloat(), 0.001f)
            val k = keys(p)
            assertTrue("backspace", k.any { it.code == Codes.BACKSPACE })
            assertTrue("action key", k.any { it.code == Codes.ENTER })
            assertTrue("way back to the letters", k.any { it.code == Codes.LETTERS })
            for (d in 0..9) assertEquals("digit $d once", 1, k.count { it.kind == Kind.CHAR && it.text == d.toString() })
        }
        assertEquals(9, Layouts.PAGE_COUNT)
        assertEquals(Layouts.PAGE_COUNT, Layouts.pages.size)
        for (l in listOf(Language.PROBHAT, Language.NATIONAL, Language.AVRO)) assertEquals(Layouts.PAGE_COUNT, Layouts.pages(l).size)
        assertFalse(Layouts.isNumpad(Layouts.PAGE_SYMBOLS2))
    }

    @Test fun theNumberNumpadHasTheSignsTheOwnerAskedFor() {
        val typed = keys(Layouts.PAGE_NUMPAD).filter { it.code == Codes.CHAR }.map { it.text }
        for (sign in listOf("-", ".", ",")) assertTrue("sign $sign", sign in typed)
    }

    @Test fun phoneAndDatePadsHaveTheirOwnSigns() {
        val phone = keys(Layouts.PAGE_NUMPAD_PHONE).filter { it.code == Codes.CHAR }.map { it.text }
        for (sign in listOf("+", "*", "#")) assertTrue("phone $sign", sign in phone)
        val date = keys(Layouts.PAGE_NUMPAD_DATE).filter { it.code == Codes.CHAR }.map { it.text }
        for (sign in listOf("/", ":", "-")) assertTrue("date $sign", sign in date)
    }

    @Test fun everyLanguageGetsTheSameNumpad() {
        for (l in listOf(Language.PROBHAT, Language.NATIONAL, Language.AVRO)) {
            assertTrue(Layouts.pages(l)[Layouts.PAGE_NUMPAD] === Layouts.pages[Layouts.PAGE_NUMPAD])
        }
    }
}
