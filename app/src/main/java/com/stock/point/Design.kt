package com.stock.point
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

fun tint(c: String) = ColorStateList.valueOf(Color.parseColor(c))
fun MainActivity.hbox(parent: ViewGroup, top: Int = 8) = put(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }, parent, top)
fun MainActivity.vbox(parent: ViewGroup, weight: Float = 1f, start: Int = 0) = LinearLayout(this).also {
    it.orientation = LinearLayout.VERTICAL
    parent.addView(it, LinearLayout.LayoutParams(0, -2, weight).apply { marginStart = dp(start) })
}
fun MainActivity.text(parent: ViewGroup, s: String, size: Float, color: String = "#0F1B33", bold: Boolean = false) = TextView(this).also {
    it.text = s; it.textSize = size; it.setTextColor(Color.parseColor(color)); if (bold) it.typeface = Typeface.DEFAULT_BOLD
    parent.addView(it, ViewGroup.LayoutParams(-2, -2))
}
fun MainActivity.pill(parent: ViewGroup, s: String, fg: String = "#41506A", bg: String = "#EDF0F5", icon: Int = 0, onTap: (() -> Unit)? = null) = TextView(this).also {
    it.text = s; it.textSize = 12f; it.setTextColor(Color.parseColor(fg)); it.background = shape(bg)
    it.setPadding(dp(10), dp(5), dp(10), dp(5)); it.gravity = Gravity.CENTER_VERTICAL
    if (icon != 0) { it.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0); it.compoundDrawableTintList = tint(fg); it.compoundDrawablePadding = dp(4) }
    if (onTap != null) it.setOnClickListener { onTap() }
    parent.addView(it, ViewGroup.MarginLayoutParams(-2, -2))
    (it.layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(8)
}
fun MainActivity.tile(parent: ViewGroup, icon: Int, fg: String = "#1E3A8A", bg: String = "#EDF0F5") = ImageView(this).also {
    it.setImageResource(icon); it.imageTintList = tint(fg); it.background = shape(bg); it.setPadding(dp(10), dp(10), dp(10), dp(10))
    parent.addView(it, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
}
fun catIcon(c: String) = if (c.contains("batt", true)) R.drawable.a_batt else R.drawable.a_bolt

// Number box with minus, plus and quick chips.
class Stepper(a: MainActivity, parent: ViewGroup, private val min: Int, private val max: Int, quick: List<Int>, add: Boolean) {
    var onChange: (Int) -> Unit = {}
    private val e = EditText(a).apply { gravity = Gravity.CENTER; background = null; inputType = 2; isEnabled = add; hint = "0" }
    var value: Int
        get() = e.text.toString().toIntOrNull() ?: min
        set(v) { val n = v.coerceIn(min, max); e.setText(if (n == 0) "" else "$n"); onChange(n) }
    init {
        val row = a.hbox(parent, 2)
        row.background = a.shape("#FFFFFF", "#D5DCE8")
        fun key(s: String, d: Int) = a.text(row, s, 22f, "#1E3A8A").apply { setPadding(a.dp(14), a.dp(8), a.dp(14), a.dp(8)); setOnClickListener { value += d } }
        key("−", -1); row.addView(e, LinearLayout.LayoutParams(0, a.dp(48), 1f)); key("+", 1)
        val chips = a.hbox(parent, 6)
        quick.forEach { q -> a.pill(chips, if (add) "+$q" else "$q") { value = if (add) value + q else q } }
        if (!add) e.setText("$min")
    }
}
