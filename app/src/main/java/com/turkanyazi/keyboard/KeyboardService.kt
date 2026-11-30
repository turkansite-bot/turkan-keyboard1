package com.turkanyazi.keyboard

import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.inputmethodservice.InputMethodService
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * The keyboard. Speed rules: keys act on finger-DOWN (not on release); nothing blocks on the
 * editor between keystrokes (the current word is tracked locally and re-read from the editor only
 * after the cursor moved elsewhere); suggestions are computed off the main thread after a short
 * pause; shift changes labels in place; every layer is built once and cached.
 */
class KeyboardService : InputMethodService() {

    private enum class Mode { LATIN, ARABIC, ORKHON, SYMBOLS, EMOJI, CLIPBOARD, NUMBER }

    private val letterModes = listOf(Mode.LATIN, Mode.ARABIC, Mode.ORKHON)

    private val az = Locale.forLanguageTag("az")
    private val ui = Handler(Looper.getMainLooper())
    private var worker: ExecutorService? = null

    private var mode = Mode.LATIN
    private var letterMode = Mode.LATIN
    private var shiftState = 0 // 0 off, 1 next letter, 2 caps lock
    private var lastShiftTap = 0L

    private var privateField = false
    private var smartPunctuation = true
    private var autoCapEnabled = false
    private var numericField = false
    private var hapticOn = true
    private var soundOn = false
    private var altActive = false
    private var altShownAt = 0L
    private var audio: AudioManager? = null
    private val personalReadings = HashMap<String, String>()

    private var lightTheme = false
    private var keyColor = 0
    private var specialColor = 0
    private var accentColor = 0
    private var textColor = Color.WHITE
    private var keyHeight = 40
    private var digitHeight = 32
    private var suggestionHeight = 36
    private var letterSp = 18f
    private var suggestionsEnabled = true
    private var sidePaddingDp = 3
    private var appliedSignature = ""

    private lateinit var root: LinearLayout
    private lateinit var suggestionRow: LinearLayout
    private lateinit var keysContainer: LinearLayout
    private lateinit var suggester: Suggester
    private val suggestionViews = ArrayList<Button>()
    private val panelCache = HashMap<Mode, LinearLayout>()
    private val letterKeys = ArrayList<Button>()
    private var shiftButton: Button? = null
    private var orkhonTypeface: Typeface? = null
    private var clipboard: ClipboardManager? = null

    // ---- local typing state (avoids asking the editor after every key) ----
    private val typedWord = StringBuilder()
    private var previousWord: String? = null
    private var needSync = true
    private var lastOwnEdit = 0L
    private var lastWasSpace = false
    private var lastSpaceTime = 0L
    private var wordBeforeSpace = false
    private var lastCharSentenceEnd = false
    private var sentenceStart = false
    private var suggestGeneration = 0

    private val refreshRunnable = Runnable { refreshNow() }
    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener { captureClip() }

    // ---------- lifecycle ----------

    override fun onCreate() {
        super.onCreate()
        suggester = Suggester.get(this)
        worker = Executors.newSingleThreadExecutor()
        orkhonTypeface = try {
            Typeface.createFromAsset(assets, "fonts/NotoSansOldTurkic-Regular.ttf")
        } catch (e: Exception) {
            null
        }
        audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        ClipboardHistory.setPinned(loadPins())
        try {
            clipboard = getSystemService(ClipboardManager::class.java)
            clipboard?.addPrimaryClipChangedListener(clipListener)
        } catch (e: Exception) {
            clipboard = null
        }
    }

    override fun onDestroy() {
        try {
            clipboard?.removePrimaryClipChangedListener(clipListener)
        } catch (e: Exception) {
        }
        worker?.shutdownNow()
        ClipboardHistory.clear() // the clipboard history lives in memory only
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /** Never use the cramped full-screen editing mode in landscape. */
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation, fold/unfold, font or density change: sizes depend on the screen.
        if (::root.isInitialized) setInputView(onCreateInputView())
    }

    override fun onCreateInputView(): View {
        applyPreferences()
        panelCache.clear()
        letterKeys.clear()
        shiftButton = null

        root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_LTR
        root.setBackgroundColor(Color.parseColor(if (lightTheme) "#E8EAF0" else "#1B1C20"))
        val l = dp(sidePaddingDp)
        val t = dp(4)
        val b = dp(6)
        root.setPadding(l, t, l, b)
        if (Build.VERSION.SDK_INT >= 35) {
            // Android 15+ draws the keyboard edge-to-edge: keep the keys above the navigation bar.
            root.setOnApplyWindowInsetsListener { v, insets ->
                val nav = insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                v.setPadding(l, t, l, b + nav)
                insets
            }
        }

        suggestionRow = newLine()
        keysContainer = LinearLayout(this)
        keysContainer.orientation = LinearLayout.VERTICAL
        root.addView(suggestionRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(keysContainer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        buildSuggestionRow()
        renderKeys()
        needSync = true
        scheduleRefresh()
        return root
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (::root.isInitialized && KeyboardPreferences.signature(this) != appliedSignature) {
            setInputView(onCreateInputView())
        } else {
            needSync = true
            scheduleRefresh()
        }
        applyFieldMode()
        ui.postDelayed({ captureClip() }, 150)
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        val t = attribute?.inputType ?: 0
        val cls = t and InputType.TYPE_MASK_CLASS
        val variation = t and InputType.TYPE_MASK_VARIATION
        val textPassword = cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
        val numberPassword = cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        val noLearning = ((attribute?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0
        privateField = cls == InputType.TYPE_NULL || textPassword || numberPassword || noLearning
        val addressLike = cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_URI)
        smartPunctuation = !privateField && !addressLike
        numericField = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME
        autoCapEnabled = cls == InputType.TYPE_CLASS_TEXT && (t and (
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_CAP_WORDS or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)) != 0
        typedWord.setLength(0)
        previousWord = null
        lastWasSpace = false
        sentenceStart = false
        if (shiftState == 1) {
            shiftState = 0
            if (::keysContainer.isInitialized) updateShiftUi()
        }
        needSync = true
        if (::suggestionRow.isInitialized) scheduleRefresh()
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        // Our own edits report back within a few milliseconds; anything later is the person moving the
        // cursor, pasting, or the app changing the field, so the local word must be re-read.
        if (SystemClock.uptimeMillis() - lastOwnEdit > 150) {
            typedWord.setLength(0)
            previousWord = null
            lastWasSpace = false
            needSync = true
            scheduleRefresh()
        }
    }

    override fun onFinishInput() {
        ui.removeCallbacks(refreshRunnable)
        super.onFinishInput()
    }

    // ---------- sizes and colours (adapted to the phone) ----------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun applyPreferences() {
        appliedSignature = KeyboardPreferences.signature(this)
        val dark = KeyboardPreferences.dark(this)
        lightTheme = !dark
        keyColor = Color.parseColor(if (dark) "#3A3D43" else "#FFFFFF")
        specialColor = Color.parseColor(if (dark) "#2B2D32" else "#D4D8E0")
        accentColor = Color.parseColor(
            when (KeyboardPreferences.accent(this)) {
                "green" -> "#21865B"
                "purple" -> "#7952B3"
                "orange" -> "#D97724"
                "pink" -> "#C64F83"
                "red" -> "#D93636"
                else -> "#3D6DF2"
            }
        )
        textColor = if (lightTheme) Color.parseColor("#20232A") else Color.WHITE

        val dm = resources.displayMetrics
        val widthDp = dm.widthPixels / dm.density
        val heightDp = dm.heightPixels / dm.density
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val wanted = KeyboardPreferences.keySize(this) * KeyboardPreferences.heightScale(this)
        // The keyboard may use about 46% of the screen height in portrait and 60% in landscape.
        val share = if (landscape) 0.60f else 0.46f
        val capByScreen = (heightDp * share - 36f) / 5.7f
        val k = minOf(wanted, capByScreen, 58f).coerceAtLeast(24f)
        keyHeight = k.toInt()
        digitHeight = (k * 0.8f).toInt()
        suggestionHeight = (k * 0.9f).toInt()

        // Very wide screens (tablets, unfolded foldables): keep the keys a comfortable size.
        val usable = minOf(widthDp, 780f)
        sidePaddingDp = 3 + ((widthDp - usable) / 2f).toInt()
        letterSp = ((usable - 8f) / 12f * 0.6f).coerceIn(13f, 21f)

        suggestionsEnabled = KeyboardPreferences.suggestions(this)
        hapticOn = KeyboardPreferences.haptic(this)
        soundOn = KeyboardPreferences.sound(this)
        mode = when (KeyboardPreferences.defaultMode(this)) {
            "ARABIC" -> Mode.ARABIC
            "ORKHON" -> Mode.ORKHON
            else -> Mode.LATIN
        }
        letterMode = mode
        shiftState = 0
    }

    // ---------- building keys ----------

    private fun newLine(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.HORIZONTAL
        return l
    }

    private fun vertical(): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        return l
    }

    private fun LinearLayout.addKey(v: View, weight: Float = 1f, heightDp: Int = keyHeight) {
        val lp = LinearLayout.LayoutParams(0, dp(heightDp), weight)
        lp.setMargins(dp(2), dp(2), dp(2), dp(2))
        addView(v, lp)
    }

    private fun feedback(v: View) {
        if (hapticOn) v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (soundOn) audio?.playSoundEffect(AudioManager.FX_KEYPRESS_STANDARD, -1f)
    }

    private fun makeBg(color: Int): RippleDrawable {
        val shape = GradientDrawable()
        shape.cornerRadius = dp(6).toFloat()
        shape.setColor(color)
        val ripple = if (lightTheme) Color.argb(60, 0, 0, 0) else Color.argb(90, 255, 255, 255)
        return RippleDrawable(ColorStateList.valueOf(ripple), shape, null)
    }

    private fun keyButton(label: String, sp: Float, color: Int, desc: String? = null): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        if (desc != null) b.contentDescription = desc
        b.setTextColor(if (lightTheme && color != accentColor) Color.parseColor("#20232A") else Color.WHITE)
        // dip, not sp: key labels must not grow with the phone's font-size setting.
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp)
        b.includeFontPadding = false
        b.setPadding(0, 0, 0, 0)
        b.minWidth = 0
        b.minimumWidth = 0
        b.minHeight = 0
        b.minimumHeight = 0
        b.stateListAnimator = null
        b.background = makeBg(color)
        return b
    }

    /**
     * Acts on finger-down. With [repeat] it keeps firing while held (backspace). The click listener
     * only runs for accessibility services (TalkBack "activate"); real touches are consumed here.
     */
    private fun pressable(
        b: Button,
        repeat: Boolean = false,
        alternates: List<String>? = null,
        base: String = "",
        action: () -> Unit
    ): Button {
        val repeater = object : Runnable {
            override fun run() {
                action()
                ui.postDelayed(this, 50)
            }
        }
        val altRunner = Runnable { if (alternates != null) showAlternates(base, alternates) }
        b.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    feedback(v)
                    action()
                    if (repeat) ui.postDelayed(repeater, 380)
                    if (alternates != null) ui.postDelayed(altRunner, 380)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    if (repeat) ui.removeCallbacks(repeater)
                    if (alternates != null) ui.removeCallbacks(altRunner)
                }
            }
            true
        }
        b.setOnClickListener { action() }
        return b
    }

    private fun key(
        label: String, sp: Float, color: Int, desc: String? = null,
        alternates: List<String>? = null, base: String = "", action: () -> Unit
    ): Button = pressable(keyButton(label, sp, color, desc), false, alternates, base, action)

    private fun spaceLabel(m: Mode): String = when (m) {
        Mode.LATIN -> "T\u00FCrkc\u0259"
        Mode.ARABIC -> "\u062A\u0648\u0631\u06A9\u062C\u0647"
        Mode.ORKHON -> "Orxon"
        else -> ""
    }

    private fun letterLabel(m: Mode): String = when (m) {
        Mode.LATIN -> "T\u00FCrkc\u0259"
        Mode.ARABIC -> "\u062A\u0648\u0631\u06A9\u062C\u0647"
        Mode.ORKHON -> "Orxon"
        else -> "ABC"
    }

    private fun globeKey(): Button {
        val b = key("\uD83C\uDF10", 16f, specialColor, "Switch keyboard") { switchKeyboard() }
        b.setOnLongClickListener {
            showKeyboardPicker()
            true
        }
        return b
    }

    private fun switchKeyboard() {
        val switched = try {
            switchToNextInputMethod(false)
        } catch (e: Exception) {
            false
        }
        if (!switched) showKeyboardPicker()
    }

    private fun showKeyboardPicker() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showInputMethodPicker()
    }

    private fun buildSuggestionRow() {
        suggestionRow.removeAllViews()
        suggestionViews.clear()
        val visibility = if (suggestionsEnabled) View.VISIBLE else View.INVISIBLE
        suggestionRow.addKey(key("\u21C4", 18f, accentColor, "Convert script") { convertSelectionOrWord(false) }, 1f, suggestionHeight)
        repeat(3) {
            val b = keyButton("", 15f, specialColor)
            pressable(b) { pickSuggestion(b) }
            b.visibility = visibility
            b.isEnabled = false
            b.alpha = 0.4f
            suggestionViews.add(b)
            suggestionRow.addKey(b, 2f, suggestionHeight)
        }
        suggestionRow.addKey(key("Ork", 13f, accentColor, "Convert to Old Turkic") { convertSelectionOrWord(true) }, 1f, suggestionHeight)
    }

    /** Other forms of a key, shown in the top strip after a long press (tap one to replace the letter). */
    private fun alternatesFor(g: String, m: Mode): List<String>? {
        if (m == Mode.ARABIC) {
            return when (g) {
                "\u0627" -> listOf("\u0622", "\u06D5", "\u0626", "\u0623")
                "\u06CC" -> listOf("\u064A", "\u0649", "\u0626")
                "\u0648" -> listOf("\u06C7", "\u06C6", "\u06CB", "\u0624")
                "\u0647" -> listOf("\u06D5", "\u06BE", "\u0629")
                "\u06A9" -> listOf("\u0643")
                else -> null
            }
        }
        return null
    }

    private fun punctuationAlternates(m: Mode): List<String> =
        if (m == Mode.ARABIC) listOf("\u060C", "\u061B", "\u061F", ":", "!", "\"", "\u00AB", "\u00BB")
        else listOf(",", "!", "?", ":", ";", "'", "\"", "-")

    private fun showAlternates(base: String, alts: List<String>) {
        showStrip(alts, 20f) { replaceWithAlternate(base, it) }
    }

    /** Fills the top strip with choices (a long-press popup or a list of readings); the next edit restores it. */
    private fun showStrip(options: List<String>, sp: Float, onPick: (String) -> Unit) {
        if (options.isEmpty() || !::suggestionRow.isInitialized) return
        altActive = true
        altShownAt = SystemClock.uptimeMillis()
        suggestionRow.removeAllViews()
        suggestionViews.clear()
        for (o in options) {
            // a lone combining mark (fatha, kasra, ...) is shown on a tatweel so that it is visible
            val label = if (o.length == 1 && Character.getType(o[0]) == Character.NON_SPACING_MARK.toInt()) "\u0640" + o else o
            suggestionRow.addKey(key(label, sp, accentColor) { onPick(o) }, 1f, suggestionHeight)
        }
    }

    private fun replaceWithAlternate(base: String, alt: String) {
        val ic = currentInputConnection ?: return
        lastOwnEdit = SystemClock.uptimeMillis()
        if (base.isNotEmpty()) {
            ic.deleteSurroundingText(base.length, 0)
            val n = typedWord.length
            if (typedWord.endsWith(base)) typedWord.setLength(n - base.length)
        }
        typeText(alt)
    }

    private fun setMode(m: Mode) {
        mode = m
        if (m in letterModes) letterMode = m
        if (m != Mode.LATIN) shiftState = if (shiftState == 2) 2 else 0
        renderKeys()
        scheduleRefresh()
    }

    private fun renderKeys() {
        keysContainer.removeAllViews()
        val view: LinearLayout = if (mode == Mode.CLIPBOARD) buildClipboardPanel() else panelCache.getOrPut(mode) { buildPanel(mode) }
        (view.parent as? ViewGroup)?.removeView(view)
        keysContainer.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        if (mode == Mode.LATIN) updateShiftUi()
    }

    private fun buildPanel(m: Mode): LinearLayout = when (m) {
        Mode.SYMBOLS -> buildSymbolPanel()
        Mode.EMOJI -> buildEmojiPanel()
        Mode.NUMBER -> buildNumberPanel()
        else -> buildLetterPanel(m)
    }

    private fun buildLetterPanel(m: Mode): LinearLayout {
        val panel = vertical()
        val rows: List<List<String>> = when (m) {
            Mode.ARABIC -> KeyboardLayouts.arabicRows
            Mode.ORKHON -> KeyboardLayouts.orkhonRows
            else -> KeyboardLayouts.latinRows
        }
        val digitKeys = if (m == Mode.ARABIC) KeyboardLayouts.arabicDigits else KeyboardLayouts.digits
        val digitLine = newLine()
        for (g in digitKeys) digitLine.addKey(key(g, 17f, keyColor) { typeText(g) }, 1f, digitHeight)
        panel.addView(digitLine)
        for (row in rows) {
            val line = newLine()
            for (g in row) {
                val sp = if (m == Mode.ORKHON) 22f else letterSp
                val b = keyButton(g, sp, keyColor)
                b.tag = g
                pressable(b, false, alternatesFor(g, m), g) { typeText(if (m == Mode.LATIN) letterOutput(g) else g) }
                if (m == Mode.ORKHON && KeyboardPreferences.orkhonFont(this)) orkhonTypeface?.let { b.typeface = it }
                if (m == Mode.LATIN) letterKeys.add(b)
                line.addKey(b, 1f, keyHeight)
            }
            panel.addView(line)
        }
        panel.addView(letterBottomRow(m))
        return panel
    }

    private fun letterOutput(base: String): String = if (shiftState > 0) base.uppercase(az) else base

    private fun letterBottomRow(m: Mode): LinearLayout {
        val line = newLine()
        val next = letterModes[(letterModes.indexOf(m) + 1) % letterModes.size]
        line.addKey(key(letterLabel(next), 11f, specialColor, "Switch layout") { setMode(next) }, 1.6f)
        line.addKey(key("?#", 13f, specialColor, "Symbols") { setMode(Mode.SYMBOLS) }, 1f)
        line.addKey(globeKey(), 1f)
        if (m == Mode.LATIN) {
            val shift = key("\u21E7", 18f, specialColor, "Shift") { onShiftTap() }
            shiftButton = shift
            line.addKey(shift, 1f)
        }
        val comma = when (m) {
            Mode.ARABIC -> "\u060C"
            Mode.ORKHON -> ":"
            else -> ","
        }
        line.addKey(key(comma, 18f, specialColor) { typeText(comma) }, 1f)
        if (m == Mode.ARABIC) {
            line.addKey(key("ZWNJ", 10f, specialColor, "Zero width non-joiner",
                listOf("\u064E", "\u0650", "\u064F", "\u0652", "\u0651"), "\u200C") { typeText("\u200C") }, 1.2f)
        }
        line.addKey(spaceKey(spaceLabel(m)), if (m == Mode.ARABIC) 1.8f else 2.4f)
        addTrailingKeys(line, m)
        return line
    }

    private fun addTrailingKeys(line: LinearLayout, m: Mode? = null) {
        val alts = if (m == null) null else punctuationAlternates(m)
        line.addKey(key(".", 18f, specialColor, null, alts, ".") { typeText(".") }, 1f)
        line.addKey(pressable(keyButton("\u232B", 18f, specialColor, "Backspace"), true) { backspace() }, 1.3f)
        line.addKey(key("\u23CE", 18f, accentColor, "Enter") { enter() }, 1.3f)
    }

    private fun buildSymbolPanel(): LinearLayout {
        val panel = vertical()
        val digitLine = newLine()
        for (g in KeyboardLayouts.digits) digitLine.addKey(key(g, 17f, keyColor) { typeText(g) }, 1f, digitHeight)
        panel.addView(digitLine)
        for (row in KeyboardLayouts.symbolRows) {
            val line = newLine()
            for (g in row) line.addKey(key(g, letterSp, keyColor) { typeText(g) }, 1f, keyHeight)
            panel.addView(line)
        }
        val bottom = newLine()
        bottom.addKey(key(letterLabel(letterMode), 11f, specialColor, "Letters") { setMode(letterMode) }, 1.3f)
        bottom.addKey(key("\uD83D\uDE00", 16f, specialColor, "Emoji") { setMode(Mode.EMOJI) }, 1f)
        bottom.addKey(key("\uD83D\uDCCB", 16f, specialColor, "Clipboard") { setMode(Mode.CLIPBOARD) }, 1f)
        bottom.addKey(globeKey(), 1f)
        bottom.addKey(spaceKey(""), 2.6f)
        addTrailingKeys(bottom)
        panel.addView(bottom)
        return panel
    }

    private fun buildNumberPanel(): LinearLayout {
        val panel = vertical()
        val h = (keyHeight * 1.15f).toInt()
        val rows = listOf(listOf("1", "2", "3", "-"), listOf("4", "5", "6", "."), listOf("7", "8", "9", "/"))
        for (r in rows) {
            val line = newLine()
            for (g in r) line.addKey(key(g, 22f, keyColor) { typeText(g) }, 1f, h)
            panel.addView(line)
        }
        val last = newLine()
        last.addKey(key(letterLabel(letterMode), 11f, specialColor, "Letters") { setMode(letterMode) }, 1f, h)
        last.addKey(key("+", 20f, specialColor) { typeText("+") }, 1f, h)
        last.addKey(key("0", 22f, keyColor) { typeText("0") }, 1.6f, h)
        last.addKey(key(",", 20f, specialColor) { typeText(",") }, 1f, h)
        last.addKey(pressable(keyButton("\u232B", 20f, specialColor, "Backspace"), true) { backspace() }, 1f, h)
        last.addKey(key("\u23CE", 20f, accentColor, "Enter") { enter() }, 1f, h)
        panel.addView(last)
        return panel
    }

    /** Number, phone and date fields get a number pad; everything else gets the letter keyboard back. */
    private fun applyFieldMode() {
        if (!::keysContainer.isInitialized) return
        if (numericField && mode != Mode.NUMBER) setMode(Mode.NUMBER)
        else if (!numericField && mode == Mode.NUMBER) setMode(letterMode)
    }

    private fun bottomForPanels(): LinearLayout {
        val bottom = newLine()
        bottom.addKey(key(letterLabel(letterMode), 11f, specialColor, "Letters") { setMode(letterMode) }, 1.3f)
        bottom.addKey(key("?#", 13f, specialColor, "Symbols") { setMode(Mode.SYMBOLS) }, 1f)
        bottom.addKey(key("\uD83D\uDCCB", 16f, specialColor, "Clipboard") { setMode(Mode.CLIPBOARD) }, 1f)
        bottom.addKey(globeKey(), 1f)
        bottom.addKey(spaceKey(""), 2.6f)
        addTrailingKeys(bottom)
        return bottom
    }

    // ---------- emoji ----------

    private fun loadRecents(): List<String> {
        val raw = getSharedPreferences("turkan_recents", Context.MODE_PRIVATE).getString("emoji", "") ?: ""
        return raw.split(" ").filter { it.isNotEmpty() }
    }

    private fun addRecent(e: String) {
        val list = ArrayList(loadRecents())
        list.remove(e)
        list.add(0, e)
        while (list.size > 32) list.removeAt(list.size - 1)
        getSharedPreferences("turkan_recents", Context.MODE_PRIVATE).edit().putString("emoji", list.joinToString(" ")).apply()
    }

    private fun typeEmoji(e: String) {
        typeText(e)
        addRecent(e)
    }

    private fun fillEmojiGrid(grid: LinearLayout, list: List<String>) {
        grid.removeAllViews()
        var i = 0
        while (i < list.size) {
            val row = newLine()
            for (c in 0 until 8) {
                val e = list.getOrNull(i + c)
                val cell = TextView(this)
                cell.gravity = Gravity.CENTER
                cell.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f)
                if (e != null) {
                    cell.text = e
                    cell.setOnClickListener {
                        feedback(it)
                        typeEmoji(e)
                    }
                }
                row.addView(cell, LinearLayout.LayoutParams(0, dp(keyHeight + 4), 1f))
            }
            grid.addView(row)
            i += 8
        }
    }

    private fun buildEmojiPanel(): LinearLayout {
        val panel = vertical()
        val tabs = newLine()
        val grid = vertical()
        val scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(grid)
        val categories = ArrayList<Pair<String, () -> List<String>>>()
        categories.add("\uD83D\uDD58" to { loadRecents() })
        for ((icon, list) in KeyboardLayouts.emojiCategories) categories.add(icon to { list })
        val tabViews = ArrayList<TextView>()
        fun show(index: Int) {
            for (i in tabViews.indices) tabViews[i].alpha = if (i == index) 1f else 0.45f
            fillEmojiGrid(grid, categories[index].second())
            scroll.scrollTo(0, 0)
        }
        for (i in categories.indices) {
            val t = keyButton(categories[i].first, 15f, specialColor)
            t.setOnClickListener { show(i) }
            tabViews.add(t)
            tabs.addKey(t, 1f, digitHeight)
        }
        panel.addView(tabs)
        panel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(keyHeight * 3 + 12)))
        panel.addView(bottomForPanels())
        show(if (loadRecents().isEmpty()) 1 else 0)
        return panel
    }

    // ---------- clipboard panel ----------

    private fun buildClipboardPanel(): LinearLayout {
        val panel = vertical()
        val ar = KeyboardPreferences.uiArabic(this)
        val head = newLine()
        val title = TextView(this)
        title.text = if (ar) "\u0645\u0628\u0627\u062F\u0644\u0647 \u0628\u0648\u0641\u0626\u0631\u06CC" else "M\u00FCbadil\u0259 buferi"
        title.setTextColor(textColor)
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
        title.setTypeface(title.typeface, Typeface.BOLD)
        title.gravity = Gravity.CENTER_VERTICAL
        title.setPadding(dp(8), 0, dp(8), 0)
        head.addView(title, LinearLayout.LayoutParams(0, dp(digitHeight), 1f))
        val clear = key(if (ar) "\u062A\u0645\u06CC\u0632\u0644\u0647" else "T\u0259mizl\u0259", 13f, specialColor) {
            ClipboardHistory.clearUnpinned()
            renderKeys()
        }
        head.addKey(clear, 1.2f, digitHeight)
        panel.addView(head)

        val list = vertical()
        val items = ClipboardHistory.all()
        if (items.isEmpty()) {
            val hint = TextView(this)
            hint.text = if (ar) "\u0647\u0644\u0647 \u0647\u0626\u0686 \u0646\u0647 \u06A9\u0648\u067E\u06CC\u0627 \u0627\u0626\u062F\u06CC\u0644\u0645\u0647\u06CC\u0628" else "H\u0259l\u0259 he\u00E7 n\u0259 kopyalanmay\u0131b"
            hint.setTextColor(textColor)
            hint.alpha = 0.6f
            hint.gravity = Gravity.CENTER
            hint.setPadding(dp(8), dp(24), dp(8), dp(24))
            list.addView(hint)
        }
        for (clip in items) {
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            list.addView(clipRow(clip), lp)
        }
        val scroll = ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(list)
        panel.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(keyHeight * 3 + 12)))
        panel.addView(bottomForPanels())
        return panel
    }

    /** One clipboard entry: tap the text to paste it, pin keeps it (saved on the device), x removes it. */
    private fun clipRow(clip: String): LinearLayout {
        val row = newLine()
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = makeBg(keyColor)
        val tv = TextView(this)
        tv.text = clip.trim().take(160)
        tv.maxLines = 2
        tv.ellipsize = TextUtils.TruncateAt.END
        tv.setTextColor(textColor)
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        tv.setPadding(dp(12), dp(8), dp(8), dp(8))
        tv.setOnClickListener {
            feedback(it)
            typeText(clip)
            setMode(letterMode)
        }
        row.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val pinned = ClipboardHistory.isPinned(clip)
        val pin = TextView(this)
        pin.text = "\uD83D\uDCCC"
        pin.gravity = Gravity.CENTER
        pin.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
        pin.alpha = if (pinned) 1f else 0.35f
        pin.contentDescription = "Pin"
        pin.setOnClickListener {
            ClipboardHistory.togglePin(clip)
            savePins()
            renderKeys()
        }
        row.addView(pin, LinearLayout.LayoutParams(dp(40), dp(40)))
        val del = TextView(this)
        del.text = "\u2715"
        del.gravity = Gravity.CENTER
        del.setTextColor(textColor)
        del.alpha = 0.7f
        del.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
        del.contentDescription = "Delete"
        del.setOnClickListener {
            ClipboardHistory.remove(clip)
            savePins()
            renderKeys()
        }
        row.addView(del, LinearLayout.LayoutParams(dp(40), dp(40)))
        return row
    }

    private fun loadPins(): List<String> {
        val raw = getSharedPreferences("turkan_pins", Context.MODE_PRIVATE).getString("p", "") ?: ""
        return raw.split("\u0001").filter { it.isNotEmpty() }
    }

    private fun savePins() {
        getSharedPreferences("turkan_pins", Context.MODE_PRIVATE).edit()
            .putString("p", ClipboardHistory.pinnedList().joinToString("\u0001")).apply()
    }

    private fun captureClip() {
        try {
            val cm = clipboard ?: return
            val clip = cm.primaryClip ?: return
            if (clip.itemCount == 0) return
            if (Build.VERSION.SDK_INT >= 33 &&
                clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return
            val text = clip.getItemAt(0).coerceToText(this)?.toString() ?: return
            if (text.isBlank() || text.length > 4000) return
            if (ClipboardHistory.all().firstOrNull() != text) {
                ClipboardHistory.add(text)
                scheduleRefresh()
            }
        } catch (e: Exception) {
            // Clipboard access can be refused by the system; the keyboard works without it.
        }
    }

    // ---------- shift ----------

    private fun onShiftTap() {
        val now = SystemClock.uptimeMillis()
        shiftState = when {
            shiftState == 0 -> 1
            shiftState == 1 && now - lastShiftTap < 350 -> 2
            else -> 0
        }
        lastShiftTap = now
        updateShiftUi()
    }

    private fun updateShiftUi() {
        val up = shiftState > 0
        for (b in letterKeys) {
            val base = b.tag as String
            b.text = if (up) base.uppercase(az) else base
        }
        shiftButton?.let {
            it.text = if (shiftState == 2) "\u21EA" else "\u21E7"
            it.background = makeBg(if (shiftState > 0) accentColor else specialColor)
        }
    }

    private fun maybeAutoShift() {
        if (mode == Mode.LATIN && autoCapEnabled && sentenceStart && shiftState == 0) {
            shiftState = 1
            updateShiftUi()
        }
    }

    // ---------- the space bar (also moves the cursor when swiped) ----------

    private fun spaceKey(label: String): Button {
        val b = keyButton(label, 12f, keyColor, "Space")
        val step = dp(14).toFloat()
        var lastX = 0f
        var moved = false
        b.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = e.x
                    moved = false
                    v.isPressed = true
                    feedback(v)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - lastX
                    if (abs(dx) >= step) {
                        moved = true
                        sendDownUpKeyEvents(if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
                        lastX = e.x
                        typedWord.setLength(0)
                        previousWord = null
                        needSync = true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    if (!moved) space() else scheduleRefresh()
                }
                MotionEvent.ACTION_CANCEL -> v.isPressed = false
            }
            true
        }
        b.setOnClickListener { space() }
        return b
    }

    // ---------- typing ----------

    private fun isWordChar(cp: Int): Boolean =
        Character.isLetter(cp) || cp == 0x200C || Character.getType(cp) == Character.NON_SPACING_MARK.toInt()

    private fun isWordText(t: String): Boolean {
        if (t.isEmpty()) return false
        var i = 0
        while (i < t.length) {
            val cp = t.codePointAt(i)
            if (!isWordChar(cp)) return false
            i += Character.charCount(cp)
        }
        return true
    }

    /** Ends the word being typed: teaches the suggester and remembers it as the previous word. */
    private fun endWord(sentenceEnd: Boolean) {
        if (typedWord.isNotEmpty()) {
            val w = typedWord.toString()
            if (!privateField) suggester.learn(w, previousWord)
            previousWord = if (sentenceEnd) null else w
            typedWord.setLength(0)
        } else if (sentenceEnd) {
            previousWord = null
        }
    }

    private fun typeText(t: String) {
        val ic = currentInputConnection ?: return
        lastOwnEdit = SystemClock.uptimeMillis()
        ic.commitText(t, 1)
        if (isWordText(t)) {
            typedWord.append(t)
            sentenceStart = false
            lastCharSentenceEnd = false
            lastWasSpace = false
        } else {
            val sentenceEnd = t == "." || t == "!" || t == "?" || t == "\u061F"
            endWord(sentenceEnd)
            lastCharSentenceEnd = sentenceEnd
            lastWasSpace = false
        }
        if (shiftState == 1) {
            shiftState = 0
            updateShiftUi()
        }
        scheduleRefresh()
    }

    private fun space() {
        val ic = currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()
        lastOwnEdit = now
        if (smartPunctuation && lastWasSpace && wordBeforeSpace && now - lastSpaceTime < 450) {
            // Double space -> ". "
            ic.deleteSurroundingText(1, 0)
            ic.commitText(". ", 1)
            lastWasSpace = false
            sentenceStart = true
            lastCharSentenceEnd = false
            previousWord = null
        } else {
            val hadWord = typedWord.isNotEmpty()
            endWord(false)
            ic.commitText(" ", 1)
            wordBeforeSpace = hadWord || (lastWasSpace && wordBeforeSpace)
            lastWasSpace = true
            lastSpaceTime = now
            if (lastCharSentenceEnd) {
                sentenceStart = true
                lastCharSentenceEnd = false
            }
        }
        maybeAutoShift()
        scheduleRefresh()
    }

    private fun backspace() {
        lastOwnEdit = SystemClock.uptimeMillis()
        // A key event deletes the selection if there is one, otherwise the previous character.
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        lastWasSpace = false
        val n = typedWord.length
        if (n > 0) {
            typedWord.setLength(n - Character.charCount(typedWord.codePointBefore(n)))
        } else {
            needSync = true // went back across a word boundary: re-read the editor once
        }
        scheduleRefresh()
    }

    private fun enter() {
        val ic = currentInputConnection ?: return
        lastOwnEdit = SystemClock.uptimeMillis()
        val options = currentInputEditorInfo?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        val noEnterAction = (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        endWord(true)
        if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED && !noEnterAction) {
            ic.performEditorAction(action)
            needSync = true
        } else {
            ic.commitText("\n", 1)
            sentenceStart = true
        }
        lastWasSpace = false
        lastCharSentenceEnd = false
        maybeAutoShift()
        scheduleRefresh()
    }

    // ---------- suggestions ----------

    /** Trailing run of letters (code-point aware, so Old Turkic letters count too) and ZWNJ. */
    private fun trailingWord(s: String): String {
        var i = s.length
        while (i > 0) {
            val c = s.codePointBefore(i)
            if (!isWordChar(c)) break
            i -= Character.charCount(c)
        }
        return s.substring(i)
    }

    /** One editor read to learn the word and previous word around the cursor (not done per key). */
    private fun syncFromEditor() {
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(60, 0)?.toString() ?: ""
        val current = trailingWord(before)
        typedWord.setLength(0)
        typedWord.append(current)
        previousWord = trailingWord(before.dropLast(current.length).trimEnd()).ifEmpty { null }
        lastWasSpace = false
        lastCharSentenceEnd = false
        needSync = false
        if (autoCapEnabled) {
            val caps = ic.getCursorCapsMode(currentInputEditorInfo?.inputType ?: 0)
            sentenceStart = caps != 0 && current.isEmpty()
            maybeAutoShift()
        }
    }

    private fun scheduleRefresh() {
        ui.removeCallbacks(refreshRunnable)
        ui.postDelayed(refreshRunnable, 40)
    }

    private fun refreshNow() {
        if (!::suggestionRow.isInitialized) return
        if (altActive && SystemClock.uptimeMillis() - altShownAt > 700) {
            altActive = false
            buildSuggestionRow()
        }
        val enabled = suggestionsEnabled && !privateField && (mode == Mode.LATIN || mode == Mode.ARABIC)
        if (needSync && currentInputConnection != null) syncFromEditor()
        val generation = ++suggestGeneration
        if (!enabled) {
            showSuggestions(emptyList())
            return
        }
        val word = typedWord.toString()
        val previous = previousWord
        val arabic = mode == Mode.ARABIC
        try {
            worker?.execute {
                val list = suggester.suggest(word, arabic, previousWord = previous)
                ui.post { if (generation == suggestGeneration) showSuggestions(list) }
            }
        } catch (e: Exception) {
            // The service is shutting down.
        }
    }

    private fun showSuggestions(list: List<String>) {
        val clip = if (list.isEmpty() && typedWord.isEmpty() && !privateField && suggestionsEnabled) ClipboardHistory.recent(90_000) else null
        for ((i, b) in suggestionViews.withIndex()) {
            val s = list.getOrNull(i)
            b.tag = null
            if (s != null) {
                b.text = s
                b.isEnabled = true
                b.alpha = 1f
            } else if (clip != null && i == 1) {
                b.text = "\uD83D\uDCCB " + clip.trim().replace('\n', ' ').take(14)
                b.tag = clip
                b.isEnabled = true
                b.alpha = 1f
            } else {
                b.text = ""
                b.isEnabled = false
                b.alpha = 0.4f
            }
        }
    }

    private fun pickSuggestion(b: Button) {
        val ic = currentInputConnection ?: return
        lastOwnEdit = SystemClock.uptimeMillis()
        val clip = b.tag as? String
        if (clip != null) {
            ic.commitText(clip, 1)
            ClipboardHistory.remove(clip)
            ClipboardHistory.add(clip)
            needSync = true
            scheduleRefresh()
            return
        }
        val s = b.text.toString()
        if (s.isEmpty()) return
        if (needSync) syncFromEditor()
        val previous = previousWord
        ic.deleteSurroundingTextInCodePoints(typedWord.codePointCount(0, typedWord.length), 0)
        ic.commitText("$s ", 1)
        if (!privateField) suggester.learn(s, previous)
        typedWord.setLength(0)
        previousWord = s
        lastWasSpace = true
        lastSpaceTime = SystemClock.uptimeMillis()
        wordBeforeSpace = true
        scheduleRefresh()
    }

    // ---------- conversion ----------

    // ---------- conversion ----------

    private fun loadReadings() {
        personalReadings.clear()
        val raw = getSharedPreferences("turkan_readings", Context.MODE_PRIVATE).getString("r", "") ?: ""
        for (line in raw.split("\n")) {
            val tab = line.indexOf('\t')
            if (tab > 0) personalReadings[line.substring(0, tab)] = line.substring(tab + 1)
        }
    }

    /** Remembers the Latin reading the person chose for an Arabic-script word (kept on the device). */
    private fun rememberReading(arabicWord: String, latin: String) {
        val key = ScriptConverter.readingKey(arabicWord)
        if (key.isEmpty() || latin.isEmpty()) return
        if (personalReadings.size > 3000) personalReadings.clear()
        personalReadings[key] = latin
        val text = personalReadings.entries.joinToString("\n") { it.key + "\t" + it.value }
        getSharedPreferences("turkan_readings", Context.MODE_PRIVATE).edit().putString("r", text).apply()
        if (!privateField) suggester.learn(latin, null)
    }

    /** "⇄": Old Turkic -> Latin, otherwise Latin <-> Arabic script (reads everyday Arabic spelling). */
    private fun smartConvert(s: String): String =
        if (OrkhonConverter.containsOrkhon(s)) OrkhonConverter.toLatin(s)
        else ScriptConverter.convertSmart(s, suggester.lexiconWithLearned() ?: suggester.lexicon, personalReadings)

    private fun currentWordBefore(): String? {
        val before = currentInputConnection?.getTextBeforeCursor(80, 0)?.toString() ?: return null
        val w = trailingWord(before)
        return if (w.isEmpty()) null else w
    }

    /** Offers the other possible readings of the word just converted; picking one corrects and remembers it. */
    private fun showReadings(arabicWord: String, current: String, candidates: List<String>) {
        showStrip(candidates, 15f) { picked ->
            val ic = currentInputConnection
            if (ic != null) {
                lastOwnEdit = SystemClock.uptimeMillis()
                ic.deleteSurroundingText(current.length, 0)
                ic.commitText(picked, 1)
                rememberReading(arabicWord, picked)
                needSync = true
                scheduleRefresh()
            }
        }
    }

    /** Converts the selected text, or the word before the cursor if nothing is selected. */
    private fun convertSelectionOrWord(toOrkhon: Boolean) {
        val ic = currentInputConnection ?: return
        loadReadings()
        val convert: (String) -> String =
            if (toOrkhon) { s -> OrkhonConverter.convert(s) } else { s -> smartConvert(s) }
        lastOwnEdit = SystemClock.uptimeMillis()
        val sel = ic.getSelectedText(0)
        if (!sel.isNullOrEmpty()) {
            ic.commitText(convert(sel.toString()), 1)
            needSync = true
            scheduleRefresh()
            return
        }
        val w = currentWordBefore() ?: return
        ic.deleteSurroundingText(w.length, 0)
        val converted = convert(w)
        ic.commitText(converted, 1)
        needSync = true
        if (!toOrkhon && ScriptConverter.containsArabic(w) && !OrkhonConverter.containsOrkhon(w)) {
            val options = ScriptConverter.readingCandidates(
                w, suggester.lexiconWithLearned() ?: suggester.lexicon, personalReadings
            )
            if (options.size > 1) {
                showReadings(w, converted, options)
                return // the strip stays until the next edit
            }
        }
        scheduleRefresh()
    }
}
