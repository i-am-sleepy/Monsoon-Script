package com.monsoonscript.keyboard.view

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.animation.ValueAnimator
import android.graphics.Outline
import android.graphics.Path
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.monsoonscript.keyboard.modes.KeyboardMode
import com.monsoonscript.keyboard.modes.ModeGeometry
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The top view of the keyboard window (L14, D116, D117). It holds the keyboard ([setContent]) and lays it out for the current [KeyboardMode]:
 *  - NORMAL: the keyboard fills the width, exactly as before.
 *  - ONE-HANDED left / right: the keyboard takes 80% of the width on one side, a side column with two buttons (full keyboard, other side) fills the rest.
 *  - FLOATING: this view becomes as tall as the window may be, the keyboard sits in a rounded card anywhere inside it, with a bar on top (drag, dock left / right,
 *    close) and a resize grip at every corner. The IME service tells Android that only the card is touchable ([touchState]), so the app behind stays usable.
 *
 * How floating feels: dragging moves the card with a plain translation (no layout per touch event) and shows a preview of where it will land when it is close to an
 * edge or the middle; letting go slides it there. Resizing works like the corner of a window: the opposite corner stays put and the dragged corner follows the finger.
 * While a finger is down (and a moment after) the whole window takes touches, so the system is not asked to move the touchable region on every frame.
 */
class ModeHost(context: Context, private val palette: () -> KeyboardView.Palette?) : FrameLayout(context) {

    interface Listener {
        /** The floating keyboard is being resized: the keys change their scale at once. */
        fun onScaleLive(scale: Float)

        /** A drag, a dock or a resize ended: save these (scale, x, y fractions). */
        fun onFloatSaved(scale: Float, x: Float, y: Float)

        /** A button of the floating bar or the side column asks for another mode (or the card was held at the bottom and let go: the full keyboard). */
        fun onPickMode(mode: KeyboardMode)

        /** The height in pixels the full (unscaled) keyboard has: the preview of "back to the full keyboard". */
        fun fullHeight(): Int

        /** The window did not grow into the gesture bar strip although asked to (D121, D122): [info] says what was measured. The service tries a stronger way or gives up. */
        fun onEdgeFailed(info: String)

        /** The system bar or gesture insets changed (the service may now know whether the phone uses gestures). */
        fun onInsetsChanged()
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = dp(2f)
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tmp = RectF()

    var mode: KeyboardMode = KeyboardMode.NORMAL
        private set

    /**
     * The one-handed keyboard in landscape sits in a window of its own width at the edge of the screen (D121): it gets rounded corners (L16, D125). Everything
     * (keys and the side column) is clipped to one rounded rectangle and gets a thin edge. The IME makes the window itself see-through.
     */
    var rounded: Boolean = false
        set(v) {
            if (field == v) return
            field = v
            invalidate()
        }
    private val clusterRect = RectF()
    private val clusterPath = Path()

    /** Floating geometry: scale 1 = the full window width, x / y are fractions of the free room (0 = left / top, 1 = right / bottom). */
    var scale = ModeGeometry.FLOAT_DEFAULT_SCALE
        private set
    private var fx = ModeGeometry.FLOAT_DEFAULT_X
    private var fy = ModeGeometry.FLOAT_DEFAULT_Y

    private var sysTop = 0 // the status bar and the navigation bar, as the window insets report them
    private var sysBottom = 0
    private var topInset = 0 // how far this view really reaches under them (D120): the card keeps out of exactly that
    private var bottomInset = 0
    private var heightCap = 0 // the window turned out smaller than asked (see checkWindow): never ask for more
    private var corrections = 0

    // what a finger is doing to the floating card
    private var gestureActive = false // a finger is dragging or resizing
    private var interactUntil = 0L // a slide or the entry animation runs until then
    private var resizeCorner = -1 // CORNER_*, or -1
    private var resizeAnchorX = 0 // the corner opposite to the dragged one, in this view's pixels
    private var resizeAnchorY = 0
    private var resizeHostX = 0 // where this view is on the screen, to turn finger positions into its pixels
    private var resizeHostY = 0
    private var resizeHeightPerScale = 1f
    private var dragLeft0 = 0
    private var dragTop0 = 0
    private var slideTarget: IntArray? = null // where the card is sliding to (left, top), until it arrives
    private val ghost = RectF() // the preview of where a drop lands: a side edge, or the full keyboard
    private var ghostOn = false
    private var ghostAlpha = 0f
    private var ghostAnim: ValueAnimator? = null
    private var fullArmed = false // the card was pushed against the bottom and held: letting go makes the full keyboard
    private var pushing = false // the finger is pushing the card against the bottom: that wins over docking to a side
    private val refreshInsets = Runnable { requestLayout() }

    private val card = Card(context)
    private val column = LinearLayout(context)
    private val bar = FloatBar(context)
    private val footer: View = object : View(context) {
        override fun onDraw(c: Canvas) {
            palette()?.let { c.drawColor(it.special) }
        }
    }
    /**
     * The window was asked to reach the very bottom of the screen (gesture navigation, D121): the card may then go all the way down, over the strip where the system
     * shows its gesture hint. Checked a moment after it is switched on ([edgeCheck]); if the window did not grow, [Listener.onEdgeFailed] says so.
     */
    var edgeToEdge: Boolean = false
        set(v) {
            if (field == v) return
            field = v
            edgeTries = 0
            removeCallbacks(edgeCheck)
            if (v) postDelayed(edgeCheck, 600)
            requestLayout()
        }
    private var edgeTries = 0
    private val edgeCheck: Runnable = Runnable {
        if (!edgeToEdge || mode != KeyboardMode.FLOATING) return@Runnable
        val at = IntArray(2)
        getLocationOnScreen(at)
        val real = realScreenHeight()
        val bottom = at[1] + height
        if (height > 0 && bottom >= real - dp(3f)) return@Runnable // reaches the bottom: all is well
        edgeTries++
        if (edgeTries >= 2) {
            edgeTries = 0
            listener?.onEdgeFailed("bottom $bottom of $real, bars $sysBottom, gesture $gestureInset, window ${rootView.height}")
        } else {
            postDelayed(edgeCheck, 600)
        }
    }

    /** The bottom edge of the gesture area the system reports (0 with button navigation): another way to tell that the phone uses gestures. */
    var gestureInset = 0
        private set

    /**
     * Stronger way (D122): bottom padding or margin that some parent of this view got from the system (the strip of the gesture bar) is taken away, so this view can
     * grow into the strip. Everything is put back when it is switched off.
     */
    var neutralizeBars: Boolean = false
        set(v) {
            if (field == v) return
            field = v
            if (v) post(neutralize) else restoreBars()
        }
    private val savedBars = HashMap<View, IntArray>()
    private val neutralize: Runnable = Runnable {
        if (!neutralizeBars) return@Runnable
        var changed = false
        var v: View? = parent as? View
        while (v != null) {
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
            if (v.paddingBottom != 0 || (lp != null && lp.bottomMargin != 0)) {
                if (!savedBars.containsKey(v)) savedBars[v] = intArrayOf(v.paddingBottom, lp?.bottomMargin ?: 0)
                if (v.paddingBottom != 0) v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, 0)
                if (lp != null && lp.bottomMargin != 0) {
                    lp.bottomMargin = 0
                    v.layoutParams = lp
                }
                changed = true
            }
            v = v.parent as? View
        }
        if (changed) requestLayout()
    }

    private fun restoreBars() {
        removeCallbacks(neutralize)
        for ((v, saved) in savedBars) {
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, saved[0])
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null) {
                lp.bottomMargin = saved[1]
                v.layoutParams = lp
            }
        }
        savedBars.clear()
    }

    @Suppress("DEPRECATION")
    private fun realScreenHeight(): Int {
        val dm = android.util.DisplayMetrics()
        (context.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.getRealMetrics(dm)
        return dm.heightPixels
    }

    private val corners = Array(4) { CornerHandle(context, it) }
    private val sideBox = CutoutRoot(context, palette)
    private val side = SideColumn(context)

    /** True while the one-handed side box should draw the window-aligned picture like the keys (the IME sets it with the keys' column). */
    var windowAligned: Boolean
        get() = sideBox.windowAligned
        set(v) {
            sideBox.windowAligned = v
        }

    init {
        // NOT clipChildren = false: the side box paints a window-sized picture, which must stay inside the box (D117, the blank one-handed keyboard)
        column.orientation = LinearLayout.VERTICAL
        column.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(BAR_DP).toInt()))
        column.addView(footer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(FOOTER_DP).toInt()))
        card.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val gravities = intArrayOf(Gravity.TOP or Gravity.LEFT, Gravity.TOP or Gravity.RIGHT, Gravity.BOTTOM or Gravity.LEFT, Gravity.BOTTOM or Gravity.RIGHT)
        for (i in corners.indices) {
            val hh = if (i < 2) BAR_DP else FOOTER_DP + 8f
            card.addView(corners[i], FrameLayout.LayoutParams(dp(CORNER_W_DP).toInt(), dp(hh).toInt(), gravities[i]))
            corners[i].visibility = GONE
        }
        sideBox.addView(side, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(card, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(sideBox, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        bar.visibility = GONE
        footer.visibility = GONE
        sideBox.visibility = GONE
    }

    /** The theme changed: every part of the host repaints with the new colors. */
    fun refresh() {
        bar.invalidate()
        footer.invalidate()
        for (c in corners) c.invalidate()
        side.invalidate()
        card.invalidate()
        sideBox.invalidate()
    }

    /** The keyboard (keys, panels, autofill bar) goes between the floating bar and the footer. */
    fun setContent(v: View) {
        column.addView(v, 1, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun setFloat(scale: Float, x: Float, y: Float) {
        this.scale = scale
        fx = ModeGeometry.clampFraction(x)
        fy = ModeGeometry.clampFraction(y)
        requestLayout()
    }

    /** Switch to [m]; [animate] lets the floating card fade and grow in instead of appearing at once. */
    fun setMode(m: KeyboardMode, animate: Boolean = false) {
        if (m == mode) return
        abortGestures()
        settle()
        card.animate().cancel()
        card.alpha = 1f
        card.scaleX = 1f
        card.scaleY = 1f
        card.translationX = 0f
        card.translationY = 0f
        gestureActive = false
        resizeCorner = -1
        clearHold()
        mode = m
        val floating = m == KeyboardMode.FLOATING
        bar.visibility = if (floating) VISIBLE else GONE
        footer.visibility = if (floating) VISIBLE else GONE
        for (c in corners) c.visibility = if (floating) VISIBLE else GONE
        sideBox.visibility = if (m.isOneHanded) VISIBLE else GONE
        card.floating = floating
        corrections = 0
        fitTries = 0
        if (floating && animate) {
            card.alpha = 0f
            card.scaleX = 0.94f
            card.scaleY = 0.94f
            holdTouches(ENTRY_MS)
            card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(ENTRY_MS).setInterpolator(DecelerateInterpolator()).start()
        }
        requestLayout()
        invalidate()
    }

    /** The window insets decide how close to the screen's top and bottom the floating card may come (status bar, gesture bar). */
    @Suppress("DEPRECATION")
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val t: Int
        val b: Int
        val g: Int
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val i = insets.getInsets(WindowInsets.Type.systemBars())
            t = i.top
            b = i.bottom
            g = insets.getInsets(WindowInsets.Type.systemGestures()).bottom
        } else {
            t = insets.systemWindowInsetTop
            b = insets.systemWindowInsetBottom
            g = if (android.os.Build.VERSION.SDK_INT >= 29) insets.systemGestureInsets.bottom else 0
        }
        if (t != sysTop || b != sysBottom || g != gestureInset) {
            sysTop = t
            sysBottom = b
            gestureInset = g
            if (mode == KeyboardMode.FLOATING) requestLayout()
            listener?.onInsetsChanged()
        }
        if (neutralizeBars) post(neutralize) // the system may have put the strip's padding back
        return super.onApplyWindowInsets(insets)
    }

    override fun onDetachedFromWindow() {
        restoreBars()
        abortGestures()
        settle()
        removeCallbacks(refreshInsets)
        super.onDetachedFromWindow()
    }

    /** The keyboard was hidden while a finger was still on the card: finish what it was doing, so the window never stays "fully touchable". */
    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) abortGestures()
    }

    private fun abortGestures() {
        if (resizeCorner >= 0) {
            endResize()
        } else if (gestureActive) {
            gestureActive = false
            clearHold()
            commit(card.left + card.translationX.roundToInt(), card.top + card.translationY.roundToInt())
        }
    }

    // ------------------------------------------------------------------ layout

    private fun displayHeight(): Int = resources.displayMetrics.heightPixels

    /**
     * How far this view really overlaps the status bar and the navigation bar (D120). The keyboard window usually sits ABOVE the navigation bar already, so keeping out of
     * the whole bar height again left a gap above it (worst with 3-button navigation): the card stopped short of the bottom. Only the real overlap is kept free.
     */
    @Suppress("DEPRECATION")
    private fun updateMargins(h: Int) {
        val at = IntArray(2)
        getLocationOnScreen(at)
        val top = max(0, sysTop - at[1])
        // gesture navigation with the window reaching the bottom (D121): the card may go all the way down, there is no button bar to keep out of
        val bottom = if (edgeToEdge) 0 else max(0, at[1] + h - (realScreenHeight() - sysBottom))
        if (top != topInset || bottom != bottomInset) {
            topInset = top
            bottomInset = bottom
            post { requestLayout() }
        }
    }

    /** The width a full keyboard has: the window width in portrait, the portrait width in landscape (D119). */
    private fun refWidth(total: Int): Int = ModeGeometry.referenceWidth(total, resources.configuration.smallestScreenWidthDp, density)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val total = MeasureSpec.getSize(widthMeasureSpec)
        val hs = MeasureSpec.getSize(heightMeasureSpec)
        val childH = if (hs > 0) MeasureSpec.makeMeasureSpec(hs, MeasureSpec.AT_MOST) else MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        when {
            mode == KeyboardMode.FLOATING -> {
                // the IME window is made as tall as the screen allows in this mode (MonsoonIme.applyMode), so the room the parent offers is the real room
                var avail = if (hs > 0) min(hs, displayHeight()) else displayHeight()
                if (heightCap in 1 until avail) avail = heightCap
                val ref = refWidth(total)
                val cardW = (ref * ModeGeometry.clampScale(scale, ref, density)).roundToInt()
                card.measure(MeasureSpec.makeMeasureSpec(cardW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(max(1, avail - topInset - bottomInset), MeasureSpec.AT_MOST))
                setMeasuredDimension(total, avail)
            }
            mode == KeyboardMode.SPLIT -> { // like floating: a window as tall as the screen allows, the keyboard rests at its bottom (D126)
                val avail = if (hs > 0) min(hs, displayHeight()) else displayHeight()
                card.measure(MeasureSpec.makeMeasureSpec(total, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(max(1, avail - bottomInset), MeasureSpec.AT_MOST))
                setMeasuredDimension(total, avail)
            }
            mode.isOneHanded -> {
                val ref = refWidth(total) // in landscape the keyboard is as wide as in portrait; the rest of the window stays empty (D119)
                val kbW = ModeGeometry.oneHandedWidth(ref)
                card.measure(MeasureSpec.makeMeasureSpec(kbW, MeasureSpec.EXACTLY), childH)
                val h = card.measuredHeight
                sideBox.measure(MeasureSpec.makeMeasureSpec(ref - kbW, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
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
                updateMargins(h)
                if (neutralizeBars) post(neutralize)
                val cw = card.measuredWidth
                val ch = card.measuredHeight
                val room = max(0, h - topInset - bottomInset)
                var left: Int
                var top: Int
                if (resizeCorner >= 0) { // a corner is being dragged: the opposite corner stays where it was
                    left = if (resizeCorner == CORNER_TL || resizeCorner == CORNER_BL) resizeAnchorX - cw else resizeAnchorX
                    top = if (resizeCorner == CORNER_TL || resizeCorner == CORNER_TR) resizeAnchorY - ch else resizeAnchorY
                    left = left.coerceIn(0, max(0, total - cw))
                    top = top.coerceIn(topInset, topInset + max(0, room - ch))
                } else {
                    left = ModeGeometry.place(fx, total, cw)
                    top = topInset + ModeGeometry.place(fy, room, ch)
                }
                card.layout(left, top, left + cw, top + ch)
                if (!gestureActive) {
                    removeCallbacks(checkWindow)
                    postDelayed(checkWindow, 400)
                    removeCallbacks(fitCard)
                    post(fitCard)
                }
            }
            mode == KeyboardMode.SPLIT -> {
                updateMargins(h)
                val ch = card.measuredHeight
                val bottom = h - bottomInset
                card.layout(0, bottom - ch, card.measuredWidth, bottom)
            }
            mode.isOneHanded -> {
                val kbW = card.measuredWidth
                val sideW = sideBox.measuredWidth
                if (mode == KeyboardMode.ONE_HANDED_LEFT) {
                    card.layout(0, 0, kbW, card.measuredHeight)
                    sideBox.layout(kbW, 0, kbW + sideW, h)
                } else { // hugging the right edge: [empty][side column][keyboard]
                    card.layout(total - kbW, 0, total, card.measuredHeight)
                    sideBox.layout(total - kbW - sideW, 0, total - kbW, h)
                }
            }
            else -> card.layout(0, 0, card.measuredWidth, card.measuredHeight)
        }
    }

    /** The side box paints a window-sized picture: whatever the view system does, it must not leave the box. */
    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        if (child !== sideBox) return super.drawChild(canvas, child, drawingTime)
        canvas.save()
        canvas.clipRect(child.left, child.top, child.right, child.bottom)
        val r = super.drawChild(canvas, child, drawingTime)
        canvas.restore()
        return r
    }

    /** The preview of where a dropped card lands (a side edge) or of the full keyboard (held at the bottom), under the card. */
    override fun dispatchDraw(canvas: Canvas) {
        if (ghostOn && mode == KeyboardMode.FLOATING) {
            val p = palette()
            val accent = p?.accent ?: 0xFF4488FF.toInt()
            val radius = dp(CARD_RADIUS_DP)
            fill.color = (accent and 0x00FFFFFF) or ((0x30 * ghostAlpha).toInt() shl 24)
            canvas.drawRoundRect(ghost, radius, radius, fill)
            line.color = (accent and 0x00FFFFFF) or ((0xE0 * ghostAlpha).toInt() shl 24)
            line.strokeWidth = dp(2f)
            tmp.set(ghost.left + dp(1f), ghost.top + dp(1f), ghost.right - dp(1f), ghost.bottom - dp(1f))
            canvas.drawRoundRect(tmp, radius, radius, line)
        }
        if (rounded && mode.isOneHanded && card.width > 0 && sideBox.width > 0) {
            val radius = dp(CARD_RADIUS_DP)
            clusterRect.set(min(card.left, sideBox.left).toFloat(), 0f, max(card.right, sideBox.right).toFloat(), height.toFloat())
            clusterPath.reset()
            clusterPath.addRoundRect(clusterRect, radius, radius, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clusterPath)
            super.dispatchDraw(canvas)
            canvas.restore()
            val p = palette()
            line.color = ((p?.textMuted ?: 0x888888) and 0x00FFFFFF) or 0x66000000
            line.strokeWidth = dp(1f)
            tmp.set(clusterRect.left + dp(0.5f), clusterRect.top + dp(0.5f), clusterRect.right - dp(0.5f), clusterRect.bottom - dp(0.5f))
            canvas.drawRoundRect(tmp, radius, radius, line)
        } else {
            super.dispatchDraw(canvas)
        }
    }

    /**
     * Safety net: the window may be smaller than the room this view asked for (the system clamps it). Then the lower part of the card would be cut off, so the next
     * layout asks for what the window really has. At most three corrections, so it can never loop.
     */
    private val checkWindow = Runnable {
        if (mode != KeyboardMode.FLOATING || corrections >= 3 || gestureActive) return@Runnable
        val real = rootView.height
        if (real in 1 until measuredHeight - 2) {
            heightCap = real
            corrections++
            requestLayout()
        }
    }

    /**
     * A floating keyboard that is taller than the room it has (landscape, a number row): make it smaller until it fits, a few steps at most. Not saved as the
     * owner's size (only a drag or a resize saves).
     */
    private val fitCard = Runnable {
        if (mode != KeyboardMode.FLOATING || gestureActive || fitTries >= 6) return@Runnable
        val room = roomH()
        val ch = card.measuredHeight
        val fixed = dp(BAR_DP + FOOTER_DP)
        if (room <= fixed || ch <= room + 2 || ch <= fixed) return@Runnable
        val s = ModeGeometry.clampScale(scale * (room - fixed) / (ch - fixed), refWidth(width), density)
        if (s < scale - 0.005f) {
            fitTries++
            scale = s
            listener?.onScaleLive(s)
            requestLayout()
        }
    }
    private var fitTries = 0

    // ------------------------------------------------------------------ touchable region

    /** What the IME service tells Android about touches for this window: [TOUCH_DEFAULT] = as usual, [TOUCH_REGION] = only [out], [TOUCH_FRAME] = the whole window. */
    fun touchState(out: Rect): Int {
        if (mode != KeyboardMode.FLOATING || card.width <= 0 || card.height <= 0) return TOUCH_DEFAULT
        if (gestureActive || SystemClock.uptimeMillis() < interactUntil) return TOUCH_FRAME // no moving of the region on every frame while a finger moves the card
        val at = IntArray(2)
        card.getLocationInWindow(at)
        out.set(at[0], at[1], at[0] + card.width, at[1] + card.height)
        return TOUCH_REGION
    }

    /** The keyboard card in window coordinates (split keyboard with a panel open: the panel is a normal full-width keyboard). */
    fun cardRectInWindow(out: Rect): Boolean {
        if (card.width <= 0 || card.height <= 0) return false
        val at = IntArray(2)
        card.getLocationInWindow(at)
        out.set(at[0], at[1], at[0] + card.width, at[1] + card.height)
        return true
    }

    /** The whole window takes touches for [ms] (an animation runs); afterwards the region is worked out again. */
    private fun holdTouches(ms: Long) {
        interactUntil = max(interactUntil, SystemClock.uptimeMillis() + ms + 40)
        removeCallbacks(refreshInsets)
        postDelayed(refreshInsets, ms + 90)
        requestLayout()
    }

    private fun isLandscape() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    fun landscape(): Boolean = isLandscape()

    // ------------------------------------------------------------------ floating: moving

    private fun roomH(): Int = max(0, height - topInset - bottomInset)

    private fun beginDrag() {
        settle()
        gestureActive = true
        pushing = false
        dragLeft0 = card.left
        dragTop0 = card.top
        requestLayout() // the system hears that the whole window takes touches now
    }

    /** Show (or move) the preview rectangle; it fades in when it first appears. */
    private fun showGhost(l: Float, t: Float, r: Float, b: Float) {
        ghost.set(l, t, r, b)
        if (!ghostOn) {
            ghostOn = true
            ghostAnim?.cancel()
            ghostAlpha = 0f
            ghostAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 140L
                addUpdateListener {
                    ghostAlpha = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
        invalidate()
    }

    private fun hideGhost() {
        if (!ghostOn) return
        ghostAnim?.cancel()
        ghostAnim = null
        ghostOn = false
        ghostAlpha = 0f
        invalidate()
    }

    /** Forget everything a drag was waiting for: the bottom hold, the preview, the faded card. */
    private fun clearHold() {
        if (fullArmed) {
            fullArmed = false
            card.animate().cancel()
            card.alpha = 1f
        }
        hideGhost()
    }

    /** The card was pushed against the bottom and held still: show the full keyboard it will turn into. */
    private fun armFull() {
        if (!gestureActive || fullArmed || mode != KeyboardMode.FLOATING) return
        fullArmed = true
        hideGhost()
        val fh = (listener?.fullHeight() ?: 0).let { if (it > 0) it else card.height }
        val r = dp(CARD_RADIUS_DP)
        val strip = if (edgeToEdge) sysBottom else 0 // the real keyboard rests above the gesture strip and its background fills the strip
        showGhost(-r, (height - strip - fh).toFloat(), width + r, height + r) // only its top corners are on the screen
        card.animate().cancel()
        card.animate().alpha(0.5f).setDuration(140L).start()
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    private fun disarmFull() {
        if (!fullArmed) return
        fullArmed = false
        hideGhost()
        card.animate().cancel()
        card.animate().alpha(1f).setDuration(140L).start()
    }

    /**
     * Move the card by ([dx], [dy]) pixels from where the drag began: a translation only, so nothing is laid out again, and the card goes exactly where the finger
     * takes it (D118: no grid). Only two things are special: close to the left or right edge a preview shows the dock; pushed against the bottom and held, a preview
     * of the full keyboard shows.
     */
    private fun dragBy(dx: Float, dy: Float) {
        val total = width
        val cw = card.width
        val ch = card.height
        val wantTop = dragTop0 + dy
        val maxTop = (topInset + max(0, roomH() - ch)).toFloat()
        val left = (dragLeft0 + dx).coerceIn(0f, max(0, total - cw).toFloat())
        val top = wantTop.coerceIn(topInset.toFloat(), maxTop)
        card.translationX = left - card.left
        card.translationY = top - card.top
        // D123: no waiting. Pushing past the bottom edge shows the full keyboard at once; it stays until the finger has come back up a little (so it does not flicker)
        pushing = ModeGeometry.pushedPastBottom(wantTop, maxTop, dp(if (fullArmed) PUSH_RELEASE_DP else PUSH_DP))
        if (pushing) {
            if (!fullArmed) armFull()
        } else if (fullArmed) {
            disarmFull()
        }
        if (!fullArmed) {
            val side = if (pushing) null else ModeGeometry.snapSide(left.roundToInt(), cw, total, dp(SNAP_DP).toInt()) // pushing at the bottom: no dock preview
            if (side != null) showGhost(side.toFloat(), top, (side + cw).toFloat(), top + ch) else hideGhost()
        }
    }

    private fun endDrag() {
        if (!gestureActive) return
        gestureActive = false
        if (fullArmed) { // pushed at the bottom, let go: back to the full keyboard
            fullArmed = false
            hideGhost()
            listener?.onPickMode(KeyboardMode.NORMAL)
            return
        }
        val cw = card.width
        val left = card.left + card.translationX.roundToInt()
        val top = card.top + card.translationY.roundToInt()
        val side = if (pushing) null else ModeGeometry.snapSide(left, cw, width, dp(SNAP_DP).toInt()) // let go while pushing at the bottom: stays where it is, no dock
        pushing = false
        hideGhost()
        if (side == null) commit(left, top) else slideTo(side, top) // free everywhere except the sides
    }

    /** Slide the card to ([left], [top]) in this view's pixels, then keep that as its place. */
    private fun slideTo(left: Int, top: Int) {
        settle()
        val dx = left - card.left
        val dy = top - card.top
        if (dx == 0 && dy == 0 && card.translationX == 0f && card.translationY == 0f) {
            commit(left, top)
            return
        }
        slideTarget = intArrayOf(left, top)
        holdTouches(SLIDE_MS)
        card.animate().translationX(dx.toFloat()).translationY(dy.toFloat()).setDuration(SLIDE_MS).setInterpolator(DecelerateInterpolator())
            .withEndAction { settle() }.start()
    }

    /** Finish a slide at once (a new touch, a mode change): the card jumps to where it was going. */
    private fun settle() {
        val t = slideTarget ?: return
        slideTarget = null
        card.animate().cancel()
        commit(t[0], t[1])
    }

    private fun commit(left: Int, top: Int) {
        card.translationX = 0f
        card.translationY = 0f
        val cw = card.width
        val ch = card.height
        fx = ModeGeometry.fractionOf(left, width, cw, fx)
        fy = ModeGeometry.fractionOf(top - topInset, roomH(), ch, fy)
        requestLayout()
        listener?.onFloatSaved(scale, fx, fy)
    }

    private fun dock(right: Boolean) {
        val cw = card.width
        slideTo(if (right) max(0, width - cw) else 0, card.top)
    }

    // ------------------------------------------------------------------ floating: resizing

    private fun beginResize(corner: Int, rawX: Float, rawY: Float) {
        settle()
        gestureActive = true
        resizeCorner = corner
        val at = IntArray(2)
        getLocationOnScreen(at)
        resizeHostX = at[0]
        resizeHostY = at[1]
        resizeAnchorX = if (corner == CORNER_TL || corner == CORNER_BL) card.right else card.left
        resizeAnchorY = if (corner == CORNER_TL || corner == CORNER_TR) card.bottom else card.top
        resizeHeightPerScale = card.height / max(0.01f, scale)
        requestLayout()
    }

    /** The finger is at ([rawX], [rawY]): the keyboard grows or shrinks so that the dragged corner follows it. */
    private fun resizeTo(rawX: Float, rawY: Float) {
        val corner = resizeCorner
        if (corner < 0) return
        val x = rawX - resizeHostX
        val y = rawY - resizeHostY
        val dx = if (corner == CORNER_TL || corner == CORNER_BL) resizeAnchorX - x else x - resizeAnchorX
        val dy = if (corner == CORNER_TL || corner == CORNER_TR) resizeAnchorY - y else y - resizeAnchorY
        val s = ModeGeometry.cornerScale(dx, dy, resizeHeightPerScale, refWidth(width), density)
        if (s != scale) {
            scale = s
            listener?.onScaleLive(s)
            requestLayout()
        }
    }

    private fun endResize() {
        if (resizeCorner < 0) return
        val left = card.left
        val top = card.top
        resizeCorner = -1
        gestureActive = false
        commit(left, top)
    }

    // ------------------------------------------------------------------ parts

    /** The rounded frame of the floating keyboard. In the other modes it is an invisible container. */
    private inner class Card(context: Context) : FrameLayout(context) {
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f)
        }
        private val round = dp(CARD_RADIUS_DP)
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
                    elevation = dp(12f)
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
        c.drawLine(x1, y1, x2, y2, line)
        val dx = x2 - x1
        val dy = y2 - y1
        val len = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
        if (len < 1f) return
        val ux = dx / len
        val uy = dy / len
        // two short lines back from the tip, 35 degrees either side (cos 35 = .82, sin 35 = .57)
        c.drawLine(x2, y2, x2 - head * (ux * .82f - uy * .57f), y2 - head * (uy * .82f + ux * .57f), line)
        c.drawLine(x2, y2, x2 - head * (ux * .82f + uy * .57f), y2 - head * (uy * .82f - ux * .57f), line)
    }

    /**
     * The bar on top of the floating keyboard: close (back to the full keyboard) and dock-left next to the left corner, dock-right next to the right corner, a grip in
     * the middle. Touching anywhere else on it and moving drags the whole keyboard.
     */
    private inner class FloatBar(context: Context) : View(context) {
        private val margin = dp(CORNER_W_DP) // the corner grips sit over the ends of the bar
        private val btnW = dp(34f)
        private var down = -1 // button under the first touch: 0 close, 1 dock left, 2 dock right, -1 none / the grip
        private var downX = 0f
        private var downY = 0f
        private var dragging = false

        private fun buttonAt(x: Float): Int = when {
            x >= margin && x < margin + btnW -> 0
            x >= margin + btnW && x < margin + btnW * 2 -> 1
            x >= width - margin - btnW && x < width - margin -> 2
            else -> -1
        }

        override fun onDraw(c: Canvas) {
            val p = palette() ?: return
            c.drawColor(p.special)
            val cy = height / 2f
            // the grip to drag by
            fill.color = p.textMuted
            tmp.set(width / 2f - dp(22f), cy - dp(2.5f), width / 2f + dp(22f), cy + dp(2.5f))
            c.drawRoundRect(tmp, dp(2.5f), dp(2.5f), fill)
            line.color = p.text
            line.strokeWidth = dp(2f)
            val q = dp(5f)
            // close: a cross
            val x0 = margin + btnW / 2
            c.drawLine(x0 - q, cy - q, x0 + q, cy + q, line)
            c.drawLine(x0 - q, cy + q, x0 + q, cy - q, line)
            // dock left: an arrow into a wall at the left
            val x1 = margin + btnW * 1.5f
            c.drawLine(x1 - q - dp(2f), cy - q, x1 - q - dp(2f), cy + q, line)
            arrow(c, x1 + q, cy, x1 - q + dp(1f), cy, dp(4f))
            // dock right: the mirror image
            val x2 = width - margin - btnW / 2
            c.drawLine(x2 + q + dp(2f), cy - q, x2 + q + dp(2f), cy + q, line)
            arrow(c, x2 - q, cy, x2 + q - dp(1f), cy, dp(4f))
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    settle()
                    down = buttonAt(e.x)
                    downX = e.rawX
                    downY = e.rawY
                    dragging = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) {
                        dragging = true
                        beginDrag()
                    }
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
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) endDrag()
                    dragging = false
                }
            }
            return true
        }
    }

    /** One grip in a corner of the floating keyboard: an arc that follows the card's rounded corner; drag it like the corner of a window. */
    private inner class CornerHandle(context: Context, private val corner: Int) : View(context) {
        private var pressed = false
        private val arc = Path()
        private val arcRect = RectF()

        override fun onDraw(c: Canvas) {
            val p = palette() ?: return
            line.color = if (pressed) p.accent else (p.textMuted and 0x00FFFFFF) or 0xCC000000.toInt()
            line.strokeWidth = dp(2.6f)
            val round = dp(CARD_RADIUS_DP)
            val r = round - dp(5f) // a little inside the card's edge, concentric with its corner
            val tail = dp(5f)
            val left = corner == CORNER_TL || corner == CORNER_BL
            val top = corner == CORNER_TL || corner == CORNER_TR
            val cx = if (left) round else width - round
            val cy = if (top) round else height - round
            arcRect.set(cx - r, cy - r, cx + r, cy + r)
            arc.reset()
            when (corner) {
                CORNER_TL -> {
                    arc.moveTo(cx - r, cy + tail); arc.lineTo(cx - r, cy); arc.arcTo(arcRect, 180f, 90f); arc.lineTo(cx + tail, cy - r)
                }
                CORNER_TR -> {
                    arc.moveTo(cx - tail, cy - r); arc.lineTo(cx, cy - r); arc.arcTo(arcRect, 270f, 90f); arc.lineTo(cx + r, cy + tail)
                }
                CORNER_BL -> {
                    arc.moveTo(cx + tail, cy + r); arc.lineTo(cx, cy + r); arc.arcTo(arcRect, 90f, 90f); arc.lineTo(cx - r, cy - tail)
                }
                else -> {
                    arc.moveTo(cx + r, cy - tail); arc.lineTo(cx + r, cy); arc.arcTo(arcRect, 0f, 90f); arc.lineTo(cx - tail, cy + r)
                }
            }
            c.drawPath(arc, line)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressed = true
                    invalidate()
                    parent?.requestDisallowInterceptTouchEvent(true)
                    beginResize(corner, e.rawX, e.rawY)
                }
                MotionEvent.ACTION_MOVE -> resizeTo(e.rawX, e.rawY)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pressed = false
                    invalidate()
                    endResize()
                }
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
                line.color = p.text
                line.strokeWidth = dp(2f)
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
                    c.drawLine(cx + (q + dp(3f)) * dir, cy - q * 0.8f, cx + (q + dp(3f)) * dir, cy + q * 0.8f, line)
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

    companion object {
        const val TOUCH_DEFAULT = 0
        const val TOUCH_REGION = 1
        const val TOUCH_FRAME = 2

        private const val CORNER_TL = 0
        private const val CORNER_TR = 1
        private const val CORNER_BL = 2
        private const val CORNER_BR = 3
        private const val BAR_DP = 32f
        private const val FOOTER_DP = 16f
        private const val CORNER_W_DP = 36f
        private const val CARD_RADIUS_DP = 16f
        private const val SNAP_DP = 24f
        private const val PUSH_DP = 10f // how far past the bottom edge the finger must push for the full keyboard to show (D120, no waiting since D123)
        private const val PUSH_RELEASE_DP = 4f // it goes away again when the finger has come back up to this
        private const val SLIDE_MS = 180L
        private const val ENTRY_MS = 170L
    }
}
