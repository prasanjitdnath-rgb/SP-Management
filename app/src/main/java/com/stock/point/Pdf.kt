package com.stock.point
import android.graphics.*
import android.graphics.pdf.PdfDocument
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale

// row: date, type, site, category, material type, make, capacity, qty, qr
fun writePdf(out: OutputStream, id: String, rows: List<List<String>>) {
    val doc = PdfDocument()
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val x = floatArrayOf(30f, 70f, 160f, 260f, 350f, 440f, 520f, 565f, 812f)
    val date = SimpleDateFormat("dd-MMM-yy", Locale.US).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(rows[0][0].take(10))!!)
    var n = 0
    var page: PdfDocument.Page? = null
    var y = 0f
    fun text(s: String, tx: Float, ty: Float, size: Float = 11f, bold: Boolean = false) {
        p.style = Paint.Style.FILL; p.color = Color.BLACK; p.textSize = size
        p.typeface = Typeface.create(Typeface.SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        page!!.canvas.drawText(s, tx, ty, p)
    }
    fun row(cells: List<String>, header: Boolean) {
        val qr = wrapCodes(cells.last())
        val height = 8f + 14f * qr.size
        for (i in cells.indices) {
            if (header) { p.style = Paint.Style.FILL; p.color = Color.rgb(143, 170, 220); page!!.canvas.drawRect(x[i], y, x[i + 1], y + height, p) }
            p.style = Paint.Style.STROKE; p.color = Color.BLACK; page!!.canvas.drawRect(x[i], y, x[i + 1], y + height, p)
            (if (i == cells.lastIndex) qr else listOf(cells[i])).forEachIndexed { k, s ->
                text(s.take(((x[i + 1] - x[i]) / 6).toInt()), x[i] + 5, y + 15 + 14 * k, 11f, header)
            }
        }
        y += height
    }
    fun newPage() {
        page?.let { doc.finishPage(it) }
        page = doc.startPage(PdfDocument.PageInfo.Builder(842, 595, ++n).create())
        text("Stock Point Management System", 250f, 45f, 22f, true)
        p.color = Color.BLACK; page!!.canvas.drawLine(30f, 58f, 812f, 58f, p); page!!.canvas.drawLine(30f, 61f, 812f, 61f, p)
        text("Transaction Type:  ${rows[0][1]}", 30f, 82f); text("Transaction ID:  $id", 520f, 82f, 11f, true)
        text("Date:  $date", 30f, 104f); text("Material Movement By ______________________", 520f, 104f)
        y = 120f
        row(listOf("SL No", "Site ID", "Category", "Type", "Make", "Capacity", "Qty", "QR Code"), true)
    }
    newPage()
    rows.forEachIndexed { i, r ->
        if (y + 8 + 14 * wrapCodes(r[8]).size > 565) newPage()
        row(listOf("${i + 1}", r[2], r[3], r[4], r[5], r[6], r[7], r[8]), false)
    }
    if (y + 24 > 580) newPage()
    text("Total Qty:  ${rows.sumOf { it[7].toInt() }}", 30f, y + 20, 12f, true)
    doc.finishPage(page!!); doc.writeTo(out); doc.close()
}

// Codes run side by side; a new line starts only when the column is full.
private fun wrapCodes(s: String): List<String> = s.split(", ").fold(mutableListOf("")) { lines, code ->
    if (lines.last().isEmpty()) lines[lines.lastIndex] = code
    else if (lines.last().length + code.length + 2 <= 40) lines[lines.lastIndex] = lines.last() + ", " + code
    else lines.add(code)
    lines
}
