package com.stock.point
import android.Manifest
import android.app.DatePickerDialog
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.journeyapps.barcodescanner.*
import java.sql.Connection
import java.security.MessageDigest
import android.view.inputmethod.EditorInfo
import java.time.LocalDate

private const val NAVY = "#0D2B52"
private const val ADMIN_HASH = "3f5a606d5af36038d7917c31eacf1e9dd312fc7345ffa254e18fbd5c8b901ad6"
private val COLORS = listOf("#1E8E5A", "#C77700", "#C62828")

class MainActivity : AppCompatActivity() {
    lateinit var page: LinearLayout
    private lateinit var title: TextView
    var gen = 0
    private var ready = false
    val cart = mutableListOf<Line>()
    var formOpen = false
    var editIndex = -1
    var transType = 0
    var savedBatch = ""
    var whenSaved: (() -> Unit)? = null
    private var pdfBatch = ""
    private val photoUri by lazy { FileProvider.getUriForFile(this, "$packageName.files", File(cacheDir, "photo.jpg")) }
    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) readPhoto(photoUri) }
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) camera.launch(photoUri) else toast("Camera permission needed") }
    private val gallery = registerForActivityResult(ActivityResultContracts.GetContent()) { uri -> if (uri != null) readPhoto(uri) }
    private val pdfSaver = registerForActivityResult(CreateDocument("application/pdf")) { uri ->
        val id = pdfBatch
        if (uri != null) write({ c ->
            val rows = c.rows("SELECT t.entry_date,t.ttype,t.site_id,m.category,t.mtype,m.make,m.capacity,t.qty," +
                "(SELECT GROUP_CONCAT(qr SEPARATOR ', ') FROM sp_qr WHERE txn_id=t.id) FROM sp_txn t JOIN sp_material m ON m.id=t.material_id WHERE t.batch_id=? ORDER BY t.id", id)
            require(rows.isNotEmpty()) { "Nothing to print" }
            contentResolver.openOutputStream(uri)!!.use { writePdf(it, id, rows) }
        }, "PDF saved")
    }
    fun downloadPdf(id: String) { pdfBatch = id; pdfSaver.launch("Transaction_$id.pdf") }
    fun choosePhoto() {
        MaterialAlertDialogBuilder(this).setTitle("Material photo").setItems(arrayOf("Camera", "Gallery")) { _, i ->
            if (i == 0) permission.launch(Manifest.permission.CAMERA) else gallery.launch("image/*")
        }.show()
    }
    private var from = LocalDate.now().withDayOfMonth(1)
    private var to = LocalDate.now()
    var scanTarget: EditText? = null
    val scanner = registerForActivityResult(ScanContract()) { r -> r.contents?.let { scanTarget?.setText(it) } }
    private val saver = registerForActivityResult(CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { uri ->
        if (uri != null) write({ c ->
            val data = c.rows("SELECT t.batch_id,t.entry_date,t.site_id,t.ttype,t.mtype,m.category,m.make,m.capacity,t.qty," +
                "(SELECT GROUP_CONCAT(qr SEPARATOR ', ') FROM sp_qr WHERE txn_id=t.id) FROM sp_txn t JOIN sp_material m ON m.id=t.material_id " +
                "WHERE t.entry_date>=? AND t.entry_date<DATE_ADD(?, INTERVAL 1 DAY) ORDER BY t.entry_date,t.id", from.toString(), to.toString())
            val head = listOf("Transaction ID", "Entry Date", "Site ID", "Transaction", "Material Type", "Category", "Make", "Capacity", "Qty", "QR Codes")
            contentResolver.openOutputStream(uri)!!.use { writeXlsx(it, listOf(head) + data) }
        }, "Report saved")
    }

    fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    fun shape(fill: String, stroke: String = fill) = GradientDrawable().apply {
        setColor(Color.parseColor(fill)); setStroke(dp(1), Color.parseColor(stroke)); cornerRadius = dp(12).toFloat()
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        transType = prefs().getInt("type", 0)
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
        nav.setOnItemSelectedListener { savedBatch = ""; show(it.itemId); scroll.scrollTo(0, 0); true }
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
    fun <T> load(work: (Connection) -> T, done: (T) -> Unit) {
        val g = gen
        task(work, { if (g == gen) toast(it) }) { if (g == gen) done(it) }
    }
    fun write(work: (Connection) -> Unit, ok: String, button: View? = null, after: () -> Unit = {}) {
        val g = gen
        button?.isEnabled = false
        task(work, { button?.isEnabled = true; whenSaved = null; toast(it) }) { button?.isEnabled = true; toast(ok); whenSaved?.let { it(); whenSaved = null } ?: run { if (g == gen) after() } }
    }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    fun <V : View> put(v: V, parent: ViewGroup = page, top: Int = 8) = v.also {
        parent.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    }
    fun card(fill: String = "#FFFFFF", parent: ViewGroup = page) = put(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = shape(fill, if (fill == "#FFFFFF") "#E3E8F0" else fill)
        setPadding(dp(16), dp(12), dp(16), dp(14))
    }, parent, 10)
    fun label(s: String, size: Float = 14f, parent: ViewGroup = page, color: String = "#1C2533") =
        put(TextView(this).apply { text = s; textSize = size; setTextColor(Color.parseColor(color)) }, parent)
    fun button(s: String, parent: ViewGroup = page, f: (View) -> Unit) = put(MaterialButton(this).apply {
        text = s.removePrefix("+ "); isAllCaps = false; letterSpacing = 0f; textSize = 15f; cornerRadius = dp(14); minHeight = dp(52); setOnClickListener(f)
        setIconResource(when {
            "PDF" in s -> R.drawable.a_pdf; "Export" in s -> R.drawable.a_export; "Photo" in s -> R.drawable.i_cam
            "Cancel" in s -> R.drawable.a_close; "Search" in s -> R.drawable.a_search; "Back" in s -> R.drawable.a_back
            "Categories" in s -> R.drawable.a_edit; "+" in s -> R.drawable.a_plus; else -> R.drawable.a_check
        })
        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        val main = listOf("Submit", "Save", "New Transaction", "Add to List", "Download").any { it in s }
        val (bg, fg) = if (main) "#1D4ED8" to "#FFFFFF" else if ("Cancel" in s) "#FDECEC" to "#B42318" else "#E8EFFD" to "#1D4ED8"
        backgroundTintList = ColorStateList.valueOf(Color.parseColor(bg))
        setTextColor(Color.parseColor(fg)); iconTint = ColorStateList.valueOf(Color.parseColor(fg))
    }, parent)
    fun iconButton(parent: ViewGroup, icon: Int, desc: String, danger: Boolean = false, f: () -> Unit) {
        parent.addView(ImageButton(this).apply {
            setImageResource(icon); contentDescription = desc; background = shape(if (danger) "#FDECEC" else "#E8EFFD")
            setColorFilter(Color.parseColor(if (danger) "#B42318" else "#1D4ED8")); setOnClickListener { f() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(8) })
    }
    // Text on the left, room for icon buttons on the right.
    fun titleRow(parent: ViewGroup, head: String, sub: String): LinearLayout {
        val row = put(LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }, parent)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
        label(head, 17f, col, NAVY).typeface = Typeface.DEFAULT_BOLD
        if (sub.isNotEmpty()) label(sub, 13f, col, "#5B6778")
        return row
    }
    fun searchBox(hint: String, go: () -> Unit): EditText {
        val box = put(FrameLayout(this))
        val e = style(EditText(this), hint).apply {
            inputType = InputType.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_ACTION_SEARCH; setPadding(dp(14), dp(14), dp(56), dp(14))
            setOnEditorActionListener { _, _, _ -> go(); true }
        }
        box.addView(e, FrameLayout.LayoutParams(-1, dp(52)))
        box.addView(ImageButton(this).apply {
            setImageResource(R.drawable.a_search); contentDescription = "Search"; background = null
            setColorFilter(Color.parseColor("#1D4ED8")); setOnClickListener { go() }
        }, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.END))
        return e
    }
    fun askAdmin(msg: String, ok: () -> Unit) {
        val e = style(EditText(this), "Admin password").apply { inputType = 129 }
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(e) }
        MaterialAlertDialogBuilder(this).setTitle("Admin password required").setMessage(msg).setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton("OK") { _, _ ->
                val hash = MessageDigest.getInstance("SHA-256").digest(e.text.toString().toByteArray()).joinToString("") { "%02x".format(it) }
                if (hash == ADMIN_HASH) ok() else toast("Wrong password")
            }.show()
    }
    fun confirm(head: String, msg: String, yes: () -> Unit) {
        MaterialAlertDialogBuilder(this).setTitle(head).setMessage(msg).setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ -> yes() }.show()
    }
    fun style(e: EditText, h: String) = e.apply { hint = h; textSize = 15f; background = shape("#FFFFFF", "#D5DCE8"); setPadding(dp(14), dp(14), dp(14), dp(14)) }
    fun input(h: String, options: List<String> = emptyList()) = put(AutoCompleteTextView(this).apply {
        style(this, h); threshold = 1; setAdapter(list(options))
    })
    fun list(v: List<String>) = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, v)
    fun spinner(h: String, v: List<String> = emptyList()): Spinner {
        label(h, 13f, color = "#5B6778")
        return put(Spinner(this).apply {
            adapter = list(v); setPadding(dp(6), 0, dp(36), 0); minimumHeight = dp(52)
            background = LayerDrawable(arrayOf(shape("#FFFFFF", "#D5DCE8"), getDrawable(R.drawable.a_down)!!)).apply {
                setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL); setLayerSize(1, dp(24), dp(24)); setLayerInsetEnd(1, dp(10))
            }
        }, top = 2)
    }
    fun radios(h: String, v: List<String>): RadioGroup {
        label(h, 13f, color = "#5B6778")
        return put(RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            v.forEachIndexed { i, s ->
                addView(RadioButton(context).apply {
                    id = i + 1; text = s; buttonDrawable = null; gravity = Gravity.CENTER; textSize = 13f
                    background = StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_checked), shape(NAVY)); addState(intArrayOf(), shape("#FFFFFF", "#D5DCE8"))
                    }
                    setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Color.WHITE, Color.parseColor("#41506A"))))
                }, RadioGroup.LayoutParams(0, dp(44), 1f).apply { marginEnd = if (i < v.lastIndex) dp(8) else 0 })
            }
            check(1)
        }, top = 4)
    }
    fun pick(f: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, l: Long) = f(i)
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    fun show(tab: Int) {
        gen++
        page.removeAllViews()
        title.text = listOf("Stock Dashboard", "Material Transaction", "Add / Update Material", "Opening Stock", "Database Connection", "Recent Transactions", "Categories")[tab]
        when (tab) { 0 -> dashboard(); 1 -> transaction(); 2 -> material(); 3 -> opening(); 4 -> settings(); 6 -> categories(); else -> history() }
    }

    private fun dashboard() {
        load({ c -> c.rows("SELECT m.category,m.make,m.capacity,t.mtype,$STOCK FROM sp_material m CROSS JOIN " +
            "(SELECT 'Fresh' mtype UNION SELECT 'Refurbished' UNION SELECT 'Faulty') t ORDER BY 1,2,3,FIELD(t.mtype,'Fresh','Refurbished','Faulty')") }) { r ->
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
            button("Export Excel Report") { exportDialog() }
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
        MaterialAlertDialogBuilder(this).setTitle("Export Report").setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton("Export") { _, _ -> if (from > to) toast("Start Date is after End Date") else saver.launch("Transactions_${from}_to_$to.xlsx") }.show()
    }

    private fun history() {
        var refresh: () -> Unit = {}
        val search = searchBox("Search Site ID or QR") { refresh() }
        button("Export Excel Report") { exportDialog() }
        val items = put(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL })
        refresh = {
            val q = "%" + search.text.toString().trim() + "%"
            load({ c -> c.rows("SELECT COALESCE(t.batch_id,-t.id),t.id,t.entry_date,t.site_id,t.ttype,t.mtype,m.category,m.make,m.capacity,t.qty," +
                "(SELECT GROUP_CONCAT(qr SEPARATOR ', ') FROM sp_qr WHERE txn_id=t.id) FROM sp_txn t JOIN sp_material m ON m.id=t.material_id " +
                "JOIN (SELECT COALESCE(batch_id,-id) k FROM sp_txn s WHERE site_id LIKE ? OR EXISTS(SELECT 1 FROM sp_qr WHERE txn_id=s.id AND qr LIKE ?) " +
                "GROUP BY COALESCE(batch_id,-id) ORDER BY MAX(id) DESC LIMIT 30) z ON z.k=COALESCE(t.batch_id,-t.id) ORDER BY t.id DESC", q, q) }) { r ->
                items.removeAllViews()
                if (r.isEmpty()) label("No transactions found", parent = items)
                r.groupBy { it[0] }.forEach { (k, lines) ->
                    val saved = k.toInt() > 0
                    val name = if (saved) "Transaction #$k" else "Single Entry"
                    val box = card(parent = items)
                    val head = titleRow(box, name, "${lines[0][4]}  •  ${lines[0][2].take(16)}  •  Qty ${lines.sumOf { it[9].toInt() }}")
                    if (saved) iconButton(head, R.drawable.a_pdf, "Download PDF") { downloadPdf(k) }
                    iconButton(head, R.drawable.a_del, "Delete transaction", true) {
                        confirm("Delete $name?", "All ${lines.size} item(s) will be removed.") { write({ c -> delete(c, lines.map { it[1] }) }, "Deleted") { refresh() } }
                    }
                    lines.reversed().forEach { x ->
                        put(View(this).apply { setBackgroundColor(Color.parseColor("#E3E8F0")) }, box, 10).layoutParams.height = dp(1)
                        val row = titleRow(box, x[3], "${x[5]}  •  ${x[6]} ${x[7]} ${x[8]}  ×  ${x[9]}" + if (x[10].isEmpty()) "" else "\nQR: ${x[10]}")
                        if (lines.size > 1) iconButton(row, R.drawable.a_close, "Delete item", true) {
                            confirm("Delete this item?", "${x[3]}  •  Qty ${x[9]}") { write({ c -> delete(c, listOf(x[1])) }, "Deleted") { refresh() } }
                        }
                    }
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
        label("Press and hold a material to make it the default", 13f, color = "#5B6778")
        r.forEach { x ->
            val box = card()
            val isDefault = prefs().getString("def", "") == x[0]
            val row = titleRow(box, "${x[2]}  ${x[3]}", if (isDefault) "${x[1]}  •  ★ Default" else x[1])
            box.setOnLongClickListener {
                // A new default also replaces each type's remembered entry, so it applies at once.
                prefs().edit().putString("def", x[0]).remove("last0").remove("last1").remove("last2").apply()
                toast("${x[2]} ${x[3]} is now the default"); show(2); true
            }
            iconButton(row, R.drawable.a_edit, "Edit") {
                editId = x[0]; cat.setSelection(options.indexOf(x[1]).coerceAtLeast(0)); make.setText(x[2]); cap.setText(x[3])
            }
            iconButton(row, R.drawable.a_del, "Delete", true) {
                fun remove() = confirm("Delete material?", "${x[1]} ${x[2]} ${x[3]} and its opening stock will be removed.") { write({ c -> deleteMaterial(c, x[0]) }, "Deleted") { show(2) } }
                load({ c -> c.rows("SELECT 1 FROM sp_opening WHERE material_id=?", x[0]) }) { o ->
                    if (o.isEmpty()) remove() else askAdmin("This material has opening stock.") { remove() }
                }
            }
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
            val qty = input("Opening quantity").apply { inputType = InputType.TYPE_CLASS_NUMBER }
            var refresh: () -> Unit = {}
            button("Save Opening Stock") { v ->
                val n = qty.text.toString().toIntOrNull()
                val id = m[mat.selectedItemPosition][0]; val t = TYPES[type.checkedRadioButtonId - 1]
                fun store(sql: String) = write({ c -> c.run(sql, id, t, n!!) }, "Saved", v) { qty.setText(""); refresh() }
                if (n == null) toast("Enter quantity") else load({ c -> c.rows("SELECT qty FROM sp_opening WHERE material_id=? AND mtype=?", id, t) }) { old ->
                    // First entry is free (plain INSERT, so it can never overwrite). Changes need the admin password.
                    if (old.isEmpty()) store("INSERT INTO sp_opening VALUES(?,?,?)")
                    else askAdmin("Already added: ${old[0][0]}. Change to $n?") { store("REPLACE INTO sp_opening VALUES(?,?,?)") }
                }
            }
            label("Opening Stock Quantity", 13f, color = "#5B6778")
            val stock = put(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL })
            refresh = {
                load({ c -> c.rows("SELECT m.id,m.category,m.make,m.capacity,o.mtype,o.qty FROM sp_material m " +
                    "LEFT JOIN sp_opening o ON o.material_id=m.id ORDER BY m.category,m.make,m.capacity") }) { r ->
                    stock.removeAllViews()
                    r.groupBy { it[0] }.values.forEach { x ->
                        val box = card(parent = stock)
                        val total = x.sumOf { it[5].toIntOrNull() ?: 0 }
                        titleRow(box, "${x[0][2]}  ${x[0][3]}", "${x[0][1]}  •  Total $total")
                        label(TYPES.joinToString("     ") { t -> "$t: ${x.firstOrNull { it[4] == t }?.get(5) ?: "–"}" }, 14f, box)
                    }
                }
            }
            refresh()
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
