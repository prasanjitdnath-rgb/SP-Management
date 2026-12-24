package com.stock.point
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.hypot // distance between two text hits

private class Hit(val site: String, val x: Float, val y: Float)

// Treat characters that handwriting OCR often confuses as the same.
private fun norm(s: String) = s.uppercase().filter { it.isLetterOrDigit() }
    .replace('O', '0').replace('I', '1').replace('L', '1').replace('S', '5').replace('B', '8').replace('Z', '2')

private fun oneOff(a: String, b: String): Boolean {
    if (kotlin.math.abs(a.length - b.length) > 1) return false
    var i = 0
    while (i < minOf(a.length, b.length) && a[i] == b[i]) i++
    return a.drop(i + 1) == b.drop(i + 1) || a.drop(i) == b.drop(i + 1) || a.drop(i + 1) == b.drop(i)
}

fun MainActivity.readPhoto(uri: Uri) {
    toast("Reading photo…")
    load({ c ->
        val sites = c.rows("SELECT DISTINCT SiteID FROM sitetracker").map { it[0] }.filter { norm(it).length >= 4 }.associateBy { norm(it) }
        val mats = c.rows("SELECT id,category,make,capacity FROM sp_material")
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > 3200) sample *= 2
        val bmp = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })!! }
        val w = bmp.width.toFloat(); val h = bmp.height.toFloat()
        val codes = Tasks.await(BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
            .process(InputImage.fromBitmap(bmp, 0))).filter { it.rawValue != null && it.boundingBox != null }.distinctBy { it.rawValue }
        val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val hits = mutableListOf<Hit>()
        val all = StringBuilder()
        for (rot in listOf(0, 90, 180, 270)) {
            for (line in Tasks.await(ocr.process(InputImage.fromBitmap(bmp, rot))).textBlocks.flatMap { it.lines }) {
                all.append(line.text.uppercase()).append('\n')
                val t = norm(line.text)
                val site = sites.entries.firstOrNull { t.contains(it.key) }?.value
                    ?: sites.entries.filter { it.key.length >= 5 && oneOff(t, it.key) }.singleOrNull()?.value
                    ?: continue
                val r = line.boundingBox ?: continue
                val px = r.exactCenterX(); val py = r.exactCenterY()
                val (x, y) = when (rot) { 90 -> py to h - px; 180 -> w - px to h - py; 270 -> w - py to px; else -> px to py }
                if (hits.none { hypot(it.x - x, it.y - y) < maxOf(w, h) * 0.08f }) hits.add(Hit(site, x, y))
            }
        }
        val found = mats.filter { all.contains(it[2].uppercase()) && all.contains(it[3].uppercase().filter { ch -> ch.isDigit() }) }.singleOrNull()
        val xs = codes.map { it.boundingBox!!.exactCenterX() }; val ys = codes.map { it.boundingBox!!.exactCenterY() }
        fun spread(v: List<Float>) = if (v.isEmpty()) 0f else v.maxOf { it } - v.minOf { it }
        val across = spread(xs) >= spread(ys)
        fun pos(q: Barcode) = if (across) q.boundingBox!!.exactCenterX() else q.boundingBox!!.exactCenterY()
        fun at(t: Hit) = if (across) t.x else t.y
        val paired = if (hits.size == codes.size) codes.sortedBy { pos(it) }.zip(hits.sortedBy { at(it) }).toMap() else emptyMap()
        val qrBySite = codes.groupBy { q -> (paired[q] ?: hits.minByOrNull { kotlin.math.abs(at(it) - pos(q)) })?.site ?: "" }
        (hits.map { it.site } + qrBySite.keys).distinct().flatMap { s ->
            val qr = qrBySite[s].orEmpty().map { it.rawValue!! }
            val total = maxOf(qr.size, hits.count { it.site == s })
            (0 until total step 3).map { from ->
                Line(s, found?.get(0) ?: "", found?.get(1) ?: "", found?.get(2) ?: "", found?.get(3) ?: "", "Fresh",
                    minOf(3, total - from), qr.drop(from).take(3))
            }
        }
    }) { lines ->
        if (lines.isEmpty()) toast("No Site ID or QR found. Try a closer, sharper photo.") else {
            // A photo taken from an open form replaces the item being edited.
            if (editIndex in cart.indices) cart.removeAt(editIndex)
            cart.addAll(lines); formOpen = false; editIndex = -1; savedBatch = ""
            toast("Added ${lines.size} item(s). Please verify before Submit.")
            show(1)
        }
    }
}
