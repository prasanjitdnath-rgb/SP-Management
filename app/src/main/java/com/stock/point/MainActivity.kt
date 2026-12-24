package com.stock.point
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.button.MaterialButton
import com.journeyapps.barcodescanner.*
import java.sql.Connection

class MainActivity : AppCompatActivity() {
    private lateinit var page: LinearLayout
    private var scanTarget: EditText? = null
    private val scanner = registerForActivityResult(ScanContract()) { r -> r.contents?.let { scanTarget?.setText(it) } }
    private val saver = registerForActivityResult(CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { uri ->
        if (uri != null) db({ c ->
            val data = c.rows("SELECT t.entry_date,t.site_id,t.ttype,t.mtype,m.make,m.capacity,t.qty," +
                "(SELECT GROUP_CONCAT(qr SEPARATOR ', ') FROM sp_qr WHERE txn_id=t.id) FROM sp_txn t JOIN sp_material m ON m.id=t.material_id ORDER BY t.entry_date,t.id")
            contentResolver.openOutputStream(uri)!!.use { writeXlsx(it, listOf(listOf("Entry Date","Site ID","Transaction","Material Type","Make","Capacity","Qty","QR Codes")) + data) }
        }) { toast("Report saved") }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 32, 40, 32) }
        root.addView(ScrollView(this).apply { addView(page) }, LinearLayout.LayoutParams(-1, 0, 1f))
        val nav = BottomNavigationView(this)
        val tabs = listOf("Dashboard" to android.R.drawable.ic_menu_view, "Transaction" to android.R.drawable.ic_menu_send,
            "Material" to android.R.drawable.ic_menu_add, "Opening" to android.R.drawable.ic_menu_agenda, "Settings" to android.R.drawable.ic_menu_preferences)
        tabs.forEachIndexed { i, t -> nav.menu.add(0, i, i, t.first).setIcon(t.second) }
        nav.labelVisibilityMode = 1
        nav.setOnItemSelectedListener { show(it.itemId); true }
        root.addView(nav); setContentView(root)
        show(if (getSharedPreferences("db", 0).contains("Host")) 0 else 4).also { if (!getSharedPreferences("db", 0).contains("Host")) nav.selectedItemId = 4 }
    }

    private fun <T> db(work: (Connection) -> T, done: (T) -> Unit) {
        Thread {
            try { val r = connect(this).use(work); runOnUiThread { done(r) } }
            catch (e: Exception) { runOnUiThread { toast(e.message ?: "Database error") } }
        }.start()
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun <V : View> put(v: V) = v.also { page.addView(it) }
    private fun label(s: String, size: Float = 14f) = put(TextView(this).apply { text = s; textSize = size; setPadding(0, 18, 0, 6) })
    private fun button(s: String, f: () -> Unit) = put(MaterialButton(this).apply { text = s; setOnClickListener { f() } })
    private fun input(h: String, type: Int = InputType.TYPE_CLASS_TEXT) = put(AutoCompleteTextView(this).apply { hint = h; inputType = type; threshold = 1 })
    private fun list(v: List<String>) = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, v)
    private fun spinner(v: List<String>) = put(Spinner(this).apply { adapter = list(v) })
    private fun radios(v: List<String>) = put(RadioGroup(this).apply {
        orientation = RadioGroup.HORIZONTAL
        v.forEachIndexed { i, s -> addView(RadioButton(context).apply { id = i + 1; text = s }) }
        check(1)
    })

    private fun show(tab: Int) {
        page.removeAllViews()
        label(listOf("Stock Dashboard", "Material Transaction", "Add / Update Material", "Opening Stock", "MySQL Connection", "Transactions")[tab], 22f)
        when (tab) { 0 -> dashboard(); 1 -> transaction(); 2 -> material(); 3 -> opening(); 5 -> history(); else -> settings() }
        if (tab == 0 || tab == 1) button("View / Delete Transactions") { show(5) }
    }

    private fun dashboard() {
        button("Export Excel Report") { saver.launch("Transactions_${java.time.LocalDate.now()}.xlsx") }
        button("Refresh") { show(0) }
        db({ c -> c.rows("SELECT m.make,m.capacity,t.mtype,$STOCK FROM sp_material m CROSS JOIN " +
            "(SELECT 'Fresh' mtype UNION SELECT 'Refurbished' UNION SELECT 'Faulty') t ORDER BY m.make,m.capacity") }) { r ->
            TYPES.forEach { type ->
                val x = r.filter { it[2] == type }
                label("$type : ${x.sumOf { it[3].toInt() }}", 20f)
                x.filter { it[3] != "0" }.forEach { label("${it[0]}  ${it[1]}  —  ${it[3]}") }
            }
        }
    }

    private fun material() {
        var editId: String? = null
        val make = input("Make"); make.setAdapter(list(listOf("Intelux", "Delta", "Vertiv", "Exide")))
        val cap = input("Capacity"); cap.setAdapter(list(listOf("3200W", "4000W", "4300W", "4500W", "130Ah", "180F")))
        button("Save Material") {
            val m = make.text.toString().trim(); val k = cap.text.toString().trim(); val id = editId
            if (m.isEmpty() || k.isEmpty()) toast("Enter make and capacity") else db({ c ->
                if (id == null) c.run("INSERT INTO sp_material(make,capacity) VALUES(?,?)", m, k)
                else c.run("UPDATE sp_material SET make=?,capacity=? WHERE id=?", m, k, id)
            }) { toast("Saved"); show(2) }
        }
        label("Tap an item to edit")
        db({ c -> c.rows("SELECT id,make,capacity FROM sp_material ORDER BY make,capacity") }) { r ->
            r.forEach { x -> label("${x[1]}  ${x[2]}", 17f).setOnClickListener { editId = x[0]; make.setText(x[1]); cap.setText(x[2]) } }
        }
    }

    private fun opening(): Unit = db({ c -> c.rows("SELECT id,CONCAT(make,' ',capacity) FROM sp_material ORDER BY 2") }) { m ->
        if (m.isEmpty()) { label("Add a material first"); return@db }
        label("Material"); val mat = spinner(m.map { it[1] })
        label("Material Type"); val type = radios(TYPES)
        val qty = input("Opening quantity (replaces old value)", InputType.TYPE_CLASS_NUMBER)
        button("Save Opening Stock") {
            val n = qty.text.toString().toIntOrNull()
            val id = m[mat.selectedItemPosition][0]; val t = TYPES[type.checkedRadioButtonId - 1]
            if (n == null) toast("Enter quantity") else db({ c ->
                c.run("REPLACE INTO sp_opening VALUES(?,?,?)", id, t, n) }) { toast("Saved"); qty.setText("") }
        }
    }

    private fun transaction(): Unit = db({ c ->
        c.rows("SELECT DISTINCT SiteID FROM sitetracker").map { it[0] } to c.rows("SELECT id,make,capacity FROM sp_material ORDER BY make,capacity")
    }) { (sites, m) ->
        if (m.isEmpty()) { label("Add a material first"); return@db }
        label("Site ID"); val site = input("Type Site ID"); site.setAdapter(list(sites))
        val trans = listOf("Despatch", "Received", "Others")
        label("Transaction Type"); val tt = radios(trans)
        label("Material Type"); val mt = radios(TYPES)
        val makes = m.map { it[1] }.distinct()
        label("Material Make"); val make = spinner(makes)
        label("Material Capacity"); val cap = spinner(emptyList())
        label("Quantity"); val qty = spinner(listOf("1", "2", "3"))
        val qr = (1..3).map { i ->
            val row = put(LinearLayout(this))
            val e = EditText(this).apply { hint = "Material QR $i" }
            row.addView(e, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(MaterialButton(this).apply { text = "Scan"; setOnClickListener {
                scanTarget = e
                scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Scan asset QR").setOrientationLocked(false))
            } })
            row to e
        }
        fun pick(f: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, l: Long) = f(i)
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        make.onItemSelectedListener = pick { i -> cap.adapter = list(m.filter { it[1] == makes[i] }.map { it[2] }) }
        qty.onItemSelectedListener = pick { i -> qr.forEachIndexed { n, p -> p.first.visibility = if (n <= i) View.VISIBLE else View.GONE } }
        button("Save Record") {
            val s = site.text.toString().trim(); val n = qty.selectedItemPosition + 1
            val type = TYPES[mt.checkedRadioButtonId - 1]; val tr = trans[tt.checkedRadioButtonId - 1]
            val codes = qr.take(n).map { it.second.text.toString().trim() }.filter { it.isNotEmpty() }
            val mid = m.first { it[1] == make.selectedItem && it[2] == cap.selectedItem }[0]
            when {
                s.isEmpty() -> toast("Enter Site ID")
                type == "Fresh" && codes.size != n -> toast("Scan $n QR code(s) for Fresh material")
                codes.distinct().size != codes.size -> toast("Same QR scanned twice")
                else -> db({ c -> save(c, s, tr, type, mid, n, codes) }) { toast("Record saved"); show(1) }
            }
        }
    }

    private fun history() {
        val search = input("Search Site ID or QR")
        var load: () -> Unit = {}
        button("Search / Refresh") { load() }
        button("Back to Dashboard") { show(0) }
        val box = put(LinearLayout(this).apply { orientation = LinearLayout.VERTICAL })
        load = {
            val q = "%" + search.text.toString().trim() + "%"
            db({ c -> c.rows("SELECT t.id,t.entry_date,t.site_id,t.ttype,t.mtype,m.make,m.capacity,t.qty," +
                "COALESCE((SELECT GROUP_CONCAT(qr SEPARATOR ', ') FROM sp_qr WHERE txn_id=t.id),'') " +
                "FROM sp_txn t JOIN sp_material m ON m.id=t.material_id WHERE t.site_id LIKE ? " +
                "OR EXISTS(SELECT 1 FROM sp_qr WHERE txn_id=t.id AND qr LIKE ?) ORDER BY t.entry_date DESC,t.id DESC LIMIT 200", q, q) }) { r ->
                box.removeAllViews()
                if (r.isEmpty()) box.addView(TextView(this).apply { text = "No transactions found" })
                r.forEach { x ->
                    val info = "${x[2]}  •  ${x[3]}  •  ${x[4]}\n${x[5]} ${x[6]}  ×  ${x[7]}\n${x[1].take(16)}" +
                        if (x[8].isEmpty()) "" else "\nQR: ${x[8]}"
                    box.addView(TextView(this).apply { text = info; textSize = 15f; setPadding(0, 28, 0, 4) })
                    box.addView(MaterialButton(this).apply { text = "Delete"; setOnClickListener {
                        AlertDialog.Builder(context).setTitle("Delete this transaction?").setMessage(info)
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete") { _, _ -> db({ c -> delete(c, x[0]) }) { toast("Deleted"); load() } }
                            .show()
                    } })
                }
            }
        }
        load()
    }

    private fun settings() {
        val p = getSharedPreferences("db", 0)
        val f = listOf("Host", "Port", "Database", "User", "Password").associateWith { k ->
            input(k, if (k == "Password") 129 else InputType.TYPE_CLASS_TEXT).apply { setText(p.getString(k, if (k == "Port") "3306" else "")) }
        }
        button("Save, Test and Create Tables") {
            p.edit().apply { f.forEach { (k, v) -> putString(k, v.text.toString().trim()) } }.apply()
            db({ c -> createTables(c); c.rows("SELECT COUNT(DISTINCT SiteID) FROM sitetracker")[0][0] }) { toast("Connected. $it sites found") }
        }
    }
}
