package com.stock.point
import android.graphics.Color
import android.view.View
import android.widget.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder

data class Line(val site: String, val mid: String, val cat: String, val make: String, val cap: String, val mtype: String, val qty: Int, val qr: List<String>)
val TRANS = listOf("Despatch", "Received", "Others")

fun MainActivity.codeField(title: String, hint: String, icon: Int, options: List<String>, caption: String, scan: () -> Unit): Pair<View, AutoCompleteTextView> {
    val box = put(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL })
    label(title, 13f, box, "#5B6778")
    val row = put(LinearLayout(this), box, 4)
    val e = style(AutoCompleteTextView(this), hint) as AutoCompleteTextView
    e.threshold = 1; e.setAdapter(list(options))
    e.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0); e.compoundDrawablePadding = dp(8)
    row.addView(e, LinearLayout.LayoutParams(0, dp(52), 1f))
    val btn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; background = shape("#E8EFFD", "#C7D2FE"); setOnClickListener { scan() } }
    btn.addView(ImageView(this).apply { setImageResource(if (caption == "Scan QR") R.drawable.i_qr else R.drawable.i_cam) }, -2, -2)
    text(btn, caption, 11f, "#1E3A8A")
    row.addView(btn, LinearLayout.LayoutParams(dp(78), dp(56)).apply { marginStart = dp(10) })
    return box to e
}

fun MainActivity.transaction() {
    if (cart.isEmpty() && savedBatch.isEmpty()) formOpen = true
    if (savedBatch.isNotEmpty()) {
        label("Trx ID- $savedBatch saved", 20f)
        pair("Download PDF", { downloadPdf(savedBatch) }, "+ Add New Transaction", { savedBatch = ""; formOpen = true; editIndex = -1; show(1) })
        return
    }
    val tt = radios("", TRANS)
    tt.check(transType + 1)
    var onType: () -> Unit = {}
    tt.setOnCheckedChangeListener { _, id -> transType = id - 1; prefs().edit().putInt("type", transType).apply(); onType() }
    cart.forEachIndexed { i, l ->
        val box = card()
        val row = titleRow(box, l.site.ifEmpty { "Site ID missing" },
            (if (l.mid.isEmpty()) "Material not detected: tap edit" else "${l.cat} ${l.make} ${l.cap}  •  ${l.mtype}") + "  •  Qty ${l.qty}")
        iconButton(row, R.drawable.a_edit, "Edit") { editIndex = i; formOpen = true; show(1) }
        iconButton(row, R.drawable.a_del, "Remove", true) { cart.removeAt(i); editIndex = -1; formOpen = false; show(1) }
        if (l.qr.isNotEmpty()) label("QR: ${l.qr.joinToString()}", 13f, box, "#5B6778")
    }
    if (formOpen) lineForm { onType = it } else {
        pair("+ Add More", { formOpen = true; editIndex = -1; show(1) }, "Photo Auto-Fill", { choosePhoto() })
        pair("Cancel Transaction", { cancelTxn() }, "Save", { v ->
            val codes = cart.flatMap { it.qr }
            val bad = cart.indexOfFirst { it.site.isEmpty() || it.mid.isEmpty() || (it.mtype == "Fresh" && it.qr.size != it.qty) }
            when {
                bad >= 0 -> toast("Item ${bad + 1}: check Site ID, material and QR count (Fresh needs one per unit)")
                codes.distinct().size != codes.size -> toast("Same QR used twice")
                else -> {
                    val items = cart.toList(); val type = TRANS[transType]
                    fun commit() {
                        var id = ""
                        whenSaved = { savedBatch = id; cart.clear(); show(1) }
                        write({ c -> id = saveBatch(c, type, items) }, "Saved", v)
                    }
                    v.isEnabled = false
                    task({ c -> warnings(c, type, items) }, { v.isEnabled = true; toast(it) }) { w ->
                        v.isEnabled = true
                        if (v.isAttachedToWindow) {
                            if (w.isEmpty()) commit() else MaterialAlertDialogBuilder(this).setTitle("Please check")
                                .setMessage(w.joinToString("\n\n")).setNegativeButton("Edit", null)
                                .setPositiveButton("Proceed") { _, _ -> commit() }.show()
                        }
                    }
                }
            }
        })
    }
}

fun MainActivity.pair(a: String, onA: (View) -> Unit, b: String, onB: (View) -> Unit) {
    val row = put(LinearLayout(this))
    listOf(a to onA, b to onB).forEachIndexed { i, (s, f) ->
        button(s, row, f).apply {
            textSize = 13f; setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { marginStart = if (i == 1) dp(10) else 0 }
        }
    }
}
fun MainActivity.prefs() = getSharedPreferences("ui", 0)
private fun MainActivity.cancelTxn() { cart.clear(); formOpen = false; editIndex = -1; show(1) }

private fun MainActivity.lineForm(bind: (() -> Unit) -> Unit): Unit = load({ c ->
    sites(c) to c.rows("SELECT id,category,make,capacity FROM sp_material ORDER BY 2,3,4")
}) { (sites, m) ->
    if (m.isEmpty()) { label("Add a material first"); button("Cancel Transaction") { cancelTxn() }; return@load }
    val d = cart.getOrNull(editIndex)
    val site = codeField("Site ID (camera reads material photo)", "Type Site ID...", R.drawable.a_edit, sites + "SRN", "Scan Photo") { choosePhoto() }.second
    site.setText(d?.site ?: "")
    val mt = radios("Material Type", TYPES, page, listOf(R.drawable.a_leaf to "#0F9D6B", R.drawable.a_sync to "#D9820B", R.drawable.a_warn to "#C62828"))
    // SRN is the default Site ID when faulty scrap leaves the stock point.
    fun srn() {
        val scrap = transType == 0 && mt.checkedRadioButtonId == 3
        if (scrap && site.text.isBlank()) site.setText("SRN", false)
        else if (!scrap && site.text.toString() == "SRN") site.setText("", false)
    }
    mt.setOnCheckedChangeListener { _, _ -> srn() }
    val cats = m.map { it[1] }.distinct()
    val details = card()
    text(details, "Item Details", 15f, bold = true)
    val top = hbox(details, 6)
    val cat = spinner("Category", cats, vbox(top))
    val make = spinner("Make", parent = vbox(top, 1f, 10))
    val bottom = hbox(details, 8).apply { gravity = android.view.Gravity.TOP }
    val cap = spinner("Capacity", parent = vbox(bottom))
    val right = vbox(bottom, 1f, 10)
    label("Quantity (Max 3)", 13f, right, "#5B6778")
    val qty = Stepper(this, right, 1, 3, listOf(1, 2, 3), false)
    val qr = (1..3).map { i ->
        lateinit var e: AutoCompleteTextView
        val f = codeField("QR Code / Barcode $i", "TYPE OR SCAN...", R.drawable.i_qr, emptyList(), "Scan QR") {
            scanTarget = e
            scanner.launch(scanOptions())
        }
        e = f.second; e.setText(d?.qr?.getOrNull(i - 1) ?: "")
        f
    }
    var wantMake = ""
    var wantCap = ""
    fun makes() = m.filter { it[1] == cat.selectedItem }
    fun caps() {
        val v = makes().filter { it[2] == make.selectedItem }.map { it[3] }
        cap.adapter = list(v); cap.setSelection(v.indexOf(wantCap).coerceAtLeast(0))
    }
    fun fillMakes() {
        val v = makes().map { it[2] }.distinct()
        make.adapter = list(v); make.setSelection(v.indexOf(wantMake).coerceAtLeast(0)); caps()
    }
    cat.onItemSelectedListener = pick { fillMakes() }
    make.onItemSelectedListener = pick { caps() }
    qty.onChange = { q -> qr.forEachIndexed { n, p -> p.first.visibility = if (n < q) View.VISIBLE else View.GONE } }
    fun prefill() {
        val last = prefs().getString("last$transType", "")!!.split("|")
        val def = prefs().getString("def", "")!!
        val wantId = d?.mid?.ifEmpty { def } ?: if (last.size == 3) last[0] else def
        val row = m.find { it[0] == wantId }
        wantMake = row?.get(2) ?: ""; wantCap = row?.get(3) ?: ""
        val type = d?.mtype ?: last.getOrNull(1) ?: TYPES[0]
        mt.check(TYPES.indexOf(type) + 1)
        cat.setSelection(cats.indexOf(row?.get(1)).coerceAtLeast(0))
        fillMakes()
        qty.value = d?.qty ?: last.getOrNull(2)?.toIntOrNull() ?: 1
    }
    bind { if (d == null) prefill(); srn() }
    prefill()
    srn()
    val actions = footer
    button("Cancel", actions) { cancelTxn() }.layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) }
    val add = button("Add to List", actions) {
        val s = site.text.toString().trim(); val n = qty.value
        val type = TYPES[mt.checkedRadioButtonId - 1]
        val codes = qr.take(n).map { it.second.text.toString().trim() }.filter { it.isNotEmpty() }
        val x = makes().firstOrNull { it[2] == make.selectedItem && it[3] == cap.selectedItem }
        when {
            s.isEmpty() -> toast("Enter Site ID")
            x == null -> toast("Select material")
            type == "Fresh" && codes.size != n -> toast("Scan $n QR code(s) for Fresh material")
            else -> {
                val l = Line(s, x[0], x[1], x[2], x[3], type, n, codes)
                if (editIndex in cart.indices) cart[editIndex] = l else cart.add(l)
                prefs().edit().putString("last$transType", "${x[0]}|$type|$n").apply()
                formOpen = false; editIndex = -1; show(1)
            }
        }
    }
    add.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
}
