package com.portfoliotracker.domain

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.roundToLong

sealed class XLSXCellValue {
    data class Text(val value: String) : XLSXCellValue()
    data class Number(val value: Double) : XLSXCellValue()
    data class Currency(val value: Double) : XLSXCellValue()
    object Empty : XLSXCellValue()
}

data class XLSXWorksheetSpec(
    val name: String,
    val rows: List<List<XLSXCellValue>>,
    val columnWidths: List<Double>? = null,
    val hasHeaderRow: Boolean = true
)

/**
 * Lightweight, dependency-free OOXML (.xlsx) workbook writer using java.util.zip.
 * Generates multi-sheet Excel workbooks compatible with Excel, Google Sheets,
 * openpyxl, and XLSXParser.
 */
object XLSXWriter {

    fun generateWorkbook(sheets: List<XLSXWorksheetSpec>): ByteArray {
        val nonEmptySheets = if (sheets.isEmpty()) {
            listOf(XLSXWorksheetSpec(name = "Sheet1", rows = listOf(listOf(XLSXCellValue.Empty)), hasHeaderRow = false))
        } else {
            sheets
        }

        val usedNames = mutableSetOf<String>()
        val sanitizedSheets = nonEmptySheets.mapIndexed { idx, sheet ->
            sheet.copy(name = uniqueSheetName(sheet.name, idx, usedNames))
        }

        val sharedStrings = mutableListOf<String>()
        val sharedStringIndex = mutableMapOf<String, Int>()
        fun intern(value: String): Int {
            return sharedStringIndex.getOrPut(value) {
                val idx = sharedStrings.size
                sharedStrings.add(value)
                idx
            }
        }

        sanitizedSheets.forEach { sheet ->
            sheet.rows.forEach { row ->
                row.forEach { cell ->
                    if (cell is XLSXCellValue.Text) {
                        intern(cell.value)
                    }
                }
            }
        }

        val entries = mutableListOf<Pair<String, ByteArray>>()
        entries.add("[Content_Types].xml" to contentTypesXML(sanitizedSheets.size).toByteArray(StandardCharsets.UTF_8))
        entries.add("_rels/.rels" to rootRelsXML().toByteArray(StandardCharsets.UTF_8))
        entries.add("xl/workbook.xml" to workbookXML(sanitizedSheets).toByteArray(StandardCharsets.UTF_8))
        entries.add("xl/_rels/workbook.xml.rels" to workbookRelsXML(sanitizedSheets.size).toByteArray(StandardCharsets.UTF_8))
        entries.add("xl/styles.xml" to stylesXML().toByteArray(StandardCharsets.UTF_8))
        entries.add("xl/sharedStrings.xml" to sharedStringsXML(sharedStrings).toByteArray(StandardCharsets.UTF_8))

        sanitizedSheets.forEachIndexed { idx, sheet ->
            val xml = worksheetXML(sheet, sharedStringIndex)
            entries.add("xl/worksheets/sheet${idx + 1}.xml" to xml.toByteArray(StandardCharsets.UTF_8))
        }

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            entries.forEach { (path, bytes) ->
                val entry = ZipEntry(path)
                zos.putNextEntry(entry)
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun uniqueSheetName(raw: String, index: Int, used: MutableSet<String>): String {
        val invalidChars = setOf('[', ']', ':', '*', '?', '/', '\\')
        var cleaned = raw.map { if (it in invalidChars) ' ' else it }.joinToString("").trim()
        if (cleaned.isEmpty()) cleaned = "Sheet${index + 1}"
        if (cleaned.length > 31) cleaned = cleaned.take(31)

        var candidate = cleaned
        var suffix = 2
        while (used.contains(candidate.lowercase(Locale.US))) {
            val tag = " ($suffix)"
            val baseMax = maxOf(1, 31 - tag.length)
            candidate = cleaned.take(baseMax) + tag
            suffix++
        }
        used.add(candidate.lowercase(Locale.US))
        return candidate
    }

    private fun contentTypesXML(sheetCount: Int): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        appendLine("""<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""")
        appendLine("""    <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""")
        appendLine("""    <Default Extension="xml" ContentType="application/xml"/>""")
        appendLine("""    <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""")
        appendLine("""    <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
        appendLine("""    <Override PartName="/xl/sharedStrings.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"/>""")
        for (i in 1..sheetCount) {
            appendLine("""    <Override PartName="/xl/worksheets/sheet$i.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
        }
        append("</Types>")
    }

    private fun rootRelsXML(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
    <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

    private fun workbookXML(sheets: List<XLSXWorksheetSpec>): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        appendLine("""<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">""")
        appendLine("    <sheets>")
        sheets.forEachIndexed { idx, sheet ->
            appendLine("""        <sheet name="${escapeXML(sheet.name)}" sheetId="${idx + 1}" r:id="rId${idx + 1}"/>""")
        }
        appendLine("    </sheets>")
        append("</workbook>")
    }

    private fun workbookRelsXML(sheetCount: Int): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        appendLine("""<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""")
        for (i in 1..sheetCount) {
            appendLine("""    <Relationship Id="rId$i" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$i.xml"/>""")
        }
        appendLine("""    <Relationship Id="rId${sheetCount + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""")
        appendLine("""    <Relationship Id="rId${sheetCount + 2}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings" Target="sharedStrings.xml"/>""")
        append("</Relationships>")
    }

    private fun stylesXML(): String = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
    <numFmts count="1">
        <numFmt numFmtId="164" formatCode="#,##0.00"/>
    </numFmts>
    <fonts count="2">
        <font><sz val="11"/><name val="Calibri"/></font>
        <font><b/><sz val="11"/><name val="Calibri"/><color rgb="FF1F2937"/></font>
    </fonts>
    <fills count="3">
        <fill><patternFill patternType="none"/></fill>
        <fill><patternFill patternType="gray125"/></fill>
        <fill><patternFill patternType="solid"><fgColor rgb="FFE8EEF7"/></patternFill></fill>
    </fills>
    <borders count="1">
        <border><left/><right/><top/><bottom/><diagonal/></border>
    </borders>
    <cellStyleXfs count="1">
        <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
    </cellStyleXfs>
    <cellXfs count="4">
        <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
        <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/>
        <xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
        <xf numFmtId="164" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1" applyNumberFormat="1"/>
    </cellXfs>
    <cellStyles count="1">
        <cellStyle name="Normal" xfId="0" builtinId="0"/>
    </cellStyles>
</styleSheet>"""

    private fun sharedStringsXML(strings: List<String>): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        appendLine("""<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="${strings.size}" uniqueCount="${strings.size}">""")
        strings.forEach { s ->
            appendLine("""    <si><t xml:space="preserve">${escapeXML(s)}</t></si>""")
        }
        append("</sst>")
    }

    private fun worksheetXML(sheet: XLSXWorksheetSpec, sharedStringIndex: Map<String, Int>): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        appendLine("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        val widths = sheet.columnWidths
        if (!widths.isNullOrEmpty()) {
            appendLine("    <cols>")
            widths.forEachIndexed { idx, w ->
                val colNum = idx + 1
                appendLine("""        <col min="$colNum" max="$colNum" width="${String.format(Locale.US, "%.1f", w)}" customWidth="1"/>""")
            }
            appendLine("    </cols>")
        }
        appendLine("    <sheetData>")
        sheet.rows.forEachIndexed { rowIdx, row ->
            val excelRow = rowIdx + 1
            val isHeader = sheet.hasHeaderRow && rowIdx == 0
            append("""        <row r="$excelRow">""")
            row.forEachIndexed { colIdx, cell ->
                val ref = "${columnLetter(colIdx)}$excelRow"
                when (cell) {
                    XLSXCellValue.Empty -> Unit
                    is XLSXCellValue.Text -> {
                        val sIdx = sharedStringIndex[cell.value]
                        if (sIdx != null) {
                            val styleAttr = if (isHeader) """ s="1"""" else ""
                            append("""<c r="$ref" t="s"$styleAttr><v>$sIdx</v></c>""")
                        }
                    }
                    is XLSXCellValue.Number -> {
                        if (cell.value.isFinite()) {
                            val styleAttr = if (isHeader) """ s="1"""" else ""
                            append("""<c r="$ref"$styleAttr><v>${formatNumericValue(cell.value)}</v></c>""")
                        }
                    }
                    is XLSXCellValue.Currency -> {
                        if (cell.value.isFinite()) {
                            val styleIdx = if (isHeader) 3 else 2
                            append("""<c r="$ref" s="$styleIdx"><v>${String.format(Locale.US, "%.2f", cell.value)}</v></c>""")
                        }
                    }
                }
            }
            appendLine("</row>")
        }
        appendLine("    </sheetData>")
        append("</worksheet>")
    }

    private fun formatNumericValue(value: Double): String {
        val rounded = value.roundToLong()
        if (abs(rounded.toDouble() - value) < 1e-9 && abs(value) < 1e12) {
            return rounded.toString()
        }
        return value.toString()
    }

    private fun columnLetter(zeroBasedIndex: Int): String {
        var idx = zeroBasedIndex
        var result = ""
        do {
            val remainder = idx % 26
            result = ('A'.code + remainder).toChar() + result
            idx = (idx / 26) - 1
        } while (idx >= 0)
        return result
    }

    private fun escapeXML(value: String): String {
        val sb = StringBuilder(value.length)
        value.codePoints().forEach { cp ->
            if (cp == 0x09 || cp == 0x0A || cp == 0x0D || cp >= 0x20) {
                when (cp) {
                    '&'.code -> sb.append("&amp;")
                    '<'.code -> sb.append("&lt;")
                    '>'.code -> sb.append("&gt;")
                    '"'.code -> sb.append("&quot;")
                    '\''.code -> sb.append("&apos;")
                    else -> sb.appendCodePoint(cp)
                }
            }
        }
        return sb.toString()
    }
}
