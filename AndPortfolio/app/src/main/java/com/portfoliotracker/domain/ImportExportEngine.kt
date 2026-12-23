package com.portfoliotracker.domain

import com.portfoliotracker.data.*
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.min

// MARK: - CSV Parser

object CSVParser {
    fun parse(content: String, delimiter: Char? = null): List<List<String>> {
        val cleanContent = content.replace("\r\n", "\n").replace("\r", "\n")
        val actualDelimiter = delimiter ?: detectDelimiter(cleanContent)
        val result = mutableListOf<List<String>>()
        var currentRow = mutableListOf<String>()
        var currentField = StringBuilder()
        var insideQuotes = false

        var i = 0
        while (i < cleanContent.length) {
            val ch = cleanContent[i]
            if (insideQuotes) {
                if (ch == '"') {
                    if (i + 1 < cleanContent.length && cleanContent[i + 1] == '"') {
                        currentField.append('"')
                        i++
                    } else {
                        insideQuotes = false
                    }
                } else {
                    currentField.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> insideQuotes = true
                    actualDelimiter -> {
                        currentRow.add(currentField.toString().trim())
                        currentField = StringBuilder()
                    }
                    '\n' -> {
                        currentRow.add(currentField.toString().trim())
                        if (currentRow.any { it.isNotEmpty() }) result.add(currentRow)
                        currentRow = mutableListOf()
                        currentField = StringBuilder()
                    }
                    else -> currentField.append(ch)
                }
            }
            i++
        }
        if (currentField.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(currentField.toString().trim())
            if (currentRow.any { it.isNotEmpty() }) result.add(currentRow)
        }
        return result
    }

    private fun detectDelimiter(text: String): Char {
        val sample = text.split("\n").take(5)
        var comma = 0; var semi = 0; var tab = 0
        for (line in sample) {
            comma += line.count { it == ',' }
            semi += line.count { it == ';' }
            tab += line.count { it == '\t' }
        }
        return when {
            tab > comma && tab > semi -> '\t'
            semi > comma -> ';'
            else -> ','
        }
    }
}

// MARK: - XLSX Parser (Android built-in ZipInputStream + XmlPullParser)

object XLSXParser {
    private data class SheetMeta(val name: String, val rid: String, var path: String? = null)

    private fun readZipEntries(bytes: ByteArray): Map<String, ByteArray> {
        val map = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                    map[entry.name] = out.toByteArray()
                }
                zis.closeEntry()
            }
        }
        return map
    }

    fun getSheetNames(bytes: ByteArray): List<String> {
        val entries = readZipEntries(bytes)
        val wbBytes = entries.entries.firstOrNull { it.key.endsWith("workbook.xml") && !it.key.contains("_rels") }?.value ?: return emptyList()
        return parseWorkbookXml(wbBytes).map { it.name }
    }

    fun parse(bytes: ByteArray, sheetName: String? = null): List<List<String>> {
        val entries = readZipEntries(bytes)
        val sharedStrings = entries.entries.firstOrNull { it.key.endsWith("sharedStrings.xml") }?.value?.let {
            parseSharedStringsXml(it)
        }.orEmpty()

        val wbBytes = entries.entries.firstOrNull { it.key.endsWith("workbook.xml") && !it.key.contains("_rels") }?.value ?: return emptyList()
        val sheets = parseWorkbookXml(wbBytes)
        val relsBytes = entries.entries.firstOrNull { it.key.endsWith("workbook.xml.rels") }?.value
        if (relsBytes != null) {
            val rels = parseRelsXml(relsBytes)
            for (s in sheets) {
                rels[s.rid]?.let { target ->
                    var p = target.removePrefix("/")
                    if (!p.contains("xl/")) p = "xl/$p"
                    s.path = p
                }
            }
        }
        val selected = if (sheetName != null) {
            sheets.firstOrNull { it.name.equals(sheetName, ignoreCase = true) } ?: sheets.firstOrNull()
        } else sheets.firstOrNull()
        selected ?: return emptyList()

        val wsBytes = entries.entries.firstOrNull { e ->
            val p = selected.path
            if (p != null) e.key.endsWith(p) || p.endsWith(e.key) else e.key.contains("sheet1.xml")
        }?.value ?: return emptyList()

        return parseWorksheetXml(wsBytes, sharedStrings)
    }

    private fun newParser(bytes: ByteArray): XmlPullParser {
        val factory = XmlPullParserFactory.newInstance().apply { isNamespaceAware = false }
        return factory.newPullParser().apply { setInput(StringReader(String(bytes, Charsets.UTF_8))) }
    }

    private fun parseWorkbookXml(bytes: ByteArray): List<SheetMeta> {
        val sheets = mutableListOf<SheetMeta>()
        val p = newParser(bytes)
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && (p.name == "sheet" || p.name.endsWith(":sheet"))) {
                val name = p.getAttributeValue(null, "name") ?: "Sheet"
                val rid = p.getAttributeValue(null, "r:id") ?: p.getAttributeValue(null, "id") ?: ""
                sheets.add(SheetMeta(name, rid))
            }
            event = p.next()
        }
        return sheets
    }

    private fun parseRelsXml(bytes: ByteArray): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val p = newParser(bytes)
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && (p.name == "Relationship" || p.name.endsWith(":Relationship"))) {
                val id = p.getAttributeValue(null, "Id")
                val target = p.getAttributeValue(null, "Target")
                if (id != null && target != null) map[id] = target
            }
            event = p.next()
        }
        return map
    }

    private fun parseSharedStringsXml(bytes: ByteArray): List<String> {
        val list = mutableListOf<String>()
        val p = newParser(bytes)
        var cur = StringBuilder()
        var insideT = false
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "si" -> cur = StringBuilder()
                    "t" -> insideT = true
                }
                XmlPullParser.TEXT -> if (insideT) cur.append(p.text ?: "")
                XmlPullParser.END_TAG -> when (p.name) {
                    "t" -> insideT = false
                    "si" -> list.add(cur.toString().trim())
                }
            }
            event = p.next()
        }
        return list
    }

    private fun parseWorksheetXml(bytes: ByteArray, sharedStrings: List<String>): List<List<String>> {
        val grid = mutableMapOf<Int, MutableMap<Int, String>>()
        val p = newParser(bytes)
        var curRow = 0
        var curCol = 0
        var cellType = ""
        var curVal = StringBuilder()
        var insideVal = false
        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> {
                        val r = p.getAttributeValue(null, "r")?.toIntOrNull()
                        curRow = if (r != null) r - 1 else curRow + 1
                        curCol = 0
                    }
                    "c" -> {
                        cellType = p.getAttributeValue(null, "t") ?: "n"
                        p.getAttributeValue(null, "r")?.let { curCol = columnIndexFromRef(it) }
                        curVal = StringBuilder()
                    }
                    "v", "t" -> insideVal = true
                }
                XmlPullParser.TEXT -> if (insideVal) curVal.append(p.text ?: "")
                XmlPullParser.END_TAG -> when (p.name) {
                    "v", "t" -> insideVal = false
                    "c" -> {
                        var v = curVal.toString().trim()
                        if (cellType == "s") {
                            val idx = v.toIntOrNull()
                            if (idx != null && idx in sharedStrings.indices) v = sharedStrings[idx]
                        }
                        grid.getOrPut(curRow) { mutableMapOf() }[curCol] = v
                        curCol++
                    }
                }
            }
            event = p.next()
        }
        val maxRow = grid.keys.maxOrNull() ?: return emptyList()
        return (0..maxRow).map { r ->
            val rowMap = grid[r] ?: emptyMap()
            if (rowMap.isEmpty()) emptyList()
            else {
                val maxCol = rowMap.keys.maxOrNull() ?: 0
                (0..maxCol).map { c -> rowMap[c] ?: "" }
            }
        }
    }

    private fun columnIndexFromRef(ref: String): Int {
        val colStr = ref.takeWhile { it.isLetter() }.uppercase(Locale.US)
        var col = 0
        for (ch in colStr) col = col * 26 + (ch.code - 65 + 1)
        return maxOf(0, col - 1)
    }
}

// MARK: - Import Data Models & Engine

enum class ImportMode(val rawValue: String) {
    TRANSACTIONS("Transactions"),
    DIVIDENDS("Dividends"),
    BULK_EXCHANGE_RATES("Bulk Exchange Rates")
}

enum class TargetField(val rawValue: String, val shortName: String) {
    IGNORE("Ignore Column", "Ignore"),
    ASSET_NAME("Asset Name", "Asset Name"),
    TRANSACTION_TYPE("Transaction Type", "Type"),
    DATE("Transaction Date", "Date"),
    AMOUNT("Amount / Payment / Contribution", "Amount"),
    QUANTITY("Quantity / Units", "Quantity"),
    PRICE("Price per Unit / Rate", "Price"),
    INR_EXCHANGE_RATE("INR Exchange Rate", "INR Rate"),
    TT_BUY_RATE("TT Buy Rate", "TT Buy Rate"),
    TT_SELL_RATE("TT Sell Rate", "TT Sell Rate")
}

sealed class AssetMappingChoice {
    data class Existing(val asset: AssetEntity) : AssetMappingChoice()
    data class CreateNew(val name: String) : AssetMappingChoice()
    object Ignore : AssetMappingChoice()
}

sealed class DuplicateStatus {
    object None : DuplicateStatus()
    data class Exact(val tx: AssetTransactionEntity) : DuplicateStatus()
    data class Fuzzy1Day(val tx: AssetTransactionEntity, val matchDateMillis: Long) : DuplicateStatus()
    data class Combined(val tx: AssetTransactionEntity, val details: String) : DuplicateStatus()

    val isDuplicate: Boolean get() = this !is None
    val label: String
        get() = when (this) {
            is None -> "New"
            is Exact -> "Duplicate (Exact)"
            is Fuzzy1Day -> "Duplicate (Shifted: ${Formatters.formatDateShort(matchDateMillis)})"
            is Combined -> "Duplicate (Combined DB: $details)"
        }
}

data class ParsedImportRow(
    val id: UUID = UUID.randomUUID(),
    val rowIndex: Int,
    val rawData: List<String>,
    val dateMillis: Long? = null,
    val rawAssetName: String? = null,
    val mappedAsset: AssetEntity? = null,
    val newAssetName: String? = null,
    val units: Double? = null,
    val pricePerUnit: Double? = null,
    val txType: TransactionType? = null,
    val rawTxType: String? = null,
    val inrExchangeRate: Double? = null,
    val ttBuyRate: Double? = null,
    val ttSellRate: Double? = null,
    val duplicateStatus: DuplicateStatus = DuplicateStatus.None,
    val isSelected: Boolean = true,
    val validationError: String? = null
) {
    val isValid: Boolean get() = validationError == null
}

data class PostImportReport(
    val id: UUID = UUID.randomUUID(),
    val totalImportedCount: Int = 0,
    val buyCount: Int = 0,
    val sellCount: Int = 0,
    val dividendCount: Int = 0,
    val newAssetsCreatedCount: Int = 0,
    val totalBuyValue: Double = 0.0,
    val totalSellValue: Double = 0.0,
    val totalDividendValue: Double = 0.0,
    val categoryName: String = "",
    val currencyCode: String = "INR",
    val currencySymbol: String = "₹",
    val rawTypeCounts: Map<String, Int> = emptyMap(),
    val rawTypeTotals: Map<String, Double> = emptyMap(),
    val insertedTransactionPks: List<Long> = emptyList(),
    val insertedAssetPks: List<Long> = emptyList(),
    val assetImpacts: List<AssetImpact> = emptyList()
) {
    val netFlowValue: Double get() = totalBuyValue - totalSellValue

    data class AssetImpact(
        val id: UUID = UUID.randomUUID(),
        val assetName: String,
        val buyUnits: Double = 0.0,
        val sellUnits: Double = 0.0,
        val buyValue: Double = 0.0,
        val sellValue: Double = 0.0,
        val buyCount: Int = 0,
        val sellCount: Int = 0,
        val dividendCount: Int = 0,
        val dividendValue: Double = 0.0,
        val rawTypeCounts: Map<String, Int> = emptyMap(),
        val rawTypeTotals: Map<String, Double> = emptyMap()
    ) {
        val netUnits: Double get() = buyUnits - sellUnits
        val netValue: Double get() = buyValue - sellValue
    }
}

object ImportEngine {
    private val dateFormats = listOf(
        "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd",
        "dd/MM/yyyy HH:mm:ss", "dd/MM/yyyy", "MM/dd/yyyy",
        "dd-MM-yyyy", "dd-MMM-yyyy", "dd MMM yyyy",
        "yyyy/MM/dd", "yyyy.MM.dd", "d-MMM-yy", "d-MMM-yyyy",
        "dd-MMM-yy", "dd/MM/yy", "MM/dd/yy", "dd-MM-yy",
        "d/M/yyyy", "d/M/yy", "d-M-yyyy", "d-M-yy",
        "d MMM yyyy", "d MMM yy", "MMM dd, yyyy", "MMM d, yyyy",
        "dd-MMM-yy HH:mm:ss", "yyyy/MM/dd HH:mm:ss", "yyyyMMdd"
    )

    private val isoDateFormats = listOf(
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss"
    )

    fun parseDate(input: String): Long? {
        val trimmed = input.trim().trim('"', '\'', '.', ',', ';').trim()
        if (trimmed.isEmpty()) return null
        trimmed.toDoubleOrNull()?.takeIf { it > 30000.0 && it < 80000.0 }?.let { excelSerial ->
            return ((excelSerial - 25569.0) * 86400.0 * 1000.0).toLong()
        }
        for (fmt in isoDateFormats) {
            runCatching {
                SimpleDateFormat(fmt, Locale.US).apply {
                    isLenient = false
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.parse(trimmed)
            }.getOrNull()?.let { return it.time }
        }
        for (fmt in dateFormats) {
            runCatching {
                SimpleDateFormat(fmt, Locale.US).apply { isLenient = false }.parse(trimmed)
            }.getOrNull()?.let { return it.time }
        }
        return null
    }

    fun parseNumber(input: String): Double? =
        input.replace("$", "").replace("₹", "").replace(",", "").trim().toDoubleOrNull()

    fun inferRawTxType(raw: String, holdingType: HoldingType): String? {
        val c = raw.trim().lowercase(Locale.US)
        if (c.isEmpty()) return null
        when (holdingType) {
            HoldingType.EPF -> {
                if (c.contains("employee") || c.contains("ee") || c.contains("pf contribution") || c.contains("member") || c.contains("emp contribution")) return "EMPLOYEE_CONTRIBUTION"
                if (c.contains("employer") || c.contains("er") || c.contains("company match") || c.contains("company") || c.contains("matching")) return "EMPLOYER_CONTRIBUTION"
                if (c.contains("interest") || c.contains("int")) return "INTEREST"
                if (c.contains("withdraw") || c.contains("advance") || c.contains("claim")) return "WITHDRAWAL"
                if (c.contains("settlement") || c.contains("transfer") || c.contains("maturity")) return "MATURITY"
            }
            HoldingType.FIXED_DEPOSIT -> {
                if (c.contains("principal") || c.contains("deposit") || c.contains("installment") || c.contains("opening")) return "DEPOSIT"
                if (c.contains("payout") || c.contains("credit to bank")) return "INTEREST_PAYOUT"
                if (c.contains("interest") || c.contains("int") || c.contains("compounding")) return "INTEREST"
                if (c.contains("withdraw") || c.contains("premature") || c.contains("partial")) return "WITHDRAWAL"
                if (c.contains("maturity") || c.contains("closure") || c.contains("full payout")) return "MATURITY"
            }
            HoldingType.INSURANCE_ANNUITY -> {
                if (c.contains("premium") || c.contains("policy premium") || c.contains("payment")) return "PREMIUM"
                if (c.contains("bonus") || c.contains("reversionary")) return "BONUS"
                if (c.contains("survival") || c.contains("money back") || c.contains("periodic")) return "SURVIVAL_BENEFIT"
                if (c.contains("surrender") || c.contains("cancellation")) return "SURRENDER"
                if (c.contains("maturity") || c.contains("claim")) return "MATURITY"
            }
            HoldingType.POST_OFFICE -> {
                if (c.contains("deposit") || c.contains("contribution") || c.contains("ppf") || c.contains("ssy")) return "CONTRIBUTION"
                if (c.contains("interest") || c.contains("int")) return "INTEREST"
                if (c.contains("withdraw") || c.contains("partial")) return "WITHDRAWAL"
                if (c.contains("maturity") || c.contains("closure")) return "MATURITY"
            }
            HoldingType.BANK_BALANCE, HoldingType.BROKER_CASH -> {
                if (c.contains("deposit") || c.contains("add") || c.contains("credit") || c.contains("cr") || c.contains("savings")) return "DEPOSIT"
                if (c.contains("interest") || c.contains("int")) return "INTEREST"
                if (c.contains("withdraw") || c.contains("debit") || c.contains("dr") || c.contains("spent")) return "WITHDRAWAL"
            }
            HoldingType.INVESTMENT -> {
                if (c == "buy" || c == "bought" || c == "b" || c.contains("purchase") || c == "cr" || c == "credit") return "BUY"
                if (c == "sell" || c == "sold" || c == "s" || c.contains("sale") || c == "dr" || c == "debit") return "SELL"
                if (c == "dividend" || c == "div" || c == "divd" || c.contains("payout") || c == "yield") return "DIVIDEND"
            }
        }
        if (c.contains("employee")) return "EMPLOYEE_CONTRIBUTION"
        if (c.contains("employer")) return "EMPLOYER_CONTRIBUTION"
        if (c.contains("premium")) return "PREMIUM"
        if (c.contains("principal") || c.contains("deposit")) return "DEPOSIT"
        if (c.contains("interest")) return "INTEREST"
        if (c.contains("bonus")) return "BONUS"
        if (c.contains("maturity")) return "MATURITY"
        if (c.contains("withdraw")) return "WITHDRAWAL"
        if (c.contains("buy") || c.contains("bought")) return "BUY"
        if (c.contains("sell") || c.contains("sold")) return "SELL"
        if (c.contains("dividend")) return "DIVIDEND"
        return null
    }

    private val brandKeywords = setOf(
        "axis", "quant", "sbi", "hdfc", "uti", "icici", "nippon", "parag", "parikh",
        "kotak", "tata", "motilal", "oswal", "aditya", "birla", "bandhan", "groww",
        "zerodha", "dsp", "mirae", "canara", "robeco", "franklin", "sundaram",
        "invesco", "edelweiss", "navi", "union", "baroda", "pgim", "hsbc", "whiteoak",
        "samco", "mahindra", "manulife", "mcred", "vivriti", "nmdc", "pnb", "gail",
        "iifl", "nifty", "bse", "nse", "realty", "gold", "silver"
    )
    private val ignoreWords = setOf("direct", "growth", "plan", "fund", "of", "etf", "ltd", "limited", "inc", "corp", "corporation", "class", "shares", "co", "company")

    fun normalizeNameWords(name: String): Set<String> {
        val cleaned = name.lowercase(Locale.US).map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
        return cleaned.split(" ").filter { it.isNotEmpty() }.toSet()
    }

    fun isAssetNameMatch(asset: AssetEntity, statementName: String): Boolean {
        if (isAssetNameMatch(asset.name, statementName)) return true
        return asset.aliases.any { isAssetNameMatch(it, statementName) }
    }

    fun isAssetNameMatch(name1: String, name2: String): Boolean {
        val t1 = name1.trim()
        val t2 = name2.trim()
        if (t1.equals(t2, ignoreCase = true)) return true
        val w1 = normalizeNameWords(name1)
        val w2 = normalizeNameWords(name2)
        if (w1.isEmpty() || w2.isEmpty()) return false
        if (w1 == w2) return true
        val b1 = w1.intersect(brandKeywords)
        val b2 = w2.intersect(brandKeywords)
        if (b1.isNotEmpty() && b2.isNotEmpty() && b1.intersect(b2).isEmpty()) return false
        val f1 = w1 - ignoreWords
        val f2 = w2 - ignoreWords
        if (f1.isNotEmpty() && f2.isNotEmpty()) {
            if (f1 == f2) return true
            val common = f1.intersect(f2)
            if (common.size >= min(f1.size, f2.size)) return true
        }
        val s1 = w1.sorted().joinToString("")
        val s2 = w2.sorted().joinToString("")
        return s1.isNotEmpty() && s2.isNotEmpty() && (s1.contains(s2) || s2.contains(s1))
    }

    private fun isSameDay(m1: Long, m2: Long): Boolean {
        val c1 = Calendar.getInstance().apply { timeInMillis = m1 }
        val c2 = Calendar.getInstance().apply { timeInMillis = m2 }
        return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) && c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
    }

    fun detectDuplicates(
        rows: List<ParsedImportRow>,
        existingTransactions: List<AssetTransactionEntity>,
        assetsByPk: Map<Long, AssetEntity>
    ): List<ParsedImportRow> {
        val updated = rows.toMutableList()
        val usedDbTxPks = mutableSetOf<Long>()

        fun candidates(row: ParsedImportRow): List<AssetTransactionEntity> {
            val rType = row.txType ?: return emptyList()
            val rAssetName = row.mappedAsset?.name ?: row.newAssetName ?: row.rawAssetName ?: ""
            if (rAssetName.isEmpty()) return emptyList()
            return existingTransactions.filter { tx ->
                if (usedDbTxPks.contains(tx.pk)) return@filter false
                val txAsset = tx.assetPk?.let { assetsByPk[it] } ?: return@filter false
                val assetMatch = if (row.mappedAsset != null) {
                    txAsset.pk == row.mappedAsset.pk || isAssetNameMatch(txAsset, rAssetName)
                } else {
                    isAssetNameMatch(txAsset, rAssetName)
                }
                assetMatch && tx.type == rType
            }
        }

        // Pass 1: Exact 1-to-1
        for (i in updated.indices) {
            val row = updated[i]
            val rDate = row.dateMillis ?: continue
            val rUnits = row.units ?: continue
            val rPrice = row.pricePerUnit ?: continue
            if (!row.isValid) continue
            val rCash = rUnits * rPrice
            val match = candidates(row).firstOrNull { tx ->
                isSameDay(tx.dateMillis, rDate) && (abs(tx.units - rUnits) < 0.001 || abs((tx.units * tx.pricePerUnit) - rCash) < 2.0)
            }
            if (match != null) {
                updated[i] = row.copy(duplicateStatus = DuplicateStatus.Exact(match), isSelected = false)
                usedDbTxPks.add(match.pk)
            }
        }

        // Pass 2: Date-shifted <= 5 days
        for (i in updated.indices) {
            val row = updated[i]
            if (row.duplicateStatus != DuplicateStatus.None || !row.isValid) continue
            val rDate = row.dateMillis ?: continue
            val rUnits = row.units ?: continue
            val rPrice = row.pricePerUnit ?: continue
            val rCash = rUnits * rPrice
            val match = candidates(row).firstOrNull { tx ->
                val diff = abs(BankingCalculator.daysBetween(tx.dateMillis, rDate))
                diff <= 5 && (abs(tx.units - rUnits) < 0.001 || abs((tx.units * tx.pricePerUnit) - rCash) < 2.0)
            }
            if (match != null) {
                updated[i] = row.copy(duplicateStatus = DuplicateStatus.Fuzzy1Day(match, match.dateMillis), isSelected = false)
                usedDbTxPks.add(match.pk)
            }
        }

        // Pass 3: Combined rows into single DB tx
        val unmatchedIndices = updated.indices.filter {
            updated[it].duplicateStatus == DuplicateStatus.None && updated[it].isValid && updated[it].dateMillis != null && updated[it].units != null
        }
        val unusedDbTxs = existingTransactions.filter { !usedDbTxPks.contains(it.pk) && it.assetPk != null }
        for (dbTx in unusedDbTxs) {
            val dbAsset = dbTx.assetPk?.let { assetsByPk[it] } ?: continue
            val dbCash = dbTx.units * dbTx.pricePerUnit
            val candIdx = unmatchedIndices.filter { idx ->
                val row = updated[idx]
                if (row.duplicateStatus != DuplicateStatus.None || row.txType != dbTx.type || row.dateMillis == null) return@filter false
                val rName = row.mappedAsset?.name ?: row.newAssetName ?: row.rawAssetName ?: ""
                if (!isAssetNameMatch(dbAsset, rName)) return@filter false
                abs(BankingCalculator.daysBetween(dbTx.dateMillis, row.dateMillis)) <= 5
            }
            if (candIdx.size >= 2) {
                var foundCombo: List<Int>? = null
                for (r in 2..min(4, candIdx.size)) {
                    fun search(start: Int, cur: List<Int>, curU: Double, curC: Double) {
                        if (foundCombo != null) return
                        if (cur.size == r) {
                            if (abs(curU - dbTx.units) < 0.01 || abs(curC - dbCash) < 2.0) foundCombo = cur
                            return
                        }
                        for (k in start until candIdx.size) {
                            val rIdx = candIdx[k]
                            val ru = updated[rIdx].units ?: 0.0
                            val rp = updated[rIdx].pricePerUnit ?: 0.0
                            search(k + 1, cur + rIdx, curU + ru, curC + ru * rp)
                        }
                    }
                    search(0, emptyList(), 0.0, 0.0)
                    if (foundCombo != null) break
                }
                foundCombo?.let { combo ->
                    val uStr = String.format(Locale.US, "%.2f", dbTx.units)
                    for (rIdx in combo) {
                        updated[rIdx] = updated[rIdx].copy(duplicateStatus = DuplicateStatus.Combined(dbTx, "$uStr units"), isSelected = false)
                    }
                    usedDbTxPks.add(dbTx.pk)
                }
            }
        }

        for (i in updated.indices) {
            if (updated[i].duplicateStatus == DuplicateStatus.None) updated[i] = updated[i].copy(isSelected = true)
        }
        return updated
    }

    fun resolveExchangeRate(
        txType: TransactionType,
        inrRateCol: Double?,
        ttBuyRateCol: Double?,
        ttSellRateCol: Double?,
        categoryFallbackRate: Double?
    ): Double? = when (txType) {
        TransactionType.SELL -> ttBuyRateCol ?: inrRateCol ?: categoryFallbackRate
        TransactionType.BUY -> ttSellRateCol ?: inrRateCol ?: categoryFallbackRate
        TransactionType.DIVIDEND -> ttBuyRateCol ?: inrRateCol ?: categoryFallbackRate
    }
}

object ImportTemplateGenerator {
    fun generateTemplateCSV(holdingType: HoldingType): String = when (holdingType) {
        HoldingType.INVESTMENT -> """
            Transaction Date,Asset Name,Transaction Type,Quantity / Units,Price per Unit,INR Exchange Rate,Notes
            2024-01-15,"Tata Consultancy Services",BUY,10,3850.50,1.0,"SIP Purchase"
            2024-03-20,"UTI Nifty 50 Index Fund",BUY,150.25,125.40,1.0,"Monthly Mutual Fund SIP"
            2024-06-10,"Tata Consultancy Services",DIVIDEND,1,480.00,1.0,"Final Dividend FY24"
            2024-07-05,"Tata Consultancy Services",SELL,5,4200.00,1.0,"Profit Booking"
        """.trimIndent()
        HoldingType.EPF -> """
            Transaction Date,Account / Organization Name,Transaction Type,Amount / Contribution,Notes
            2024-01-31,"EPFO - Main Account",EMPLOYEE_CONTRIBUTION,15000.00,"Monthly Salary Deduction"
            2024-01-31,"EPFO - Main Account",EMPLOYER_CONTRIBUTION,15000.00,"Employer Match Contribution"
            2024-02-28,"EPFO - Main Account",EMPLOYEE_CONTRIBUTION,15000.00,"Monthly Salary Deduction"
            2024-02-28,"EPFO - Main Account",EMPLOYER_CONTRIBUTION,15000.00,"Employer Match Contribution"
            2024-03-31,"EPFO - Main Account",INTEREST,24500.00,"Annual EPFO Interest Credit @ 8.25%"
        """.trimIndent()
        HoldingType.FIXED_DEPOSIT -> """
            Transaction Date,FD / Account Name,Transaction Type,Amount / Payment,Notes
            2024-01-01,"HDFC Bank 1Y FD - 908123",DEPOSIT,100000.00,"Initial FD Principal Payment"
            2024-04-01,"HDFC Bank 1Y FD - 908123",INTEREST,1850.00,"Q1 Compounded Interest Credited"
            2024-07-01,"HDFC Bank 1Y FD - 908123",INTEREST,1884.00,"Q2 Compounded Interest Credited"
            2024-12-31,"HDFC Bank 1Y FD - 908123",MATURITY,107600.00,"Full FD Maturity Payout to Savings"
        """.trimIndent()
        HoldingType.INSURANCE_ANNUITY -> """
            Transaction Date,Policy Name / Number,Transaction Type,Amount / Premium,Notes
            2024-01-10,"LIC Jeevan Anand - Pol# 89012345",PREMIUM,50000.00,"Annual Policy Premium Receipt #4589"
            2024-03-31,"LIC Jeevan Anand - Pol# 89012345",BONUS,12500.00,"Declared Reversionary Bonus FY24"
            2024-06-15,"LIC Jeevan Anand - Pol# 89012345",SURVIVAL_BENEFIT,25000.00,"5-Year Money Back Benefit Payout"
        """.trimIndent()
        HoldingType.POST_OFFICE -> """
            Transaction Date,Scheme Name,Transaction Type,Amount / Contribution,Notes
            2024-04-05,"Public Provident Fund (PPF)",CONTRIBUTION,150000.00,"Annual Lump Sum PPF Deposit"
            2025-03-31,"Public Provident Fund (PPF)",INTEREST,10650.00,"FY24-25 Interest Credited @ 7.1%"
        """.trimIndent()
        HoldingType.BANK_BALANCE, HoldingType.BROKER_CASH -> """
            Transaction Date,Bank Account Name,Transaction Type,Amount,Notes
            2024-01-01,"ICICI Savings Account",DEPOSIT,25000.00,"Opening Balance / Deposit"
            2024-03-31,"ICICI Savings Account",INTEREST,350.00,"Q4 Savings Interest Credited"
            2024-04-15,"ICICI Savings Account",WITHDRAWAL,5000.00,"ATM Cash Withdrawal"
        """.trimIndent()
    }
}
