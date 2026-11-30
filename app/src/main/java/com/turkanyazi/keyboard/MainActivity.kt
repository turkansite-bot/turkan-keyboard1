package com.turkanyazi.keyboard

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * Setup screen (enable + pick the keyboard), keyboard settings (saved automatically) and an
 * offline Orkhon / Arabic-script name converter. Plain Views, no extra libraries.
 */
class MainActivity : Activity() {

    private class StepViews(val row: LinearLayout, val badge: TextView, val btn: TextView)

    /** True when the screen is shown in Arabic script (Türkcə / تورکجه switch at the top). */
    private var arUi = true
    private fun tr(latin: String, arabic: String): String = if (arUi) arabic else latin
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    // palette (set in initColors)
    private var cBg = 0
    private var cCard = 0
    private var cText = 0
    private var cSub = 0
    private var cField = 0
    private var cPrimary = 0
    private var cPrimaryText = 0
    private var cPrimarySoft = 0
    private var cOk = 0
    private var cOff = 0
    private var night = false

    // settings state (saved on every change)
    private var sDark = true
    private var sAccent = "blue"
    private var sKeySize = 40
    private var sHeight = 100
    private var sSuggestions = true
    private var sMode = "LATIN"
    private var sFont = true

    private lateinit var step1: StepViews
    private lateinit var step2: StepViews

    private fun accentHex(name: String): String = when (name) {
        "green" -> "#21865B"
        "purple" -> "#7952B3"
        "orange" -> "#D97724"
        "pink" -> "#C64F83"
        "red" -> "#D93636"
        else -> "#3D6DF2"
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        val r = (Color.red(a) * (1 - t) + Color.red(b) * t).toInt()
        val g = (Color.green(a) * (1 - t) + Color.green(b) * t).toInt()
        val bl = (Color.blue(a) * (1 - t) + Color.blue(b) * t).toInt()
        return Color.rgb(r, g, bl)
    }

    private fun initColors() {
        night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        cBg = Color.parseColor(if (night) "#121316" else "#F5F7F8")
        cCard = Color.parseColor(if (night) "#1C1E23" else "#FFFFFF")
        cText = Color.parseColor(if (night) "#ECEEF1" else "#16181D")
        cSub = Color.parseColor(if (night) "#98A0AB" else "#667085")
        cField = Color.parseColor(if (night) "#272A31" else "#EEF1F3")
        // The whole screen follows the keyboard's accent colour (blue, green, purple, orange, pink, red).
        cPrimary = Color.parseColor(accentHex(sAccent))
        cPrimaryText = if (night) mix(cPrimary, Color.WHITE, 0.45f) else mix(cPrimary, Color.BLACK, 0.12f)
        cPrimarySoft = if (night) mix(cPrimary, cCard, 0.78f) else mix(cPrimary, Color.WHITE, 0.86f)
        cOk = Color.parseColor("#1F9D61")
        cOff = Color.parseColor(if (night) "#454B55" else "#C9CFD6")
    }

    private fun loadState() {
        sDark = KeyboardPreferences.dark(this)
        sAccent = KeyboardPreferences.accent(this)
        sKeySize = KeyboardPreferences.keySize(this)
        sHeight = KeyboardPreferences.heightPercent(this)
        sSuggestions = KeyboardPreferences.suggestions(this)
        sMode = KeyboardPreferences.defaultMode(this)
        sFont = KeyboardPreferences.orkhonFont(this)
    }

    private fun persist() {
        KeyboardPreferences.save(this, sDark, sAccent, sKeySize, sHeight, sSuggestions, sMode, sFont)
    }

    // ---------- small view helpers ----------

    private fun rounded(color: Int, radiusDp: Int): GradientDrawable {
        val g = GradientDrawable()
        g.setColor(color)
        g.cornerRadius = dp(radiusDp).toFloat()
        return g
    }

    private fun oval(color: Int, strokeColor: Int? = null): GradientDrawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.OVAL
        g.setColor(color)
        if (strokeColor != null) g.setStroke(dp(3), strokeColor)
        return g
    }

    private fun txt(text: String, sp: Float, color: Int, bold: Boolean): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        t.setTextColor(color)
        if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
        return t
    }

    private fun lp(w: Int, h: Int, top: Int = 0): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(w, h)
        p.topMargin = dp(top)
        return p
    }

    private fun card(): LinearLayout {
        val c = LinearLayout(this)
        c.orientation = LinearLayout.VERTICAL
        c.background = rounded(cCard, 22)
        c.setPadding(dp(18), dp(16), dp(18), dp(16))
        c.layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12)
        return c
    }

    private fun divider(): View {
        val v = View(this)
        v.setBackgroundColor(cField)
        v.layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1), 4)
        return v
    }

    private fun stylePill(t: TextView, filled: Boolean) {
        t.setTextColor(if (filled) Color.WHITE else cPrimaryText)
        t.background = rounded(if (filled) cPrimary else cPrimarySoft, 100)
    }

    private fun pill(text: String, filled: Boolean, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        t.setTypeface(t.typeface, Typeface.BOLD)
        t.gravity = Gravity.CENTER
        t.setPadding(dp(18), dp(10), dp(18), dp(10))
        stylePill(t, filled)
        t.isClickable = true
        t.setOnClickListener { onClick() }
        return t
    }

    private fun field(hint: String): EditText {
        val e = EditText(this)
        e.hint = hint
        e.setTextColor(cText)
        e.setHintTextColor(cSub)
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        e.background = rounded(cField, 14)
        e.setPadding(dp(14), dp(12), dp(14), dp(12))
        e.layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10)
        return e
    }

    private fun switchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(10), 0, dp(10))
        row.addView(txt(title, 16f, cText, false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(this)
        sw.isChecked = checked
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        sw.trackTintList = ColorStateList(states, intArrayOf(cPrimary, cOff))
        sw.thumbTintList = ColorStateList(states, intArrayOf(Color.WHITE, Color.WHITE))
        sw.setOnCheckedChangeListener { _, v -> onChange(v) }
        row.addView(sw)
        return row
    }

    private fun sliderRow(title: String, min: Int, max: Int, current: Int,
                          fmt: (Int) -> String, onChange: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(0, dp(10), 0, dp(4))
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.addView(txt(title, 16f, cText, false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val value = txt(fmt(current), 14f, cPrimaryText, true)
        head.addView(value)
        box.addView(head)
        val sb = SeekBar(this)
        sb.max = max - min
        sb.progress = current - min
        sb.progressTintList = ColorStateList.valueOf(cPrimary)
        sb.progressBackgroundTintList = ColorStateList.valueOf(cOff)
        sb.thumbTintList = ColorStateList.valueOf(cPrimary)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                value.text = fmt(progress + min)
                if (fromUser) onChange(progress + min)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        box.addView(sb)
        return box
    }

    private fun segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(this)
        box.orientation = LinearLayout.HORIZONTAL
        box.background = rounded(cField, 100)
        box.setPadding(dp(4), dp(4), dp(4), dp(4))
        val views = ArrayList<TextView>()
        fun paint(sel: Int) {
            for (i in views.indices) {
                views[i].setTextColor(if (i == sel) Color.WHITE else cText)
                views[i].background = if (i == sel) rounded(cPrimary, 100) else null
            }
        }
        for (i in options.indices) {
            val v = txt(options[i], 14f, cText, true)
            v.gravity = Gravity.CENTER
            v.setPadding(dp(8), dp(10), dp(8), dp(10))
            v.setOnClickListener {
                paint(i)
                onSelect(i)
            }
            views.add(v)
            box.addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        paint(selected)
        box.layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 6)
        return box
    }

    private fun swatches(): LinearLayout {
        val colors = listOf("blue" to "#3D6DF2", "green" to "#21865B", "purple" to "#7952B3",
            "orange" to "#D97724", "pink" to "#C64F83", "red" to "#D93636")
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val dots = ArrayList<View>()
        fun paint(sel: String) {
            for (i in colors.indices) {
                val c = Color.parseColor(colors[i].second)
                dots[i].background = if (colors[i].first == sel) oval(c, cText) else oval(c)
            }
        }
        for (i in colors.indices) {
            val d = View(this)
            d.setOnClickListener {
                sAccent = colors[i].first
                persist()
                recreate() // the whole screen takes the new colour
            }
            dots.add(d)
            val p = LinearLayout.LayoutParams(dp(36), dp(36))
            p.marginEnd = dp(10)
            row.addView(d, p)
        }
        paint(sAccent)
        row.layoutParams = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 10)
        return row
    }

    private fun stepRow(num: String, title: String, hint: String, onClick: () -> Unit): StepViews {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(10), 0, dp(10))
        val badge = TextView(this)
        badge.text = num
        badge.gravity = Gravity.CENTER
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        badge.setTypeface(badge.typeface, Typeface.BOLD)
        row.addView(badge, LinearLayout.LayoutParams(dp(34), dp(34)))
        val texts = LinearLayout(this)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(txt(title, 16f, cText, true))
        texts.addView(txt(hint, 13f, cSub, false))
        val tp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        tp.marginStart = dp(12)
        tp.marginEnd = dp(12)
        row.addView(texts, tp)
        val btn = pill(tr("Aç", "آچ"), true, onClick)
        row.addView(btn)
        return StepViews(row, badge, btn)
    }

    private fun paintStep(s: StepViews, num: String, done: Boolean, current: Boolean) {
        if (done) {
            s.badge.text = "✓"
            s.badge.setTextColor(Color.WHITE)
            s.badge.background = oval(cOk)
        } else {
            s.badge.text = num
            s.badge.setTextColor(cPrimaryText)
            s.badge.background = oval(cPrimarySoft)
        }
        stylePill(s.btn, current)
    }

    private fun refreshSteps() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = try {
            imm.enabledInputMethodList.any { it.packageName == packageName }
        } catch (e: Exception) {
            false
        }
        val selected = try {
            Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.startsWith("$packageName/") == true
        } catch (e: Exception) {
            false
        }
        paintStep(step1, "1", enabled, !enabled)
        paintStep(step2, "2", selected, enabled && !selected)
    }

    override fun onResume() {
        super.onResume()
        refreshSteps()
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        arUi = KeyboardPreferences.uiArabic(this)
        loadState()
        initColors()
        val orkhonFont: Typeface? = try {
            Typeface.createFromAsset(assets, "fonts/NotoSansOldTurkic-Regular.ttf")
        } catch (e: Exception) {
            null
        }

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(16), dp(12), dp(16), dp(28))

        // ----- header -----
        val head = LinearLayout(this)
        head.orientation = LinearLayout.HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val titles = LinearLayout(this)
        titles.orientation = LinearLayout.VERTICAL
        titles.addView(txt("Türkan", 32f, cText, true))
        titles.addView(txt(tr("Azərbaycan türkcəsi klaviaturası", "آذربایجان تورکجه‌سی کیبوردو"), 14f, cSub, false))
        head.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(pill("Türkcə  ⇄  تورکجه", false) {
            KeyboardPreferences.setUiArabic(this, !arUi)
            recreate()
        })
        col.addView(head)

        // ----- setup -----
        val setup = card()
        setup.addView(txt(tr("Başlayaq", "باشلایاق"), 18f, cText, true))
        step1 = stepRow("1", tr("Klaviaturanı aktiv et", "کیبوردو فعال ائت"),
            tr("Ayarlarda TÜRKAN-ı yandır", "تنظیملرده TÜRKAN-ی یاندیر")) {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        step2 = stepRow("2", tr("Klaviaturanı seç", "کیبوردو سئچ"),
            tr("Yazanda klaviatura kimi seç", "یازاندا کیبورد کیمی سئچ")) {
            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        }
        setup.addView(step1.row)
        setup.addView(step2.row)
        setup.addView(field(tr("Burada yazıb yoxla", "بورادا یازیب یوخلا")))
        col.addView(setup)

        // ----- converter -----
        val conv = card()
        conv.addView(txt(tr("Orxon yazısına çevirici", "اورخون یازیسینا چئویریجی"), 18f, cText, true))
        val nameInput = field(tr("Latınla ad və ya cümlə yaz, məs. Təbriz", "لاتینله آد یا جومله یاز، مثلاً Təbriz"))
        conv.addView(nameInput)
        val outOrkhon = txt("", 34f, cText, false)
        if (orkhonFont != null) outOrkhon.typeface = orkhonFont
        outOrkhon.layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12)
        val outArabic = txt("", 24f, cPrimaryText, false)
        outArabic.layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 4)
        conv.addView(outOrkhon)
        conv.addView(outArabic)
        if (orkhonFont == null) {
            val note = txt(tr("Orxon yazısı kvadrat kimi görünsə, telefonunuzda uyğun şrift yoxdur.",
                "اورخون یازیسی کوادرات کیمی گؤرونسه، تلفونونوزدا اویغون فونت یوخدور."), 12f, cSub, false)
            note.layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 6)
            conv.addView(note)
        }
        nameInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val t = s?.toString().orEmpty()
                outOrkhon.text = OrkhonConverter.convert(t)
                outArabic.text = ScriptConverter.latinToArabic(t)
            }
        })
        val share = pill(tr("Paylaş", "پایلاش"), false) {
            val text = outOrkhon.text.toString() + "\n" + outArabic.text.toString()
            val send = Intent(Intent.ACTION_SEND)
            send.type = "text/plain"
            send.putExtra(Intent.EXTRA_TEXT, text)
            startActivity(Intent.createChooser(send, null))
        }
        share.layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12)
        conv.addView(share)
        col.addView(conv)

        // ----- settings (saved automatically) -----
        val set = card()
        set.addView(txt(tr("Klaviatura ayarları", "کیبورد تنظیملری"), 18f, cText, true))
        set.addView(switchRow(tr("Qaranlıq tema", "قارانلیق تم"), sDark) { sDark = it; persist() })
        set.addView(divider())
        set.addView(switchRow(tr("Söz təklifləri", "سؤز تکلیفلری"), sSuggestions) { sSuggestions = it; persist() })
        set.addView(divider())
        set.addView(switchRow(tr("Titrəmə", "تیترمه"), KeyboardPreferences.haptic(this)) { KeyboardPreferences.setHaptic(this, it) })
        set.addView(divider())
        set.addView(switchRow(tr("Düymə səsi", "دوگمه سسی"), KeyboardPreferences.sound(this)) { KeyboardPreferences.setSound(this, it) })
        set.addView(divider())
        set.addView(switchRow(tr("Orxon üçün xüsusi şrift (quraşdırılıbsa)", "اورخون اوچون خوصوصی فونت (قورولوبسا)"), sFont) { sFont = it; persist() })
        set.addView(divider())
        val accentTitle = txt(tr("Vurğu rəngi", "وورغو رنگی"), 16f, cText, false)
        accentTitle.layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12)
        set.addView(accentTitle)
        set.addView(swatches())
        val modeTitle = txt(tr("İlkin yazı", "ایلکین یازی"), 16f, cText, false)
        modeTitle.layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 16)
        set.addView(modeTitle)
        val modes = listOf("Türkcə" to "LATIN", "تورکجه" to "ARABIC", "Orxon" to "ORKHON")
        set.addView(segmented(modes.map { it.first }, modes.indexOfFirst { it.second == sMode }.coerceAtLeast(0)) {
            sMode = modes[it].second
            persist()
        })
        set.addView(sliderRow(tr("Düymə hündürlüyü", "دوگمه اوجالیغی"), 34, 52, sKeySize, { "$it dp" }) {
            sKeySize = it
            persist()
        })
        set.addView(sliderRow(tr("Klaviaturanın ölçüsü", "کیبوردون اؤلچوسو"), 80, 120, sHeight, { "$it%" }) {
            sHeight = it
            persist()
        })
        val auto = txt(tr("Dəyişikliklər avtomatik saxlanır; tətbiq üçün klaviaturanı yenidən aç.",
            "دییشیکلیکلر اوتوماتیک ساخلانیر؛ اعمال اولماسی اوچون کیبوردو یئنیدن آچ."), 12f, cSub, false)
        auto.layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12)
        set.addView(auto)
        col.addView(set)

        // ----- privacy -----
        val priv = card()
        priv.addView(txt(tr("Məxfilik", "مخفیلیک"), 18f, cText, true))
        val privText = txt(tr("İnternetsiz işləyir, heç bir məlumat göndərmir. Öyrənilmiş sözlər yalnız telefonunuzda qalır.",
            "اینترنتسیز ایشلییر، هئچ بیر معلومات گؤندرمز. اؤیرنیلمیش سؤزلر یالنیز تلفونونوزدا قالیر."), 14f, cSub, false)
        privText.layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 6)
        priv.addView(privText)
        val clear = pill(tr("Öyrənilmiş sözləri sil", "اؤیرنیلمیش سؤزلری سیل"), false) {
            Suggester.get(this).clearLearned()
            Toast.makeText(this, tr("Şəxsi sözlər silindi.", "شخصی سؤزلر سیلیندی."), Toast.LENGTH_SHORT).show()
        }
        clear.layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12)
        priv.addView(clear)
        val clearReadings = pill(tr("Saxlanmış oxunuşları sil", "ساخلانمیش اوخونوشلاری سیل"), false) {
            getSharedPreferences("turkan_readings", Context.MODE_PRIVATE).edit().clear().apply()
            Toast.makeText(this, tr("Oxunuşlar silindi.", "اوخونوشلار سیلیندی."), Toast.LENGTH_SHORT).show()
        }
        clearReadings.layoutParams = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 8)
        priv.addView(clearReadings)
        col.addView(priv)

        val scroll = ScrollView(this)
        scroll.setBackgroundColor(cBg)
        scroll.isVerticalScrollBarEnabled = false
        scroll.layoutDirection = if (arUi) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        // targetSdk 35 draws edge-to-edge; keep the content clear of the system bars.
        scroll.fitsSystemWindows = true
        scroll.addView(col)
        setContentView(scroll)

        window.statusBarColor = cBg
        window.navigationBarColor = cBg
        if (!night && Build.VERSION.SDK_INT >= 23) {
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        }
        refreshSteps()
    }
}
