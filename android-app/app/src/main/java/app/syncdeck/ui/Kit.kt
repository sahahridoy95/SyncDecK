package app.syncdeck.ui

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.syncdeck.BuildConfig
import app.syncdeck.core.Engine

/** Colours for the whole app. Flat, solid surfaces only (no glass or transparency). */
object Theme {
    var BG = Color.parseColor("#0B0D11")
    var CARD = Color.parseColor("#14181F")
    var CARD2 = Color.parseColor("#1A1F28")
    var LINE = Color.parseColor("#242A35")
    var TEXT = Color.parseColor("#E8EBF1")
    var MUTED = Color.parseColor("#8B94A5")
    var ACCENT = Color.parseColor("#22D3EE")
    var ON = Color.parseColor("#04202A")
    var OK = Color.parseColor("#A3E635")
    var BAD = Color.parseColor("#F87171")
    var CYAN = ACCENT // old name
    var GREEN = OK

    /** A second colour next to the accent, used for gradients on buttons and switches. */
    fun accent2(): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(ACCENT, hsv)
        hsv[0] = (hsv[0] + 28f) % 360f
        hsv[2] = Math.max(0.55f, hsv[2] * 0.82f)
        return Color.HSVToColor(hsv)
    }

    val accents = linkedMapOf(
        "cyan" to "#22D3EE", "green" to "#22C55E", "violet" to "#8B5CF6", "orange" to "#F59E0B", "blue" to "#3B82F6"
    )

    private val darkAccents = mapOf(
        "cyan" to "#2EE6FF", "green" to "#4ADE80", "violet" to "#B79CFF", "orange" to "#FFC043", "blue" to "#6FB1FF"
    )

    private fun mix(a: Int, b: Int, t: Float) = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt()
    )

    fun load(ctx: Context) {
        val cfg = Engine.get(ctx).config
        Bn.on = cfg.lang == "bn"
        val dark = when (cfg.mode) {
            "dark" -> true
            "light" -> false
            else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        if (dark) {
            BG = Color.parseColor("#0E1117"); CARD = Color.parseColor("#1B212C"); CARD2 = Color.parseColor("#272F3D")
            LINE = Color.parseColor("#3E495C"); TEXT = Color.parseColor("#F4F7FB"); MUTED = Color.parseColor("#B4BECD")
            OK = Color.parseColor("#A3E635"); BAD = Color.parseColor("#F87171")
        } else {
            BG = Color.parseColor("#F3F5F9"); CARD = Color.parseColor("#FFFFFF"); CARD2 = Color.parseColor("#EEF1F6")
            LINE = Color.parseColor("#DCE1EA"); TEXT = Color.parseColor("#141821"); MUTED = Color.parseColor("#5C667A")
            OK = Color.parseColor("#3F8F10"); BAD = Color.parseColor("#C0392B")
        }
        ACCENT = Color.parseColor(accents[cfg.accent] ?: "#22D3EE")
        ON = Color.parseColor("#04202A")
        if (dark) { // brighter accents, and a touch of the chosen colour in every surface so the scheme shows
            ACCENT = Color.parseColor(darkAccents[cfg.accent] ?: "#2EE6FF")
            BG = mix(BG, ACCENT, 0.04f); CARD = mix(CARD, ACCENT, 0.08f); CARD2 = mix(CARD2, ACCENT, 0.12f); LINE = mix(LINE, ACCENT, 0.28f)
        }
        if (!dark) { // bright accents are hard to read on white: use a deeper shade and white text on it
            val hsv = FloatArray(3)
            Color.colorToHSV(ACCENT, hsv)
            hsv[2] *= 0.6f
            ACCENT = Color.HSVToColor(hsv)
            ON = Color.WHITE
        }
        CYAN = ACCENT; GREEN = OK
    }
}

/** Small helpers so every screen looks the same on phone and TV. TV gets bigger sizes and a thick focus ring. */
class Kit(val ctx: Context, val scale: Float) {
    fun dp(v: Int) = (v * ctx.resources.displayMetrics.density * scale).toInt()

    fun text(s: String, sp: Float, color: Int = Theme.TEXT, bold: Boolean = false) = TextView(ctx).apply {
        text = Bn.tr(s)
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * scale)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun shape(fill: Int, stroke: Int, strokeDp: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(strokeDp).coerceAtLeast(1), stroke)
    }

    fun gradient(radius: Int, stroke: Int = 0, strokeColor: Int = 0) = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Theme.ACCENT, Theme.accent2())).apply {
        cornerRadius = dp(radius).toFloat()
        if (stroke > 0) setStroke(dp(stroke), strokeColor)
    }

    fun box(focused: Boolean, radius: Int = 16) =
        shape(Theme.CARD, if (focused) Theme.ACCENT else Theme.LINE, if (focused) 3 else 1, radius)

    /** Makes any view tappable and focusable (D-pad on TV). */
    fun clickable(v: View, radius: Int = 14, primary: Boolean = false, onClick: () -> Unit): View {
        v.isFocusable = true
        v.isClickable = true
        // the same small "press" feel on every card and button, on phone and TV
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                    view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(80).start()
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL ->
                    view.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
            }
            false
        }
        v.setOnFocusChangeListener { view, on -> // TV remote: the chosen card lifts
            val s = if (on) 1.05f else 1f
            view.animate().scaleX(s).scaleY(s).setDuration(120).start()
        }
        val fill = Theme.CARD
        val fillPressed = Theme.CARD2
        v.background = StateListDrawable().apply {
            if (primary) {
                addState(intArrayOf(android.R.attr.state_focused), gradient(radius, 3, Theme.TEXT))
                addState(intArrayOf(android.R.attr.state_pressed), gradient(radius, 2, Theme.TEXT))
                addState(intArrayOf(), gradient(radius))
            } else {
                addState(intArrayOf(android.R.attr.state_focused), shape(fill, Theme.ACCENT, 3, radius))
                addState(intArrayOf(android.R.attr.state_pressed), shape(fillPressed, Theme.ACCENT, 2, radius))
                addState(intArrayOf(), shape(fill, Theme.LINE, 1, radius))
            }
        }
        v.setOnClickListener { onClick() }
        return v
    }

    fun lp(top: Int = 0, bottom: Int = 0, w: Int = ViewGroup.LayoutParams.MATCH_PARENT) =
        LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top); bottomMargin = dp(bottom) }

    fun weight(l: Int = 4, r: Int = 4) =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(l), 0, dp(r), 0) }

    /** A button. [primary] is the one filled with the accent colour. */
    fun button(label: String, primary: Boolean = false, onClick: () -> Unit): TextView {
        val t = text(label, 15f, if (primary) Theme.ON else Theme.TEXT, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        clickable(t, 14, primary, onClick)
        return t
    }

    fun card(): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = shape(Theme.CARD, Theme.LINE, 1, 16)
    }

    fun section(label: String): TextView = text(label.uppercase(), 11f, Theme.ACCENT, true).apply { letterSpacing = 0.12f }

    fun icon(kind: String, sizeDp: Int, color: Int = Theme.ACCENT): View =
        IconView(ctx, kind, color).apply { layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)) }

    /** A rounded square holding an icon, used on device and action cards. */
    fun badge(kind: String, sizeDp: Int = 46, tint: Int? = null): View = android.widget.FrameLayout(ctx).apply {
        background = shape(Theme.CARD2, Theme.LINE, 1, 14)
        addView(IconView(ctx, kind, tint ?: Theme.ACCENT), android.widget.FrameLayout.LayoutParams(dp(sizeDp - 18), dp(sizeDp - 18), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    fun chip(label: String, selected: Boolean, onClick: () -> Unit): TextView {
        val t = text(label, 14f, if (selected) Theme.ON else Theme.TEXT, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        clickable(t, 20, selected, onClick)
        return t
    }

    /** A row with a label and an ON/OFF pill. */
    fun switchRow(label: String, sub: String, on: Boolean, onChange: (Boolean) -> Unit): View {
        var state = on
        val row = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(label, 16f, bold = true))
        if (sub.isNotEmpty()) col.addView(text(sub, 12f, Theme.MUTED))
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val toggle = ToggleView(ctx, state, ctx.resources.displayMetrics.density * scale)
        row.addView(toggle)
        clickable(row, 14) {
            state = !state
            toggle.isOn = state
            onChange(state)
        }
        return row
    }

    /** Standard page: a scrolling column with a title. */
    /** A card with a big picture (an icon name or a symbol) over a short label. Used on every screen. */
    fun tile(icon: String, label: String, onClick: () -> Unit): LinearLayout {
        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setPadding(dp(4), dp(14), dp(4), dp(12))
        }
        if (icon.all { it.code < 128 }) c.addView(this.icon(icon, 26))
        else c.addView(text(icon, 24f, Theme.ACCENT, true).apply { gravity = android.view.Gravity.CENTER })
        c.addView(text(label, 12f, Theme.TEXT, true).apply { gravity = android.view.Gravity.CENTER }, lp(top = 4))
        clickable(c, 18, false, onClick)
        if (android.os.Build.VERSION.SDK_INT >= 21) c.elevation = dp(4).toFloat()
        return c
    }

    fun page(title: String, sub: String = ""): Pair<ScrollView, LinearLayout> {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(22), dp(18), dp(26))
        }
        col.addView(text(title, 24f, bold = true))
        if (sub.isNotEmpty()) col.addView(text(sub, 13f, Theme.MUTED))
        val sv = ScrollView(ctx).apply { setBackgroundColor(Theme.BG); isFillViewport = true; addView(col) }
        return Pair(sv, col)
    }

    companion object {
        private val MEDIA = Regex(".*\\.(mp4|mkv|webm|mov|m4v|avi|3gp|ts|mp3|m4a|aac|flac|wav|ogg|opus)$", RegexOption.IGNORE_CASE)
        private val IMAGE = Regex(".*\\.(jpg|jpeg|png|gif|webp|bmp)$", RegexOption.IGNORE_CASE)
        fun isMedia(name: String) = MEDIA.matches(name)
        fun isImage(name: String) = IMAGE.matches(name)

        fun size(n: Long): String = when {
            n >= 1_000_000_000 -> "%.1f GB".format(n / 1e9)
            n >= 1_000_000 -> "%.1f MB".format(n / 1e6)
            n >= 1_000 -> "${n / 1000} KB"
            else -> "$n B"
        }

        val isTv: Boolean get() = BuildConfig.TV

        /** Common start for every screen: loads the theme and returns a Kit sized for this device. */
        fun of(a: Activity): Kit {
            Theme.load(a)
            return Kit(a, if (BuildConfig.TV) 1.35f else 1f)
        }
    }
}
