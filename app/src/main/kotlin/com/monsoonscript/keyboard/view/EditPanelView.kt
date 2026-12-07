package com.monsoonscript.keyboard.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.monsoonscript.keyboard.R
import com.monsoonscript.keyboard.edit.EditButton
import com.monsoonscript.keyboard.edit.EditCell
import com.monsoonscript.keyboard.edit.EditLayout
import com.monsoonscript.keyboard.edit.EditRepeat

/**
 * The edit panel (L17, D127): it replaces the keys (strip included, like the Modes panel) with cursor and text tools in the Gboard style the owner picked:
 * an arrow cross on the left, Select / Select all / Cut / Copy / Paste in a column on the right, ABC / Home / End / Backspace along the bottom.
 * Select is a toggle (lit while on): the arrows and Home / End then grow the selection. Arrows and Backspace repeat while held.
 * Drawn on one Canvas like the keys; where each button sits comes from the pure [EditLayout].
 */
class EditPanelView(context: Context, private var pal: KeyboardView.Palette) : View(context) {

    interface Listener {
        /** An arrow, Home or End was pressed; [select] = the Select toggle is on, so the selection grows. */
        fun onMove(button: EditButton, select: Boolean)

        /** Select all, Cut, Copy or Paste was tapped. */
        fun onAction(button: EditButton)

        /** Backspace was pressed (also for every repeat while held). */
        fun onBackspace()

        /** ABC: back to the keys. */
        fun onClose()
    }

    var listener: Listener? = null

    /** The Select toggle. It turns itself off after Select all, Cut, Copy and Paste, and when the panel is closed. */
    var selecting = false
        private set

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private var cells: List<EditCell> = emptyList()
    private val rect = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val path = Path()

    private val labels: Map<EditButton, String> = mapOf(
        EditButton.SELECT to context.getString(R.string.edit_select),
        EditButton.SELECT_ALL to context.getString(R.string.edit_select_all),
        EditButton.CUT to context.getString(R.string.edit_cut),
        EditButton.COPY to context.getString(R.string.edit_copy),
        EditButton.PASTE to context.getString(R.string.edit_paste),
        EditButton.HOME to context.getString(R.string.edit_home),
        EditButton.END to context.getString(R.string.edit_end),
        EditButton.ABC to context.getString(R.string.edit_abc),
    )

    private var pressed: EditCell? = null
    private var repeats = 0
    private val repeater = object : Runnable {
        override fun run() {
            val cell = pressed ?: return
            fire(cell.button)
            repeats++
            postDelayed(this, EditRepeat.delay(repeats))
        }
    }

    fun setPalette(p: KeyboardView.Palette) {
        pal = p
        invalidate()
    }

    /** Back to the starting state: Select off, nothing held. Called when the panel opens and closes. */
    fun reset() {
        stopRepeat()
        pressed = null
        selecting = false
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cells = EditLayout.compute(w.toFloat(), h.toFloat(), density)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != VISIBLE) stopRepeat()
    }

    override fun onDetachedFromWindow() {
        stopRepeat()
        super.onDetachedFromWindow()
    }

    private fun stopRepeat() {
        removeCallbacks(repeater)
        repeats = 0
    }

    // ---- drawing

    override fun onDraw(c: Canvas) {
        pal.paintSecondaryBackground(this, c)
        for (cell in cells) drawButton(c, cell)
    }

    private fun drawButton(c: Canvas, cell: EditCell) {
        val b = cell.button
        val box = cell.box
        val down = pressed === cell
        val lit = b == EditButton.SELECT && selecting
        val fn = b == EditButton.HOME || b == EditButton.END || b == EditButton.BACKSPACE || b == EditButton.ABC // function keys look like the keyboard's special keys
        fill.color = when {
            lit -> if (down) pal.accentPressed else pal.accent
            fn -> if (down) pal.specialPressed else pal.special
            else -> if (down) pal.keyPressed else pal.key
        }
        val ink = if (lit) pal.onAccent else pal.text
        rect.set(box.l, box.t, box.r, box.b)
        val radius = minOf(dp(pal.keyRadiusDp), box.height / 2f)
        c.drawRoundRect(rect, radius, radius, fill)
        if (pal.keyBorderColor != 0) {
            line.color = pal.keyBorderColor
            line.strokeWidth = dp(1f)
            rect.inset(dp(0.5f), dp(0.5f))
            c.drawRoundRect(rect, radius, radius, line)
        }
        when (b) {
            EditButton.UP, EditButton.DOWN, EditButton.LEFT, EditButton.RIGHT -> drawArrow(c, box.centerX, box.centerY, minOf(box.width, box.height) * 0.17f, b, ink)
            EditButton.BACKSPACE -> drawBackspace(c, box.centerX, box.centerY, minOf(box.height * 0.5f, dp(26f)), ink)
            else -> drawLabel(c, labels[b] ?: "", box.centerX, box.centerY, box.width - dp(10f), minOf(dp(15f), box.height * 0.36f), ink)
        }
    }

    /** A filled triangle pointing the way of [b], [r] = how far the points are from the middle. */
    private fun drawArrow(c: Canvas, cx: Float, cy: Float, r: Float, b: EditButton, color: Int) {
        solid.color = color
        path.reset()
        when (b) {
            EditButton.UP -> { path.moveTo(cx, cy - r); path.lineTo(cx + r * 1.2f, cy + r * 0.8f); path.lineTo(cx - r * 1.2f, cy + r * 0.8f) }
            EditButton.DOWN -> { path.moveTo(cx, cy + r); path.lineTo(cx + r * 1.2f, cy - r * 0.8f); path.lineTo(cx - r * 1.2f, cy - r * 0.8f) }
            EditButton.LEFT -> { path.moveTo(cx - r, cy); path.lineTo(cx + r * 0.8f, cy - r * 1.2f); path.lineTo(cx + r * 0.8f, cy + r * 1.2f) }
            else -> { path.moveTo(cx + r, cy); path.lineTo(cx - r * 0.8f, cy - r * 1.2f); path.lineTo(cx - r * 0.8f, cy + r * 1.2f) }
        }
        path.close()
        c.drawPath(path, solid)
    }

    /** The Backspace picture: a tag pointing left with a cross in it. [s] = its width. */
    private fun drawBackspace(c: Canvas, cx: Float, cy: Float, s: Float, color: Int) {
        line.color = color
        line.strokeWidth = dp(1.8f)
        val hw = s / 2f
        val hh = s * 0.36f
        path.reset()
        path.moveTo(cx - hw, cy)
        path.lineTo(cx - hw * 0.45f, cy - hh)
        path.lineTo(cx + hw, cy - hh)
        path.lineTo(cx + hw, cy + hh)
        path.lineTo(cx - hw * 0.45f, cy + hh)
        path.close()
        c.drawPath(path, line)
        val k = hh * 0.45f
        val mx = cx + hw * 0.2f
        c.drawLine(mx - k, cy - k, mx + k, cy + k, line)
        c.drawLine(mx - k, cy + k, mx + k, cy - k, line)
    }

    /** [s] centered on ([cx], [cy]), as big as [size] but shrunk until it fits [maxW]. */
    private fun drawLabel(c: Canvas, s: String, cx: Float, cy: Float, maxW: Float, size: Float, color: Int) {
        text.color = color
        text.textSize = size
        val w = text.measureText(s)
        if (w > maxW && w > 0f) text.textSize = size * maxW / w
        c.drawText(s, cx, cy - (text.ascent() + text.descent()) / 2f, text)
    }

    // ---- touch

    private fun cellAt(x: Float, y: Float): EditCell? {
        for (cell in cells) if (cell.box.contains(x, y)) return cell
        return null
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                stopRepeat()
                val cell = cellAt(e.x, e.y)
                pressed = cell
                if (cell != null) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (cell.button.repeats) { // arrows and Backspace act at once and repeat while held
                        fire(cell.button)
                        repeats = 1
                        postDelayed(repeater, EditRepeat.delay(0))
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val cell = pressed
                if (cell != null && !cell.box.contains(e.x, e.y)) { // slid off the button: no tap, no more repeats
                    stopRepeat()
                    pressed = null
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                val cell = pressed
                stopRepeat()
                pressed = null
                invalidate()
                if (cell != null && !cell.button.repeats) fire(cell.button)
            }
            MotionEvent.ACTION_CANCEL -> {
                stopRepeat()
                pressed = null
                invalidate()
            }
        }
        return true
    }

    private fun fire(b: EditButton) {
        val l = listener ?: return
        when {
            b == EditButton.SELECT -> {
                selecting = !selecting
                invalidate()
            }
            b.isMove -> l.onMove(b, selecting)
            b.isAction -> {
                selecting = false // the selection is used now (or is wanted whole): the toggle goes back off, like in Gboard
                invalidate()
                l.onAction(b)
            }
            b == EditButton.BACKSPACE -> l.onBackspace()
            b == EditButton.ABC -> l.onClose()
        }
    }
}
