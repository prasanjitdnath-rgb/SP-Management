package com.stock.point
import android.graphics.Color
import android.view.View
import android.widget.*
import com.journeyapps.barcodescanner.ScanOptions

data class Line(val site: String, val mid: String, val cat: String, val make: String, val cap: String, val mtype: String, val qty: Int, val qr: List<String>)
val TRANS = listOf("Despatch", "Received", "Others")

fun MainActivity.codeField(title: String, hint: String, icon: Int, options: List<String>, scan: () -> Unit): Pair<View, AutoCompleteTextView> {
    val box = put(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL })
    label(title, 13f, box, "#5B6778")
    val row = put(LinearLayout(this), box, 4)
    val e = style(AutoCompleteTextView(this), hint) as AutoCompleteTextView
    e.threshold = 1; e.setAdapter(list(options))
    e.setCompoundDrawablesWithIntrinsicBounds(icon, 0, 0, 0); e.compoundDrawablePadding = dp(8)
    row.addView(e, LinearLayout.LayoutParams(0, dp(52), 1f))
    row.addView(ImageButton(this).apply { setImageResource(R.drawable.i_cam); background = shape("#EEF2FF", "#C7D2FE"); setOnClickListener { scan() } },
        LinearLayout.LayoutParams(dp(56), dp(52)).apply { marginStart = dp(8) })
    return box to e
}

fun MainActivity.transaction() {
    if (savedBatch.isNotEmpty()) {
        label("Transaction #$savedBatch saved", 20f)
        button("Download PDF") { downloadPdf(savedBatch) }
    }
    if (cart.isEmpty() && !formOpen) {
        button("+ Add Transaction") { savedBatch = ""; formOpen = true; editIndex = -1; show(1) }
        return
    }
    val tt = radios("Transaction Type", TRANS)
    tt.check(transType + 1)
    var onType: () -> Unit = {}
    tt.setOnCheckedChangeListener { _, id -> transType = id - 1; onType() }
    cart.forEachIndexed { i, l ->
        val box = card()
        val row = titleRow(box, l.site.ifEmpty { "Site ID missing" },
            (if (l.mid.isEmpty()) "Material not detected: tap edit" else "${l.cat} ${l.make} ${l.cap}  •  ${l.mtype}") + "  •  Qty ${l.qty}")
        iconButton(row, R.drawable.a_edit, "Edit") { editIndex = i; formOpen = true; show(1) }
        iconButton(row, R.drawable.a_del, "Remove", true) { cart.removeAt(i); editIndex = -1; formOpen = false; show(1) }
        if (l.qr.isNotEmpty()) label("QR: ${l.qr.joinToString()}", 13f, box, "#5B6778")
    }
    if (formOpen) lineForm { onType = it } else {
        button("+ Add More") { formOpen = true; editIndex = -1; show(1) }
        button("Photo Auto-Fill") { choosePhoto() }
        button("Submit / Save") { v ->
            val codes = cart.flatMap { it.qr }
            val bad = cart.indexOfFirst { it.site.isEmpty() || it.mid.isEmpty() || (it.mtype == "Fresh" && it.qr.size != it.qty) }
            when {
                bad >= 0 -> toast("Item ${bad + 1}: check Site ID, material and QR count (Fresh needs one per unit)")
                codes.distinct().size != codes.size -> toast("Same QR used twice")
                else -> {
                    var id = ""
                    val items = cart.toList(); val type = TRANS[transType]
                    whenSaved = { savedBatch = id; cart.clear(); show(1) }
                    write({ c -> id = saveBatch(c, type, items) }, "Saved", v)
                }
            }
        }
    }
    button("Cancel Transaction") { cart.clear(); formOpen = false; show(1) }
}

private fun MainActivity.lineForm(bind: (() -> Unit) -> Unit): Unit = load({ c ->
    c.rows("SELECT DISTINCT SiteID FROM sitetracker").map { it[0] } to c.rows("SELECT id,category,make,capacity FROM sp_material ORDER BY 2,3,4")
}) { (sites, m) ->
    if (m.isEmpty()) { label("Add a material first"); return@load }
    val d = cart.getOrNull(editIndex)
    val site = codeField("Site ID (camera reads material photo)", "Type Site ID...", R.drawable.i_box, sites + "SRN") { choosePhoto() }.second
    site.setText(d?.site ?: "")
    val mt = radios("Material Type", TYPES)
    d?.let { mt.check(TYPES.indexOf(it.mtype) + 1) }
    // SRN is the default Site ID when faulty scrap leaves the stock point.
    fun srn() {
        val scrap = transType == 0 && mt.checkedRadioButtonId == 3
        if (scrap && site.text.isBlank()) site.setText("SRN", false)
        else if (!scrap && site.text.toString() == "SRN") site.setText("", false)
    }
    mt.setOnCheckedChangeListener { _, _ -> srn() }
    bind { srn() }
    srn()
    val cats = m.map { it[1] }.distinct()
    val cat = spinner("Category", cats)
    val make = spinner("Make")
    val cap = spinner("Capacity")
    val qty = spinner("Quantity", listOf("1", "2", "3"))
    val qr = (1..3).map { i ->
        lateinit var e: AutoCompleteTextView
        val f = codeField("QR Code / Barcode $i", "TYPE OR SCAN...", R.drawable.i_qr, emptyList()) {
            scanTarget = e
            scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE, ScanOptions.CODE_128, ScanOptions.CODE_39).setOrientationLocked(false))
        }
        e = f.second; e.setText(d?.qr?.getOrNull(i - 1) ?: "")
        f
    }
    fun makes() = m.filter { it[1] == cat.selectedItem }
    fun caps() {
        val v = makes().filter { it[2] == make.selectedItem }.map { it[3] }
        cap.adapter = list(v); cap.setSelection(v.indexOf(d?.cap).coerceAtLeast(0))
    }
    cat.onItemSelectedListener = pick {
        val v = makes().map { it[2] }.distinct()
        make.adapter = list(v); make.setSelection(v.indexOf(d?.make).coerceAtLeast(0)); caps()
    }
    make.onItemSelectedListener = pick { caps() }
    qty.onItemSelectedListener = pick { i -> qr.forEachIndexed { n, p -> p.first.visibility = if (n <= i) View.VISIBLE else View.GONE } }
    cat.setSelection(cats.indexOf(d?.cat).coerceAtLeast(0))
    qty.setSelection((d?.qty ?: 1) - 1)
    button("Add to List") {
        val s = site.text.toString().trim(); val n = qty.selectedItemPosition + 1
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
                formOpen = false; editIndex = -1; show(1)
            }
        }
    }
}
