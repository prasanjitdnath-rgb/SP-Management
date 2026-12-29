package com.stock.point
import android.content.Context
import java.sql.*

val TYPES = listOf("Fresh", "Refurbished", "Faulty")

fun connect(c: Context): Connection {
    val p = c.getSharedPreferences("db", 0)
    fun g(k: String) = p.getString(k, "")!!
    require(g("Host").isNotEmpty()) { "Set the MySQL connection in Settings" }
    Class.forName("com.mysql.jdbc.Driver")
    return DriverManager.getConnection("jdbc:mysql://${g("Host")}:${g("Port").ifEmpty { "3306" }}/${g("Database")}" +
        "?useSSL=false&characterEncoding=utf8&cachePrepStmts=true&cacheResultSetMetadata=true&tcpNoDelay=true&connectTimeout=8000&socketTimeout=20000", g("User"), g("Password"))
}

fun Connection.run(sql: String, vararg a: Any): Int = prepareStatement(sql).use { s ->
    a.forEachIndexed { i, v -> s.setObject(i + 1, v) }; s.executeUpdate()
}
fun Connection.rows(sql: String, vararg a: Any): List<List<String>> = prepareStatement(sql).use { s ->
    a.forEachIndexed { i, v -> s.setObject(i + 1, v) }
    val r = s.executeQuery(); val n = r.metaData.columnCount
    buildList { while (r.next()) add((1..n).map { r.getString(it) ?: "" }) }
}

fun createTables(c: Connection) {
    c.run("CREATE TABLE IF NOT EXISTS sp_material(id INT AUTO_INCREMENT PRIMARY KEY, category VARCHAR(40) NOT NULL, make VARCHAR(60) NOT NULL, capacity VARCHAR(30) NOT NULL, UNIQUE(category,make,capacity)) ENGINE=InnoDB")
    if (c.rows("SHOW COLUMNS FROM sp_material LIKE 'category'").isEmpty())
        c.run("ALTER TABLE sp_material ADD category VARCHAR(40) NOT NULL DEFAULT 'Uncategorized' AFTER id, DROP INDEX make, ADD UNIQUE(category,make,capacity)")
    c.run("CREATE TABLE IF NOT EXISTS sp_category(id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(40) NOT NULL UNIQUE) ENGINE=InnoDB")
    if (c.rows("SELECT 1 FROM sp_category LIMIT 1").isEmpty())
        listOf("Rectifier", "DSPM", "DG Battery").forEach { c.run("INSERT IGNORE INTO sp_category(name) VALUES(?)", it) }
    c.run("INSERT IGNORE INTO sp_category(name) SELECT DISTINCT category FROM sp_material")
    c.run("CREATE TABLE IF NOT EXISTS sp_opening(material_id INT, mtype VARCHAR(12), qty INT NOT NULL, PRIMARY KEY(material_id,mtype)) ENGINE=InnoDB")
    c.run("CREATE TABLE IF NOT EXISTS sp_txn(id INT AUTO_INCREMENT PRIMARY KEY, entry_date DATETIME DEFAULT CURRENT_TIMESTAMP, site_id VARCHAR(50), ttype VARCHAR(12), mtype VARCHAR(12), material_id INT, qty INT) ENGINE=InnoDB")
    c.run("CREATE TABLE IF NOT EXISTS sp_batch(id INT AUTO_INCREMENT PRIMARY KEY) ENGINE=InnoDB")
    if (c.rows("SHOW COLUMNS FROM sp_txn LIKE 'batch_id'").isEmpty()) c.run("ALTER TABLE sp_txn ADD batch_id INT NULL")
    c.run("CREATE TABLE IF NOT EXISTS sp_qr(txn_id INT, qr VARCHAR(255)) ENGINE=InnoDB")
    listOf(Triple("sp_txn", "ix_stock", "material_id,mtype"), Triple("sp_txn", "ix_batch", "batch_id"), Triple("sp_qr", "ix_txn", "txn_id")).forEach { (t, n, cols) ->
        // Speed-up only: skipped if the database user may not create indexes.
        runCatching { if (c.rows("SHOW INDEX FROM $t WHERE Key_name=?", n).isEmpty()) c.run("CREATE INDEX $n ON $t($cols)") }
    }
}

const val STOCK = "COALESCE((SELECT qty FROM sp_opening WHERE material_id=m.id AND mtype=t.mtype),0)+" +
    "COALESCE((SELECT SUM(CASE ttype WHEN 'Received' THEN qty WHEN 'Despatch' THEN -qty ELSE 0 END) FROM sp_txn WHERE material_id=m.id AND mtype=t.mtype),0)"

fun saveBatch(c: Connection, tt: String, lines: List<Line>): String {
    c.autoCommit = false
    try {
        lines.map { it.mid.toInt() }.distinct().sorted().forEach { c.rows("SELECT id FROM sp_material WHERE id=? FOR UPDATE", it) }
        val batch = c.rows("SELECT COALESCE(MAX(id),0)+1 FROM sp_batch FOR UPDATE")[0][0]
        c.run("INSERT INTO sp_batch(id) VALUES(?)", batch)
        lines.forEach { l ->
            c.run("INSERT INTO sp_txn(site_id,ttype,mtype,material_id,qty,batch_id) VALUES(?,?,?,?,?,?)", l.site, tt, l.mtype, l.mid, l.qty, batch)
            val id = c.rows("SELECT LAST_INSERT_ID()")[0][0]
            l.qr.forEach { c.run("INSERT INTO sp_qr VALUES(?,?)", id, it) }
        }
        c.commit()
        return batch
    } catch (e: Exception) { c.rollback(); throw e }
}

fun delete(c: Connection, ids: List<String>, admin: Boolean) {
    c.autoCommit = false
    try {
        val keys = ids.map { id ->
            requireNotNull(c.rows("SELECT material_id,mtype FROM sp_txn WHERE id=?", id).firstOrNull()) { "Already deleted" }
        }.distinct()
        if (!admin) require(ids.all { c.rows("SELECT 1 FROM sp_txn WHERE id=? AND entry_date<NOW()-INTERVAL 1 DAY", it).isEmpty() }) {
            "Older than 1 day: refresh and enter the admin password"
        }
        fun stock(k: List<String>) = c.rows("SELECT $STOCK FROM sp_material m, (SELECT ? mtype) t WHERE m.id=?", k[1], k[0])[0][0].toInt()
        val before = keys.map { stock(it) }
        ids.forEach { c.run("DELETE FROM sp_qr WHERE txn_id=?", it); c.run("DELETE FROM sp_txn WHERE id=?", it) }
        keys.forEachIndexed { i, k ->
            val left = stock(k)
            require(left >= 0 || left >= before[i]) { "Cannot delete: stock would become negative" }
        }
        c.commit()
    } catch (e: Exception) { c.rollback(); throw e }
}

fun deleteMaterial(c: Connection, id: String) {
    c.autoCommit = false
    try {
        c.rows("SELECT id FROM sp_material WHERE id=? FOR UPDATE", id)
        require(c.rows("SELECT 1 FROM sp_txn WHERE material_id=? LIMIT 1", id).isEmpty()) { "Material has transactions. Delete those first." }
        c.run("DELETE FROM sp_opening WHERE material_id=?", id)
        c.run("DELETE FROM sp_material WHERE id=?", id)
        c.commit()
    } catch (e: Exception) { c.rollback(); throw e }
}

fun renameCategory(c: Connection, id: String, name: String) {
    c.autoCommit = false
    try {
        c.run("UPDATE sp_material SET category=? WHERE category=(SELECT name FROM sp_category WHERE id=?)", name, id)
        c.run("UPDATE sp_category SET name=? WHERE id=?", name, id)
        c.commit()
    } catch (e: Exception) { c.rollback(); throw e }
}

private var siteList = emptyList<String>()
private var siteTime = 0L
// Site suggestions are cached for 10 minutes; Save still checks the database.
fun sites(c: Connection): List<String> {
    if (siteList.isEmpty() || System.currentTimeMillis() - siteTime > 600_000) {
        siteList = c.rows("SELECT DISTINCT SiteID FROM sitetracker").map { it[0] }; siteTime = System.currentTimeMillis()
    }
    return siteList
}
fun clearSites() { siteList = emptyList() }

// Problems the user may choose to accept before saving.
fun warnings(c: Connection, tt: String, lines: List<Line>): List<String> {
    val out = mutableListOf<String>()
    lines.forEach { l ->
        if (l.site.equals("SRN", true)) {
            if (tt != "Despatch" || l.mtype != "Faulty") out.add("SRN is normally used only to despatch Faulty scrap")
        } else if (c.rows("SELECT 1 FROM sitetracker WHERE SiteID=? LIMIT 1", l.site).isEmpty()) out.add("Site ID not found: ${l.site}")
    }
    if (tt == "Despatch") lines.groupBy { it.mid to it.mtype }.forEach { (k, x) ->
        val have = c.rows("SELECT $STOCK FROM sp_material m, (SELECT ? mtype) t WHERE m.id=?", k.second, k.first)[0][0].toInt()
        val need = x.sumOf { it.qty }
        if (need > have) out.add("Low stock: ${x[0].make} ${x[0].cap} ${k.second}, available $have, needed $need")
    }
    return out.distinct()
}
