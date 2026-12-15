package com.monsoonscript.keyboard.layout

import com.monsoonscript.keyboard.Variant
import com.monsoonscript.keyboard.lang.Language
import com.monsoonscript.keyboard.lang.avro.AvroLayoutTables

/**
 * Key layouts as plain data (no XML inflation). Rows normally have total weight 10, spacers shift keys sideways
 * (the Probhat rows 2 and 3 have 11 keys: the view divides the width by each row's own total).
 */
object Layouts {
    const val PAGE_LETTERS = 0
    const val PAGE_SYMBOLS = 1
    const val PAGE_SYMBOLS2 = 2
    const val PAGE_NUMPAD = 3 // L15, D124: the numpad pages open by themselves in number / phone / date fields
    const val PAGE_NUMPAD_PHONE = 4
    const val PAGE_NUMPAD_DATE = 5
    const val PAGE_NUMPAD_WHOLE = 6 // L20, D129: a number field that takes only digits (age, quantity, PIN): no minus, point or comma
    const val PAGE_NUMPAD_SIGNED = 7 // digits and a minus
    const val PAGE_NUMPAD_DECIMAL = 8 // digits, a point and a comma
    const val PAGE_COUNT = 9

    /** True for the numpad pages: they always type 0..9 (never Bangla digits) and have no letter-page features. */
    fun isNumpad(page: Int): Boolean = page >= PAGE_NUMPAD

    private fun c(t: String, w: Float = 1f, hint: String? = null, bn: String? = null) = Key(Codes.CHAR, t, w, Kind.CHAR, hint, bnHint = bn)
    private fun spacer(w: Float) = Key(Codes.NONE, "", w, Kind.SPACER)
    private fun gap(w: Float) = Key(Codes.NONE, "", w, Kind.GAP)
    private fun special(code: Int, label: String, w: Float) = Key(code, label, w, Kind.SPECIAL)
    private fun shift(w: Float) = Key(Codes.SHIFT, "", w, Kind.SPECIAL)
    private fun backspace(w: Float) = Key(Codes.BACKSPACE, "", w, Kind.SPECIAL)
    private fun enter(w: Float) = Key(Codes.ENTER, "", w, Kind.ACTION)
    private fun space(w: Float) = Key(Codes.SPACE, " ", w, Kind.SPACE, null, "English")
    private fun strip(code: Int, w: Float = 1f) = Key(code, "", w, Kind.STRIP)

    /** Strip cell width is `weight * 44dp`; the language key is a text pill, so it is wider. */
    // The language key sits at the far left and the mic at the far right; both stay visible while suggestions show (G5, owner request 2026-11-23).
    val stripLeft: Array<Key> = arrayOf(strip(Codes.LANG, 1.25f), strip(Codes.GLOBE), strip(Codes.EMOJI), strip(Codes.CLIPBOARD), strip(Codes.TRANSLATE), *(if (Variant.PASSWORDS) arrayOf(strip(Codes.VAULT)) else emptyArray<Key>()))
    val stripRight: Array<Key> = arrayOf(strip(Codes.MODES), strip(Codes.SETTINGS), strip(Codes.MIC)) // drawn right to left: the mic stays at the edge

    private val letters: Array<Array<Key>> = arrayOf(
        arrayOf(
            c("q", 1f, "1"), c("w", 1f, "2"), c("e", 1f, "3"), c("r", 1f, "4"), c("t", 1f, "5"),
            c("y", 1f, "6"), c("u", 1f, "7"), c("i", 1f, "8"), c("o", 1f, "9"), c("p", 1f, "0"),
        ),
        arrayOf(
            spacer(0.5f), c("a", 1f, "@"), c("s"), c("d"), c("f"), c("g"), c("h"), c("j"), c("k"), c("l"), spacer(0.5f),
        ),
        arrayOf(
            shift(1.5f), c("z"), c("x"), c("c"), c("v"), c("b"), c("n"), c("m"), backspace(1.5f),
        ),
        arrayOf(
            special(Codes.SYMBOLS, "?123", 1.5f), c(","), space(5f), c("."), enter(1.5f),
        ),
    )

    // rare Bangla signs, long-pressed on the ?123 pages in the Bangla layouts only (L6, D63)
    private const val RUPEE_MARK = "\u09F2" // ৲
    private const val DOUBLE_DANDA = "\u0965" // ॥
    private const val ISSHAR = "\u09FA" // ৺
    private val CURRENCY_NUMERATORS = arrayOf("\u09F4", "\u09F5", "\u09F6", "\u09F7", "\u09F8", "\u09F9") // ৴ ৵ ৶ ৷ ৸ ৹
    private const val AVAGRAHA = "\u09BD" // ঽ
    private const val VOCALIC_RR_SIGN = "\u09C4" // ৄ
    private const val VOCALIC_L_SIGN = "\u09E2" // ৢ
    private const val VOCALIC_LL_SIGN = "\u09E3" // ৣ

    private val symbols: Array<Array<Key>> = arrayOf(
        arrayOf(c("1"), c("2"), c("3"), c("4"), c("5"), c("6"), c("7"), c("8"), c("9"), c("0")),
        arrayOf(c("@"), c("#"), c("৳", bn = RUPEE_MARK), c("%"), c("&"), c("*"), c("-"), c("+"), c("("), c(")")),
        arrayOf(
            special(Codes.SYMBOLS2, "=\\<", 1.5f), c("!"), c("\""), c("'"), c(":"), c(";"), c("/"), c("?"), backspace(1.5f),
        ),
        arrayOf(
            special(Codes.LETTERS, "ABC", 1.5f), c(","), space(5f), c("."), enter(1.5f),
        ),
    )

    private val symbols2: Array<Array<Key>> = arrayOf(
        arrayOf(c("~"), c("`"), c("|", bn = DOUBLE_DANDA), c("•", bn = ISSHAR), c("√"), c("π"), c("÷"), c("×"), c("{"), c("}")),
        arrayOf(
            Key(Codes.TAB, "", 1f, Kind.SPECIAL, null, "Tab"),
            // the six old currency fraction signs, in Unicode order on the six keys after Tab
            c("£", bn = CURRENCY_NUMERATORS[0]), c("$", bn = CURRENCY_NUMERATORS[1]), c("¥", bn = CURRENCY_NUMERATORS[2]),
            c("^", bn = CURRENCY_NUMERATORS[3]), c("°", bn = CURRENCY_NUMERATORS[4]), c("_", bn = CURRENCY_NUMERATORS[5]),
            c("="), c("["), c("]"),
        ),
        arrayOf(
            // the four vowel signs / avagraha that the National layout has no room for (D59) sit on the right end of the third row
            special(Codes.SYMBOLS, "?123", 1.5f), c("®"), c("©"), c("™"), c("\\", bn = AVAGRAHA), c("<", bn = VOCALIC_RR_SIGN),
            c(">", bn = VOCALIC_L_SIGN), c("…", bn = VOCALIC_LL_SIGN), backspace(1.5f),
        ),
        arrayOf(
            special(Codes.LETTERS, "ABC", 1.5f), c(","), space(5f), c("."), enter(1.5f),
        ),
    )

    /**
     * The numpads (L15, D124), Gboard style: a 3x4 grid of digits and a side column of special-colored keys, 4 columns of weight 2.5 (rows total 10 like the others).
     * Number / PIN: the side column is backspace, minus, point, Enter; the bottom row is ABC, 0, comma. Phone: plus, then a star, a 0 and a hash row. Date / time: slash, colon, minus.
     */
    private fun side(t: String, hint: String? = null) = Key(Codes.CHAR, t, 2.5f, Kind.SPECIAL, hint)
    private fun digit(t: String, hint: String? = null) = c(t, 2.5f, hint)
    private fun numpadRows(row2: Key, row3: Key, bottom: Array<Key>): Array<Array<Key>> = arrayOf(
        arrayOf(digit("1"), digit("2"), digit("3"), Key(Codes.BACKSPACE, "", 2.5f, Kind.SPECIAL)),
        arrayOf(digit("4"), digit("5"), digit("6"), row2),
        arrayOf(digit("7"), digit("8"), digit("9"), row3),
        bottom,
    )
    private val abcKey = Key(Codes.LETTERS, "ABC", 2.5f, Kind.SPECIAL)
    private val enterKey = Key(Codes.ENTER, "", 2.5f, Kind.ACTION)
    private val numpad: Array<Array<Key>> = numpadRows(side("-"), side("."), arrayOf(abcKey, digit("0", "+"), digit(","), enterKey))

    /**
     * The number numpad without the keys the field cannot take (L20, D129): Android's number fields accept a minus only when they are "signed" and a point only when
     * they are "decimal". A missing key leaves a gap ([Kind.GAP], also kept by the split keyboard), so the digits stay where the fingers know them. The plus on a long press of 0 goes with the minus.
     */
    private fun numberPad(minus: Boolean, point: Boolean): Array<Array<Key>> = numpadRows(
        if (minus) side("-") else gap(2.5f),
        if (point) side(".") else gap(2.5f),
        arrayOf(abcKey, digit("0", if (minus) "+" else null), if (point) digit(",") else gap(2.5f), enterKey),
    )
    private val numpadWhole: Array<Array<Key>> = numberPad(minus = false, point = false)
    private val numpadSigned: Array<Array<Key>> = numberPad(minus = true, point = false)
    private val numpadDecimal: Array<Array<Key>> = numberPad(minus = false, point = true)
    private val numpadPhone: Array<Array<Key>> = numpadRows(side("+"), abcKey, arrayOf(digit("*"), digit("0", "+"), digit("#"), enterKey))
    private val numpadDate: Array<Array<Key>> = numpadRows(side("/"), side(":"), arrayOf(abcKey, digit("0"), digit("-", "."), enterKey))

    val pages: Array<Array<Array<Key>>> = arrayOf(letters, symbols, symbols2, numpad, numpadPhone, numpadDate, numpadWhole, numpadSigned, numpadDecimal)

    /** The optional number row (G1.5, a setting): KeyboardView puts it above the rows of the letters page. */
    val numberRow: Array<Key> = arrayOf(c("1"), c("2"), c("3"), c("4"), c("5"), c("6"), c("7"), c("8"), c("9"), c("0"))

    /** The smiley key of the bottom row (G1.8, a setting). */
    private val emojiKey = Key(Codes.EMOJI, "", 1f, Kind.SPECIAL)

    /**
     * [rows] with the emoji key put right of the ?123 / ABC key of the bottom row, its width taken from the space bar. Rows whose last row does
     * not start with that key or has no wide space bar come back unchanged.
     */
    fun withEmojiKey(rows: Array<Array<Key>>): Array<Array<Key>> {
        val last = rows.lastOrNull() ?: return rows
        val first = last.firstOrNull() ?: return rows
        val s = last.indexOfFirst { it.kind == Kind.SPACE }
        val switchKey = first.code == Codes.SYMBOLS || first.code == Codes.LETTERS || first.code == Codes.SYMBOLS2
        if (s < 0 || last[s].weight < 2.5f || !switchKey) return rows
        val out = ArrayList<Key>(last.size + 1)
        out.add(first)
        out.add(emojiKey)
        for (i in 1 until last.size) out.add(if (i == s) space(last[i].weight - 1f) else last[i])
        val result = rows.copyOf()
        result[result.size - 1] = out.toTypedArray()
        return result
    }

    // ---- fixed Bangla layouts (L4, D58-D60): the PC key tables are in AvroLayoutTables, this is how they sit on a phone

    /**
     * A key of a fixed layout. [pc] names the PC key whose Normal and Shift layers it shows and types. A long press types the
     * AltGr layer (Shift on: Shift+AltGr), drawn as the corner hint (D59). [digit] makes the key a top-row key that keeps the
     * digit hint of D14 instead; [hint] / [shiftHint] replace the AltGr characters with ones of our own.
     */
    private fun fk(
        t: FixedLayout, pc: String, w: Float = 1f, digit: String? = null, hint: String? = null, shiftHint: String? = null,
    ): Key {
        val normal = t.text(pc, FixedLayout.NORMAL)
        val shift = t.text(pc, FixedLayout.SHIFT).ifEmpty { null }
        val altGr = t.text(pc, FixedLayout.ALTGR).ifEmpty { null }
        val altGrShift = t.text(pc, FixedLayout.SHIFT_ALTGR).ifEmpty { null }
        val h: String?
        val sh: String?
        when {
            digit != null -> { h = digit; sh = null }
            hint != null -> { h = hint; sh = shiftHint }
            else -> { h = altGr; sh = shiftHint ?: altGrShift }
        }
        return Key(Codes.CHAR, normal, w, Kind.CHAR, h, normal, shift, sh)
    }

    private const val TA_KHANDA = "ৎ" // ৎ
    private const val NYA = "ঞ" // ঞ

    /** D58 Probhat: 11 keys in rows 2 and 3, ে ো ্ on keys of their own, ৃ and ঁ on Shift of the comma and ।, rare signs on long press. */
    private val probhatLetters: Array<Array<Key>> by lazy {
        val t = AvroLayoutTables.PROBHAT
        arrayOf(
            arrayOf(
                fk(t, "Q", digit = "1"), fk(t, "W", digit = "2"), fk(t, "E", digit = "3"), fk(t, "R", digit = "4"), fk(t, "T", digit = "5"),
                fk(t, "Y", digit = "6"), fk(t, "U", digit = "7"), fk(t, "I", digit = "8"), fk(t, "O", digit = "9"), fk(t, "P", digit = "0"),
            ),
            arrayOf(
                fk(t, "A"), fk(t, "S"), fk(t, "D"), fk(t, "F", hint = TA_KHANDA), fk(t, "G"), fk(t, "H"), fk(t, "J"), fk(t, "K"), fk(t, "L"),
                fk(t, "OEM4"), fk(t, "OEM6"),
            ),
            arrayOf(
                shift(1.5f), fk(t, "Z"), fk(t, "X"), fk(t, "C"), fk(t, "V"), fk(t, "B"), fk(t, "N", hint = NYA), fk(t, "M"),
                fk(t, "OEM2", hint = Key.ZWNJ, shiftHint = Key.ZWJ), backspace(1.5f),
            ),
            arrayOf(
                special(Codes.SYMBOLS, "?123", 1.5f), fk(t, "COMMA"), space(5f), fk(t, "PERIOD"), enter(1.5f),
            ),
        )
    }

    /** D59 National (Jatiya): the plain 10/9/7 grid; the independent vowels sit on the AltGr layer (long press). */
    private val nationalLetters: Array<Array<Key>> by lazy {
        val t = AvroLayoutTables.NATIONAL
        arrayOf(
            arrayOf(
                fk(t, "Q", digit = "1"), fk(t, "W", digit = "2"), fk(t, "E", digit = "3"), fk(t, "R", digit = "4"), fk(t, "T", digit = "5"),
                fk(t, "Y", digit = "6"), fk(t, "U", digit = "7"), fk(t, "I", digit = "8"), fk(t, "O", digit = "9"), fk(t, "P", digit = "0"),
            ),
            arrayOf(
                spacer(0.5f), fk(t, "A"), fk(t, "S"), fk(t, "D"), fk(t, "F"), fk(t, "G", hint = Key.ZWNJ, shiftHint = Key.ZWJ),
                fk(t, "H"), fk(t, "J"), fk(t, "K", hint = TA_KHANDA), fk(t, "L"), spacer(0.5f),
            ),
            arrayOf(
                shift(1.5f), fk(t, "Z"), fk(t, "X"), fk(t, "C"), fk(t, "V"), fk(t, "B"), fk(t, "N"), fk(t, "M"), backspace(1.5f),
            ),
            arrayOf(
                special(Codes.SYMBOLS, "?123", 1.5f), c(","), space(5f), c("."), enter(1.5f),
            ),
        )
    }

    private val probhatPages: Array<Array<Array<Key>>> by lazy { arrayOf(probhatLetters, symbols, symbols2, numpad, numpadPhone, numpadDate, numpadWhole, numpadSigned, numpadDecimal) }
    private val nationalPages: Array<Array<Array<Key>>> by lazy { arrayOf(nationalLetters, symbols, symbols2, numpad, numpadPhone, numpadDate, numpadWhole, numpadSigned, numpadDecimal) }

    /** The pages for [language]: the letters page follows the layout, the two symbol pages are shared. The same array comes back every time. */
    fun pages(language: Language): Array<Array<Array<Key>>> = when (language) {
        Language.PROBHAT -> probhatPages
        Language.NATIONAL -> nationalPages
        else -> pages
    }
}
