package com.monsoonscript.keyboard.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.monsoonscript.keyboard.R
import com.monsoonscript.keyboard.modes.KeyboardMode
import com.monsoonscript.keyboard.modes.KeyboardModes
import com.monsoonscript.keyboard.modes.ModeEntry

/**
 * The panel behind the 4-square icon in the strip (L14, D116): it replaces the keys with one big tile per keyboard mode (picture + name); the tile of the mode in
 * use is outlined. More modes later = more entries in [KeyboardModes.all] (the grid grows and scrolls when it does not fit). Drawn on one Canvas like the keys.
 */
class ModesPanelView(context: Context, private var pal: KeyboardView.Palette) : View(context) {

    interface Listener {
        /** A tile was tapped. */
        fun onPick(mode: KeyboardMode)

        /** A tool tile (the edit panel) was tapped: it opens a panel and changes no mode. */
        fun onTool(tool: ModeEntry.Tool) {}

        /** The "back to the keys" button was tapped. */
        fun onClose()
    }

    var listener: Listener? = null

    /** The mode in use (its tile is outlined). */
    var current: KeyboardMode = KeyboardMode.NORMAL
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val entries: List<ModeEntry> = KeyboardModes.all
    private val tiles = Array(entries.size) { RectF() } // in content coordinates (before the scroll)
    private val backRect = RectF()
    private val tmp = RectF()
    private var scroll = 0f
    private var contentH = 0f
    private val barH = dp(44f)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        textSize = dp(15f)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = dp(12f)
    }
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var pressed = -1 // tile under the finger, BACK_PRESSED for the back button, -1 for none
    private var dragging = false

    fun setPalette(p: KeyboardView.Palette) {
        pal = p
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val pad = dp(10f)
        backRect.set(pad, (barH - dp(34f)) / 2, pad + dp(56f), (barH + dp(34f)) / 2)
        val cols = if (w >= dp(640f)) 6 else if (w >= dp(300f)) 3 else 2 // 6 tiles now: 3 across on a phone, all 6 on a wide window
        val gap = dp(8f)
        val tw = (w - 2 * pad - (cols - 1) * gap) / cols
        val th = dp(84f)
        for (i in tiles.indices) {
            val r = i / cols
            val c = i % cols
            val l = pad + c * (tw + gap)
            val t = r * (th + gap)
            tiles[i].set(l, t, l + tw, t + th)
        }
        val rows = (tiles.size + cols - 1) / cols
        contentH = rows * th + (rows - 1).coerceAtLeast(0) * gap + dp(10f)
        scroll = scroll.coerceIn(0f, maxScroll())
    }

    private fun maxScroll(): Float = maxOf(0f, contentH - (height - barH))

    override fun onDraw(c: Canvas) {
        pal.paintSecondaryBackground(this, c)
        // the bar: back button + title
        fill.color = if (pressed == BACK_PRESSED) pal.keyPressed else pal.special
        c.drawRoundRect(backRect, backRect.height() / 2, backRect.height() / 2, fill)
        drawKeyboardGlyph(c, backRect, pal.text)
        title.color = pal.text
        c.drawText(context.getString(R.string.modes_title), width / 2f, barH / 2 - (title.ascent() + title.descent()) / 2, title)
        // the tiles, clipped below the bar so they scroll under it
        c.save()
        c.clipRect(0f, barH, width.toFloat(), height.toFloat())
        c.translate(0f, barH - scroll)
        val inUse = context.getString(R.string.mode_current)
        for (i in tiles.indices) {
            val r = tiles[i]
            val on = entries[i].mode != null && entries[i].mode == current // a tool tile is never "in use"
            fill.color = if (pressed == i) pal.keyPressed else pal.key
            c.drawRoundRect(r, dp(12f), dp(12f), fill)
            if (on) {
                stroke.color = pal.accent
                stroke.strokeWidth = dp(2f)
                tmp.set(r.left + dp(1f), r.top + dp(1f), r.right - dp(1f), r.bottom - dp(1f))
                c.drawRoundRect(tmp, dp(12f), dp(12f), stroke)
            }
            val iconSize = dp(40f)
            tmp.set(r.centerX() - iconSize / 2, r.top + dp(8f), r.centerX() + iconSize / 2, r.top + dp(8f) + iconSize)
            drawModeIcon(c, entries[i].icon, tmp, if (on) pal.accent else pal.text)
            label.color = if (on) pal.accent else pal.text
            val text = context.getString(entries[i].labelRes)
            val fit = android.text.TextUtils.ellipsize(text, android.text.TextPaint(label), r.width() - dp(10f), android.text.TextUtils.TruncateAt.END).toString()
            c.drawText(fit, r.centerX(), r.bottom - dp(8f), label)
            if (on) {
                label.textSize = dp(10f)
                label.color = pal.textMuted
                c.drawText(inUse, r.centerX(), r.top + dp(8f) + iconSize + dp(11f), label)
                label.textSize = dp(12f)
            }
        }
        c.restore()
    }

    /** A tiny keyboard picture: the "back to the keys" button. */
    private fun drawKeyboardGlyph(c: Canvas, r: RectF, color: Int) {
        stroke.color = color
        stroke.strokeWidth = dp(1.6f)
        val w = dp(22f)
        val h = dp(14f)
        tmp.set(r.centerX() - w / 2, r.centerY() - h / 2, r.centerX() + w / 2, r.centerY() + h / 2)
        c.drawRoundRect(tmp, dp(3f), dp(3f), stroke)
        val y1 = tmp.top + h * 0.35f
        val y2 = tmp.top + h * 0.65f
        c.drawLine(tmp.left + dp(4f), y1, tmp.right - dp(4f), y1, stroke)
        c.drawLine(tmp.left + dp(6f), y2, tmp.right - dp(6f), y2, stroke)
    }

    /** The picture of one mode inside [r] (a square), drawn with lines: a keyboard of the right size and place on a phone-width line. */
    private fun drawModeIcon(c: Canvas, icon: ModeEntry.Icon, r: RectF, color: Int) {
        stroke.color = color
        stroke.strokeWidth = dp(1.8f)
        val w = r.width()
        val h = r.height()
        // the screen: a rounded outline; the keyboard: a filled-outline box in its lower part
        tmp.set(r.left + w * 0.10f, r.top, r.right - w * 0.10f, r.bottom)
        c.drawRoundRect(tmp, dp(5f), dp(5f), stroke)
        val sl = tmp.left
        val sr = tmp.right
        val bottom = tmp.bottom - dp(4f)
        when (icon) {
            ModeEntry.Icon.FULL -> keysBox(c, sl + dp(3f), bottom - h * 0.42f, sr - dp(3f), bottom)
            ModeEntry.Icon.ONE_LEFT -> {
                keysBox(c, sl + dp(3f), bottom - h * 0.42f, sl + (sr - sl) * 0.72f, bottom)
                c.drawLine(sr - dp(5f), bottom - h * 0.30f, sr - dp(5f), bottom - h * 0.10f, stroke)
            }
            ModeEntry.Icon.ONE_RIGHT -> {
                keysBox(c, sr - (sr - sl) * 0.72f, bottom - h * 0.42f, sr - dp(3f), bottom)
                c.drawLine(sl + dp(5f), bottom - h * 0.30f, sl + dp(5f), bottom - h * 0.10f, stroke)
            }
            ModeEntry.Icon.SPLIT -> { // two halves with a gap
                val gap = (sr - sl) * 0.16f
                val mid = (sl + sr) / 2
                keysBox(c, sl + dp(3f), bottom - h * 0.42f, mid - gap / 2, bottom)
                keysBox(c, mid + gap / 2, bottom - h * 0.42f, sr - dp(3f), bottom)
            }
            ModeEntry.Icon.EDIT -> { // text lines, a selected stretch and the caret (L17)
                val l = sl + dp(5f)
                val rt = sr - dp(5f)
                c.drawLine(l, r.top + h * 0.28f, rt, r.top + h * 0.28f, stroke)
                c.drawLine(l, r.top + h * 0.46f, rt - (rt - l) * 0.3f, r.top + h * 0.46f, stroke)
                val selEnd = l + (rt - l) * 0.55f
                tmp.set(l, r.top + h * 0.60f, selEnd, r.top + h * 0.82f)
                c.drawRoundRect(tmp, dp(2f), dp(2f), stroke)
                c.drawLine(selEnd + dp(5f), r.top + h * 0.58f, selEnd + dp(5f), r.top + h * 0.84f, stroke)
            }
            ModeEntry.Icon.NUMPAD -> { // a 3 x 3 grid of dots: the number keys (L20)
                for (row in 0..2) for (col in 0..2) {
                    val dx = sl + dp(8f) + col * ((sr - sl - dp(16f)) / 2f)
                    val dy = r.top + h * (0.22f + 0.28f * row)
                    c.drawLine(dx, dy, dx, dy, stroke)
                }
            }
            ModeEntry.Icon.TRANSLATE -> { // an A and a foreign letter with an arrow between them (L18)
                c.drawLine(sl + dp(5f), r.top + h * 0.52f, sl + dp(10f), r.top + h * 0.20f, stroke)
                c.drawLine(sl + dp(10f), r.top + h * 0.20f, sl + dp(15f), r.top + h * 0.52f, stroke)
                c.drawLine(sl + dp(7f), r.top + h * 0.40f, sl + dp(13f), r.top + h * 0.40f, stroke)
                val rx = sr - dp(6f)
                c.drawLine(rx - dp(10f), r.top + h * 0.28f, rx, r.top + h * 0.28f, stroke)
                c.drawLine(rx - dp(5f), r.top + h * 0.20f, rx - dp(5f), r.top + h * 0.28f, stroke)
                c.drawLine(rx - dp(9f), r.top + h * 0.52f, rx - dp(5f), r.top + h * 0.28f, stroke)
                c.drawLine(rx - dp(1f), r.top + h * 0.52f, rx - dp(5f), r.top + h * 0.28f, stroke)
                c.drawLine(sl + dp(6f), r.top + h * 0.72f, sr - dp(6f), r.top + h * 0.72f, stroke) // the arrow
                c.drawLine(sr - dp(6f), r.top + h * 0.72f, sr - dp(11f), r.top + h * 0.64f, stroke)
                c.drawLine(sr - dp(6f), r.top + h * 0.72f, sr - dp(11f), r.top + h * 0.80f, stroke)
            }
            ModeEntry.Icon.FLOATING -> {
                val l = sl + (sr - sl) * 0.20f
                val rr = sr - (sr - sl) * 0.20f
                keysBox(c, l, bottom - h * 0.62f, rr, bottom - h * 0.16f)
                c.drawLine(l + (rr - l) * 0.35f, bottom - h * 0.68f, l + (rr - l) * 0.65f, bottom - h * 0.68f, stroke) // the drag bar
            }
        }
    }

    private fun keysBox(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        tmp.set(l, t, r, b)
        c.drawRoundRect(tmp, dp(3f), dp(3f), stroke)
        val rows = 3
        for (i in 1..rows) {
            val y = t + (b - t) * i / (rows + 1)
            c.drawLine(l + dp(3f), y, r - dp(3f), y, stroke)
        }
    }

    private fun tileAt(x: Float, y: Float): Int {
        if (y < barH) return if (backRect.contains(x, y)) BACK_PRESSED else -1
        val cy = y - barH + scroll
        for (i in tiles.indices) if (tiles[i].contains(x, cy)) return i
        return -1
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                lastY = e.y
                dragging = false
                pressed = tileAt(e.x, e.y)
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.y - downY) > slop && maxScroll() > 0f) {
                    dragging = true
                    pressed = -1
                }
                if (dragging) {
                    scroll = (scroll - (e.y - lastY)).coerceIn(0f, maxScroll())
                    lastY = e.y
                    invalidate()
                } else if (pressed != tileAt(e.x, e.y)) {
                    pressed = -1 // slid off the tile: no tap
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                val hit = pressed
                pressed = -1
                invalidate()
                if (!dragging) {
                    if (hit == BACK_PRESSED) {
                        listener?.onClose()
                    } else if (hit in tiles.indices) {
                        val entry = entries[hit]
                        val mode = entry.mode
                        val tool = entry.tool
                        if (mode != null) listener?.onPick(mode) else if (tool != null) listener?.onTool(tool)
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = -1
                invalidate()
            }
        }
        return true
    }

    private fun abs(v: Float) = if (v < 0f) -v else v

    private companion object {
        const val BACK_PRESSED = -2
    }
}
