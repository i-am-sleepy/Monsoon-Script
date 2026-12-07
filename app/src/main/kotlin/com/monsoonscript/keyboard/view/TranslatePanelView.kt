package com.monsoonscript.keyboard.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.monsoonscript.keyboard.R
import com.monsoonscript.keyboard.translate.FailKind
import com.monsoonscript.keyboard.translate.TranslateLanguages

/**
 * The translate panel (L18, D128; Gboard-style live box): a bar with the two languages, a swap button, the keyboard-language pill and Done; under it the box that shows
 * what is being typed (the real keys sit below the panel, like in the voice panel's text box) and the translation as it comes. The keyboard service feeds the typed text in
 * through [setQuery], owns the translating, and puts the translation into the app's field as it arrives. Tapping a language opens a scrolling list of all languages that
 * takes the whole panel (the keys step aside); picking one closes it again.
 */
class TranslatePanelView(context: Context, private var pal: KeyboardView.Palette) : View(context), SearchablePanel {

    interface Listener {
        fun onSourceLanguage(code: String)
        fun onTargetLanguage(code: String)
        fun onSwap()

        /** The cross in the box: clear the box and take the translation out of the field again. */
        fun onClear()

        /** Done: the translation stays in the field, back to the keys. */
        fun onDone()

        /** The keyboard-language pill: toggle the typing language (English / Bangla). */
        fun onTypingToggle()

        /** The language list opened or closed: the keyboard service shows or hides the keys and resizes the panel. */
        fun onPicker(open: Boolean)
    }

    var listener: Listener? = null

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private var from = TranslateLanguages.AUTO
    private var to = "en"
    private var detected: String? = null
    private var source = ""
    private var translation = ""
    private var failure: FailKind? = null
    private var busy = false
    private var typingLabel = "EN"
    private var picker = 0 // 0 = closed, 1 = choosing the source language, 2 = choosing the target language
    private var scroll = 0f
    private var contentH = 0f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val chipText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(13f)
    }
    private val boldText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        textSize = dp(13f)
    }
    private val bodyText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(16f) }
    private val resultText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(14f) }

    private val fromRect = RectF()
    private val swapRect = RectF()
    private val toRect = RectF()
    private val typingRect = RectF()
    private val doneRect = RectF()
    private val boxRect = RectF()
    private val clearRect = RectF()
    private val resultRect = RectF()
    private val pickCloseRect = RectF()
    private val tmp = RectF()
    private var sourceLayout: StaticLayout? = null
    private var resultLayout: StaticLayout? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var dragging = false
    private var pressed: Int = NONE

    fun setPalette(p: KeyboardView.Palette) {
        pal = p
        invalidate()
    }

    /** Back to the start: empty box, no translation, list closed. */
    fun reset() {
        source = ""
        translation = ""
        failure = null
        busy = false
        detected = null
        picker = 0
        scroll = 0f
        sourceLayout = null
        resultLayout = null
        pressed = NONE
        invalidate()
    }

    fun setLanguages(source: String, target: String) {
        from = source
        to = target
        invalidate()
    }

    fun setTypingLabel(label: String) {
        typingLabel = label
        invalidate()
    }

    fun showBusy() {
        busy = true
        failure = null
        resultLayout = null
        invalidate()
    }

    fun showTranslation(text: String, detectedLanguage: String?) {
        busy = false
        failure = null
        translation = text
        detected = detectedLanguage
        resultLayout = null
        invalidate()
    }

    fun showFailure(kind: FailKind) {
        busy = false
        failure = kind
        resultLayout = null
        invalidate()
    }

    fun clearTranslation() {
        busy = false
        failure = null
        translation = ""
        detected = null
        resultLayout = null
        invalidate()
    }

    fun isPickerOpen(): Boolean = picker != 0

    fun closePicker() {
        if (picker == 0) return
        picker = 0
        scroll = 0f
        invalidate()
    }

    // ---------------------------------------------------------------- SearchablePanel

    override fun setQuery(q: String) {
        if (q == source) return
        source = q
        sourceLayout = null
        invalidate()
    }

    override fun setSearching(on: Boolean) {}

    override fun compactHeight(): Int = (180f * d).toInt()

    // ---------------------------------------------------------------- geometry

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val pad = dp(8f)
        val bar = dp(40f)
        val top = dp(6f)
        val gap = dp(6f)
        val doneW = dp(62f)
        val pillW = dp(46f)
        val swapW = dp(36f)
        var x = w - pad
        doneRect.set(x - doneW, top, x, top + bar)
        x = doneRect.left - gap
        typingRect.set(x - pillW, top, x, top + bar)
        x = typingRect.left - gap
        val chips = (x - pad - swapW - 2 * gap) / 2f
        fromRect.set(pad, top, pad + chips, top + bar)
        swapRect.set(fromRect.right + gap, top + (bar - swapW) / 2f, fromRect.right + gap + swapW, top + (bar + swapW) / 2f)
        toRect.set(swapRect.right + gap, top, swapRect.right + gap + chips, top + bar)
        boxRect.set(pad, top + bar + gap, w - pad, top + bar + gap + dp(64f))
        clearRect.set(boxRect.right - dp(32f), boxRect.top + dp(2f), boxRect.right - dp(2f), boxRect.top + dp(32f))
        resultRect.set(pad, boxRect.bottom + gap, w - pad, h - dp(6f))
        pickCloseRect.set(w - pad - dp(44f), dp(4f), w - pad, dp(4f) + dp(36f))
        sourceLayout = null
        resultLayout = null
        val rows = (TranslateLanguages.all.size + 1 + COLS - 1) / COLS
        contentH = rows * (CELL_H_DP * d + dp(6f)) + dp(10f)
        scroll = scroll.coerceIn(0f, maxScroll())
    }

    private fun maxScroll(): Float = maxOf(0f, contentH - (height - dp(PICK_BAR_DP)))

    /** The language list: cell [i] counts "detect" first when choosing the source. */
    private fun cellCodes(): List<String> {
        val out = ArrayList<String>(TranslateLanguages.all.size + 1)
        if (picker == 1) out.add(TranslateLanguages.AUTO)
        for (l in TranslateLanguages.all) out.add(l.code)
        return out
    }

    private fun cellRect(i: Int, into: RectF): RectF {
        val pad = dp(8f)
        val gap = dp(6f)
        val cw = (width - 2 * pad - (COLS - 1) * gap) / COLS
        val ch = dp(CELL_H_DP.toFloat())
        val col = i % COLS
        val row = i / COLS
        val l = pad + col * (cw + gap)
        val t = dp(PICK_BAR_DP) + row * (ch + gap)
        into.set(l, t, l + cw, t + ch)
        return into
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(c: Canvas) {
        pal.paintSecondaryBackground(this, c)
        if (picker != 0) drawPicker(c) else drawMain(c)
    }

    private fun drawMain(c: Canvas) {
        val detectLabel = context.getString(R.string.translate_detect)
        val fromName = if (from == TranslateLanguages.AUTO) {
            val dl = detected?.let { TranslateLanguages.find(it)?.native }
            if (dl != null) "$detectLabel · $dl" else detectLabel
        } else {
            TranslateLanguages.chipName(from, detectLabel)
        }
        chip(c, fromRect, fromName, pressed == FROM, false)
        chip(c, toRect, TranslateLanguages.chipName(to, detectLabel), pressed == TO, false)
        // swap: two arrows, one each way
        fill.color = if (pressed == SWAP) pal.specialPressed else pal.special
        c.drawCircle(swapRect.centerX(), swapRect.centerY(), swapRect.width() / 2f, fill)
        line.color = pal.text
        line.strokeWidth = dp(1.6f)
        val ax = swapRect.centerX()
        val ay = swapRect.centerY()
        val r = dp(7f)
        c.drawLine(ax - r, ay - dp(3f), ax + r, ay - dp(3f), line)
        c.drawLine(ax + r, ay - dp(3f), ax + r - dp(3f), ay - dp(6f), line)
        c.drawLine(ax + r, ay - dp(3f), ax + r - dp(3f), ay, line)
        c.drawLine(ax + r, ay + dp(4f), ax - r, ay + dp(4f), line)
        c.drawLine(ax - r, ay + dp(4f), ax - r + dp(3f), ay + dp(1f), line)
        c.drawLine(ax - r, ay + dp(4f), ax - r + dp(3f), ay + dp(7f), line)
        chip(c, typingRect, typingLabel, pressed == TYPING, false)
        chip(c, doneRect, context.getString(R.string.translate_done), pressed == DONE, true)

        // the box with what is being typed
        fill.color = pal.key
        c.drawRoundRect(boxRect, dp(12f), dp(12f), fill)
        val textW = (boxRect.width() - dp(12f) - dp(34f)).toInt()
        val inner = boxRect.height() - dp(12f)
        if (source.isEmpty()) {
            bodyText.color = pal.textMuted
            c.drawText(TextUtils.ellipsize(context.getString(R.string.translate_box_hint), bodyText, textW.toFloat(), TextUtils.TruncateAt.END).toString(), boxRect.left + dp(12f), boxRect.top + dp(6f) - bodyText.ascent(), bodyText)
        } else {
            bodyText.color = pal.text
            val lay = sourceLayout ?: layoutOf(source, bodyText, textW).also { sourceLayout = it }
            c.save()
            c.clipRect(boxRect.left, boxRect.top + dp(4f), boxRect.right - dp(34f), boxRect.bottom - dp(4f))
            c.translate(boxRect.left + dp(12f), boxRect.top + dp(6f) - maxOf(0f, lay.height - inner)) // the end of the text stays in view
            lay.draw(c)
            c.restore()
            line.color = pal.textMuted
            line.strokeWidth = dp(1.6f)
            val k = dp(5f)
            val cx = clearRect.centerX()
            val cy = clearRect.centerY()
            c.drawLine(cx - k, cy - k, cx + k, cy + k, line)
            c.drawLine(cx - k, cy + k, cx + k, cy - k, line)
        }

        // the answer, or what is wrong, or how it works
        val msg: String
        val ink: Int
        when {
            failure != null -> {
                msg = context.getString(failureText(failure!!))
                ink = pal.text
            }
            busy && translation.isEmpty() -> {
                msg = context.getString(R.string.translate_busy)
                ink = pal.textMuted
            }
            translation.isNotEmpty() -> {
                msg = translation
                ink = if (busy) pal.textMuted else pal.text
            }
            else -> {
                msg = context.getString(R.string.translate_hint_privacy)
                ink = pal.textMuted
            }
        }
        resultText.color = ink
        val lay = resultLayout ?: layoutOf(msg, resultText, (resultRect.width() - dp(8f)).toInt()).also { resultLayout = it }
        c.save()
        c.clipRect(resultRect)
        c.translate(resultRect.left + dp(4f), resultRect.top)
        lay.draw(c)
        c.restore()
    }

    private fun failureText(k: FailKind): Int = when (k) {
        FailKind.OFFLINE_MODE -> R.string.translate_err_offline
        FailKind.NO_NETWORK -> R.string.translate_err_network
        FailKind.BLOCKED -> R.string.translate_err_blocked
        FailKind.BAD_ANSWER -> R.string.translate_err_bad
    }

    private fun layoutOf(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, maxOf(width, 1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .build()

    private fun chip(c: Canvas, r: RectF, label: String, down: Boolean, accent: Boolean) {
        fill.color = when {
            accent -> if (down) pal.accentPressed else pal.accent
            else -> if (down) pal.specialPressed else pal.special
        }
        c.drawRoundRect(r, r.height() / 2f, r.height() / 2f, fill)
        val p = if (accent) boldText else chipText
        p.color = if (accent) pal.onAccent else pal.text
        val fit = TextUtils.ellipsize(label, TextPaint(p), r.width() - dp(12f), TextUtils.TruncateAt.END).toString()
        c.drawText(fit, r.centerX(), r.centerY() - (p.ascent() + p.descent()) / 2f, p)
    }

    private fun drawPicker(c: Canvas) {
        // the bar: the title and the close cross
        val title = context.getString(if (picker == 1) R.string.translate_pick_from else R.string.translate_pick_to)
        boldText.color = pal.text
        boldText.textSize = dp(15f)
        c.drawText(title, width / 2f, dp(PICK_BAR_DP) / 2f - (boldText.ascent() + boldText.descent()) / 2f, boldText)
        boldText.textSize = dp(13f)
        fill.color = if (pressed == PICK_CLOSE) pal.specialPressed else pal.special
        c.drawRoundRect(pickCloseRect, pickCloseRect.height() / 2f, pickCloseRect.height() / 2f, fill)
        line.color = pal.text
        line.strokeWidth = dp(1.8f)
        val k = dp(5f)
        c.drawLine(pickCloseRect.centerX() - k, pickCloseRect.centerY() - k, pickCloseRect.centerX() + k, pickCloseRect.centerY() + k, line)
        c.drawLine(pickCloseRect.centerX() - k, pickCloseRect.centerY() + k, pickCloseRect.centerX() + k, pickCloseRect.centerY() - k, line)
        // the languages, scrolling under the bar
        c.save()
        c.clipRect(0f, dp(PICK_BAR_DP), width.toFloat(), height.toFloat())
        c.translate(0f, -scroll)
        val codes = cellCodes()
        val current = if (picker == 1) from else to
        val detectLabel = context.getString(R.string.translate_detect_language)
        for (i in codes.indices) {
            val r = cellRect(i, tmp)
            val on = codes[i] == current
            fill.color = when {
                on -> if (pressed == i) pal.accentPressed else pal.accent
                else -> if (pressed == i) pal.keyPressed else pal.key
            }
            c.drawRoundRect(r, dp(10f), dp(10f), fill)
            val name = if (codes[i] == TranslateLanguages.AUTO) detectLabel else TranslateLanguages.find(codes[i])?.native ?: codes[i]
            chipText.color = if (on) pal.onAccent else pal.text
            val fit = TextUtils.ellipsize(name, chipText, r.width() - dp(10f), TextUtils.TruncateAt.END).toString()
            c.drawText(fit, r.centerX(), r.centerY() - (chipText.ascent() + chipText.descent()) / 2f, chipText)
        }
        c.restore()
    }

    // ---------------------------------------------------------------- touch

    private fun hit(x: Float, y: Float): Int {
        if (picker != 0) {
            if (pickCloseRect.contains(x, y)) return PICK_CLOSE
            if (y < dp(PICK_BAR_DP)) return NONE
            val codes = cellCodes()
            for (i in codes.indices) if (cellRect(i, tmp).contains(x, y + scroll)) return i
            return NONE
        }
        return when {
            doneRect.contains(x, y) -> DONE
            typingRect.contains(x, y) -> TYPING
            swapRect.contains(x, y) -> SWAP
            fromRect.contains(x, y) -> FROM
            toRect.contains(x, y) -> TO
            source.isNotEmpty() && clearRect.contains(x, y) -> CLEAR
            else -> NONE
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x
                downY = e.y
                lastY = e.y
                dragging = false
                pressed = hit(e.x, e.y)
                if (pressed != NONE) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (picker != 0) {
                    if (!dragging && Math.abs(e.y - downY) > slop) {
                        dragging = true
                        pressed = NONE
                    }
                    if (dragging) {
                        scroll = (scroll - (e.y - lastY)).coerceIn(0f, maxScroll())
                        lastY = e.y
                    }
                } else if (pressed != NONE && hit(e.x, e.y) != pressed) {
                    pressed = NONE
                }
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val h = pressed
                pressed = NONE
                invalidate()
                if (h != NONE && !dragging) act(h)
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = NONE
                dragging = false
                invalidate()
            }
        }
        return true
    }

    private fun act(h: Int) {
        val l = listener ?: return
        if (picker != 0) {
            if (h == PICK_CLOSE) {
                closePicker()
                l.onPicker(false)
                return
            }
            val codes = cellCodes()
            if (h in codes.indices) {
                val code = codes[h]
                val which = picker
                closePicker()
                if (which == 1) l.onSourceLanguage(code) else l.onTargetLanguage(code)
                l.onPicker(false)
            }
            return
        }
        when (h) {
            FROM -> openPicker(1)
            TO -> openPicker(2)
            SWAP -> l.onSwap()
            TYPING -> l.onTypingToggle()
            DONE -> l.onDone()
            CLEAR -> l.onClear()
        }
    }

    private fun openPicker(which: Int) {
        picker = which
        // start with the current language in view
        val codes = cellCodes()
        val i = codes.indexOf(if (which == 1) from else to).coerceAtLeast(0)
        scroll = 0f
        invalidate()
        listener?.onPicker(true)
        post {
            val row = i / COLS
            scroll = (row * (dp(CELL_H_DP.toFloat()) + dp(6f)) - dp(CELL_H_DP.toFloat())).coerceIn(0f, maxScroll())
            invalidate()
        }
    }

    private companion object {
        const val NONE = -1
        const val FROM = 1000
        const val TO = 1001
        const val SWAP = 1002
        const val TYPING = 1003
        const val DONE = 1004
        const val CLEAR = 1005
        const val PICK_CLOSE = 1006
        const val COLS = 3
        const val CELL_H_DP = 42
        const val PICK_BAR_DP = 44f
    }
}
