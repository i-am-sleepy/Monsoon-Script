package com.monsoonscript.keyboard.view

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.monsoonscript.keyboard.modes.KeyboardMode
import com.monsoonscript.keyboard.modes.ModeGeometry
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The top view of the keyboard window (L14, D116). It holds the keyboard ([setContent]) and lays it out for the current [KeyboardMode]:
 *  - NORMAL: the keyboard fills the width, exactly as before.
 *  - ONE-HANDED left / right: the keyboard takes 80% of the width on one side, a side column with two buttons (full keyboard, other side) fills the rest.
 *  - FLOATING: this view becomes as tall as the window may be, the keyboard sits in a rounded card anywhere inside it, with a bar on top (drag, dock left / right,
 *    close) and a resize handle at the bottom corner. The IME service tells Android that only the card is touchable ([touchRect]), so the app behind stays usable.
 */
class ModeHost(context: Context, private val palette: () -> KeyboardView.Palette?) : FrameLayout(context) {

    interface Listener {
        /** The floating keyboard is being resized: the keys change their scale at once. */
        fun onScaleLive(scale: Float)

        /** A drag, a dock or a resize ended: save these (scale, x, y fractions). */
        fun onFloatSaved(scale: Float, x: Float, y: Float)

        /** A button of the floating bar or the side column asks for another mode. */
        fun onPickMode(mode: KeyboardMode)
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dp(2f)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tmp = RectF()

    var mode: KeyboardMode = KeyboardMode.NORMAL
        private set

    /** Floating geometry: scale 1 = the full window width, x / y are fractions of the free room (0 = left / top, 1 = right / bottom). */
    var scale = ModeGeometry.FLOAT_DEFAULT_SCALE
        private set
    private var fx = ModeGeometry.FLOAT_DEFAULT_X
    private var fy = ModeGeometry.FLOAT_DEFAULT_Y

    private var topInset = 0
    private var bottomInset = 0
    private var heightCap = 0 // the window turned out smaller than asked (see checkWindow): never ask for more
    private var corrections = 0
    private var handleOnLeft = false

    private val card = Card(context)
    private val bar = FloatBar(context)
    private val footer: View = object : View(context) {
        override fun onDraw(c: Canvas) {
            palette()?.let { c.drawColor(it.special) }
        }
    }
    private val sideBox = CutoutRoot(context, palette)
    private val side = SideColumn(context)
    private val handle = ResizeHandle(context)

    /** True while the one-handed side box should draw the window-aligned picture like the keys (the IME sets it with the keys' column). */
    var windowAligned: Boolean
        get() = sideBox.windowAligned
        set(v) {
            sideBox.windowAligned = v
        }

    init {
        clipChildren = false
        clipToPadding = false
        card.orientation = LinearLayout.VERTICAL
        card.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(BAR_DP).toInt()))
        card.addView(footer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(FOOTER_DP).toInt()))
        sideBox.addView(side, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(card, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(sideBox, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(handle, LayoutParams(dp(HANDLE_W_DP).toInt(), dp(HANDLE_H_DP).toInt()))
        bar.visibility = GONE
        footer.visibility = GONE
        sideBox.visibility = GONE
        handle.visibility = GONE
    }

    /** The theme changed: every part of the host repaints with the new colors. */
    fun refresh() {
        bar.invalidate()
        footer.invalidate()
        handle.invalidate()
        side.invalidate()
        card.invalidate()
        sideBox.invalidate()
    }

    /** The keyboard (keys, panels, autofill bar) goes between the floating bar and the footer. */
    fun setContent(v: View) {
        card.addView(v, 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun setFloat(scale: Float, x: Float, y: Float) {
        this.scale = scale
        fx = ModeGeometry.clampFraction(x)
        fy = ModeGeometry.clampFraction(y)
        requestLayout()
    }

    fun setMode(m: KeyboardMode) {
        if (m == mode) return
        mode = m
        val floating = m == KeyboardMode.FLOATING
        bar.visibility = if (floating) VISIBLE else GONE
        footer.visibility = if (floating) VISIBLE else GONE
        handle.visibility = if (floating) VISIBLE else GONE
        sideBox.visibility = if (m.isOneHanded) VISIBLE else GONE
        card.floating = floating
        corrections = 0
        requestLayout()
        invalidate()
    }

    /** The window insets decide how close to the screen's top and bottom the floating card may come (status bar, gesture bar). */
    @Suppress("DEPRECATION")
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val t: Int
        val b: Int
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val i = insets.getInsets(WindowInsets.Type.systemBars())
            t = i.top
            b = i.bottom
        } else {
            t = insets.systemWindowInsetTop
            b = insets.systemWindowInsetBottom
        }
        if (t != topInset || b != bottomInset) {
            topInset = t
            bottomInset = b
            if (mode == KeyboardMode.FLOATING) requestLayout()
        }
        return super.onApplyWindowInsets(insets)
    }

    // ------------------------------------------------------------------ layout

    private fun displayHeight(): Int = resources.displayMetrics.heightPixels

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val total = MeasureSpec.getSize(widthMeasureSpec)
        val hs = MeasureSpec.getSize(heightMeasureSpec)
        val childH = if (hs > 0) MeasureSpec.makeMeasureSpec(hs, MeasureSpec.AT_MOST) else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        when {
            mode == KeyboardMode.FLOATING -> {
                // the IME window is made as tall as the screen allows in this mode (MonsoonIme.applyMode), so the room the parent offers is the real room
                var avail = if (hs > 0) min(hs, displayHeight()) else displayHeight()
                if (heightCap in 1 until avail) avail = heightCap
                val cardW = (total * ModeGeometry.clampScale(scale, total, density)).roundToInt()
                card.measure(MeasureSpec.makeMeasureSpec(cardW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(max(1, avail - topInset - bottomInset), MeasureSpec.AT_MOST))
                handle.measure(MeasureSpec.makeMeasureSpec(dp(HANDLE_W_DP).toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(dp(HANDLE_H_DP).toInt(), MeasureSpec.EXACTLY))
                setMeasuredDimension(total, avail)
            }
            mode.isOneHanded -> {
                val kbW = ModeGeometry.oneHandedWidth(total)
                card.measure(MeasureSpec.makeMeasureSpec(kbW, MeasureSpec.EXACTLY), childH)
                val h = card.measuredHeight
                sideBox.measure(MeasureSpec.makeMeasureSpec(total - kbW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
                setMeasuredDimension(total, h)
            }
            else -> {
                card.measure(MeasureSpec.makeMeasureSpec(total, MeasureSpec.EXACTLY), childH)
                setMeasuredDimension(total, card.measuredHeight)
            }
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val total = r - l
        val h = b - t
        when {
            mode == KeyboardMode.FLOATING -> {
                val cw = card.measuredWidth
                val ch = card.measuredHeight
                val room = max(0, h - topInset - bottomInset)
                val left = ModeGeometry.place(fx, total, cw)
                val top = topInset + ModeGeometry.place(fy, room, ch)
                card.layout(left, top, left + cw, top + ch)
                handleOnLeft = left + cw / 2 > total / 2 // the handle sits at the corner away from the screen edge the keyboard leans on
                val hw = handle.measuredWidth
                val hh = handle.measuredHeight
                val hl = if (handleOnLeft) left else left + cw - hw
                handle.layout(hl, top + ch - hh, hl + hw, top + ch)
                removeCallbacks(checkWindow)
                postDelayed(checkWindow, 400)
            }
            mode.isOneHanded -> {
                val kbW = card.measuredWidth
                val sideW = sideBox.measuredWidth
                if (mode == KeyboardMode.ONE_HANDED_LEFT) {
                    card.layout(0, 0, kbW, card.measuredHeight)
                    sideBox.layout(kbW, 0, kbW + sideW, h)
                } else {
                    sideBox.layout(0, 0, sideW, h)
                    card.layout(sideW, 0, sideW + kbW, card.measuredHeight)
                }
            }
            else -> card.layout(0, 0, card.measuredWidth, card.measuredHeight)
        }
    }

    /**
     * Safety net: the window may be smaller than the room this view asked for (the system clamps it). Then the lower part of the card would be cut off, so the next
     * layout asks for what the window really has. At most three corrections, so it can never loop.
     */
    private val checkWindow = Runnable {
        if (mode != KeyboardMode.FLOATING || corrections >= 3) return@Runnable
        val real = rootView.height
        if (real in 1 until measuredHeight - 2) {
            heightCap = real
            corrections++
            requestLayout()
        }
    }

    /** The part of the window that should receive touches while floating (window coordinates): the card. False = the whole window as usual. */
    fun touchRect(out: Rect): Boolean {
        if (mode != KeyboardMode.FLOATING || card.width <= 0 || card.height <= 0) return false
        val at = IntArray(2)
        card.getLocationInWindow(at)
        out.set(at[0], at[1], at[0] + card.width, at[1] + card.height)
        return true
    }

    private fun isLandscape() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    fun landscape(): Boolean = isLandscape()

    // ------------------------------------------------------------------ floating actions

    private var dragStartLeft = 0
    private var dragStartTop = 0

    private fun beginDrag() {
        dragStartLeft = card.left
        dragStartTop = card.top
    }

    /** Move the card by ([dx], [dy]) pixels from where the drag began. */
    private fun dragBy(dx: Float, dy: Float) {
        val total = width
        val cw = card.width
        val ch = card.height
        val room = max(0, height - topInset - bottomInset)
        val left = (dragStartLeft + dx).roundToInt().coerceIn(0, max(0, total - cw))
        val top = (dragStartTop + dy).roundToInt().coerceIn(topInset, topInset + max(0, room - ch))
        fx = ModeGeometry.fractionOf(left, total, cw, fx)
        fy = ModeGeometry.fractionOf(top - topInset, room, ch, fy)
        requestLayout()
    }

    private fun endDrag() {
        val total = width
        val cw = card.width
        val left = ModeGeometry.place(fx, total, cw)
        fx = ModeGeometry.snapX(left, total, cw, dp(SNAP_DP).toInt()) // close to an edge = docked to it
        requestLayout()
        listener?.onFloatSaved(scale, fx, fy)
    }

    private fun dock(right: Boolean) {
        fx = if (right) 1f else 0f
        requestLayout()
        listener?.onFloatSaved(scale, fx, fy)
    }

    // ------------------------------------------------------------------ parts

    /** The rounded frame of the floating keyboard. In the other modes it is an invisible column. */
    private inner class Card(context: Context) : LinearLayout(context) {
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f)
        }
        private val round = dp(14f)
        private val roundOutline = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, round)
                outline.alpha = 1f
            }
        }

        var floating = false
            set(v) {
                field = v
                if (v) {
                    outlineProvider = roundOutline
                    clipToOutline = true
                    elevation = dp(10f)
                } else {
                    clipToOutline = false
                    elevation = 0f
                    outlineProvider = ViewOutlineProvider.BACKGROUND
                }
                invalidateOutline()
                invalidate()
            }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (floating) {
                val p = palette()
                border.color = p?.textMuted?.let { (it and 0x00FFFFFF) or 0x66000000 } ?: 0x66888888
                tmp.set(dp(0.5f), dp(0.5f), width - dp(0.5f), height - dp(0.5f))
                canvas.drawRoundRect(tmp, round, round, border)
            }
        }
    }

    /** Draws an arrow from ([x1], [y1]) to ([x2], [y2]) with a head at the end. */
    private fun arrow(c: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, head: Float) {
        c.drawLine(x1, y1, x2, y2, arrowPaint)
        val dx = x2 - x1
        val dy = y2 - y1
        val len = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
        if (len < 1f) return
        val ux = dx / len
        val uy = dy / len
        // two short lines back from the tip, 35 degrees either side (cos 35 = .82, sin 35 = .57)
        c.drawLine(x2, y2, x2 - head * (ux * .82f - uy * .57f), y2 - head * (uy * .82f + ux * .57f), arrowPaint)
        c.drawLine(x2, y2, x2 - head * (ux * .82f + uy * .57f), y2 - head * (uy * .82f - ux * .57f), arrowPaint)
    }

    /**
     * The bar on top of the floating keyboard: close (back to the full keyboard) and dock-left at the left, a grip in the middle, dock-right at the right.
     * Touching anywhere on it and moving drags the whole keyboard.
     */
    private inner class FloatBar(context: Context) : View(context) {
        private val btnW = dp(40f)
        private var down = -1 // button under the first touch: 0 close, 1 dock left, 2 dock right, -1 none / the grip
        private var downX = 0f
        private var downY = 0f
        private var dragging = false

        private fun buttonAt(x: Float): Int = when {
            x < btnW -> 0
            x < btnW * 2 -> 1
            x > width - btnW -> 2
            else -> -1
        }

        override fun onDraw(c: Canvas) {
            val p = palette() ?: return
            c.drawColor(p.special)
            val cy = height / 2f
            val gw = dp(36f)
            fill.color = p.textMuted
            tmp.set(width / 2f - gw / 2, cy - dp(2f), width / 2f + gw / 2, cy + dp(2f))
            c.drawRoundRect(tmp, dp(2f), dp(2f), fill)
            arrowPaint.color = p.text
            val q = dp(5f)
            // close: a cross
            val x0 = btnW / 2
            c.drawLine(x0 - q, cy - q, x0 + q, cy + q, arrowPaint)
            c.drawLine(x0 - q, cy + q, x0 + q, cy - q, arrowPaint)
            // dock left: an arrow into a wall at the left
            val x1 = btnW * 1.5f
            c.drawLine(x1 - q - dp(2f), cy - q, x1 - q - dp(2f), cy + q, arrowPaint)
            arrow(c, x1 + q, cy, x1 - q + dp(1f), cy, dp(4f))
            // dock right: the mirror image at the right end
            val x2 = width - btnW / 2
            c.drawLine(x2 + q + dp(2f), cy - q, x2 + q + dp(2f), cy + q, arrowPaint)
            arrow(c, x2 - q, cy, x2 + q - dp(1f), cy, dp(4f))
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    down = buttonAt(e.x)
                    downX = e.rawX
                    downY = e.rawY
                    dragging = false
                    beginDrag()
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) dragBy(dx, dy)
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        endDrag()
                    } else {
                        when (down) {
                            0 -> listener?.onPickMode(KeyboardMode.NORMAL)
                            1 -> dock(false)
                            2 -> dock(true)
                        }
                    }
                    dragging = false
                }
                MotionEvent.ACTION_CANCEL -> if (dragging) endDrag()
            }
            return true
        }
    }

    /** The grip at the bottom corner: drag it to make the floating keyboard bigger or smaller. */
    private inner class ResizeHandle(context: Context) : View(context) {
        private var downX = 0f
        private var startW = 0
        private var startLeft = 0
        private var startRight = 0

        override fun onDraw(c: Canvas) {
            val p = palette() ?: return
            arrowPaint.color = p.textMuted
            arrowPaint.strokeWidth = dp(1.6f)
            // three short diagonal lines in the outer bottom corner
            val m = dp(6f)
            for (i in 0 until 3) {
                val d = dp(5f) * (i + 1)
                if (handleOnLeft) {
                    c.drawLine(m, height - m - d, m + d, height - m, arrowPaint)
                } else {
                    c.drawLine(width - m, height - m - d, width - m - d, height - m, arrowPaint)
                }
            }
            arrowPaint.strokeWidth = dp(2f)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    startW = card.width
                    startLeft = card.left
                    startRight = card.right
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val total = this@ModeHost.width
                    val dx = e.rawX - downX
                    val delta = if (handleOnLeft) -dx else dx
                    val s = ModeGeometry.scaleAfterResize(startW, delta, total, density)
                    if (s != scale) {
                        scale = s
                        val newW = (total * s).roundToInt()
                        val newLeft = if (handleOnLeft) startRight - newW else startLeft
                        fx = ModeGeometry.fractionOf(newLeft, total, newW, fx)
                        listener?.onScaleLive(s)
                        requestLayout()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> listener?.onFloatSaved(scale, fx, fy)
            }
            return true
        }
    }

    /** The column beside the one-handed keyboard: expand to the full keyboard, and move the keyboard to the other side. */
    private inner class SideColumn(context: Context) : View(context) {
        private val btn = RectF()
        private var pressed = -1

        private fun layoutButton(i: Int): RectF {
            val d = min(dp(46f), width * 0.7f)
            val gap = dp(18f)
            val total = d * 2 + gap
            val top = (height - total) / 2 + i * (d + gap)
            btn.set((width - d) / 2, top, (width + d) / 2, top + d)
            return btn
        }

        override fun onDraw(c: Canvas) {
            val p = palette() ?: return
            p.paintBackground(this, c)
            for (i in 0..1) {
                val b = layoutButton(i)
                fill.color = if (pressed == i) p.specialPressed else p.special
                c.drawRoundRect(b, b.width() / 2, b.width() / 2, fill)
                arrowPaint.color = p.text
                val cx = b.centerX()
                val cy = b.centerY()
                val q = b.width() * 0.26f
                if (i == 0) { // expand: an arrow both ways
                    arrow(c, cx, cy, cx - q, cy, dp(4f))
                    arrow(c, cx, cy, cx + q, cy, dp(4f))
                } else { // to the other side: an arrow into a wall
                    val right = mode == KeyboardMode.ONE_HANDED_LEFT
                    val dir = if (right) 1f else -1f
                    arrow(c, cx - q * dir, cy, cx + q * dir, cy, dp(4f))
                    c.drawLine(cx + (q + dp(3f)) * dir, cy - q * 0.8f, cx + (q + dp(3f)) * dir, cy + q * 0.8f, arrowPaint)
                }
            }
        }

        private fun hit(x: Float, y: Float): Int {
            for (i in 0..1) if (layoutButton(i).contains(x, y)) return i
            return -1
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressed = hit(e.x, e.y)
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> if (pressed != hit(e.x, e.y)) {
                    pressed = -1
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    val hitNow = pressed
                    pressed = -1
                    invalidate()
                    if (hitNow == 0) listener?.onPickMode(KeyboardMode.NORMAL)
                    if (hitNow == 1) listener?.onPickMode(if (mode == KeyboardMode.ONE_HANDED_LEFT) KeyboardMode.ONE_HANDED_RIGHT else KeyboardMode.ONE_HANDED_LEFT)
                }
                MotionEvent.ACTION_CANCEL -> {
                    pressed = -1
                    invalidate()
                }
            }
            return true
        }
    }

    private companion object {
        const val BAR_DP = 30f
        const val FOOTER_DP = 16f
        const val HANDLE_W_DP = 56f
        const val HANDLE_H_DP = 24f
        const val SNAP_DP = 24f
    }
}
