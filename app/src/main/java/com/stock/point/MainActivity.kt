package com.stock.point
import android.app.DatePickerDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.journeyapps.barcodescanner.*
import java.sql.Connection
import java.time.LocalDate

private const val NAVY = "#0D2B52"
private val COLORS = listOf("#1E8E5A", "#C77700", "#C62828")

class MainActivity : AppCompatActivity() {
    private lateinit var page: LinearLayout
    private lateinit var title: TextView
    private var gen = 0
    private var ready = false
    private var from = LocalDate.now().withDayOfMonth(1)
    private var to = LocalDate.now()
    private var scanTarget: EditText? = null
    private val scanner = registerForActivityResult(ScanContract()) { r -> r.contents?.let { scanTarget?.setText(it) } }
    private val saver = registerForActivityResult(CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { uri ->
        if (uri != null) write({ c ->
            val data = c.rows("SELECT t.entry_date,t.site_id,t.ttype,t.mtype,m.category,m.make,m.capacity,t.qty," +
                "(SELECT GROUP_CONCAT(qr SEPARATOR ', ') FROM sp_qr WHERE txn_id=t.id) FROM sp_txn t JOIN sp_material m ON m.id=t.material_id " +
                "WHERE t.entry_date>=? AND t.entry_date<DATE_ADD(?, INTERVAL 1 DAY) ORDER BY t.entry_date,t.id", from.toString(), to.toString())
            val head = listOf("Entry Date", "Site ID", "Transaction", "Material Type", "Category", "Make", "Capacity", "Qty", "QR Codes")
            contentResolver.openOutputStream(uri)!!.use { writeXlsx(it, listOf(head) + data) }
        }, "Report saved")
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun shape(fill: String, stroke: String = fill) = GradientDrawable().apply {
        setColor(Color.parseColor(fill)); setStroke(dp(1), Color.parseColor(stroke)); cornerRadius = dp(12).toFloat()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#F2F5F9")) }
        title = TextView(this).apply {
            textSize = 21f; setTextColor(Color.WHITE); setBackgroundColor(Color.parseColor(NAVY))
            setPadding(dp(16), dp(14), dp(16), dp(16))
            setOnLongClickListener { show(4); true }
        }
        root.addView(title, -1, -2)
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(20)) }
        val scroll = ScrollView(this).apply { addView(page) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val nav = BottomNavigationView(this)
        listOf(Triple(0, "Home", R.drawable.i_home), Triple(1, "Transaction", R.drawable.i_move), Triple(5, "History", R.drawable.i_list),
            Triple(2, "Material", R.drawable.i_box), Triple(3, "Opening", R.drawable.i_add))
            .forEach { nav.menu.add(0, it.first, 0, it.second).setIcon(it.third) }
        nav.labelVisibilityMode = 1
        nav.setBackgroundColor(Color.WHITE)
        nav.setOnItemSelectedListener { show(it.itemId); scroll.scrollTo(0, 0); true }
        root.addView(nav); setContentView(root)
        show(if (getSharedPreferences("db", 0).getString("Host", "").isNullOrEmpty()) 4 else 0)
    }

    // Results for a page the user has already left are dropped, so pages never mix.
    private fun <T> task(work: (Connection) -> T, fail: (String) -> Unit, done: (T) -> Unit) {
        Thread {
            try {
                val r = connect(this).use { c -> if (!ready) { createTables(c); ready = true }; work(c) }
                runOnUiThread { done(r) }
            } catch (e: Exception) { runOnUiThread { fail(e.message ?: "Database error") } }
        }.start()
    }
    private fun <T> load(work: (Connection) -> T, done: (T) -> Unit) {
        val g = gen
        task(work, { if (g == gen) toast(it) }) { if (g == gen) done(it) }
    }
    private fun write(work: (Connection) -> Unit, ok: String, button: View? = null, after: () -> Unit = {}) {
        val g = gen
        button?.isEnabled = false
        task(work, { button?.isEnabled = true; toast(it) }) { button?.isEnabled = true; toast(ok); if (g == gen) after() }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun <V : View> put(v: V, parent: ViewGroup = page, top: Int = 8) = v.also {
        parent.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }
    private fun card(fill: String = "#FFFFFF", parent: ViewGroup = page) = put(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = shape(fill); setPadding(dp(14), dp(10), dp(14), dp(12)); elevation = dp(2).toFloat()
    }, parent, 10)
    private fun label(s: String, size: Float = 14f, parent: ViewGroup = page, color: String = "#1C2533") =
        put(TextView(this).apply { text = s; textSize = size; setTextColor(Color.parseColor(color)) }, parent)
    private fun button(s: String, parent: ViewGroup = page, f: (View) -> Unit) =
        put(MaterialButton(this).apply { text = s; isAllCaps = false; cornerRadius = dp(12); setOnClickListener(f) }, parent)
    private fun style(e: EditText, h: String) = e.apply { hint = h; background = shape("#FFFFFF", "#C5CEDB"); setPadding(dp(12), dp(12), dp(12), dp(12)) }
    private fun input(h: String, options: List<String> = emptyList()) = put(AutoCompleteTextView(this).apply {
        style(this, h); threshold = 1; setAdapter(list(options))
    })
    private fun list(v: List<String>) = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, v)
    private fun spinner(h: String, v: List<String> = emptyList()): Spinner {
        label(h, 13f, color = "#5B6778")
        return put(Spinner(this).apply { adapter = list(v); background = shape("#FFFFFF", "#C5CEDB"); setPadding(dp(4), dp(8), dp(4), dp(8)) }, top = 2)
    }
    private fun radios(h: String, v: List<String>): RadioGroup {
        label(h, 13f, color = "#5B6778")
        return put(RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            v.forEachIndexed { i, s -> addView(RadioButton(context).apply { id = i + 1; text = s }) }
            check(1)
        }, top = 0)
    }
    private fun pick(f: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, l: Long) = f(i)
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    private fun show(tab: Int) {
        gen++
        page.removeAllViews()
        title.text = listOf("Stock Dashboard", "Material Transaction", "Add / Update Material", "Opening Stock", "Database Connection", "Recent Transactions", "Categories")[tab]
        when (tab) { 0 -> dashboard(); 1 -> transaction(); 2 -> material(); 3 -> opening(); 4 -> settings(); 6 -> categories(); else -> history() }
    }

    private fun dashboard() {
        button("Export Excel Report") { exportDialog() }
        load({ c -> c.rows("SELECT m.category,m.make,m.capacity,t.mtype,$STOCK FROM sp_material m CROSS JOIN " +
            "(SELECT 'Fresh' mtype UNION SELECT 'Refurbished' UNION SELECT 'Faulty') t ORDER BY 1,2,3") }) { r ->
            val total = card(NAVY)
            label("Total Stock", 14f, total, "#C9D8EF")
            label("${r.sumOf { it[4].toInt() }}", 38f, total, "#FFFFFF")
            val row = put(LinearLayout(this))
            TYPES.forEachIndexed { i, type ->
                val tile = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = shape(COLORS[i]); setPadding(dp(10), dp(10), dp(10), dp(10)) }
                row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = if (i < 2) dp(8) else 0 })
                label("${r.filter { it[3] == type }.sumOf { it[4].toInt() }}", 26f, tile, "#FFFFFF")
                label(type, 12f, tile, "#FFFFFF")
            }
            r.groupBy { it.take(3) }.forEach { (m, x) ->
                val box = card()
                label("${m[0]}  •  ${m[1]}  ${m[2]}", 16f, box, NAVY)
                label(x.joinToString("     ") { "${it[3]}: ${it[4]}" }, 14f, box, "#5B6778")
            }
        }
    }

    private fun exportDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), 0, dp(20), 0) }
        fun field(name: String, get: () -> LocalDate, set: (LocalDate) -> Unit) = button("$name: ${get()}", box) { v ->
            val d = get()
            DatePickerDialog(this, { _, y, m, day -> set(LocalDate.of(y, m + 1, day)); (v as TextView).text = "$name: ${get()}" }, d.year, d.monthValue - 1, d.dayOfMonth).show()
        }
        field("Start Date", { from }) { from = it }
        field("End Date", { to }) { to = it }
        AlertDialog.Builder(this).setTitle("Export Report").setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton("Export") { _, _ -> if (from > to) toast("Start Date is after End Date") else saver.launch("Transactions_${from}_to_$to.xlsx") }.show()
    }

    private fun history() {
        val search = input("Search Site ID or QR")
        var refresh: () -> Unit = {}
        button("Search") { refresh() }
        button("Export Excel Report") { exportDialog() }
        val items = put(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL })
        refresh = {
            val q = "%" + search.text.toString().trim() + "%"
            load({ c -> c.rows("SELECT t.id,t.entry_date,t.site_id,t.ttype,t.mtype,m.category,m.make,m.capacity,t.qty," +
                "(SELECT GROUP_CONCAT(qr SEPARATOR ', ') FROM sp_qr WHERE txn_id=t.id) FROM sp_txn t JOIN sp_material m ON m.id=t.material_id " +
                "WHERE t.site_id LIKE ? OR EXISTS(SELECT 1 FROM sp_qr WHERE txn_id=t.id AND qr LIKE ?) ORDER BY t.entry_date DESC,t.id DESC LIMIT 30", q, q) }) { r ->
                items.removeAllViews()
                if (r.isEmpty()) label("No transactions found", parent = items)
                r.forEach { x ->
                    val info = "${x[3]}  •  ${x[4]}\n${x[5]}  ${x[6]}  ${x[7]}  ×  ${x[8]}\n${x[1].take(16)}" + if (x[9].isEmpty()) "" else "\nQR: ${x[9]}"
                    val box = card(parent = items)
                    label(x[2], 18f, box, NAVY)
                    label(info, 14f, box)
                    button("Delete", box) {
                        AlertDialog.Builder(this).setTitle("Delete this transaction?").setMessage("${x[2]}\n$info").setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete") { _, _ -> write({ c -> delete(c, x[0]) }, "Deleted") { refresh() } }.show()
                    }.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor(COLORS[2]))
                }
            }
        }
        refresh()
    }

    private fun material(): Unit = load({ c ->
        c.rows("SELECT name FROM sp_category ORDER BY name").map { it[0] } to
            c.rows("SELECT id,category,make,capacity FROM sp_material ORDER BY category,make,capacity")
    }) { (names, r) ->
        var editId: String? = null
        button("Add / Edit Categories") { show(6) }
        val options = listOf("Select Category") + names
        val cat = spinner("Category", options)
        val make = input("Make", listOf("Intelux", "Delta", "Vertiv", "Exide"))
        val cap = input("Capacity", listOf("3200W", "4000W", "4300W", "4500W", "130Ah", "180F"))
        button("Save Material") { v ->
            val a = cat.selectedItem.toString(); val m = make.text.toString().trim(); val k = cap.text.toString().trim(); val id = editId
            if (cat.selectedItemPosition == 0 || m.isEmpty() || k.isEmpty()) toast("Select category, enter make and capacity") else write({ c ->
                if (id == null) c.run("INSERT INTO sp_material(category,make,capacity) VALUES(?,?,?)", a, m, k)
                else c.run("UPDATE sp_material SET category=?,make=?,capacity=? WHERE id=?", a, m, k, id)
            }, "Saved", v) { show(2) }
        }
        label("Tap a material to edit", color = "#5B6778")
        r.forEach { x ->
            val box = card()
            label("${x[1]}  •  ${x[2]}  ${x[3]}", 16f, box)
            box.setOnClickListener { editId = x[0]; cat.setSelection(options.indexOf(x[1]).coerceAtLeast(0)); make.setText(x[2]); cap.setText(x[3]) }
        }
    }

    private fun categories(): Unit = load({ c -> c.rows("SELECT id,name FROM sp_category ORDER BY name") }) { r ->
        var editId: String? = null
        val name = input("Category name")
        button("Save Category") { v ->
            val n = name.text.toString().trim(); val id = editId
            if (n.isEmpty()) toast("Enter category name") else write({ c ->
                if (id == null) c.run("INSERT INTO sp_category(name) VALUES(?)", n) else renameCategory(c, id, n)
            }, "Saved", v) { show(6) }
        }
        button("Back to Material") { show(2) }
        label("Tap a category to rename it", color = "#5B6778")
        r.forEach { x ->
            val box = card()
            label(x[1], 16f, box)
            box.setOnClickListener { editId = x[0]; name.setText(x[1]) }
        }
    }

    private fun opening(): Unit = load({ c -> c.rows("SELECT id,CONCAT(category,' - ',make,' ',capacity) FROM sp_material ORDER BY 2") }) { m ->
        if (m.isEmpty()) { label("Add a material first") } else {
            val mat = spinner("Material", m.map { it[1] })
            val type = radios("Material Type", TYPES)
            val qty = input("Opening quantity (replaces old value)").apply { inputType = InputType.TYPE_CLASS_NUMBER }
            button("Save Opening Stock") { v ->
                val n = qty.text.toString().toIntOrNull()
                val id = m[mat.selectedItemPosition][0]; val t = TYPES[type.checkedRadioButtonId - 1]
                if (n == null) toast("Enter quantity") else write({ c -> c.run("REPLACE INTO sp_opening VALUES(?,?,?)", id, t, n) }, "Saved", v) { qty.setText("") }
            }
        }
    }

    private fun transaction(): Unit = load({ c ->
        c.rows("SELECT DISTINCT SiteID FROM sitetracker").map { it[0] } to c.rows("SELECT id,category,make,capacity FROM sp_material ORDER BY 2,3,4")
    }) { (sites, m) ->
        if (m.isEmpty()) { label("Add a material first") } else {
            val site = input("Site ID", sites)
            val trans = listOf("Despatch", "Received", "Others")
            val tt = radios("Transaction Type", trans)
            val mt = radios("Material Type", TYPES)
            val cats = m.map { it[1] }.distinct()
            val cat = spinner("Category", cats)
            val make = spinner("Make")
            val cap = spinner("Capacity")
            val qty = spinner("Quantity", listOf("1", "2", "3"))
            val qr = (1..3).map { i ->
                val row = put(LinearLayout(this))
                val e = style(EditText(this), "Material QR $i")
                row.addView(e, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(MaterialButton(this).apply { text = "Scan"; setOnClickListener {
                    scanTarget = e
                    scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan asset QR").setOrientationLocked(false))
                } })
                row to e
            }
            fun makes() = m.filter { it[1] == cat.selectedItem }
            fun caps() { cap.adapter = list(makes().filter { it[2] == make.selectedItem }.map { it[3] }) }
            cat.onItemSelectedListener = pick { make.adapter = list(makes().map { it[2] }.distinct()); caps() }
            make.onItemSelectedListener = pick { caps() }
            qty.onItemSelectedListener = pick { i -> qr.forEachIndexed { n, p -> p.first.visibility = if (n <= i) View.VISIBLE else View.GONE } }
            button("Save Record") { v ->
                val s = site.text.toString().trim(); val n = qty.selectedItemPosition + 1
                val type = TYPES[mt.checkedRadioButtonId - 1]; val tr = trans[tt.checkedRadioButtonId - 1]
                val codes = qr.take(n).map { it.second.text.toString().trim() }.filter { it.isNotEmpty() }
                val mid = makes().firstOrNull { it[2] == make.selectedItem && it[3] == cap.selectedItem }?.get(0)
                when {
                    s.isEmpty() -> toast("Enter Site ID")
                    mid == null -> toast("Select material")
                    type == "Fresh" && codes.size != n -> toast("Scan $n QR code(s) for Fresh material")
                    codes.distinct().size != codes.size -> toast("Same QR scanned twice")
                    else -> write({ c -> save(c, s, tr, type, mid, n, codes) }, "Record saved", v) { show(1) }
                }
            }
        }
    }

    private fun settings() {
        val p = getSharedPreferences("db", 0)
        val f = listOf("Host", "Port", "Database", "User", "Password").associateWith { k ->
            input(k).apply { if (k == "Password") inputType = 129; setText(p.getString(k, if (k == "Port") "3306" else "")) }
        }
        button("Save and Connect") { v ->
            p.edit().apply { f.forEach { (k, x) -> putString(k, x.text.toString().trim()) } }.apply()
            ready = false
            write({ c -> c.rows("SELECT SiteID FROM sitetracker LIMIT 1") }, "Connected", v) { show(0) }
        }
        label("To open this page later, press and hold the blue title bar.", color = "#5B6778")
    }
}
