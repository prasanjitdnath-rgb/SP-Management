package com.stock.point
import java.io.OutputStream
import java.util.zip.*

fun writeXlsx(out: OutputStream, rows: List<List<String>>, sheet: String = "Transactions") {
    fun esc(s: String) = s.filter { it >= ' ' }.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    val body = rows.joinToString("") { r -> "<row>" + r.joinToString("") { if (it.length in 1..9 && it.all { ch -> ch.isDigit() }) "<c><v>$it</v></c>" else "<c t=\"inlineStr\"><is><t>${esc(it)}</t></is></c>" } + "</row>" }
    val pkg = "http://schemas.openxmlformats.org"
    val rel = "$pkg/officeDocument/2006/relationships"
    val ct = "application/vnd.openxmlformats-officedocument.spreadsheetml"
    fun rels(type: String, target: String) = "<Relationships xmlns=\"$pkg/package/2006/relationships\"><Relationship Id=\"r1\" Type=\"$rel/$type\" Target=\"$target\"/></Relationships>"
    ZipOutputStream(out).use { z ->
        fun add(n: String, x: String) { z.putNextEntry(ZipEntry(n)); z.write(x.toByteArray()); z.closeEntry() }
        add("[Content_Types].xml", "<Types xmlns=\"$pkg/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/xl/workbook.xml\" ContentType=\"$ct.sheet.main+xml\"/><Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"$ct.worksheet+xml\"/></Types>")
        add("_rels/.rels", rels("officeDocument", "xl/workbook.xml"))
        add("xl/workbook.xml", "<workbook xmlns=\"$pkg/spreadsheetml/2006/main\" xmlns:r=\"$rel\"><sheets><sheet name=\"$sheet\" sheetId=\"1\" r:id=\"r1\"/></sheets></workbook>")
        add("xl/_rels/workbook.xml.rels", rels("worksheet", "worksheets/sheet1.xml"))
        add("xl/worksheets/sheet1.xml", "<worksheet xmlns=\"$pkg/spreadsheetml/2006/main\"><sheetData>$body</sheetData></worksheet>")
    }
}
