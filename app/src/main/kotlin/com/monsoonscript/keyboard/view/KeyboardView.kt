package com.monsoonscript.keyboard.view

import com.monsoonscript.keyboard.R
import com.monsoonscript.keyboard.Variant
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.RectF
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import com.monsoonscript.keyboard.lang.Language
import com.monsoonscript.keyboard.layout.Codes
import com.monsoonscript.keyboard.layout.Key
import com.monsoonscript.keyboard.layout.Kind
import com.monsoonscript.keyboard.layout.Layouts
import com.monsoonscript.keyboard.layout.SplitRows
import com.monsoonscript.keyboard.theme.ColorMath
import com.monsoonscript.keyboard.theme.Themes
import com.monsoonscript.keyboard.theme.toPalette

/**
 * The whole keyboard drawn on one Canvas: shortcut strip on top, four key rows below.
 * Hot paths (touch, draw) allocate nothing: paints, paths and rects are built once.
 */
class KeyboardView(context: Context) : View(context) {

    interface Listener {
        fun onText(text: String)
        fun onBackspace()
        fun onEnter()
        fun onTab()
        fun onGlobe()
        fun onGlobeLong()

        /** Language key tap, or a swipe across the space bar: switch English <-> the last Bangla layout. */
        fun onLanguageToggle()

        /** The cursor drag on the space bar (L9, D72): move the cursor [steps] characters, negative = left. */
        fun onCursorMove(steps: Int) {}

        /** A layout was picked in the popup that a long press on the language key opens (L4, D19). */
        fun onLanguagePicked(language: Language) {}

        /** A suggestion in the strip was tapped (D23): commit that word, plus a space. */
        fun onSuggestion(word: String) {}

        /** The emoji key in the strip was tapped (E2): the IME swaps the keys for the emoji panel. */
        fun onEmojiKey() {}

        /** The clipboard key in the strip was tapped (E3): the IME swaps the keys for the clipboard panel. */
        fun onClipboardKey() {}

        /** The key (password) icon in the strip was tapped (E1.14): the IME swaps the keys for the password picker. */
        fun onVaultKey() {}

        /** The translate icon in the strip was tapped (L18, D128): the IME opens the translate panel. */
        fun onTranslateKey() {}

        /** The 4-square Modes icon in the strip was tapped (L14, D116): the IME swaps the keys for the list of keyboard modes. */
        fun onModesKey() {}

        /** The cog in the strip was tapped (L14): the IME opens the app's home screen. */
        fun onSettingsKey() {}

        /** The mic key in the strip was tapped (G5, D66). */
        fun onMicTap() {}

        /** A long press on the mic key (G5): recording runs until [onMicHoldEnd]. */
        fun onMicHoldStart() {}

        /** The finger left the mic key after a long press; [cancel] = it slid away from the key or the touch was cancelled, so nothing is typed. */
        fun onMicHoldEnd(cancel: Boolean) {}
    }

    var listener: Listener? = null

    /** Keyboard background color; the IME paints its window and the navigation bar area with it. */
    val backgroundColor: Int get() = pal.bg
    val isLightTheme: Boolean get() = ColorMath.isLight(pal.bg)

    /** The colors in use; the emoji panel (E2) draws with the same ones so the two always match. */
    val palette: Palette get() = pal

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    // ---- appearance (G1.5): set by the IME from the settings (and by the preview on the Appearance page); declared before init, which reads themeMode
    private var themeMode = THEME_SYSTEM
    private var numberRow = false
    private var banglaDigits = false // T11 / D61: in the Bangla layouts the digit keys type ০..৯ and keep 0..9 as the long-press hint
    private var emojiKey = true
    private var heightPortrait = 100
    private var heightLandscape = 100
    private var keyGapDp = 3

    // ---- geometry (px)
    private var stripH = dp(44f)
    private var rowH = dp(52f)
    private val padX = dp(4f)
    private val padTop = dp(4f)
    private val padBottom = dp(8f)
    private var gapX = dp(3f)
    private var gapY = dp(4f)
    private val radius = dp(8f)
    private var rowsTop = 0f
    private var rowsBottom = 0f

    // ---- layout results, per page
    private var keys: Array<Array<Key>> = emptyArray()
    private var rects: Array<Array<RectF>> = emptyArray()

    // ---- state
    private var stripShown = true // false while the emoji search bar sits above the keys (E2): no strip, no icons, no suggestions
    private var page = Layouts.PAGE_LETTERS
    private var shiftState = SHIFT_OFF
    private var lastShiftTap = 0L

    // ---- language (the IME owns the state and pushes it in; the letters page and the labels follow it)
    private var language = Language.ENGLISH
    private var langLabel = "EN"
    private var spaceLabel = "English"
    private var languageKeyEnabled = true
    private var spaceSwipeEnabled = true

    // ---- language popup (L4, D19): a long press on the strip's language key lists the layouts, drawn over the keys below the strip
    private val popupLanguages = Language.values()
    private var popupOpen = false
    private var popupHeld = false // the finger that opened it is still down; lifting it off the key leaves the list open
    private var popupSel = -1
    private var popupDownOutside = false
    private val popupRect = RectF()
    private var popupRowH = 0f

    // ---- pointers (multi-touch)
    private val ptrId = IntArray(MAX_PTR) { -1 }
    private val ptrKey = IntArray(MAX_PTR) { -1 }
    private val ptrLong = BooleanArray(MAX_PTR)
    private var micSlot = -1 // the pointer that holds the mic key after a long press (G5): recording lasts as long as it stays down
    private var micOutside = false // that finger slid away from the key: releasing now cancels
    private var micState = 0 // 0 idle, 1 the microphone is open (accent circle), 2 the text is being worked out (grey circle)
    private val micRect = RectF()
    private val ptrHint = BooleanArray(MAX_PTR) // a long press armed the key's hint: its bubble shows the hint, which is typed on release (G1.6)
    private val downX = FloatArray(MAX_PTR)
    private val swipeArmed = BooleanArray(MAX_PTR)

    // ---- cursor drag on the space bar (L9, D72): hold the space bar for [dragDelayMs], then a slide moves the cursor
    private var dragEnabled = true
    private var dragDelayMs = 350L
    private var dragStepDp = SpaceDrag.stepDp(SpaceDrag.SPEED_DEFAULT)
    private val dragPending = BooleanArray(MAX_PTR) // the finger is on the space bar and the hold delay is running
    private val ptrDrag = BooleanArray(MAX_PTR) // the hold delay is over: sliding moves the cursor
    private val lastX = FloatArray(MAX_PTR)
    private val drag = Array(MAX_PTR) { SpaceDrag() }
    private var lastTickAt = 0L
    private val repeatCount = IntArray(MAX_PTR)
    private val uiHandler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Array(MAX_PTR) { slot -> Runnable { onLongPress(slot) } }
    private val repeatRunnable = Array(MAX_PTR) { slot -> Runnable { onRepeat(slot) } }
    private val dragRunnable = Array(MAX_PTR) { slot -> Runnable { onDragStart(slot) } }

    // ---- space bar highlight (E4, owner request 2026-11-23): the space bar wears the Enter key's color (not pressed) for a moment when the language switches,
    // and for as long as the cursor drag mode is on
    private var spaceFlashUntil = 0L
    private val spaceFlashEnd = Runnable { invalidate() }

    // Suggestion strip (D23): while a Bangla word is being typed, the first SUG_SLOTS candidates replace the strip icons.
    private val sug = arrayOfNulls<String>(SUG_SLOTS)
    private var sugCount = 0
    /** The slot whose word is drawn in quotation marks (the typed word beside an automatic fix, L8, D69), or -1; [sugQuotedText] is what is drawn. */
    private var sugQuoted = -1
    private var sugQuotedText: String? = null
    private val ptrInSug = BooleanArray(MAX_PTR) // this finger went down in the suggestion strip
    private val ptrSug = IntArray(MAX_PTR) { -1 } // slot under that finger, -1 for none
    // Gboard-style arrow at the left of the strip whenever suggestions exist: tap = swap suggestions <-> the icon row.
    private val arrowW = dp(32f)
    private var iconsPinned = false
    private val ptrArrow = BooleanArray(MAX_PTR) // this finger went down on the arrow
    private var stripLeftCount = 0 // the first entries of each page's key list are the left-hand strip icons
    private var stripShift = 0f // how far those icons are moved right to make room for the arrow
    private var stripLeadCount = 0 // the language key (when on) is the first left icon: it stays at the far left edge and never moves
    private var stripLeadW = 0f
    private var stripMicW = 0f // the mic key at the far right edge
    private val wave: Waveform? = if (Variant.LIVE_WAVEFORM) Waveform() else null // the lite app shows plain words instead (E5)
    private var flashText: String? = null // a short message over the strip (voice errors)
    private val clearFlash = Runnable {
        flashText = null
        invalidate()
    }
    private val showSug: Boolean get() = sugCount > 0 && !iconsPinned

    // ---- paint
    private val tmp = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** The backdrop on the three rounded shapes only (the strip and the two halves); the gap stays see-through, each shape gets a thin edge. */
    private fun drawSplitBackground(canvas: Canvas) {
        splitBorder.strokeWidth = dp(1f)
        splitBorder.color = (pal.textMuted and 0x00FFFFFF) or 0x55000000
        for (i in splitPaths.indices) {
            canvas.save()
            canvas.clipPath(splitPaths[i])
            pal.paintBackground(this, canvas)
            canvas.restore()
            canvas.drawPath(splitPaths[i], splitBorder)
        }
    }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val stripTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val popupPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT }
    private val popupBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val sugPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val sugBoldPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 0.09f // unit-square coordinates; the canvas is scaled to the icon size
    }
    private var letterBase = 0f
    private var labelBase = 0f
    private var bubbleBase = 0f
    private var stripBase = 0f
    private var sugBase = 0f
    private var hintTop = 0f
    private var popupBase = 0f
    private var pal = DARK

    // ---- themes (L10, D75): the palette for day and the one for night; "follow the phone" (themeMode) picks between them
    private var dayPal = LIGHT
    private var nightPal = DARK

    /** The owner's themes: [day] and [night] (the defaults are the original Light and Dark). Redraws at once when they changed. */
    fun setThemes(day: Palette, night: Palette) {
        if (day == dayPal && night == nightPal) return
        dayPal = day
        nightPal = night
        refreshTheme()
        invalidate()
    }

    private val iconShift = Path().apply {
        moveTo(.5f, .12f); lineTo(.92f, .54f); lineTo(.68f, .54f); lineTo(.68f, .88f)
        lineTo(.32f, .88f); lineTo(.32f, .54f); lineTo(.08f, .54f); close()
    }
    private val iconBackspace = Path().apply {
        moveTo(.34f, .18f); lineTo(.94f, .18f); lineTo(.94f, .82f); lineTo(.34f, .82f); lineTo(.04f, .5f); close()
    }
    private val iconBackspaceX = Path().apply {
        moveTo(.52f, .38f); lineTo(.76f, .62f); moveTo(.76f, .38f); lineTo(.52f, .62f)
    }
    /** The eight teeth of the cog icon, as line segments (x1, y1, x2, y2) in the icon's unit square. */
    private val cogTeeth = FloatArray(32).also { t ->
        for (i in 0 until 8) {
            val a = i * Math.PI / 4
            val cs = Math.cos(a).toFloat()
            val sn = Math.sin(a).toFloat()
            t[i * 4] = .5f + .30f * cs
            t[i * 4 + 1] = .5f + .30f * sn
            t[i * 4 + 2] = .5f + .43f * cs
            t[i * 4 + 3] = .5f + .43f * sn
        }
    }
    private val iconChevron = Path().apply { moveTo(.62f, .16f); lineTo(.36f, .5f); lineTo(.62f, .84f) }
    private val iconEnter = Path().apply {
        moveTo(.86f, .20f); lineTo(.86f, .58f); lineTo(.22f, .58f)
        moveTo(.42f, .38f); lineTo(.22f, .58f); lineTo(.42f, .78f)
    }

    init {
        refreshTheme()
        updateTextSizes()
    }

    // ---------------------------------------------------------------- public API

    /** The page that shows now (the IME keeps the owner's choice of letters in a number field). */
    fun currentPage(): Int = page

    fun setPage(p: Int) {
        if (p == page) return
        cancelAll()
        page = p
        invalidate()
    }

    /** Hide or show the shortcut strip. Hidden (E2) the keys move up and the view gets shorter by the strip's height. */
    fun setStripVisible(v: Boolean) {
        if (v == stripShown) return
        stripShown = v
        cancelAll()
        if (width > 0) computeLayout(width)
        requestLayout()
        invalidate()
    }

    /** The strip's height in pixels (E1.21: the Autofill chips' bar covers exactly this part at the top). */
    fun stripHeightPx(): Int = stripHeight().toInt()

    /** The height this view measures to with the strip shown; the emoji panel takes the same height so the window does not jump. */
    fun desiredHeight(): Int = (stripHeight() + currentRowH() * rowSlots() + padTop + padBottom).toInt()

    /** What [desiredHeight] would be for the normal full keyboard (full scale, this orientation's own sizes): the preview of "back to the full keyboard" needs it. */
    fun normalHeight(): Int {
        val keepScale = kbScale
        val keepPortrait = portraitMetrics
        kbScale = 1f
        portraitMetrics = false
        val h = desiredHeight()
        kbScale = keepScale
        portraitMetrics = keepPortrait
        return h
    }

    /**
     * [theme]: 0 follow the phone, 1 light, 2 dark. [emojiKey] puts a smiley key right of ?123 / ABC on every page. [numberRow] adds the digits row above the letters (the symbol pages keep the same total
     * height with taller keys). [heightPortrait] / [heightLandscape] are percent of the standard key height, [keyGapDp] the space between keys.
     */
    fun setAppearance(theme: Int, numberRow: Boolean, emojiKey: Boolean, heightPortrait: Int, heightLandscape: Int, keyGapDp: Int) {
        if (theme == themeMode && numberRow == this.numberRow && emojiKey == this.emojiKey && heightPortrait == this.heightPortrait &&
            heightLandscape == this.heightLandscape && keyGapDp == this.keyGapDp
        ) return
        themeMode = theme
        this.numberRow = numberRow
        this.emojiKey = emojiKey
        this.heightPortrait = heightPortrait
        this.heightLandscape = heightLandscape
        this.keyGapDp = keyGapDp
        refreshTheme()
        updateMetrics()
        cancelAll()
        if (width > 0) computeLayout(width)
        requestLayout()
        invalidate()
    }

    private fun isLandscape(): Boolean = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /**
     * Floating and one-handed keyboards (L14, D119) keep the sizes of the portrait keyboard in landscape too (the same key height and strip height, so the keyboard
     * is as big as the one the owner reaches across in portrait, not a scaled-down landscape one). Off for the normal keyboard.
     */
    private var portraitMetrics = false

    fun setPortraitMetrics(on: Boolean) {
        if (on == portraitMetrics) return
        portraitMetrics = on
        cancelAll()
        updateMetrics()
        if (width > 0) computeLayout(width)
        requestLayout()
        invalidate()
    }

    private fun landscapeMetrics(): Boolean = !portraitMetrics && isLandscape()

    private fun rowSlots(): Int = if (numberRow) 5 else 4

    /**
     * A floating keyboard that was resized (L14, D116): the key rows shrink by [kbScale], the strip only half as much (its text and icons must stay readable),
     * 1 = the normal size. The width comes from the view's parent.
     */
    private var kbScale = 1f

    fun setScale(s: Float) {
        val v = s.coerceIn(0.3f, 1f)
        if (v == kbScale) return
        kbScale = v
        cancelAll()
        updateMetrics()
        if (width > 0) computeLayout(width)
        requestLayout()
        invalidate()
    }

    private fun stripHeight(): Float = dp(if (landscapeMetrics()) 38f else 44f) * (1f + kbScale) / 2f

    /** One key row: the standard height scaled by the setting, but never so tall that the keyboard takes more than 65% of the screen. */
    private fun currentRowH(): Float {
        val land = landscapeMetrics()
        val base = dp(if (land) 42f else 52f) * (if (land) heightLandscape else heightPortrait) / 100f
        val dm = resources.displayMetrics
        val screenH = if (portraitMetrics) maxOf(dm.widthPixels, dm.heightPixels) else dm.heightPixels // portrait metrics: the portrait screen height
        val room = (screenH * 0.65f - stripHeight() - padTop - padBottom) / rowSlots()
        return minOf(base, maxOf(room, dp(30f))) * kbScale
    }

    /** Row height, strip height, key gaps (never more than a fifth of a key) and text sizes for the current settings and orientation. */
    private fun updateMetrics() {
        stripH = stripHeight()
        rowH = currentRowH()
        gapX = minOf(dp(keyGapDp.toFloat()), resources.displayMetrics.widthPixels / 50f)
        gapY = minOf(dp(keyGapDp + 1f), rowH * 0.2f)
        updateTextSizes()
    }

    /** The rows of page [p]; the letters page gets the number row on top when it is on. */
    private fun rowsOf(p: Int): Array<Array<Key>> {
        var rows = Layouts.pages(language)[p] // the letters page follows the language (Probhat, National), the symbol pages are shared
        if (emojiKey) rows = Layouts.withEmojiKey(rows)
        return if (numberRow && p == Layouts.PAGE_LETTERS) arrayOf(Layouts.numberRow) + rows else rows
    }

    /** True when the digit keys type Bangla digits: the setting is on and a Bangla layout is active (English always types 0..9). */
    private fun bnDigitsOn(): Boolean = banglaDigits && language.isBangla && !Layouts.isNumpad(page) // the numpad always types 0..9 (D124)

    /** What the user sees and types on [k] before Shift: a digit key follows the Bangla digits setting (T11), every other key its own text. */
    private fun typedOf(k: Key): String =
        if (k.digit >= 0 && bnDigitsOn()) Key.BN_DIGITS[k.digit] else if (shiftState != SHIFT_OFF) k.shifted else k.text

    /** What is painted on the key face (see [typedOf]; a sign is painted on a no-break space, [Key.drawable]). */
    private fun faceOf(k: Key): String =
        if (k.digit >= 0 && bnDigitsOn()) Key.BN_DIGITS[k.digit] else if (shiftState != SHIFT_OFF) k.faceShifted else k.face

    /**
     * What a long press on [k] types, and its corner hint: with Shift on the Shift hint (Shift+AltGr of a fixed Bangla layout, D59), else the
     * plain one. The digit hints of the top letter row are dropped while the number row shows the digits itself. In the Bangla layouts
     * (T11, L6): a digit key hints the other kind of digit, a top-row digit hint turns into a Bangla digit when the setting says so, and a
     * key without a hint may carry a Bangla-only one ([Key.bnHint], the rare signs on the ?123 pages). English never shows those.
     */
    private fun hintOf(k: Key): String? {
        val h = (if (shiftState != SHIFT_OFF) k.hintShifted else k.hint)
        if (h != null) {
            val d = if (h.length == 1 && h[0] in '0'..'9') h[0] - '0' else -1
            if (d >= 0) {
                if (numberRow && page == Layouts.PAGE_LETTERS) return null
                if (bnDigitsOn()) return Key.BN_DIGITS[d]
            }
            return h
        }
        if (!language.isBangla || Layouts.isNumpad(page)) return null // no Bangla digit hints on the numpad (D124)
        if (k.digit >= 0) return if (banglaDigits) k.text else Key.BN_DIGITS[k.digit]
        return k.bnHint
    }

    /** What is painted for that hint: ZWNJ / ZWJ by name, a vowel sign on a no-break space (see [Key.drawable]); digits as they are. */
    private fun hintDrawnOf(k: Key): String? {
        val h = hintOf(k) ?: return null
        return when {
            h === k.bnHint -> k.bnHintDrawn
            h === k.hint || h === k.hintShifted -> if (shiftState != SHIFT_OFF) k.hintDrawnShifted else k.hintDrawn
            else -> h
        }
    }

    /** The Bangla digits setting (T11, D61): which digit a digit key types in the Bangla layouts; the other one is its long-press hint. */
    fun setBanglaDigits(on: Boolean) {
        if (on == banglaDigits) return
        banglaDigits = on
        invalidate()
    }

    /**
     * The typing language: its letters page (Probhat and National have their own, D58 / D59), the label of the strip's language key and
     * the space bar label (D60). A different layout starts with Shift off, so a locked Shift cannot leak into another script.
     */
    fun setLanguage(l: Language) {
        if (l == language) return
        val newLayout = Layouts.pages(l) !== Layouts.pages(language)
        language = l
        langLabel = l.shortLabel
        spaceLabel = l.spaceLabel
        if (width > 0) flashSpace() // not for the first language set while the keyboard is built
        if (newLayout) {
            shiftState = SHIFT_OFF
            cancelAll()
            if (width > 0) computeLayout(width)
        }
        invalidate()
    }

    /** The two switches from D15/D19 (settings wire them in T10). Hiding the language key re-flows the strip. */
    /** The space bar cursor drag (L9, D72): on/off, the hold time before a slide moves the cursor, and the slide in dp that makes one character. */
    fun setSpaceDrag(enabled: Boolean, delayMs: Long, stepDp: Float) {
        dragEnabled = enabled
        dragDelayMs = delayMs
        dragStepDp = stepDp
    }

    fun setLanguageOptions(languageKey: Boolean, spaceSwipe: Boolean) {
        spaceSwipeEnabled = spaceSwipe
        if (languageKey != languageKeyEnabled) {
            languageKeyEnabled = languageKey
            if (width > 0) computeLayout(width)
            cancelAll()
        }
    }

    // ---- typing feel (G1.4): set by the IME from the settings; the touch code only reads these fields and allocates nothing

    private var vibration = VIB_NORMAL
    private var keySound = false
    private var builtinSound = false
    private var clicks: ClickSound? = null // exists only while the built-in click is selected and the view is attached
    private var longPressMs = LONG_PRESS_MS
    private var soundPercent = KeyVolume.MAX // L22: the click volume
    private var showHints = true // L22: the small corner letters (a long press still types them)
    private var showBubble = true // L22: the letter bubble above a pressed key (the long-press hint bubble stays)
    private var tapEffect: VibrationEffect? = null
    private var longEffect: VibrationEffect? = null
    private val vibrator: Vibrator? by lazy { context.getSystemService(Vibrator::class.java) }
    private val audio: AudioManager? by lazy { context.getSystemService(AudioManager::class.java) }

    /**
     * [vibration]: 0 Off, 1 Light, 2 Normal (Android's own keyboard tap, the behaviour before the setting existed), 3 Strong. Light and Strong
     * drive the vibration motor directly (a short and a long pulse). [keySound] plays a click on every key: Android's own (it follows the
     * system "touch sounds" switch) or, with [builtinSound], the keyboard's own [ClickSound]. [longPressMs] is the hold time of a long press.
     */
    fun setTypingFeel(vibration: Int, keySound: Boolean, builtinSound: Boolean, longPressMs: Long) {
        this.vibration = vibration.coerceIn(VIB_OFF, VIB_STRONG)
        this.keySound = keySound
        this.builtinSound = builtinSound
        this.longPressMs = longPressMs
        syncClicks()
        tapEffect = null
        longEffect = null
        if (this.vibration == VIB_LIGHT || this.vibration == VIB_STRONG) {
            val light = this.vibration == VIB_LIGHT
            // Only the length differs (device default strength). The first values (10/30 ms at reduced amplitude) were too faint to feel, and
            // Strong felt weaker than Android's own tap on the owner's phone (report 2026-11-20); tune these two lines if it is still off.
            tapEffect = pulse(if (light) 25L else 80L)
            longEffect = pulse(if (light) 40L else 130L)
        }
    }

    /** The key click volume, a percentage (see [KeyVolume]). */
    fun setKeySoundVolume(percent: Int) {
        soundPercent = KeyVolume.clamp(percent)
    }

    /** Show or hide the letter bubble above a pressed key. The bubble that shows a long-press hint while you hold stays, it tells what will be typed. */
    fun setShowKeyBubble(on: Boolean) {
        if (showBubble == on) return
        showBubble = on
        invalidate()
    }

    /** Show or hide the small long-press letters in the corner of the keys. Long-pressing a key still types its hint, and the bubble still shows it while you hold. */
    fun setShowHints(on: Boolean) {
        if (showHints == on) return
        showHints = on
        invalidate()
    }

    private fun pulse(ms: Long): VibrationEffect = VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)

    private fun tap() {
        when (vibration) {
            VIB_OFF -> Unit
            VIB_NORMAL -> performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            else -> buzz(tapEffect)
        }
    }

    private fun longTap() {
        when (vibration) {
            VIB_OFF -> Unit
            VIB_NORMAL -> performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            else -> buzz(longEffect)
        }
    }

    private fun buzz(effect: VibrationEffect?) {
        if (effect == null) return
        try {
            vibrator?.vibrate(effect)
        } catch (e: SecurityException) {
            // no vibrate permission: stay silent, typing must never fail because of feedback
        }
    }

    /** Create the built-in click (loads its sounds in the background) when it is wanted, drop it when not. */
    private fun syncClicks() {
        val want = keySound && builtinSound && isAttachedToWindow
        if (want && clicks == null) clicks = ClickSound(context)
        if (!want && clicks != null) {
            clicks?.release()
            clicks = null
        }
    }

    private fun click(code: Int) {
        if (!keySound) return
        if (builtinSound) {
            clicks?.play(code, KeyVolume.gain(soundPercent))
            return
        }
        val effect = when (code) {
            Codes.SPACE -> AudioManager.FX_KEYPRESS_SPACEBAR
            Codes.BACKSPACE -> AudioManager.FX_KEYPRESS_DELETE
            Codes.ENTER -> AudioManager.FX_KEYPRESS_RETURN
            else -> AudioManager.FX_KEYPRESS_STANDARD
        }
        if (KeyVolume.isFull(soundPercent)) audio?.playSoundEffect(effect) else audio?.playSoundEffect(effect, KeyVolume.gain(soundPercent))
    }

    /** Called by the IME after it checked the editor's auto-capitalization mode. Never overrides caps lock. */
    fun applyAutoCaps(on: Boolean) {
        if (shiftState == SHIFT_LOCKED) return
        val s = if (on) SHIFT_ONCE else SHIFT_OFF
        if (s != shiftState) {
            shiftState = s
            invalidate()
        }
    }

    /**
     * Candidates for the word being typed or the next word (D23, D41). The first [SUG_SLOTS] are shown in the strip next to a small
     * arrow and the icons hide; the arrow swaps them for the icon row until the candidates change again. An empty list brings the plain
     * icon row back (no arrow). Cheap when nothing changed, so the IME may call it on every keystroke. The word in slot [quoted] is drawn in
     * quotation marks (the typed word beside an automatic fix, D69); what a tap delivers is still the plain word.
     */
    fun setSuggestions(list: List<String>, quoted: Int = -1) {
        val n = if (list.size < SUG_SLOTS) list.size else SUG_SLOTS
        var changed = n != sugCount
        for (i in 0 until SUG_SLOTS) {
            val w = if (i < n) list[i] else null
            if (sug[i] != w) {
                sug[i] = w
                changed = true
            }
        }
        val q = if (quoted in 0 until n) quoted else -1
        val qText = if (q >= 0) "\u201C${sug[q]}\u201D" else null
        if (q != sugQuoted || qText != sugQuotedText) {
            sugQuoted = q
            sugQuotedText = qText
            changed = true
        }
        if (!changed) return
        val wasShown = sugCount > 0
        sugCount = n
        iconsPinned = false // new candidates: show them, the icons were only a peek
        if ((n > 0) != wasShown) placeStrip(if (n > 0) arrowW else 0f)
        invalidate() // a finger already down on a slot keeps its press: the tap delivers whatever the slot shows on release
    }

    /** The IME says what the microphone is doing (G5): 0 idle, 1 listening, 2 working. */
    fun setMicState(state: Int) {
        if (micState == state) return
        micState = state
        if (state == 1) wave?.reset()
        invalidate()
    }

    /** Shows [text] over the middle of the strip for a few seconds. */
    fun flash(text: String) {
        flashText = text
        uiHandler.removeCallbacks(clearFlash)
        uiHandler.postDelayed(clearFlash, 4500L)
        invalidate()
    }

    /** One voice level (0..1) for the level display in the strip. */
    fun pushMicLevel(level: Float) {
        wave?.push(level)
    }

    fun cancelAll() {
        if (micSlot >= 0) { // a missed UP or a panel opening: the recording is dropped
            micSlot = -1
            micOutside = false
            listener?.onMicHoldEnd(true)
        }
        for (s in 0 until MAX_PTR) {
            cancelTimers(s)
            ptrId[s] = -1
            ptrKey[s] = -1
            ptrLong[s] = false
            ptrHint[s] = false
            swipeArmed[s] = false
            dragPending[s] = false
            ptrDrag[s] = false
            ptrInSug[s] = false
            ptrSug[s] = -1
            ptrArrow[s] = false
        }
        popupOpen = false
        popupHeld = false
        popupSel = -1
        invalidate()
    }

    // ---------------------------------------------------------------- measure / layout

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        updateMetrics()
        val h = ((if (stripShown) stripH else 0f) + rowH * rowSlots() + padTop + padBottom).toInt()
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        computeLayout(w)
    }

    // ---- split keyboard (L16, D125): the strip stays one full-width bar, the key rows are cut into a left and a right half with a gap between them, each half and the
    // strip on a rounded background; the gap is not painted (the window is see-through there and does not take touches)
    private var splitOn = false
    private var splitGap = 0f // the gap between the halves as a share of the width
    private val splitLeft = RectF()
    private val splitRight = RectF()
    private val splitPaths = arrayOf(Path(), Path())
    private val splitBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    /** Switch the split keyboard on or off; [gapFraction] is the gap in the middle as a share of the width (0.14 = 14%). */
    fun setSplit(on: Boolean, gapFraction: Float) {
        val g = gapFraction.coerceIn(0.02f, 0.7f)
        if (on == splitOn && (!on || g == splitGap)) return
        cancelAll()
        splitOn = on
        splitGap = g
        if (width > 0) computeLayout(width)
        invalidate()
    }

    /** The two cards (strip part + keys of each half) in window coordinates: they are all that takes touches, the rest of the window belongs to the app (D126). */
    fun splitCardsInWindow(left: Rect, right: Rect): Boolean {
        if (!splitOn || visibility != VISIBLE || width <= 0) return false
        val at = IntArray(2)
        getLocationInWindow(at)
        left.set(at[0] + splitLeft.left.toInt(), at[1] + splitLeft.top.toInt(), at[0] + splitLeft.right.toInt(), at[1] + height)
        right.set(at[0] + splitRight.left.toInt(), at[1] + splitRight.top.toInt(), at[0] + splitRight.right.toInt(), at[1] + height)
        return left.width() > 0 && right.width() > 0
    }

    /** Width of one half of the split keyboard. */
    private fun splitHalfW(w: Int = width): Float = (w - w * splitGap) / 2f

    private fun rebuildSplitShapes(w: Int) {
        val hw = splitHalfW(w)
        val h = if (height > 0) height.toFloat() else rowsBottom + padBottom
        splitLeft.set(0f, 0f, hw, h)
        splitRight.set(w - hw, 0f, w.toFloat(), h)
        val r = dp(SPLIT_RADIUS_DP)
        splitPaths[0].reset(); splitPaths[0].addRoundRect(splitLeft, r, r, Path.Direction.CW)
        splitPaths[1].reset(); splitPaths[1].addRoundRect(splitRight, r, r, Path.Direction.CW)
    }

    /** The rows of one page as two halves: keys of the left half from the left edge, keys of the right half ending at the right edge, one key width for the whole page. */
    private fun layoutSplitRows(rows: Array<Array<Key>>, rh: Float, w: Int, kl: ArrayList<Key>, rl: ArrayList<RectF>) {
        val gap = w * splitGap
        val hw = (w - gap) / 2f
        val pad = dp(SPLIT_PAD_DP)
        val halves = rows.map { SplitRows.split(it) }
        val unit = (hw - 2 * pad) / SplitRows.widestHalf(halves)
        for ((r, h) in halves.withIndex()) {
            val top = rowsTop + r * rh
            var x = pad
            for (k in h.left) {
                val kw = k.weight * unit
                if (k.kind != Kind.GAP) { kl.add(k); rl.add(RectF(x, top, x + kw, top + rh)) }
                x += kw
            }
            x = w - pad - h.rightWeight * unit
            for (k in h.right) {
                val kw = k.weight * unit
                if (k.kind != Kind.GAP) { kl.add(k); rl.add(RectF(x, top, x + kw, top + rh)) }
                x += kw
            }
        }
    }

    private fun computeLayout(w: Int) {
        // the icon cells shrink on a narrow keyboard (a small phone, a resized floating keyboard) so that the worst case, the arrow beside the left icons while the
        // right ones show, never overlaps: the language key + the arrow + every other icon must fit between the edges
        val leadW = if (languageKeyEnabled) dp(34f) else 0f
        var iconCount = Layouts.stripRight.size
        for (k in Layouts.stripLeft) if (k.code != Codes.LANG) iconCount++
        val iconCell = if (splitOn) { // each half has its own part of the strip: the left icons in the left half, the right icons in the right half (D126)
            val hw = splitHalfW(w)
            val leftIcons = maxOf(1, iconCount - Layouts.stripRight.size)
            minOf(dp(44f), maxOf(dp(18f), minOf((hw - 2 * padX - leadW - arrowW) / leftIcons, (hw - 2 * padX) / Layouts.stripRight.size)))
        } else {
            minOf(dp(44f), maxOf(dp(24f), (w - 2 * padX - leadW - arrowW) / maxOf(1, iconCount)))
        }
        rowsTop = (if (stripShown) stripH else 0f) + padTop
        rowsBottom = rowsTop + rowH * rowSlots()
        val outKeys = ArrayList<Array<Key>>()
        val outRects = ArrayList<Array<RectF>>()
        for (p in 0 until Layouts.PAGE_COUNT) {
            val kl = ArrayList<Key>()
            val rl = ArrayList<RectF>()
            var x = padX
            if (stripShown) {
                for (k in Layouts.stripLeft) {
                    if (k.code == Codes.LANG && !languageKeyEnabled) continue
                    if (k.code == Codes.LANG) {
                        // the language key sits flush at the left edge and is only as wide as its label needs: the suggestions get the room (D112)
                        val right = padX + dp(34f)
                        kl.add(k); rl.add(RectF(dp(1f), 0f, right, stripH)); x = right
                        continue
                    }
                    val cw = iconCell * k.weight
                    kl.add(k); rl.add(RectF(x, 0f, x + cw, stripH)); x += cw
                }
            }
            stripLeftCount = kl.size
            stripLeadCount = if (kl.isNotEmpty() && kl[0].code == Codes.LANG) 1 else 0
            stripLeadW = if (stripLeadCount == 1) rl[0].right - padX else 0f
            stripMicW = if (stripShown && Layouts.stripRight.isNotEmpty()) iconCell else 0f
            if (stripShown) {
                var rx = w - padX
                for (k in Layouts.stripRight.reversed()) {
                    rx -= iconCell
                    kl.add(k); rl.add(RectF(rx, 0f, rx + iconCell, stripH))
                }
            }
            val rows = rowsOf(p)
            val rh = rowH * rowSlots() / rows.size // the same total height on every page: fewer rows = taller rows
            if (splitOn) {
                layoutSplitRows(rows, rh, w, kl, rl)
            } else for ((r, row) in rows.withIndex()) {
                val total = row.sumOf { it.weight.toDouble() }.toFloat()
                val unit = (w - 2 * padX) / total
                val top = rowsTop + r * rh
                var kx = padX
                for (k in row) {
                    val kw = k.weight * unit
                    if (k.kind != Kind.SPACER && k.kind != Kind.GAP) {
                        kl.add(k); rl.add(RectF(kx, top, kx + kw, top + rh))
                    }
                    kx += kw
                }
            }
            outKeys.add(kl.toTypedArray())
            outRects.add(rl.toTypedArray())
        }
        keys = outKeys.toTypedArray()
        rects = outRects.toTypedArray()
        if (splitOn) rebuildSplitShapes(w)
        stripShift = 0f
        placeStrip(if (sugCount > 0) arrowW else 0f)
    }

    /** Move the left-hand strip icons so that their offset from the edge is [shift]: room for the arrow while suggestions exist. */
    private fun placeStrip(shift: Float) {
        val d = shift - stripShift
        if (d == 0f) return
        stripShift = shift
        for (p in rects.indices) for (i in stripLeadCount until stripLeftCount.coerceAtMost(rects[p].size)) rects[p][i].offset(d, 0f)
    }

    private var keyTextScale = 1f
    private var stripTextScale = 1f

    /** The text sizes of the letters on the keys and of the suggestion bar, in percent of the standard (Settings > Appearance). */
    fun setTextSizes(keyPercent: Int, stripPercent: Int) {
        val k = keyPercent / 100f
        val s = stripPercent / 100f
        if (k == keyTextScale && s == stripTextScale) return
        keyTextScale = k
        stripTextScale = s
        updateTextSizes()
        invalidate()
    }

    private fun updateTextSizes() {
        letterPaint.textSize = rowH * 0.40f * keyTextScale
        labelPaint.textSize = rowH * 0.27f * keyTextScale
        hintPaint.textSize = rowH * 0.22f * keyTextScale
        popupPaint.textSize = dp(16f)
        popupBase = baseline(popupPaint)
        bubblePaint.textSize = rowH * 0.62f
        stripTextPaint.textSize = stripH * 0.36f * stripTextScale
        sugPaint.textSize = stripH * 0.40f * stripTextScale
        sugBoldPaint.textSize = stripH * 0.40f * stripTextScale
        sugBase = baseline(sugPaint)
        letterBase = baseline(letterPaint)
        labelBase = baseline(labelPaint)
        bubbleBase = baseline(bubblePaint)
        stripBase = baseline(stripTextPaint)
        hintTop = dp(3f) - hintPaint.fontMetrics.ascent
    }

    private fun baseline(p: Paint): Float {
        val fm = p.fontMetrics
        return -(fm.ascent + fm.descent) / 2f
    }

    // ---------------------------------------------------------------- theme

    fun refreshTheme() {
        val night = when (themeMode) {
            THEME_LIGHT -> false
            THEME_DARK -> true
            else -> (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        pal = if (night) nightPal else dayPal
        letterPaint.color = pal.text
        labelPaint.color = pal.text
        hintPaint.color = pal.textMuted
        bubblePaint.color = pal.text
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshTheme()
        requestLayout()
        invalidate()
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        if (splitOn) drawSplitBackground(canvas) else pal.paintBackground(this, canvas)
        if (page >= keys.size) return
        val ks = keys[page]
        val rs = rects[page]
        val recording = stripShown && micState != 0 // the voice level takes the middle of the strip
        for (i in ks.indices) {
            if (ks[i].kind == Kind.STRIP && !isEdgeKey(ks[i]) && (showSug || recording)) continue // the icons give way to the suggestions / the level display
            drawKey(canvas, ks[i], rs[i], isPressedIndex(i))
        }
        if (recording) {
            val l = (if (splitOn) width - splitHalfW() + padX else padX + stripLeadW) + dp(10f) // split: next to the mic, in the right half
            val r = width - padX - stripMicW - dp(10f)
            if (wave != null) {
                wave.draw(canvas, l, stripH * 0.14f, r, stripH * 0.86f, resources.displayMetrics.density, pal.accent, pal.textMuted, micState, android.os.SystemClock.uptimeMillis())
            } else {
                drawMicStatus(canvas, l, r)
            }
        } else if (stripShown && sugCount > 0) {
            drawArrow(canvas)
            if (showSug) drawSuggestions(canvas)
        }
        for (s in 0 until MAX_PTR) {
            val i = ptrKey[s]
            if (i < 0 || i >= ks.size) continue
            if (ptrHint[s]) {
                val hint = hintDrawnOf(ks[i])
                if (hint != null) drawBubble(canvas, hint, rs[i]) // held long enough: the bubble shows the hint, typed on release
            } else if (showBubble && !ptrLong[s] && ks[i].kind == Kind.CHAR) {
                drawBubble(canvas, faceOf(ks[i]), rs[i])
            }
        }
        flashText?.let { msg -> if (stripShown) drawFlash(canvas, msg) }
        if (popupOpen) drawLanguagePopup(canvas)
        if (recording && Variant.LIVE_WAVEFORM) postInvalidateOnAnimation() // the level display animates while the microphone is in use (the plain words of the lite app do not)
    }

    /** The lite app's level display (E5): just the words "Listening…" / "Working it out…" in the middle of the strip, drawn once, no animation. */
    private fun drawMicStatus(c: Canvas, l: Float, r: Float) {
        stripTextPaint.color = pal.textMuted
        val word = context.getString(if (micState == 1) R.string.voice_panel_listening else R.string.voice_panel_working)
        c.drawText(word, (l + r) / 2, stripH / 2 + stripBase, stripTextPaint)
    }

    /** The list of layouts (L4, D19) over the keys below the strip: the current one in the accent color, the one under the finger highlighted. */
    private fun drawLanguagePopup(c: Canvas) {
        fillPaint.color = pal.bubble
        c.drawRoundRect(popupRect, radius * 1.4f, radius * 1.4f, fillPaint)
        popupBorderPaint.color = pal.specialPressed
        c.drawRoundRect(popupRect, radius * 1.4f, radius * 1.4f, popupBorderPaint)
        val pad = dp(6f)
        for (i in popupLanguages.indices) {
            val top = popupRect.top + pad + i * popupRowH
            if (i == popupSel) {
                tmp.set(popupRect.left + pad, top, popupRect.right - pad, top + popupRowH)
                fillPaint.color = pal.specialPressed
                c.drawRoundRect(tmp, radius, radius, fillPaint)
            }
            popupPaint.color = if (popupLanguages[i] == language) pal.accent else pal.text
            c.drawText(popupLanguages[i].spaceLabel, popupRect.left + dp(18f), top + popupRowH / 2 + popupBase, popupPaint)
        }
    }

    /** Open the list under the language key [anchor]; rows shrink when the keyboard is too low for all of them. */
    private fun openLanguagePopup(anchor: RectF) {
        val n = popupLanguages.size
        val pad = dp(6f)
        val top = (if (stripShown) stripH else 0f) + dp(2f)
        popupRowH = minOf(dp(46f), (height - top - dp(4f) - 2 * pad) / n).coerceAtLeast(dp(26f))
        val w = minOf(dp(240f), width - 2 * padX)
        val left = anchor.left.coerceIn(padX, (width - padX - w).coerceAtLeast(padX))
        popupRect.set(left, top, left + w, top + popupRowH * n + 2 * pad)
        popupOpen = true
        popupHeld = true
        popupSel = -1
        popupDownOutside = false
        invalidate()
    }

    private fun closeLanguagePopup() {
        popupOpen = false
        popupHeld = false
        popupSel = -1
        invalidate()
    }

    private fun popupIndexAt(x: Float, y: Float): Int {
        if (!popupRect.contains(x, y)) return -1
        val i = ((y - popupRect.top - dp(6f)) / popupRowH).toInt()
        return if (i in popupLanguages.indices && y >= popupRect.top + dp(6f)) i else -1
    }

    /**
     * While the list is open every touch belongs to it: sliding highlights, lifting over a row picks it. The finger that opened the list is
     * usually still down, lifting it off the key leaves the list open; a touch that starts and ends outside the list closes it.
     */
    private fun popupTouch(e: MotionEvent): Boolean {
        val a = e.actionIndex
        val x = e.getX(a)
        val y = e.getY(a)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                popupDownOutside = !popupRect.contains(x, y)
                popupSel = popupIndexAt(x, y)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val s = popupIndexAt(e.x, e.y)
                if (s != popupSel) {
                    popupSel = s
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val s = popupIndexAt(x, y)
                val held = popupHeld
                popupHeld = false
                when {
                    s >= 0 -> {
                        val picked = popupLanguages[s]
                        closeLanguagePopup()
                        tap()
                        listener?.onLanguagePicked(picked)
                    }
                    held -> popupSel = -1 // the opening finger left the key: the list stays
                    popupDownOutside || !popupRect.contains(x, y) -> closeLanguagePopup()
                    else -> popupSel = -1
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> closeLanguagePopup()
        }
        return true
    }

    /** The language switched: the space bar (it shows the language's name) takes the Enter key's color for [SPACE_FLASH_MS]. */
    private fun flashSpace() {
        spaceFlashUntil = SystemClock.uptimeMillis() + SPACE_FLASH_MS
        uiHandler.removeCallbacks(spaceFlashEnd)
        uiHandler.postDelayed(spaceFlashEnd, SPACE_FLASH_MS + 20L) // one more draw when the time is over
    }

    /** True during the flash and while any finger holds the space bar in the cursor drag mode. */
    private fun spaceLit(): Boolean {
        for (s in 0 until MAX_PTR) if (ptrDrag[s]) return true
        return SystemClock.uptimeMillis() < spaceFlashUntil
    }

    private fun isPressedIndex(i: Int): Boolean {
        for (s in 0 until MAX_PTR) if (ptrKey[s] == i) return true
        return false
    }

    private fun drawKey(c: Canvas, k: Key, r: RectF, pressed: Boolean) {
        if (k.kind == Kind.STRIP) {
            drawStripIcon(c, k, r, pressed)
            return
        }
        tmp.set(r.left + gapX, r.top + gapY, r.right - gapX, r.bottom - gapY)
        val lit = k.code == Codes.SPACE && spaceLit()
        fillPaint.color = when {
            lit -> pal.accent // the same color as the Enter key when it is not pressed
            k.kind == Kind.SPECIAL -> if (pressed) pal.specialPressed else pal.special
            k.kind == Kind.ACTION -> if (pressed) pal.accentPressed else pal.accent
            else -> if (pressed) pal.keyPressed else pal.key
        }
        drawKeyShape(c, tmp, pressed)

        val cx = tmp.centerX()
        val cy = tmp.centerY()
        when (k.code) {
            Codes.CHAR -> {
                c.drawText(faceOf(k), cx, cy + letterBase, letterPaint)
                val hint = if (showHints) hintDrawnOf(k) else null
                if (hint != null) {
                    val small = hint.length > 2 // "ZWNJ" / "ZWJ" must still fit in the corner
                    if (small) hintPaint.textSize = rowH * 0.15f * keyTextScale
                    c.drawText(hint, tmp.right - dp(6f), tmp.top + hintTop, hintPaint)
                    if (small) hintPaint.textSize = rowH * 0.22f * keyTextScale
                }
            }
            Codes.SPACE -> {
                labelPaint.color = if (lit) pal.onAccent else pal.textMuted
                c.drawText(spaceLabel, cx, cy + labelBase, labelPaint)
                labelPaint.color = pal.text
            }
            Codes.SHIFT -> {
                drawIcon(c, iconShift, cx, cy, rowH * 0.42f, shiftState != SHIFT_OFF, pal.text)
                if (shiftState == SHIFT_LOCKED) {
                    iconPaint.color = pal.text
                    iconPaint.style = Paint.Style.STROKE
                    c.save()
                    c.translate(cx - rowH * 0.21f, cy - rowH * 0.21f)
                    c.scale(rowH * 0.42f, rowH * 0.42f)
                    c.drawLine(.3f, 1.0f, .7f, 1.0f, iconPaint)
                    c.restore()
                }
            }
            Codes.BACKSPACE -> {
                drawIcon(c, iconBackspace, cx, cy, rowH * 0.46f, false, pal.text)
                drawIcon(c, iconBackspaceX, cx, cy, rowH * 0.46f, false, pal.text)
            }
            Codes.ENTER -> drawIcon(c, iconEnter, cx, cy, rowH * 0.44f, false, pal.onAccent)
            Codes.EMOJI -> drawSmiley(c, cx, cy, rowH * 0.42f, pal.text)
            else -> c.drawText(k.label, cx, cy + labelBase, labelPaint)
        }
    }

    /** The smiley of the bottom-row emoji key (the strip's emoji icon is the same drawing). */
    private fun drawSmiley(c: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        iconPaint.color = color
        iconPaint.style = Paint.Style.STROKE
        c.save()
        c.translate(cx - size / 2, cy - size / 2)
        c.scale(size, size)
        c.drawCircle(.5f, .5f, .4f, iconPaint)
        c.drawArc(.3f, .34f, .7f, .72f, 20f, 140f, false, iconPaint)
        iconPaint.style = Paint.Style.FILL
        c.drawCircle(.37f, .42f, .045f, iconPaint)
        c.drawCircle(.63f, .42f, .045f, iconPaint)
        c.restore()
    }

    private fun drawIcon(c: Canvas, path: Path, cx: Float, cy: Float, size: Float, fill: Boolean, color: Int) {
        iconPaint.color = color
        iconPaint.style = if (fill) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        c.save()
        c.translate(cx - size / 2, cy - size / 2)
        c.scale(size, size)
        c.drawPath(path, iconPaint)
        c.restore()
    }

    private fun drawStripIcon(c: Canvas, k: Key, r: RectF, pressed: Boolean) {
        if (k.code == Codes.LANG) {
            drawLanguagePill(c, r, pressed)
            return
        }
        val recording = k.code == Codes.MIC && micState != 0
        if (recording) {
            fillPaint.color = if (micOutside || micState == 2) pal.special else pal.accent
            c.drawCircle(r.centerX(), r.centerY(), stripH * 0.44f, fillPaint)
        } else if (pressed) {
            fillPaint.color = pal.specialPressed
            c.drawCircle(r.centerX(), r.centerY(), minOf(stripH * 0.42f, r.width() / 2f), fillPaint)
        }
        val size = minOf(dp(24f), r.width() * 0.8f, stripH * 0.6f)
        iconPaint.color = if (recording && !micOutside && micState == 1) pal.onAccent else pal.text
        iconPaint.style = Paint.Style.STROKE
        c.save()
        c.translate(r.centerX() - size / 2, r.centerY() - size / 2)
        c.scale(size, size)
        when (k.code) {
            Codes.GLOBE -> {
                c.drawCircle(.5f, .5f, .4f, iconPaint)
                c.drawOval(.32f, .1f, .68f, .9f, iconPaint)
                c.drawLine(.1f, .5f, .9f, .5f, iconPaint)
            }
            Codes.EMOJI -> {
                c.drawCircle(.5f, .5f, .4f, iconPaint)
                c.drawArc(.3f, .34f, .7f, .72f, 20f, 140f, false, iconPaint)
                iconPaint.style = Paint.Style.FILL
                c.drawCircle(.37f, .42f, .045f, iconPaint)
                c.drawCircle(.63f, .42f, .045f, iconPaint)
            }
            Codes.CLIPBOARD -> {
                c.drawRoundRect(.22f, .18f, .78f, .9f, .08f, .08f, iconPaint)
                c.drawRoundRect(.38f, .08f, .62f, .26f, .05f, .05f, iconPaint)
                c.drawLine(.34f, .5f, .66f, .5f, iconPaint)
                c.drawLine(.34f, .68f, .58f, .68f, iconPaint)
            }
            Codes.VAULT -> {
                c.drawCircle(.3f, .5f, .2f, iconPaint)
                c.drawLine(.5f, .5f, .92f, .5f, iconPaint)
                c.drawLine(.76f, .5f, .76f, .7f, iconPaint)
                c.drawLine(.9f, .5f, .9f, .66f, iconPaint)
            }
            Codes.TRANSLATE -> { // an A in one square, a foreign letter in the other, overlapping
                c.drawRoundRect(.08f, .1f, .58f, .6f, .06f, .06f, iconPaint)
                c.drawLine(.18f, .46f, .33f, .17f, iconPaint)
                c.drawLine(.33f, .17f, .48f, .46f, iconPaint)
                c.drawLine(.23f, .36f, .43f, .36f, iconPaint)
                c.drawRoundRect(.42f, .4f, .92f, .9f, .06f, .06f, iconPaint)
                c.drawLine(.52f, .56f, .82f, .56f, iconPaint)
                c.drawLine(.67f, .5f, .67f, .56f, iconPaint)
                c.drawLine(.58f, .62f, .64f, .8f, iconPaint)
                c.drawLine(.76f, .62f, .7f, .8f, iconPaint)
                c.drawLine(.62f, .7f, .8f, .8f, iconPaint)
            }
            Codes.MODES -> { // four rounded squares
                c.drawRoundRect(.12f, .12f, .44f, .44f, .07f, .07f, iconPaint)
                c.drawRoundRect(.56f, .12f, .88f, .44f, .07f, .07f, iconPaint)
                c.drawRoundRect(.12f, .56f, .44f, .88f, .07f, .07f, iconPaint)
                c.drawRoundRect(.56f, .56f, .88f, .88f, .07f, .07f, iconPaint)
            }
            Codes.SETTINGS -> { // a cog: a ring with eight teeth
                c.drawCircle(.5f, .5f, .22f, iconPaint)
                c.drawCircle(.5f, .5f, .09f, iconPaint)
                c.drawLines(cogTeeth, iconPaint)
            }
            Codes.MIC -> {
                c.drawRoundRect(.38f, .08f, .62f, .55f, .12f, .12f, iconPaint)
                c.drawArc(.26f, .3f, .74f, .72f, 0f, 180f, false, iconPaint)
                c.drawLine(.5f, .72f, .5f, .9f, iconPaint)
                c.drawLine(.36f, .9f, .64f, .9f, iconPaint)
            }
        }
        c.restore()
    }

    /** Small rounded pill with the current language (EN / বাং) in the strip, next to the globe. */
    private fun drawLanguagePill(c: Canvas, r: RectF, pressed: Boolean) {
        val ph = stripH * 0.64f
        val pw = r.width() - dp(3f)
        tmp.set(r.centerX() - pw / 2, r.centerY() - ph / 2, r.centerX() + pw / 2, r.centerY() + ph / 2)
        fillPaint.color = if (pressed) pal.keyPressed else pal.special
        c.drawRoundRect(tmp, ph / 2, ph / 2, fillPaint)
        stripTextPaint.color = pal.text
        c.drawText(langLabel, tmp.centerX(), tmp.centerY() + stripBase, stripTextPaint)
    }

    /** The small chevron at the left of the strip: points left while suggestions show (tap = icons), right while the icons show (tap = back). */
    private fun drawArrow(c: Canvas) {
        var pressed = false
        for (s in 0 until MAX_PTR) if (ptrArrow[s] && ptrSug[s] == ARROW_SLOT) pressed = true
        val cx = padX + stripLeadW + arrowW / 2
        if (pressed) {
            fillPaint.color = pal.specialPressed
            c.drawCircle(cx, stripH / 2, stripH * 0.38f, fillPaint)
        }
        val size = dp(20f)
        iconPaint.color = pal.textMuted
        iconPaint.style = Paint.Style.STROKE
        c.save()
        c.translate(cx - size / 2, stripH / 2 - size / 2)
        c.scale(if (iconsPinned) -size else size, size) // a negative x scale mirrors the chevron
        if (iconsPinned) c.translate(-1f, 0f)
        c.drawPath(iconChevron, iconPaint)
        c.restore()
    }

    /** [SUG_SLOTS] equal columns right of the arrow; the first one (the word as it is in the editor, or the best guess) is bold. */
    private fun drawSuggestions(c: Canvas) {
        for (i in 0 until SUG_SLOTS) {
            val word = sug[i] ?: continue
            val x0 = sugSlotStart(i)
            val slotW = sugSlotEnd(i) - x0
            if (isSugPressed(i)) {
                tmp.set(x0 + dp(2f), stripH * 0.12f, x0 + slotW - dp(2f), stripH * 0.88f)
                fillPaint.color = pal.special
                c.drawRoundRect(tmp, radius, radius, fillPaint)
            }
            if (i > 0 && sug[i - 1] != null && !(splitOn && i == 1)) { // thin divider between neighbours (not across the gap)
                tmp.set(x0 - dp(0.5f), stripH * 0.28f, x0 + dp(0.5f), stripH * 0.72f)
                fillPaint.color = (pal.textMuted and 0x00FFFFFF) or 0x55000000
                c.drawRect(tmp, fillPaint)
            }
            val p = if (i == 0) sugBoldPaint else sugPaint
            p.color = pal.text
            val label = if (i == sugQuoted) sugQuotedText ?: word else word
            drawFitted(c, label, p, x0 + slotW / 2, stripH / 2, slotW - dp(12f))
        }
    }

    /** Draw [text] centered at ([cx], [cy]); long words shrink (down to 72%) and are then cut, so nothing spills into the next slot. */
    private fun drawFitted(c: Canvas, text: String, p: Paint, cx: Float, cy: Float, maxW: Float) {
        val base = p.textSize
        val w = p.measureText(text)
        var n = text.length
        if (w > maxW) {
            p.textSize = (base * maxW / w).coerceAtLeast(base * 0.72f)
            if (p.measureText(text) > maxW) n = p.breakText(text, true, maxW, null)
        }
        c.drawText(text, 0, n, cx, cy + sugBase * (p.textSize / base), p)
        p.textSize = base
    }

    private fun isSugPressed(i: Int): Boolean {
        for (s in 0 until MAX_PTR) if (ptrInSug[s] && ptrSug[s] == i) return true
        return false
    }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shape = android.graphics.RectF()

    /** The key's body in [r] with the theme's shape (L10 step 4, D96): a soft shadow under it (not while pressed), the filled rounded rectangle, an outline. */
    private fun drawKeyShape(c: Canvas, r: android.graphics.RectF, pressed: Boolean) {
        val kr = dp(pal.keyRadiusDp)
        if (pal.keyShadow && !pressed) {
            shadowPaint.color = 0x24000000
            shape.set(r.left - dp(0.5f), r.top + dp(0.5f), r.right + dp(0.5f), r.bottom + dp(2.2f))
            c.drawRoundRect(shape, kr + dp(1f), kr + dp(1f), shadowPaint)
            shadowPaint.color = 0x38000000
            shape.set(r.left, r.top + dp(1f), r.right, r.bottom + dp(1.1f))
            c.drawRoundRect(shape, kr, kr, shadowPaint)
        }
        c.drawRoundRect(r, kr, kr, fillPaint)
        if (pal.keyBorderColor != 0) {
            borderPaint.color = pal.keyBorderColor
            borderPaint.strokeWidth = dp(1f)
            shape.set(r.left + dp(0.5f), r.top + dp(0.5f), r.right - dp(0.5f), r.bottom - dp(0.5f))
            c.drawRoundRect(shape, kr, kr, borderPaint)
        }
    }

    private fun drawFlash(c: Canvas, msg: String) {
        val l = padX + stripLeadW
        val r = if (splitOn) splitHalfW() - padX else width - padX - stripMicW // split: the message sits in the left half
        pal.erase(this, c, l, 0f, r, stripH, fillPaint)
        sugPaint.color = pal.text
        sugPaint.textSize = dp(13f)
        val fit = android.text.TextUtils.ellipsize(msg, android.text.TextPaint(sugPaint), r - l - dp(16f), android.text.TextUtils.TruncateAt.END).toString()
        c.drawText(fit, (l + r) / 2, stripH / 2 - (sugPaint.ascent() + sugPaint.descent()) / 2, sugPaint)
    }

    /** The language key and the mic key stay on screen while suggestions show or the voice level is drawn. */
    private fun isEdgeKey(k: Key) = k.code == Codes.LANG || k.code == Codes.MIC

    private fun sugLeft() = padX + stripLeadW + arrowW

    private fun sugRight() = width - padX - stripMicW

    private fun sugSlotW() = (sugRight() - sugLeft()) / SUG_SLOTS

    /** Where the suggestion slots of the right half begin (split keyboard). */
    private fun sugRightStart() = width - splitHalfW() + padX + dp(6f)

    /** The slots: equal columns between the arrow and the mic; split keyboard: the first one fills the left half's part of the strip, the others share the right half's. */
    private fun sugSlotStart(i: Int): Float {
        if (!splitOn) return sugLeft() + sugSlotW() * i
        if (i == 0) return sugLeft()
        val per = (sugRight() - sugRightStart()) / (SUG_SLOTS - 1)
        return sugRightStart() + per * (i - 1)
    }

    private fun sugSlotEnd(i: Int): Float {
        if (!splitOn) return sugSlotStart(i) + sugSlotW()
        if (i == 0) return (splitHalfW() - padX - dp(6f)).coerceAtLeast(sugLeft() + dp(20f))
        return sugSlotStart(i) + (sugRight() - sugRightStart()) / (SUG_SLOTS - 1)
    }

    /** The suggestion slot under x (edges and the gap snap to the nearest slot), or -1 when that slot is empty. */
    private fun sugIndexAt(x: Float): Int {
        var best = -1
        var bestD = Float.MAX_VALUE
        for (i in 0 until SUG_SLOTS) {
            val a = sugSlotStart(i)
            val b = sugSlotEnd(i)
            val d = if (x < a) a - x else if (x > b) x - b else 0f
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return if (best in 0 until SUG_SLOTS && sug[best] != null) best else -1
    }

    private fun drawBubble(c: Canvas, text: String, r: RectF) {
        val bw = r.width() * 1.25f
        val bh = rowH * 1.05f
        val margin = dp(2f)
        val left = (r.centerX() - bw / 2).coerceIn(margin, (width - margin - bw).coerceAtLeast(margin))
        val top = (r.top - bh + dp(8f)).coerceAtLeast(0f)
        tmp.set(left, top, left + bw, top + bh)
        fillPaint.color = pal.bubble
        c.drawRoundRect(tmp, radius * 1.4f, radius * 1.4f, fillPaint)
        c.drawText(text, tmp.centerX(), tmp.centerY() + bubbleBase, bubblePaint)
    }

    // ---------------------------------------------------------------- touch

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (popupOpen) return popupTouch(e) // before ACTION_DOWN's cancelAll(), which would close the list
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelAll() // drop any stuck pointer from a missed UP
                down(e.getPointerId(0), e.getX(0), e.getY(0))
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                down(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_MOVE -> {
                for (i in 0 until e.pointerCount) move(e.getPointerId(i), e.getX(i), e.getY(i))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                up(e.getPointerId(i))
            }
            MotionEvent.ACTION_CANCEL -> cancelAll()
        }
        return true
    }

    private fun slotOf(id: Int): Int {
        for (s in 0 until MAX_PTR) if (ptrId[s] == id) return s
        return -1
    }

    private fun findKey(x: Float, y: Float): Int {
        if (page >= rects.size) return -1
        val rs = rects[page]
        val cx = x.coerceIn(padX, width - padX - 0.01f)
        val cy = if (stripShown && y < stripH) y else y.coerceIn(rowsTop, rowsBottom - 0.01f)
        for (i in rs.indices) if (rs[i].contains(cx, cy)) return i
        return -1
    }

    private fun down(id: Int, x: Float, y: Float) {
        var slot = -1
        for (s in 0 until MAX_PTR) if (ptrId[s] == -1) { slot = s; break }
        if (slot < 0) return
        val inStrip = stripShown && sugCount > 0 && y < stripH
        val onEdge = inStrip && (x < padX + stripLeadW || x >= width - padX - stripMicW) // the language key and the mic are always reachable
        val inArrow = inStrip && !onEdge && x < sugLeft()
        val inSug = inStrip && showSug && !inArrow && !onEdge // the strip shows suggestions: a touch there picks one, never a hidden icon
        val idx = if (inSug || inArrow) -1 else findKey(x, y)
        ptrId[slot] = id
        ptrKey[slot] = idx
        ptrLong[slot] = false
        ptrHint[slot] = false
        repeatCount[slot] = 0
        swipeArmed[slot] = false
        dragPending[slot] = false
        ptrDrag[slot] = false
        lastX[slot] = x
        ptrInSug[slot] = inSug
        ptrArrow[slot] = inArrow
        ptrSug[slot] = if (inSug) sugIndexAt(x) else if (inArrow) ARROW_SLOT else -1
        if (inArrow) {
            tap()
            invalidate()
            return
        }
        if (inSug) {
            if (ptrSug[slot] >= 0) {
                tap()
                invalidate()
            }
            return
        }
        if (idx < 0) return
        val k = keys[page][idx]
        downX[slot] = x
        swipeArmed[slot] = spaceSwipeEnabled && k.code == Codes.SPACE
        if (dragEnabled && k.code == Codes.SPACE) {
            dragPending[slot] = true
            uiHandler.postDelayed(dragRunnable[slot], dragDelayMs)
        }
        tap()
        click(k.code)
        invalidate()
        if (k.code == Codes.BACKSPACE) {
            listener?.onBackspace()
            uiHandler.postDelayed(repeatRunnable[slot], REPEAT_START_MS)
        } else if (hasLongPress(k)) {
            uiHandler.postDelayed(longPressRunnable[slot], longPressMs)
        }
    }

    private fun move(id: Int, x: Float, y: Float) {
        val slot = slotOf(id)
        if (slot >= 0) {
            lastX[slot] = x
            if (ptrDrag[slot]) { // the cursor drag: the finger may wander anywhere, every whole step moves the cursor one character
                val n = drag[slot].steps(x, dp(dragStepDp))
                if (n != 0) {
                    listener?.onCursorMove(n)
                    val now = SystemClock.uptimeMillis()
                    if (now - lastTickAt >= DRAG_TICK_MS) { // a tiny tick per character, but never faster than the vibrator can follow
                        lastTickAt = now
                        tap()
                    }
                }
                return
            }
            if (dragPending[slot] && abs(x - downX[slot]) > dp(DRAG_SLOP_DP)) { // moving before the hold delay is over: a quick slide (language swipe), no drag
                dragPending[slot] = false
                uiHandler.removeCallbacks(dragRunnable[slot])
            }
        }
        if (slot >= 0 && slot == micSlot) { // holding the mic key: sliding well away from it cancels the recording (G5)
            val i = ptrKey[slot]
            if (i >= 0 && page < rects.size) {
                micRect.set(rects[page][i])
                micRect.inset(-dp(MIC_SLOP_DP), -dp(MIC_SLOP_DP))
                val out = !micRect.contains(x, y)
                if (out != micOutside) {
                    micOutside = out
                    invalidate()
                }
            }
            return
        }
        if (slot < 0 || ptrLong[slot]) return
        if (ptrArrow[slot]) { // sliding off the arrow cancels the toggle
            val on = if (y >= 0f && y < stripH && x >= padX + stripLeadW && x < sugLeft()) ARROW_SLOT else -1
            if (on != ptrSug[slot]) {
                ptrSug[slot] = on
                invalidate()
            }
            return
        }
        if (ptrInSug[slot]) { // sliding off a suggestion cancels the pick
            val i = if (y >= 0f && y < stripH) sugIndexAt(x) else -1
            if (i != ptrSug[slot]) {
                ptrSug[slot] = i
                invalidate()
            }
            return
        }
        if (swipeArmed[slot] && abs(x - downX[slot]) > dp(SWIPE_DP)) {
            // Swipe across the space bar: switch language, and do not type a space on release.
            swipeArmed[slot] = false
            cancelTimers(slot)
            ptrLong[slot] = true
            longTap()
            listener?.onLanguageToggle()
            invalidate()
            return
        }
        var idx = findKey(x, y)
        val old = ptrKey[slot]
        if (idx == old) return
        // Do not let a finger that started on the keys slide into the strip (or the reverse) and trigger an icon.
        if (idx >= 0 && old >= 0 && (keys[page][idx].kind == Kind.STRIP) != (keys[page][old].kind == Kind.STRIP)) idx = -1
        if (idx == old) return
        cancelTimers(slot)
        ptrKey[slot] = idx
        invalidate()
        if (idx >= 0 && hasLongPress(keys[page][idx])) uiHandler.postDelayed(longPressRunnable[slot], longPressMs)
    }

    private fun up(id: Int) {
        val slot = slotOf(id)
        if (slot < 0) return
        cancelTimers(slot)
        val idx = ptrKey[slot]
        val wasLong = ptrLong[slot]
        val wasHint = ptrHint[slot]
        val wasSug = ptrInSug[slot]
        val wasArrow = ptrArrow[slot]
        val sugIdx = ptrSug[slot]
        val dragMoved = ptrDrag[slot] && drag[slot].moved // a drag that moved the cursor ends without typing a space
        dragPending[slot] = false
        ptrDrag[slot] = false
        ptrId[slot] = -1
        ptrKey[slot] = -1
        ptrLong[slot] = false
        ptrHint[slot] = false
        ptrInSug[slot] = false
        ptrArrow[slot] = false
        ptrSug[slot] = -1
        invalidate()
        if (slot == micSlot) { // the mic key was held: the recording ends here
            val cancel = micOutside
            micSlot = -1
            micOutside = false
            listener?.onMicHoldEnd(cancel)
            return
        }
        if (wasHint) { // the finger was lifted while the hint bubble showed: type the hint now (G1.6)
            if (idx >= 0 && page < keys.size) {
                val k = keys[page][idx]
                val hint = hintOf(k)
                if (hint != null) {
                    // A Shift hint (Shift+AltGr character, D59) uses up a one-shot Shift like any typed character; a digit hint does not.
                    if (shiftState == SHIFT_ONCE && k.shiftHint != null) shiftState = SHIFT_OFF
                    listener?.onText(hint)
                    invalidate()
                }
            }
            return
        }
        if (wasArrow) {
            if (sugIdx == ARROW_SLOT && sugCount > 0) iconsPinned = !iconsPinned
            return
        }
        if (wasSug) {
            // Whatever the slot shows now (null if the word ended meanwhile, then nothing happens).
            if (sugIdx >= 0) sug[sugIdx]?.let { listener?.onSuggestion(it) }
            return
        }
        if (idx < 0 || wasLong || dragMoved || page >= keys.size) return
        if (showSug && keys[page][idx].kind == Kind.STRIP && !isEdgeKey(keys[page][idx])) return // finger went down on an icon before it was hidden
        perform(keys[page][idx])
    }

    private fun cancelTimers(slot: Int) {
        uiHandler.removeCallbacks(longPressRunnable[slot])
        uiHandler.removeCallbacks(repeatRunnable[slot])
        uiHandler.removeCallbacks(dragRunnable[slot])
    }

    /** The space bar was held for the hold delay: from now on a slide moves the cursor (L9, D72). A hold without a slide still types the space on release. */
    private fun onDragStart(slot: Int) {
        if (!dragPending[slot] || ptrId[slot] < 0) return
        dragPending[slot] = false
        ptrDrag[slot] = true
        swipeArmed[slot] = false // no language switch any more for this touch
        drag[slot].start(lastX[slot])
        longTap() // the owner feels that the drag is on
        invalidate()
    }

    private fun onLongPress(slot: Int) {
        val idx = ptrKey[slot]
        if (idx < 0 || page >= keys.size) return
        val k = keys[page][idx]
        if (k.code == Codes.GLOBE) {
            ptrLong[slot] = true
            longTap()
            listener?.onGlobeLong()
            invalidate()
            return
        }
        if (k.code == Codes.LANG) { // the list of layouts (L4, D19); it takes over every touch until it is closed
            val anchor = rects[page][idx]
            cancelAll()
            longTap()
            openLanguagePopup(anchor)
            return
        }
        if (k.code == Codes.MIC) { // hold to talk (G5, D66): the recording lasts until the finger is lifted
            ptrLong[slot] = true
            micSlot = slot
            micOutside = false
            longTap()
            invalidate()
            listener?.onMicHoldStart()
            return
        }
        if (hintOf(k) == null) return
        ptrLong[slot] = true
        ptrHint[slot] = true // the hint is typed when the finger is lifted; until then its bubble shows it
        longTap()
        invalidate()
    }

    private fun hasLongPress(k: Key): Boolean = hintOf(k) != null || k.code == Codes.GLOBE || k.code == Codes.LANG || k.code == Codes.MIC

    private fun onRepeat(slot: Int) {
        val idx = ptrKey[slot]
        if (idx < 0 || page >= keys.size || keys[page][idx].code != Codes.BACKSPACE) return
        listener?.onBackspace()
        repeatCount[slot]++
        uiHandler.postDelayed(repeatRunnable[slot], if (repeatCount[slot] > 12) REPEAT_FAST_MS else REPEAT_MS)
    }

    private fun perform(k: Key) {
        when (k.code) {
            Codes.CHAR -> {
                val t = typedOf(k)
                val wasOnce = shiftState == SHIFT_ONCE
                if (wasOnce) shiftState = SHIFT_OFF // before the listener, so the IME can switch it back on
                listener?.onText(t)
                if (wasOnce) invalidate()
            }
            Codes.SPACE -> listener?.onText(" ")
            Codes.ENTER -> listener?.onEnter()
            Codes.TAB -> listener?.onTab()
            Codes.SHIFT -> toggleShift()
            Codes.SYMBOLS -> setPage(Layouts.PAGE_SYMBOLS)
            Codes.SYMBOLS2 -> setPage(Layouts.PAGE_SYMBOLS2)
            Codes.LETTERS -> setPage(Layouts.PAGE_LETTERS)
            Codes.GLOBE -> listener?.onGlobe()
            Codes.LANG -> listener?.onLanguageToggle()
            Codes.EMOJI -> listener?.onEmojiKey()
            Codes.CLIPBOARD -> listener?.onClipboardKey()
            Codes.VAULT -> listener?.onVaultKey()
            Codes.MODES -> listener?.onModesKey()
            Codes.TRANSLATE -> listener?.onTranslateKey()
            Codes.SETTINGS -> listener?.onSettingsKey()
            Codes.MIC -> listener?.onMicTap()
            else -> Unit
        }
    }

    private fun toggleShift() {
        val now = SystemClock.uptimeMillis()
        shiftState = when {
            shiftState == SHIFT_LOCKED -> SHIFT_OFF
            shiftState == SHIFT_ONCE && now - lastShiftTap < DOUBLE_TAP_MS -> SHIFT_LOCKED
            shiftState == SHIFT_ONCE -> SHIFT_OFF
            else -> SHIFT_ONCE
        }
        lastShiftTap = now
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncClicks()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        for (s in 0 until MAX_PTR) cancelTimers(s)
        syncClicks()
    }

    data class Palette(
        val bg: Int,
        val key: Int,
        val keyPressed: Int,
        val special: Int,
        val specialPressed: Int,
        val accent: Int,
        val accentPressed: Int,
        val text: Int,
        val textMuted: Int,
        val onAccent: Int,
        val bubble: Int,
        /** The picture behind everything (L10 step 2, D87), or null: then the plain [bg] color. */
        val backdrop: Backdrop? = null,
        /** The picture as the SMALL windows show it (search bar of the panels, voice typing, password panel): its own blur and placement. */
        val panelBackdrop: Backdrop? = null,
        /** The picture as the SECONDARY panels show it (the full emoji and clipboard panels): its own blur and placement. */
        val secondaryBackdrop: Backdrop? = null,
        /** The key shape of the theme (L10 step 4, D96): corner radius in dp (8 = the keyboard's old look), outline color (0 = none), soft shadow. */
        val keyRadiusDp: Float = 8f,
        val keyBorderColor: Int = 0,
        val keyShadow: Boolean = false,
    ) {
        /** The backdrop of one of the three looks: [MODE_KEYS], [MODE_SECONDARY] or [MODE_SMALL]. */
        fun backdropFor(mode: Int): Backdrop? = when (mode) {
            MODE_SECONDARY -> secondaryBackdrop
            MODE_SMALL -> panelBackdrop
            else -> backdrop
        }

        /** Paint the whole background of [view] (the picture, faded and placed for the way the phone is held, or the plain color). */
        fun paintBackground(view: View, c: Canvas) = paint(backdrop, view, c)

        /** The same for a SMALL window (search bar of the panels, voice typing): its own blur and placement of the picture. */
        fun paintPanelBackground(view: View, c: Canvas) = paint(panelBackdrop, view, c)

        /** The same for a SECONDARY panel (the full emoji and clipboard panels). */
        fun paintSecondaryBackground(view: View, c: Canvas) = paint(secondaryBackdrop, view, c)

        /** The same for the look [mode] (used by the background behind the keys and the bar at the bottom). */
        fun paintFor(mode: Int, view: View, c: Canvas) = paint(backdropFor(mode), view, c)

        /** Paint the rectangle as background again: it hides what is under it and still shows the picture. [paint] is only used for the plain color. */
        fun erase(view: View, c: Canvas, l: Float, t: Float, r: Float, b: Float, paint: Paint) = eraseWith(backdrop, view, c, l, t, r, b, paint)

        fun erasePanel(view: View, c: Canvas, l: Float, t: Float, r: Float, b: Float, paint: Paint) = eraseWith(panelBackdrop, view, c, l, t, r, b, paint)

        fun eraseSecondary(view: View, c: Canvas, l: Float, t: Float, r: Float, b: Float, paint: Paint) = eraseWith(secondaryBackdrop, view, c, l, t, r, b, paint)

        private fun paint(b: Backdrop?, view: View, c: Canvas) {
            if (b != null) drawBackdrop(b, view, c) else c.drawColor(bg)
        }

        private fun eraseWith(bd: Backdrop?, view: View, c: Canvas, l: Float, t: Float, r: Float, b: Float, paint: Paint) {
            if (bd == null) {
                paint.color = bg
                c.drawRect(l, t, r, b, paint)
            } else {
                c.save()
                c.clipRect(l, t, r, b)
                drawBackdrop(bd, view, c)
                c.restore()
            }
        }

        /**
         * Draw [b] for [view]. With the edges option on, the picture is ONE image over the whole keyboard window (the keys, the panels, the strip beside the camera hole
         * and the bar at the bottom): every view draws that window-sized picture shifted by its own place in the window, so they all line up and nothing repeats.
         */
        private fun drawBackdrop(b: Backdrop, view: View, c: Canvas) {
            val host = if (view is CutoutRoot) view else view.parent as? CutoutRoot
            if (host != null && host.windowAligned) {
                val top = view.rootView
                val at = IntArray(2)
                view.getLocationInWindow(at)
                c.save()
                c.translate(-at[0].toFloat(), -at[1].toFloat())
                b.draw(c, top.width, top.height, landscape(view))
                c.restore()
            } else {
                b.draw(c, view.width, view.height, landscape(view))
            }
        }

        private fun landscape(view: View): Boolean = view.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    companion object {
        private const val SPLIT_RADIUS_DP = 16f
        private const val SPLIT_PAD_DP = 6f
        /** The three looks of the background picture (see PictureTarget): the keys, the full emoji / clipboard panels, the small windows. */
        const val MODE_KEYS = 0
        const val MODE_SECONDARY = 1
        const val MODE_SMALL = 2
        private const val MAX_PTR = 4
        const val SHIFT_OFF = 0
        const val SHIFT_ONCE = 1
        const val SHIFT_LOCKED = 2
        const val LONG_PRESS_MS = 300L
        const val THEME_SYSTEM = 0 // the theme values match Prefs.THEME
        const val THEME_LIGHT = 1
        const val THEME_DARK = 2
        const val VIB_OFF = 0 // the vibration levels match Prefs.VIBRATION
        const val VIB_LIGHT = 1
        const val VIB_NORMAL = 2
        const val VIB_STRONG = 3
        const val REPEAT_START_MS = 400L
        const val REPEAT_MS = 50L
        const val REPEAT_FAST_MS = 30L
        const val DOUBLE_TAP_MS = 350L
        const val SWIPE_DP = 64f
        const val DRAG_SLOP_DP = 10f
        const val DRAG_TICK_MS = 25L
        const val SPACE_FLASH_MS = 400L // how long the space bar stays highlighted after a language switch (E4)
        const val MIC_SLOP_DP = 36f // how far a held mic key may be left before releasing cancels (G5)
        const val SUG_SLOTS = 3
        const val ARROW_SLOT = 100 // ptrSug value while a finger is on the strip arrow

        // The built-in Light and Dark themes (theme/Themes.kt): the defaults for day and night until the owner picks others (L10, D75).
        val DARK = Themes.DARK.colors().toPalette()
        val LIGHT = Themes.LIGHT.colors().toPalette()
    }
}
