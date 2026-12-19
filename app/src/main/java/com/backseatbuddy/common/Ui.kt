package com.backseatbuddy.common

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** The calm palette from the mockups. */
object Pal {
    val BG = Color.parseColor("#141C27")
    val SURFACE = Color.parseColor("#1D2836")
    val NAV = Color.parseColor("#18212D")
    val BORDER = Color.parseColor("#2C3A4C")
    val TEXT = Color.parseColor("#E8EEF3")
    val MUTED = Color.parseColor("#9AA8B8")
    val ACCENT = Color.parseColor("#8ED1C6")
    val ACCENT_DIM = Color.parseColor("#22383C")
    val ON_ACCENT = Color.parseColor("#141C27")
    val GOOD = Color.parseColor("#A8D8B0")
    val WARN = Color.parseColor("#F0B48A")
    private val tiles = listOf(
        "#4E7895", "#9A7A66", "#6A8F74", "#7B6E9E", "#9A6B80",
        "#5E9A92", "#8F8565", "#6B7C9A", "#5B6A9A"
    ).map { Color.parseColor(it) }

    fun tile(id: Long): Int = tiles[(((id % tiles.size) + tiles.size) % tiles.size).toInt()]
}

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun lp(w: Int = MATCH, h: Int = WRAP, weight: Float = 0f): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(w, h, weight)

fun Context.dp(v: Number): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

fun Context.rounded(fill: Int, radiusDp: Number, stroke: Int? = null): GradientDrawable =
    GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radiusDp).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

fun Context.oval(fill: Int): GradientDrawable =
    GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill) }

fun Context.text(
    s: CharSequence,
    sp: Float = 15f,
    color: Int = Pal.TEXT,
    bold: Boolean = false,
    lines: Int = 0
): TextView = TextView(this).apply {
    text = s
    setTextColor(color)
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    if (bold) typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    if (lines > 0) {
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }
}

fun Context.brand(sp: Float): TextView {
    val s = SpannableString("Backseat Buddy")
    s.setSpan(ForegroundColorSpan(Pal.ACCENT), 9, 14, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    return text(s, sp, Pal.TEXT, bold = true)
}

private fun Context.spacer(wDp: Int, hDp: Int): GradientDrawable =
    GradientDrawable().apply { setColor(Color.TRANSPARENT); setSize(dp(wDp), dp(hDp)) }

fun Context.vbox(gapDp: Int = 0): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    if (gapDp > 0) {
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = spacer(1, gapDp)
    }
}

fun Context.hbox(gapDp: Int = 0): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    if (gapDp > 0) {
        showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE
        dividerDrawable = spacer(gapDp, 1)
    }
}

fun Context.button(label: String, filled: Boolean = true, onClick: () -> Unit): TextView =
    text(label, 15f, if (filled) Pal.ON_ACCENT else Pal.ACCENT, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(46)
        setPadding(dp(16), 0, dp(16), 0)
        background = if (filled) rounded(Pal.ACCENT, 12) else rounded(Color.TRANSPARENT, 12, Pal.ACCENT)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

fun Context.chip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
    text(label, 14f, if (selected) Pal.ACCENT else Pal.TEXT, bold = true).apply {
        gravity = Gravity.CENTER
        minHeight = dp(44)
        setPadding(dp(10), 0, dp(10), 0)
        background = if (selected) rounded(Pal.ACCENT_DIM, 10, Pal.ACCENT) else rounded(Pal.BG, 10, Pal.BORDER)
        contentDescription = if (selected) "$label, selected" else label
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

fun Context.card(gapDp: Int = 10): LinearLayout = vbox(gapDp).apply {
    background = rounded(Pal.SURFACE, 16)
    setPadding(dp(14), dp(14), dp(14), dp(14))
}

fun SeekBar.calm() {
    progressTintList = ColorStateList.valueOf(Pal.ACCENT)
    thumbTintList = ColorStateList.valueOf(Pal.ACCENT)
    progressBackgroundTintList = ColorStateList.valueOf(Pal.BORDER)
}

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, sec) else String.format("%d:%02d", m, sec)
}

fun fmtMins(ms: Long): String = "${(ms / 60000).coerceAtLeast(1)} min"
