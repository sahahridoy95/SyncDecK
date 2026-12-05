package app.syncdeck.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.util.TypedValue
import android.view.View
import android.widget.TextView

object Theme {
    val BG = Color.parseColor("#0B0D11")
    val CARD = Color.parseColor("#12151B")
    val LINE = Color.parseColor("#1E232C")
    val TEXT = Color.parseColor("#E6E9EF")
    val MUTED = Color.parseColor("#8A93A3")
    val CYAN = Color.parseColor("#22D3EE")
    val GREEN = Color.parseColor("#22C55E")
    val RED = Color.parseColor("#F87171")
}

/** Small helpers so every screen looks the same on phone and TV. */
class Kit(val ctx: Context, val scale: Float) {
    fun dp(v: Int) = (v * ctx.resources.displayMetrics.density * scale).toInt()

    fun text(s: String, sp: Float, color: Int = Theme.TEXT, bold: Boolean = false) = TextView(ctx).apply {
        text = s
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * scale)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    fun box(focused: Boolean, radius: Int = 16) = GradientDrawable().apply {
        setColor(Theme.CARD)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(if (focused) 3 else 1), if (focused) Theme.CYAN else Theme.LINE)
    }

    fun clickable(v: View, radius: Int = 14, onClick: () -> Unit): View {
        v.isFocusable = true
        v.isClickable = true
        v.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), box(true, radius))
            addState(intArrayOf(android.R.attr.state_pressed), box(true, radius))
            addState(intArrayOf(), box(false, radius))
        }
        v.setOnClickListener { onClick() }
        return v
    }

    companion object {
        private val MEDIA = Regex(".*\\.(mp4|mkv|webm|mov|m4v|avi|3gp|ts|mp3|m4a|aac|flac|wav|ogg|opus)$", RegexOption.IGNORE_CASE)
        fun isMedia(name: String) = MEDIA.matches(name)

        fun size(n: Long): String = when {
            n >= 1_000_000_000 -> "%.1f GB".format(n / 1e9)
            n >= 1_000_000 -> "%.1f MB".format(n / 1e6)
            n >= 1_000 -> "${n / 1000} KB"
            else -> "$n B"
        }
    }
}
