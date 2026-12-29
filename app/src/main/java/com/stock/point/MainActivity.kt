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
import java.sql.SQLException
import java.util.concurrent.Executors
import android.app.KeyguardManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import java.security.MessageDigest
import android.view.inputmethod.EditorInfo
import java.time.LocalDate

const val NAVY = "#0D2B52"
private const val ADMIN_HASH = "3f5a606d5af36038d7917c31eacf1e9dd312fc7345ffa254e18fbd5c8b901ad6"

class MainActivity : AppCompatActivity() {
    lateinit var page: LinearLayout
    private lateinit var title: TextView
    private lateinit var header: LinearLayout
    private lateinit var back: ImageButton
    lateinit var footer: LinearLayout
    var homeCat = "All"
    var period = 0
    var openSel = 0
    var historyQuery = ""
    private var headerScan = false
    private var nav: BottomNavigationView? = null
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
    val scanner = registerForActivityResult(ScanContract()) { r -> r.contents?.let { if (headerScan) { historyQuery = it; nav?.selectedItemId = 5 } else scanTarget?.setText(it) }
        headerScan = false }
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

    private val stockSaver = registerForActivityResult(CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) { uri ->
        if (uri != null) write({ c ->
            val rows = c.rows("SELECT m.category,m.make,m.capacity,t.mtype,$STOCK FROM sp_material m CROSS JOIN " +
                "(SELECT 'Fresh' mtype UNION SELECT 'Refurbished' UNION SELECT 'Faulty') t ORDER BY 1,2,3")
            val data = rows.groupBy { it.take(3) }.map { (k, x) ->
                val q = TYPES.map { t -> x.first { it[3] == t }[4].toInt() }
                k + q.map { "$it" } + "${q.sum()}"
            }
            contentResolver.openOutputStream(uri)!!.use { writeXlsx(it, listOf(listOf("Category", "Make", "Capacity") + TYPES + "Total") + data, "Available Stock") }
        }, "Stock report saved")
    }

    private fun unlock(root: View) {
        val auth = BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        if (!(getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure) {
            root.visibility = View.INVISIBLE; toast("Set a phone screen lock to use Stock Point"); finish(); return
        }
        root.visibility = View.INVISIBLE
        BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { root.visibility = View.VISIBLE }
            override fun onAuthenticationError(code: Int, message: CharSequence) { finishAffinity() }
        }).authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Unlock Stock Point").setAllowedAuthenticators(auth).build())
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
        header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Color.parseColor(NAVY)); setPadding(dp(6), 0, dp(10), 0) }
        back = ImageButton(this).apply { setImageResource(R.drawable.a_back); setColorFilter(Color.WHITE); background = null; contentDescription = "Back"; setOnClickListener { nav?.selectedItemId = 0 } }
        header.addView(back, dp(44), dp(56))
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header, -1, -2)
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(20)) }
        val scroll = ScrollView(this).apply { addView(page) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        footer = LinearLayout(this).apply { setPadding(dp(14), 0, dp(14), dp(8)) }
        root.addView(footer)
        val nav = BottomNavigationView(this)
        this.nav = nav
        listOf(Triple(0, "Home", R.drawable.i_home), Triple(1, "Transaction", R.drawable.i_move), Triple(5, "History", R.drawable.i_list),
            Triple(2, "Material", R.drawable.i_box), Triple(3, "Opening", R.drawable.i_add))
            .forEach { nav.menu.add(0, it.first, 0, it.second).setIcon(it.third) }
        nav.labelVisibilityMode = 1
        nav.setBackgroundColor(Color.WHITE)
        nav.setOnItemSelectedListener { savedBatch = ""; show(it.itemId); scroll.scrollTo(0, 0); true }
        root.addView(nav); setContentView(root)
        unlock(root)
        show(if (getSharedPreferences("db", 0).getString("Host", "").isNullOrEmpty()) 4 else 0)
    }

    // Results for a page the user has already left are dropped, so pages never mix.
    private val io = Executors.newSingleThreadExecutor()
    private var conn: Connection? = null
    private var lastUse = 0L
    private fun connection(): Connection {
        val c = conn
        // Only ping the server after an idle gap, so normal taps cost no extra round trip.
        if (c != null && !c.isClosed && (System.currentTimeMillis() - lastUse < 30_000 || c.isValid(3))) return c
        runCatching { c?.close() }
        return connect(this).also { conn = it }
    }
    private fun drop() { runCatching { conn?.close() }; conn = null }
    private fun <T> task(work: (Connection) -> T, fail: (String) -> Unit, done: (T) -> Unit) {
        io.execute {
            try {
                if (!ready) drop()
                val c = connection()
                if (!ready) { createTables(c); ready = true }
                val r = work(c)
                runOnUiThread { done(r) }
            } catch (e: Exception) {
                if (e is SQLException) drop()
                runOnUiThread { fail(e.message ?: "Database error") }
            } finally {
                runCatching { conn?.let { if (!it.autoCommit) it.autoCommit = true } }
                lastUse = System.currentTimeMillis()
            }
        }
    }
    override fun onDestroy() { io.execute { drop() }; io.shutdown(); super.onDestroy() }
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
            "PDF" in s -> R.drawable.a_pdf; "Photo" in s -> R.drawable.i_cam
            "Cancel" in s -> R.drawable.a_close; "Search" in s -> R.drawable.a_search; "Back" in s -> R.drawable.a_back
            "+" in s -> R.drawable.a_plus; else -> R.drawable.a_check
        })
        iconGravity = MaterialButton.ICON_GRAVITY_TEXT_START
        val main = listOf("Submit", "Save", "New Transaction", "Add to List", "Download").any { it in s }
        val (bg, fg) = if (main) "#1D4ED8" to "#FFFFFF" else if ("Cancel" in s) "#FDECEC" to "#B42318" else "#E8EFFD" to "#1D4ED8"
        backgroundTintList = ColorStateList.valueOf(Color.parseColor(bg))
        setTextColor(Color.parseColor(fg)); iconTint = ColorStateList.valueOf(Color.parseColor(fg))
    }, parent)
    fun iconButton(parent: ViewGroup, icon: Int, desc: String, danger: Boolean = false, size: Int = 44, f: () -> Unit) {
        parent.addView(ImageButton(this).apply {
            setImageResource(icon); contentDescription = desc; background = shape(if (danger) "#FDECEC" else "#E8EFFD")
            setColorFilter(Color.parseColor(if (danger) "#B42318" else "#1D4ED8")); setOnClickListener { f() }
            if (size < 44) { scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(dp(8), dp(8), dp(8), dp(8)) }
        }, LinearLayout.LayoutParams(dp(size), dp(size)).apply { marginStart = dp(8) })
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
    fun input(h: String, options: List<String> = emptyList(), parent: ViewGroup = page) = put(AutoCompleteTextView(this).apply {
        style(this, h); threshold = 1; setAdapter(list(options))
    }, parent)
    fun list(v: List<String>) = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, v)
    fun spinner(h: String, v: List<String> = emptyList(), parent: ViewGroup = page): Spinner {
        label(h, 13f, parent, "#5B6778")
        return put(Spinner(this).apply {
            adapter = list(v); setPadding(dp(6), 0, dp(36), 0); minimumHeight = dp(52)
            background = LayerDrawable(arrayOf(shape("#FFFFFF", "#D5DCE8"), getDrawable(R.drawable.a_down)!!)).apply {
                setLayerGravity(1, Gravity.END or Gravity.CENTER_VERTICAL); setLayerSize(1, dp(24), dp(24)); setLayerInsetEnd(1, dp(10))
            }
        }, parent, 2)
    }
    // With icons: outlined coloured choices. Without: a segmented control on a grey track.
    fun radios(h: String, v: List<String>, parent: ViewGroup = page, icons: List<Pair<Int, String>> = emptyList()): RadioGroup {
        if (h.isNotEmpty()) label(h, 13f, parent, "#5B6778")
        val track = icons.isEmpty()
        return put(RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            if (track) { background = shape("#E6EAF1"); setPadding(dp(4), dp(4), dp(4), dp(4)) }
            v.forEachIndexed { i, s ->
                val colors = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(Color.WHITE, Color.parseColor(if (track) "#1C2533" else icons[i].second)))
                addView(RadioButton(context).apply {
                    id = i + 1; text = s; buttonDrawable = null; gravity = Gravity.CENTER; textSize = 12.5f; setTextColor(colors)
                    if (!track) { setCompoundDrawablesWithIntrinsicBounds(icons[i].first, 0, 0, 0); compoundDrawableTintList = colors; setPadding(dp(6), 0, dp(4), 0) }
                    background = StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_checked), shape("#1E3A8A"))
                        addState(intArrayOf(), if (track) shape("#E6EAF1") else shape("#FFFFFF", "#D5DCE8"))
                    }
                }, RadioGroup.LayoutParams(0, dp(44), 1f).apply { marginEnd = if (!track && i < v.lastIndex) dp(8) else 0 })
            }
            check(1)
        }, parent, 4)
    }
    fun pick(f: (Int) -> Unit) = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, l: Long) = f(i)
        override fun onNothingSelected(p: AdapterView<*>?) {}
    }

    fun show(tab: Int) {
        gen++
        page.removeAllViews(); footer.removeAllViews()
        back.visibility = if (tab == 0) View.GONE else View.VISIBLE
        title.setPadding(dp(if (tab == 0) 10 else 2), dp(14), 0, dp(16))
        while (header.childCount > 2) header.removeViewAt(2)
        fun action(icon: Int, desc: String, f: () -> Unit) = header.addView(ImageButton(this).apply {
            setImageResource(icon); setColorFilter(Color.WHITE); background = null; contentDescription = desc; setOnClickListener { f() }
        }, dp(44), dp(56))
        if (tab == 0) action(R.drawable.a_export, "Download available stock") { stockSaver.launch("Available_Stock_${LocalDate.now()}.xlsx") }
        if (tab == 0) action(R.drawable.i_qr, "Scan to search") { headerScan = true; scanner.launch(scanOptions()) }
        if (tab == 1) action(R.drawable.a_hist, "History") { nav?.selectedItemId = 5 }
        if (tab == 5) action(R.drawable.a_export, "Export") { exportDialog() }
        title.text = listOf("Stock Dashboard", "Material Transaction", "Add / Update Material", "Opening Stock", "Database Connection", "Recent Transactions", "Categories")[tab]
        when (tab) { 0 -> dashboard(); 1 -> transaction(); 2 -> material(); 3 -> opening(); 4 -> settings(); 6 -> categories(); else -> history() }
    }

    fun exportDialog() {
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

    private fun settings() {
        val p = getSharedPreferences("db", 0)
        val f = listOf("Host", "Port", "Database", "User", "Password").associateWith { k ->
            input(k).apply { if (k == "Password") inputType = 129; setText(p.getString(k, if (k == "Port") "3306" else "")) }
        }
        button("Save and Connect") { v ->
            p.edit().apply { f.forEach { (k, x) -> putString(k, x.text.toString().trim()) } }.apply()
            ready = false; clearSites()
            write({ c -> c.rows("SELECT SiteID FROM sitetracker LIMIT 1") }, "Connected", v) { show(0) }
        }
        label("To open this page later, press and hold the blue title bar.", color = "#5B6778")
    }
}

fun scanOptions(): ScanOptions = ScanOptions().setCaptureActivity(PortraitCapture::class.java).setOrientationLocked(true).setBeepEnabled(true)
    .setDesiredBarcodeFormats(ScanOptions.QR_CODE, ScanOptions.CODE_128, ScanOptions.CODE_39).setPrompt("Hold the code inside the frame")
