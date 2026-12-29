package com.stock.point
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.SimpleDateFormat
import java.util.Locale

private val FG = listOf("#0F9D6B", "#D9820B", "#C62828")
private val BG = listOf("#E3F6EE", "#FDF0DC", "#FDECEC")
private val ICON = listOf(R.drawable.a_leaf, R.drawable.a_sync, R.drawable.a_warn)

fun MainActivity.dashboard(): Unit = load({ c -> c.rows("SELECT m.category,m.make,m.capacity,t.mtype,$STOCK FROM sp_material m CROSS JOIN " +
    "(SELECT 'Fresh' mtype UNION SELECT 'Refurbished' UNION SELECT 'Faulty') t ORDER BY 1,2,3") }) { r ->
    val chips = LinearLayout(this)
    put(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
    val stats = hbox(page, 10)
    TYPES.forEachIndexed { i, t ->
        val n = r.filter { it[3] == t }.sumOf { it[4].toInt() }
        val box = vbox(stats, 1f, if (i == 0) 0 else 8).apply { background = shape("#FFFFFF", "#E3E8F0"); setPadding(dp(10), dp(10), dp(8), dp(10)) }
        tile(box, ICON[i], FG[i], BG[i])
        text(box, t, 13f, FG[i], true); text(box, "$n Items", 16f, bold = true)
        text(box, if (i == 2) { if (n == 0) "No action needed" else "Needs action" } else if (n > 0) "Ready for deploy" else "None in stock", 11f, "#5B6778")
    }
    var refresh: () -> Unit = {}
    val search = searchBox("Search by make, category or capacity") { refresh() }
    val items = put(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL })
    refresh = {
        items.removeAllViews()
        val q = search.text.toString().trim()
        r.groupBy { it.take(3) }.filter { (m, _) -> (homeCat == "All" || m[0] == homeCat) && m.joinToString(" ").contains(q, true) }.forEach { (m, x) ->
            val row = hbox(card(parent = items), 0).apply { gravity = Gravity.TOP }
            tile(row, catIcon(m[0]))
            val col = vbox(row)
            text(col, "${m[0]}  •  ${m[1]} ${m[2]}", 16f, bold = true)
            val qty = TYPES.map { t -> x.first { it[3] == t }[4].toInt() }
            val pills = hbox(col, 6)
            TYPES.forEachIndexed { i, t -> if (qty[i] > 0) pill(pills, "$t: ${qty[i]}", "#FFFFFF", FG[i]) else pill(pills, "$t: 0") }
            val bar = hbox(col, 8).apply { background = shape("#E3E8F0"); minimumHeight = dp(7) }
            qty.forEachIndexed { i, n -> if (n > 0) bar.addView(View(this).apply { setBackgroundColor(Color.parseColor(FG[i])) }, LinearLayout.LayoutParams(0, dp(7), n.toFloat())) }
            val usable = qty[0] + qty[1]
            text(col, if (qty.sum() <= 0) "Out of Stock" else if (usable > 0) "✓ Available for Despatch • ${qty.sum()} total items" else "Faulty only • ${qty.sum()} items", 12f, "#5B6778")
        }
    }
    search.doAfterTextChanged { refresh() }
    (listOf("All") + r.map { it[0] }.distinct()).forEach { c ->
        pill(chips, c, if (c == homeCat) "#1E3A8A" else "#0F1B33", if (c == homeCat) "#DBE7FF" else "#FFFFFF") { homeCat = c; show(0) }
    }
    refresh()
    button("Export Excel Report") { exportDialog() }
}

fun MainActivity.history() {
    var refresh: () -> Unit = {}
    val periods = listOf("All Time", "Today", "This Week", "This Month")
    val since = listOf("1=1", "entry_date>=CURDATE()", "entry_date>=DATE_SUB(CURDATE(),INTERVAL 6 DAY)", "entry_date>=DATE_FORMAT(CURDATE(),'%Y-%m-01')")
    val chips = hbox(page)
    val search = searchBox("Search Site ID or QR...") { refresh() }
    search.setText(historyQuery); historyQuery = ""
    button("Export Excel Report") { exportDialog() }
    val bar = hbox(page, 14)
    val items = put(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL })
    var newest = true
    refresh = {
        val q = "%" + search.text.toString().trim() + "%"
        load({ c -> c.rows("SELECT COALESCE(t.batch_id,-t.id),t.id,t.entry_date,t.site_id,t.ttype,t.mtype,m.category,m.make,m.capacity,t.qty," +
            "(SELECT GROUP_CONCAT(qr SEPARATOR ', ') FROM sp_qr WHERE txn_id=t.id),t.entry_date<NOW()-INTERVAL 1 DAY " +
            "FROM sp_txn t JOIN sp_material m ON m.id=t.material_id JOIN (SELECT COALESCE(batch_id,-id) k FROM sp_txn s WHERE ${since[period]} " +
            "AND (site_id LIKE ? OR EXISTS(SELECT 1 FROM sp_qr WHERE txn_id=s.id AND qr LIKE ?)) GROUP BY COALESCE(batch_id,-id) ORDER BY MAX(id) DESC LIMIT 30) z " +
            "ON z.k=COALESCE(t.batch_id,-t.id) ORDER BY t.id DESC", q, q) }) { r ->
            chips.removeAllViews(); bar.removeAllViews(); items.removeAllViews()
            val groups = r.groupBy { it[0] }.entries.toList().let { if (newest) it else it.reversed() }
            pill(chips, "${groups.count { it.value[0][4] == "Despatch" }} Despatched", icon = R.drawable.a_export)
            pill(chips, "${periods[period]} ▾", "#0F1B33", "#FFFFFF") { period = (period + 1) % 4; refresh() }
            text(bar, "Transactions (${groups.size})", 16f, bold = true).layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            pill(bar, if (newest) "Latest first ▾" else "Oldest first ▴") { newest = !newest; refresh() }
            if (groups.isEmpty()) label("No transactions found", parent = items)
            groups.forEachIndexed { index, (k, lines) ->
                val saved = k.toInt() > 0
                val name = if (saved) "Transaction #$k" else "Single Entry"
                val box = card(parent = items)
                val head = hbox(box, 0)
                val col = vbox(head)
                val title = hbox(col, 0)
                text(title, "$name  ", 16f, bold = true); pill(title, lines[0][4], FG[0], BG[0])
                val date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(lines[0][2].take(16))!!
                text(col, "${SimpleDateFormat("dd-MMM-yyyy • hh:mm a", Locale.US).format(date)} • Qty ${lines.sumOf { it[9].toInt() }}", 12f, "#5B6778")
                if (saved) iconButton(head, R.drawable.a_pdf, "Download PDF") { downloadPdf(k) }
                fun remove(rows: List<List<String>>) {
                    val old = rows.any { it[11] == "1" }
                    val go = { write({ c -> delete(c, rows.map { it[1] }, old) }, "Deleted") { refresh() } }
                    if (old) askAdmin("This entry is more than 1 day old. It will be deleted permanently.") { go() }
                    else confirm("Delete ${rows.size} item(s)?", "This cannot be undone.") { go() }
                }
                iconButton(head, R.drawable.a_del, "Delete transaction", true) { remove(lines) }
                val body = put(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }, box)
                val first = lines.last()
                val summary = text(box, "${first[3]} • ${first[5]} • ${first[6]} ${first[7]} ${first[8]}" + if (lines.size > 1) " (+${lines.size - 1} more)" else "", 13f, "#5B6778")
                var chevron: ImageView? = null
                fun open(o: Boolean) { body.visibility = if (o) View.VISIBLE else View.GONE; summary.visibility = if (o) View.GONE else View.VISIBLE
                    chevron?.setImageResource(if (o) R.drawable.a_up else R.drawable.a_down) }
                chevron = ImageView(this).apply { setPadding(dp(6), dp(10), 0, dp(10)) }.also { head.addView(it) }
                open(index == 0)
                chevron?.setOnClickListener { open(body.visibility != View.VISIBLE) }
                col.setOnClickListener { open(body.visibility != View.VISIBLE) }
                lines.reversed().forEach { x ->
                    val row = hbox(body, 10)
                    tile(row, catIcon(x[6]))
                    val info = vbox(row)
                    text(info, x[3], 15f, bold = true)
                    text(info, "${x[5]} • ${x[6]} ${x[7]} ${x[8]}" + if (x[10].isEmpty()) "" else "\nQR: ${x[10]}", 12f, "#5B6778")
                    pill(row, "Qty ${x[9]}")
                    if (lines.size > 1) iconButton(row, R.drawable.a_close, "Delete item", true) { remove(listOf(x)) }
                }
            }
        }
    }
    refresh()
}

fun MainActivity.material(): Unit = load({ c ->
    c.rows("SELECT name FROM sp_category ORDER BY name").map { it[0] } to c.rows("SELECT id,category,make,capacity FROM sp_material ORDER BY category,make,capacity")
}) { (names, r) ->
    var editId: String? = null
    button("Add / Edit Categories  (${names.size})") { show(6) }
    val form = card()
    text(form, "NEW MATERIAL", 13f, "#5B6778", true)
    val options = listOf("Select Category") + names
    val cat = spinner("Category", options, form)
    pill(hbox(form, 6), "+ Quick Add", "#1D4ED8", "#E8EFFD") {
        val e = style(EditText(this), "Category name")
        MaterialAlertDialogBuilder(this).setTitle("New category").setView(e).setNegativeButton("Cancel", null).setPositiveButton("Add") { _, _ ->
            val n = e.text.toString().trim()
            if (n.isNotEmpty()) write({ c -> c.run("INSERT INTO sp_category(name) VALUES(?)", n) }, "Added") { show(2) }
        }.show()
    }
    val make = input("Make (e.g., Delta, Exide)", parent = form)
    val makes = hbox(form, 6)
    listOf("Delta", "Exide", "Intelux", "Vertiv").forEach { m -> pill(makes, m) { make.setText(m) } }
    val cap = input("Capacity (e.g., 4500W, 130Ah)", parent = form)
    val units = hbox(form, 6)
    listOf("Ah", "W", "F", "V").forEach { u -> pill(units, u) { cap.setText(cap.text.toString().filter { it.isDigit() || it == '.' } + u) } }
    button("Save Material", form) { v ->
        val a = cat.selectedItem.toString(); val m = make.text.toString().trim(); val k = cap.text.toString().trim(); val id = editId
        if (cat.selectedItemPosition == 0 || m.isEmpty() || k.isEmpty()) toast("Select category, enter make and capacity") else write({ c ->
            if (id == null) c.run("INSERT INTO sp_material(category,make,capacity) VALUES(?,?,?)", a, m, k)
            else c.run("UPDATE sp_material SET category=?,make=?,capacity=? WHERE id=?", a, m, k, id)
        }, "Saved", v) { show(2) }
    }
    label("Existing Materials (${r.size})", 17f)
    label("💡 Press and hold to set as default item", 13f, color = "#5B6778")
    r.forEach { x ->
        val box = card()
        val row = hbox(box, 0)
        tile(row, catIcon(x[1]), "#1D4ED8", "#E8EFFD")
        val col = vbox(row)
        text(col, "${x[2]}  ${x[3]}", 16f, bold = true)
        val sub = hbox(col, 2)
        text(sub, "${x[1]}  ", 12f, "#5B6778")
        if (prefs().getString("def", "") == x[0]) pill(sub, "★ Default", FG[0], BG[0])
        iconButton(row, R.drawable.a_edit, "Edit") {
            editId = x[0]; cat.setSelection(options.indexOf(x[1]).coerceAtLeast(0)); make.setText(x[2]); cap.setText(x[3]); (page.parent as ScrollView).smoothScrollTo(0, 0)
        }
        iconButton(row, R.drawable.a_del, "Delete", true) {
            fun remove() = confirm("Delete material?", "${x[1]} ${x[2]} ${x[3]} and its opening stock will be removed.") { write({ c -> deleteMaterial(c, x[0]) }, "Deleted") { show(2) } }
            load({ c -> c.rows("SELECT 1 FROM sp_opening WHERE material_id=?", x[0]) }) { o -> if (o.isEmpty()) remove() else askAdmin("This material has opening stock.") { remove() } }
        }
        box.setOnLongClickListener {
            prefs().edit().putString("def", x[0]).remove("last0").remove("last1").remove("last2").apply()
            toast("${x[2]} ${x[3]} is now the default"); show(2); true
        }
    }
}

fun MainActivity.opening(): Unit = load({ c -> c.rows("SELECT id,CONCAT(category,' - ',make,' ',capacity) FROM sp_material ORDER BY 2") }) { m ->
    if (m.isEmpty()) { label("Add a material first") } else {
        val form = card()
        val mat = spinner("Material Selection", m.map { it[1] }, form)
        mat.setSelection(openSel.coerceIn(0, m.lastIndex))
        val type = radios("Condition / Material Type", TYPES, form, ICON.zip(FG))
        label("Opening Quantity", 13f, form, "#5B6778")
        val qty = Stepper(this, form, 0, 100000, listOf(1, 5, 10, 25), true)
        var refresh: () -> Unit = {}
        button("Save Opening Stock", form) { v ->
            val n = qty.value; val id = m[mat.selectedItemPosition][0]; val t = TYPES[type.checkedRadioButtonId - 1]
            openSel = mat.selectedItemPosition
            if (n == 0) { toast("Enter quantity"); return@button }
            fun store(sql: String) = write({ c -> c.run(sql, id, t, n) }, "Saved", v) { qty.value = 0; refresh() }
            load({ c -> c.rows("SELECT qty FROM sp_opening WHERE material_id=? AND mtype=?", id, t) }) { old ->
                if (old.isEmpty()) store("INSERT INTO sp_opening VALUES(?,?,?)")
                else askAdmin("Already added: ${old[0][0]}. Change to $n?") { store("REPLACE INTO sp_opening VALUES(?,?,?)") }
            }
        }
        label("Opening Stock Records (${m.size} items)", 17f)
        val stock = put(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL })
        refresh = {
            load({ c -> c.rows("SELECT m.id,m.category,m.make,m.capacity,o.mtype,o.qty FROM sp_material m " +
                "LEFT JOIN sp_opening o ON o.material_id=m.id ORDER BY m.category,m.make,m.capacity") }) { r ->
                stock.removeAllViews()
                r.groupBy { it[0] }.values.forEach { x ->
                    val row = hbox(card(parent = stock), 0).apply { gravity = Gravity.TOP }
                    tile(row, catIcon(x[0][1]))
                    val col = vbox(row)
                    val head = hbox(col, 0)
                    text(head, "${x[0][2]}  ${x[0][3]}", 16f, bold = true).layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                    pill(head, "Total: ${x.sumOf { it[5].toIntOrNull() ?: 0 }}")
                    text(col, x[0][1], 12f, "#5B6778")
                    val pills = hbox(col, 6)
                    TYPES.forEachIndexed { i, t -> pill(pills, "$t: ${x.firstOrNull { it[4] == t }?.get(5) ?: "–"}", FG[i], BG[i]) }
                }
            }
        }
        refresh()
    }
}
