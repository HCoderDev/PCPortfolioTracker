package com.portfoliotracker.ui.screens

import android.content.ContentValues
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.portfoliotracker.data.*
import com.portfoliotracker.data.SwiftDataSqliteStore.Companion.putBool
import com.portfoliotracker.data.SwiftDataSqliteStore.Companion.putTimestamp
import com.portfoliotracker.domain.*
import com.portfoliotracker.domain.Formatters.formatted0
import com.portfoliotracker.domain.Formatters.formatted2
import com.portfoliotracker.domain.Formatters.formattedComma
import com.portfoliotracker.domain.Formatters.formattedCompact
import com.portfoliotracker.ui.components.AndroidFileShare
import com.portfoliotracker.ui.components.DropdownSelector
import com.portfoliotracker.ui.components.SegmentedControl
import com.portfoliotracker.ui.theme.AppCard
import com.portfoliotracker.ui.theme.AppTheme
import com.portfoliotracker.ui.theme.GainLossBadge
import com.portfoliotracker.ui.theme.PillBadge
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID
import kotlin.math.abs

// MARK: - Helper to resolve file display name from Uri

private fun getFileNameFromUri(context: android.content.Context, uri: Uri): String {
    var name = "Selected File"
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) {
            name = cursor.getString(idx) ?: name
        }
    }
    return name
}

// MARK: - 4-Step File Import Wizard Screen

private enum class ImportWizardStep(val stepNum: Int, val title: String) {
    SOURCE(1, "Source"),
    COLUMNS(2, "Columns"),
    ASSETS(3, "Assets"),
    REVIEW(4, "Review")
}

@Composable
fun FileImportWizardScreen(
    state: PortfolioState,
    store: SwiftDataSqliteStore,
    initialCategoryPk: Long? = null,
    initialMode: ImportMode = ImportMode.TRANSACTIONS,
    onDone: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var currentStep by remember { mutableStateOf(ImportWizardStep.SOURCE) }
    var importMode by remember { mutableStateOf(initialMode) }
    var selectedCategoryPk by remember(state.categories) {
        mutableStateOf(initialCategoryPk ?: state.categories.firstOrNull { !it.isBankCategory }?.pk ?: state.categories.firstOrNull()?.pk)
    }
    val selectedCategory = selectedCategoryPk?.let { state.categoriesByPk[it] }

    // File data
    var loadedFileName by remember { mutableStateOf<String?>(null) }
    var loadedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var availableSheets by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedSheet by remember { mutableStateOf<String?>(null) }
    var rawCSVText by remember { mutableStateOf("") }
    var allParsedRows by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    var skipHeaderRows by remember { mutableStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }

    // Step 2: Column mapping & Transaction Type mapping
    var columnMappings by remember { mutableStateOf<Map<Int, TargetField>>(emptyMap()) }
    var distinctRawTxTypes by remember { mutableStateOf<List<String>>(emptyList()) }
    var txTypeOverrides by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var defaultSingleRawType by remember { mutableStateOf("BUY") }

    // Step 3: Asset mapping & Rename / Alias
    var distinctRawAssetNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var assetMappings by remember { mutableStateOf<Map<String, AssetMappingChoice>>(emptyMap()) }
    var defaultBrokerPk by remember(state.brokers) { mutableStateOf(state.brokers.firstOrNull()?.pk) }
    var saveMatchedAsAlias by remember { mutableStateOf(true) }
    var renameAssetChoices by remember { mutableStateOf<Set<String>>(emptySet()) }

    // Step 4: Parsed Rows & Review
    var reviewRows by remember { mutableStateOf<List<ParsedImportRow>>(emptyList()) }
    var defaultNewPriceStr by remember { mutableStateOf("0") }
    var hideDuplicates by remember { mutableStateOf(false) }

    // Post-import report
    var postImportReport by remember { mutableStateOf<PostImportReport?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val headersRow = allParsedRows.getOrNull(skipHeaderRows) ?: emptyList()
    val dataRowsAfterHeader = if (skipHeaderRows + 1 < allParsedRows.size) {
        allParsedRows.drop(skipHeaderRows + 1)
    } else emptyList()

    fun autoMapHeaders(headers: List<String>) {
        val next = mutableMapOf<Int, TargetField>()
        headers.forEachIndexed { idx, rawH ->
            val h = rawH.trim().lowercase()
            val mapped = when {
                h.contains("date") -> TargetField.DATE
                h.contains("asset") || h.contains("symbol") || h.contains("stock") || h.contains("fund") || h.contains("scheme") || h.contains("name") || h.contains("description") || h.contains("particular") -> TargetField.ASSET_NAME
                h.contains("type") || h.contains("action") || h.contains("dr/cr") || h.contains("side") -> TargetField.TRANSACTION_TYPE
                h.contains("qty") || h.contains("quantity") || h.contains("unit") || h.contains("shares") -> TargetField.QUANTITY
                h.contains("price") || h.contains("nav") || h == "rate" -> TargetField.PRICE
                h.contains("tt buy") || h.contains("ttbuy") -> TargetField.TT_BUY_RATE
                h.contains("tt sell") || h.contains("ttsell") -> TargetField.TT_SELL_RATE
                h.contains("inr") || h.contains("fx") || h.contains("exchange") -> TargetField.INR_EXCHANGE_RATE
                h.contains("amount") || h.contains("total") || h.contains("value") || h.contains("contribution") || h.contains("dividend") || h.contains("deposit") || h.contains("credit") || h.contains("debit") -> TargetField.AMOUNT
                else -> TargetField.IGNORE
            }
            next[idx] = mapped
        }
        columnMappings = next
    }

    fun applyParsedTable(rows: List<List<String>>, autoDetectHeader: Boolean = true) {
        allParsedRows = rows
        if (autoDetectHeader) {
            val likelyHeaderIdx = rows.indexOfFirst { row ->
                val nonEmpty = row.count { it.trim().isNotEmpty() }
                val joined = row.joinToString(" ").lowercase()
                nonEmpty >= 2 && (joined.contains("date") || joined.contains("asset") || joined.contains("symbol") || joined.contains("amount") || joined.contains("price") || joined.contains("unit"))
            }.coerceAtLeast(0)
            skipHeaderRows = likelyHeaderIdx
        } else {
            skipHeaderRows = skipHeaderRows.coerceIn(0, (rows.size - 1).coerceAtLeast(0))
        }
        rows.getOrNull(skipHeaderRows)?.let { autoMapHeaders(it) }
    }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        loadError = null
        try {
            val name = getFileNameFromUri(context, uri)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Cannot read selected file")
            loadedFileName = name
            loadedBytes = bytes
            if (name.endsWith(".xlsx", ignoreCase = true) || name.endsWith(".xlsm", ignoreCase = true)) {
                val sheets = XLSXParser.getSheetNames(bytes)
                availableSheets = sheets
                val firstSheet = sheets.firstOrNull()
                selectedSheet = firstSheet
                val parsed = XLSXParser.parse(bytes, firstSheet)
                applyParsedTable(parsed, true)
            } else {
                availableSheets = emptyList()
                selectedSheet = null
                val text = bytes.toString(Charsets.UTF_8)
                rawCSVText = text
                applyParsedTable(CSVParser.parse(text), true)
            }
        } catch (e: Exception) {
            loadError = e.message ?: "Failed to read file"
        }
    }

    fun prepareStep2() {
        val headers = headersRow
        if (columnMappings.isEmpty() && headers.isNotEmpty()) {
            autoMapHeaders(headers)
        }
        val typeCol = columnMappings.entries.firstOrNull { it.value == TargetField.TRANSACTION_TYPE }?.key
        val cat = selectedCategory
        val defaultHType = if (cat?.isBankCategory == true) HoldingType.BANK_BALANCE else {
            state.assetsForCategory(cat?.pk ?: -1L).firstOrNull()?.holdingType(cat) ?: HoldingType.INVESTMENT
        }
        defaultSingleRawType = if (importMode == ImportMode.DIVIDENDS) TransactionType.DIVIDEND.rawValue
        else TransactionTypeRegistry.config(defaultHType).defaultTransactionType

        if (typeCol != null) {
            val distinct = dataRowsAfterHeader.mapNotNull { it.getOrNull(typeCol)?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct()
            distinctRawTxTypes = distinct
            val overrides = mutableMapOf<String, String>()
            for (raw in distinct) {
                overrides[raw] = ImportEngine.inferRawTxType(raw, defaultHType) ?: defaultSingleRawType
            }
            txTypeOverrides = overrides
        } else {
            distinctRawTxTypes = emptyList()
            txTypeOverrides = emptyMap()
        }
        currentStep = ImportWizardStep.COLUMNS
    }

    fun prepareStep3() {
        val assetCol = columnMappings.entries.firstOrNull { it.value == TargetField.ASSET_NAME }?.key
        val assetsInCat = selectedCategory?.let { state.assetsForCategory(it.pk) } ?: emptyList()
        if (assetCol != null) {
            val distinct = dataRowsAfterHeader.mapNotNull { it.getOrNull(assetCol)?.trim()?.takeIf { s -> s.isNotEmpty() } }.distinct()
            distinctRawAssetNames = distinct
            val mapped = mutableMapOf<String, AssetMappingChoice>()
            for (rawName in distinct) {
                val matched = assetsInCat.firstOrNull { ImportEngine.isAssetNameMatch(it, rawName) }
                mapped[rawName] = if (matched != null) AssetMappingChoice.Existing(matched) else AssetMappingChoice.CreateNew(rawName)
            }
            assetMappings = mapped
        } else {
            distinctRawAssetNames = emptyList()
            assetMappings = emptyMap()
        }
        currentStep = ImportWizardStep.ASSETS
    }

    fun prepareStep4() {
        val dateCol = columnMappings.entries.firstOrNull { it.value == TargetField.DATE }?.key
        val assetCol = columnMappings.entries.firstOrNull { it.value == TargetField.ASSET_NAME }?.key
        val typeCol = columnMappings.entries.firstOrNull { it.value == TargetField.TRANSACTION_TYPE }?.key
        val qtyCol = columnMappings.entries.firstOrNull { it.value == TargetField.QUANTITY }?.key
        val priceCol = columnMappings.entries.firstOrNull { it.value == TargetField.PRICE }?.key
        val amountCol = columnMappings.entries.firstOrNull { it.value == TargetField.AMOUNT }?.key
        val inrCol = columnMappings.entries.firstOrNull { it.value == TargetField.INR_EXCHANGE_RATE }?.key
        val ttBuyCol = columnMappings.entries.firstOrNull { it.value == TargetField.TT_BUY_RATE }?.key
        val ttSellCol = columnMappings.entries.firstOrNull { it.value == TargetField.TT_SELL_RATE }?.key

        val cat = selectedCategory
        val defaultHType = if (cat?.isBankCategory == true) HoldingType.BANK_BALANCE else {
            state.assetsForCategory(cat?.pk ?: -1L).firstOrNull()?.holdingType(cat) ?: HoldingType.INVESTMENT
        }

        val parsed = dataRowsAfterHeader.mapIndexedNotNull { idx, row ->
            if (row.all { it.trim().isEmpty() }) return@mapIndexedNotNull null
            val rawAsset = assetCol?.let { row.getOrNull(it)?.trim() }
            val choice = if (rawAsset != null) assetMappings[rawAsset] else null
            if (choice is AssetMappingChoice.Ignore) return@mapIndexedNotNull null

            val dateMillis = dateCol?.let { row.getOrNull(it)?.let { s -> ImportEngine.parseDate(s) } }
            val rawTypeVal = typeCol?.let { row.getOrNull(it)?.trim() }
            val resolvedRawType = if (!rawTypeVal.isNullOrEmpty()) {
                txTypeOverrides[rawTypeVal] ?: ImportEngine.inferRawTxType(rawTypeVal, defaultHType) ?: defaultSingleRawType
            } else defaultSingleRawType

            val resolvedBaseType = when {
                importMode == ImportMode.DIVIDENDS -> TransactionType.DIVIDEND
                resolvedRawType.equals("DIVIDEND", ignoreCase = true) ||
                    resolvedRawType.contains("INTEREST", ignoreCase = true) ||
                    resolvedRawType.contains("COUPON", ignoreCase = true) -> TransactionType.DIVIDEND
                resolvedRawType.equals("SELL", ignoreCase = true) ||
                    resolvedRawType.contains("WITHDRAWAL", ignoreCase = true) ||
                    resolvedRawType.contains("MATURITY", ignoreCase = true) ||
                    TransactionTypeRegistry.config(resolvedRawType, defaultHType).cashDirection == CashDirection.INFLOW -> TransactionType.SELL
                else -> TransactionType.BUY
            }

            val qtyRaw = qtyCol?.let { row.getOrNull(it)?.let { s -> ImportEngine.parseNumber(s) } }
            val priceRaw = priceCol?.let { row.getOrNull(it)?.let { s -> ImportEngine.parseNumber(s) } }
            val amountRaw = amountCol?.let { row.getOrNull(it)?.let { s -> ImportEngine.parseNumber(s) } }

            var finalUnits = qtyRaw
            var finalPrice = priceRaw
            if (resolvedBaseType == TransactionType.DIVIDEND || !TransactionTypeRegistry.config(resolvedRawType, defaultHType).isUnitBased) {
                val amt = amountRaw ?: if (qtyRaw != null && priceRaw != null) qtyRaw * priceRaw else priceRaw
                finalUnits = 1.0
                finalPrice = amt?.let { abs(it) }
            } else {
                if (finalPrice == null && amountRaw != null && finalUnits != null && abs(finalUnits) > 0.000001) {
                    finalPrice = abs(amountRaw / finalUnits)
                }
                if (finalUnits == null && amountRaw != null && finalPrice != null && abs(finalPrice) > 0.000001) {
                    finalUnits = abs(amountRaw / finalPrice)
                }
                if (finalUnits == null && finalPrice == null && amountRaw != null) {
                    finalUnits = 1.0
                    finalPrice = abs(amountRaw)
                }
            }

            val mappedAsset = (choice as? AssetMappingChoice.Existing)?.asset
            val newAssetName = (choice as? AssetMappingChoice.CreateNew)?.name ?: rawAsset

            val inrRate = ImportEngine.resolveExchangeRate(
                txType = resolvedBaseType,
                inrRateCol = inrCol?.let { row.getOrNull(it)?.let { s -> ImportEngine.parseNumber(s) } },
                ttBuyRateCol = ttBuyCol?.let { row.getOrNull(it)?.let { s -> ImportEngine.parseNumber(s) } },
                ttSellRateCol = ttSellCol?.let { row.getOrNull(it)?.let { s -> ImportEngine.parseNumber(s) } },
                categoryFallbackRate = cat?.lastInrExchangeRate
            )

            val err = when {
                dateMillis == null -> "Invalid/missing Date"
                mappedAsset == null && newAssetName.isNullOrBlank() -> "Missing Asset Name"
                importMode != ImportMode.BULK_EXCHANGE_RATES && (finalPrice == null || finalPrice < 0.0) -> "Missing Price/Amount"
                importMode != ImportMode.BULK_EXCHANGE_RATES && (finalUnits == null || finalUnits <= 0.0) -> "Missing Units"
                else -> null
            }

            ParsedImportRow(
                rowIndex = idx + skipHeaderRows + 2,
                rawData = row,
                dateMillis = dateMillis,
                rawAssetName = rawAsset,
                mappedAsset = mappedAsset,
                newAssetName = newAssetName,
                units = finalUnits?.let { abs(it) },
                pricePerUnit = finalPrice?.let { abs(it) },
                txType = resolvedBaseType,
                rawTxType = resolvedRawType,
                inrExchangeRate = inrRate,
                ttBuyRate = ttBuyCol?.let { row.getOrNull(it)?.let { s -> ImportEngine.parseNumber(s) } },
                ttSellRate = ttSellCol?.let { row.getOrNull(it)?.let { s -> ImportEngine.parseNumber(s) } },
                isSelected = err == null,
                validationError = err
            )
        }

        reviewRows = ImportEngine.detectDuplicates(parsed, state.transactions, state.assetsByPk)
        currentStep = ImportWizardStep.REVIEW
    }

    fun executeImport() {
        val cat = selectedCategory ?: return
        val selectedRows = reviewRows.filter { it.isSelected && it.isValid && it.dateMillis != null }
        if (selectedRows.isEmpty()) {
            statusMessage = "No valid rows selected for import."
            return
        }
        val defaultPrice = defaultNewPriceStr.toDoubleOrNull() ?: 0.0
        val existingHType = state.assetsForCategory(cat.pk).firstOrNull()?.holdingType(cat) ?: HoldingType.INVESTMENT
        val now = System.currentTimeMillis()
        val insertedTxPks = mutableListOf<Long>()
        val insertedAssetPks = mutableListOf<Long>()
        val createdByName = mutableMapOf<String, AssetEntity>()
        val handledAliases = mutableSetOf<Long>()

        var buyCount = 0; var sellCount = 0; var divCount = 0
        var buyVal = 0.0; var sellVal = 0.0; var divVal = 0.0
        val rawCounts = mutableMapOf<String, Int>()
        val rawTotals = mutableMapOf<String, Double>()
        val impactMap = mutableMapOf<String, PostImportReport.AssetImpact>()

        store.inTransaction { db ->
            val currentMaxPkMap = mutableMapOf<String, Long>()
            for (row in selectedRows) {
                var targetAssetPk = row.mappedAsset?.pk
                var targetAssetName = row.mappedAsset?.name ?: row.newAssetName ?: row.rawAssetName ?: "Imported Asset"

                if (row.mappedAsset != null && !handledAliases.contains(row.mappedAsset.pk)) {
                    handledAliases.add(row.mappedAsset.pk)
                    val stmtName = row.rawAssetName?.trim().orEmpty()
                    if (stmtName.isNotEmpty() && !stmtName.equals(row.mappedAsset.name, ignoreCase = true)) {
                        if (renameAssetChoices.contains(stmtName)) {
                            val newAliases = (row.mappedAsset.aliases + row.mappedAsset.name).distinct().joinToString("|||")
                            store.updateRow(db, "ZASSET", row.mappedAsset.pk, ContentValues().apply {
                                put("ZNAME", stmtName)
                                put("ZALIASESRAW", newAliases)
                            })
                            targetAssetName = stmtName
                        } else if (saveMatchedAsAlias) {
                            val newAliases = (row.mappedAsset.aliases + stmtName).distinct().joinToString("|||")
                            store.updateRow(db, "ZASSET", row.mappedAsset.pk, ContentValues().apply {
                                put("ZALIASESRAW", newAliases)
                            })
                        }
                    }
                }

                if (targetAssetPk == null) {
                    val key = targetAssetName.lowercase()
                    val existingNew = createdByName[key]
                    if (existingNew != null) {
                        targetAssetPk = existingNew.pk
                    } else {
                        val cmpPrice = if (defaultPrice > 0.0) defaultPrice else (row.pricePerUnit ?: 0.0)
                        val newPk = store.insertRow(db, "Asset", "ZASSET", ContentValues().apply {
                            put("ZNAME", targetAssetName)
                            put("ZCATEGORY", cat.pk)
                            put("ZHOLDINGTYPERAW", existingHType.rawValue)
                            put("ZCURRENTPRICE", cmpPrice)
                            put("ZTAXASSETTYPERAW", TaxAssetType.EQUITY.rawValue)
                            put("ZTARGETALLOCATIONRAW", 0.0)
                            putTimestamp("ZLASTUPDATEDDATERAW", now)
                        })
                        insertedAssetPks.add(newPk)
                        createdByName[key] = AssetEntity(pk = newPk, name = targetAssetName, categoryPk = cat.pk, currentPrice = cmpPrice)
                        targetAssetPk = newPk
                    }
                }

                val tType = row.txType ?: TransactionType.BUY
                val rawT = row.rawTxType ?: tType.rawValue
                val u = row.units ?: 1.0
                val p = row.pricePerUnit ?: 0.0
                val amt = if (tType == TransactionType.DIVIDEND || !TransactionTypeRegistry.config(rawT, existingHType).isUnitBased) p else u * p

                val txPk = store.insertRow(db, "AssetTransaction", "ZASSETTRANSACTION", ContentValues().apply {
                    put("ZTYPE", tType.rawValue)
                    put("ZRAWTYPERAW", rawT)
                    put("ZUNITS", if (tType == TransactionType.DIVIDEND || !TransactionTypeRegistry.config(rawT, existingHType).isUnitBased) 0.0 else u)
                    put("ZPRICEPERUNIT", p)
                    putTimestamp("ZDATE", row.dateMillis!!)
                    putTimestamp("ZCREATEDAT", now)
                    put("ZASSET", targetAssetPk)
                    if (defaultBrokerPk != null) put("ZBROKER", defaultBrokerPk) else putNull("ZBROKER")
                    if (row.inrExchangeRate != null) put("ZINREXCHANGERATE", row.inrExchangeRate) else putNull("ZINREXCHANGERATE")
                    put("ZNOTES", "Imported from ${loadedFileName ?: "CSV/Excel"}")
                })
                insertedTxPks.add(txPk)

                when (tType) {
                    TransactionType.BUY -> { buyCount++; buyVal += amt }
                    TransactionType.SELL -> { sellCount++; sellVal += amt }
                    TransactionType.DIVIDEND -> { divCount++; divVal += amt }
                }
                rawCounts[rawT] = (rawCounts[rawT] ?: 0) + 1
                rawTotals[rawT] = (rawTotals[rawT] ?: 0.0) + amt

                val prevImp = impactMap[targetAssetName] ?: PostImportReport.AssetImpact(assetName = targetAssetName)
                impactMap[targetAssetName] = when (tType) {
                    TransactionType.BUY -> prevImp.copy(buyUnits = prevImp.buyUnits + u, buyValue = prevImp.buyValue + amt, buyCount = prevImp.buyCount + 1)
                    TransactionType.SELL -> prevImp.copy(sellUnits = prevImp.sellUnits + u, sellValue = prevImp.sellValue + amt, sellCount = prevImp.sellCount + 1)
                    TransactionType.DIVIDEND -> prevImp.copy(dividendCount = prevImp.dividendCount + 1, dividendValue = prevImp.dividendValue + amt)
                }
            }
        }

        postImportReport = PostImportReport(
            totalImportedCount = insertedTxPks.size,
            buyCount = buyCount,
            sellCount = sellCount,
            dividendCount = divCount,
            newAssetsCreatedCount = insertedAssetPks.size,
            totalBuyValue = buyVal,
            totalSellValue = sellVal,
            totalDividendValue = divVal,
            categoryName = cat.name,
            currencyCode = cat.currencyCode,
            currencySymbol = Formatters.currencySymbol(cat.currencyCode),
            rawTypeCounts = rawCounts,
            rawTypeTotals = rawTotals,
            insertedTransactionPks = insertedTxPks,
            insertedAssetPks = insertedAssetPks,
            assetImpacts = impactMap.values.sortedByDescending { it.buyValue + it.sellValue + it.dividendValue }
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Step Indicator Bar
        AppCard(contentPadding = PaddingValues(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                ImportWizardStep.values().forEach { step ->
                    val active = step == currentStep
                    val passed = step.stepNum < currentStep.stepNum
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clickable(enabled = step.stepNum < currentStep.stepNum) { currentStep = step }
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        active -> AppTheme.Accent
                                        passed -> AppTheme.Profit
                                        else -> MaterialTheme.colorScheme.surfaceVariant
                                    }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "${step.stepNum}",
                                color = if (active || passed) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            step.title,
                            fontSize = 11.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) AppTheme.Accent else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        statusMessage?.let { msg ->
            Text(msg, color = AppTheme.Loss, fontSize = 12.sp)
        }

        Box(modifier = Modifier.weight(1f)) {
            when (currentStep) {
                ImportWizardStep.SOURCE -> {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AppCard {
                            Text("Import Mode & Target Category", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.height(8.dp))
                            SegmentedControl(
                                options = ImportMode.values().map { it.rawValue },
                                selectedIndex = ImportMode.values().indexOf(importMode),
                                onSelect = { importMode = ImportMode.values()[it] }
                            )
                            Spacer(Modifier.height(10.dp))
                            DropdownSelector(
                                label = "Target Portfolio Category",
                                selectedText = selectedCategory?.let { "${it.name} (${it.currencyCode})" } ?: "Select Category",
                                options = state.categories,
                                optionLabel = { "${it.name} (${it.currencyCode})" },
                                onSelect = { selectedCategoryPk = it.pk }
                            )
                        }

                        AppCard {
                            Text("1. Choose Statement File (CSV / XLSX / Paste)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { fileLauncher.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.FileOpen, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Pick File", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val hType = selectedCategory?.let { cat ->
                                            state.assetsForCategory(cat.pk).firstOrNull()?.holdingType(cat)
                                        } ?: HoldingType.INVESTMENT
                                        val csv = ImportTemplateGenerator.generateTemplateCSV(hType)
                                        AndroidFileShare.shareTextFile(context, "ImportTemplate_${hType.rawValue}.csv", csv)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Download, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Template", maxLines = 1)
                                }
                            }
                            loadedFileName?.let {
                                Spacer(Modifier.height(6.dp))
                                Text("Loaded: $it (${allParsedRows.size} rows)", fontSize = 12.sp, color = AppTheme.Profit, fontWeight = FontWeight.Medium)
                            }
                            loadError?.let {
                                Spacer(Modifier.height(6.dp))
                                Text(it, fontSize = 12.sp, color = AppTheme.Loss)
                            }
                            if (availableSheets.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                DropdownSelector(
                                    label = "Excel Worksheet",
                                    selectedText = selectedSheet ?: "Select Sheet",
                                    options = availableSheets,
                                    optionLabel = { it },
                                    onSelect = { sheet ->
                                        selectedSheet = sheet
                                        loadedBytes?.let { bytes ->
                                            applyParsedTable(XLSXParser.parse(bytes, sheet), true)
                                        }
                                    }
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = rawCSVText,
                                onValueChange = { text ->
                                    rawCSVText = text
                                    loadedFileName = "Pasted CSV"
                                    applyParsedTable(CSVParser.parse(text), true)
                                },
                                label = { Text("Or Paste CSV / Tabular Data Here") },
                                minLines = 3,
                                maxLines = 5,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (allParsedRows.isNotEmpty()) {
                            AppCard {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Header Row Index: #${skipHeaderRows + 1}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedButton(onClick = {
                                            if (skipHeaderRows > 0) {
                                                skipHeaderRows--
                                                allParsedRows.getOrNull(skipHeaderRows)?.let { autoMapHeaders(it) }
                                            }
                                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("-") }
                                        OutlinedButton(onClick = {
                                            if (skipHeaderRows + 1 < allParsedRows.size) {
                                                skipHeaderRows++
                                                allParsedRows.getOrNull(skipHeaderRows)?.let { autoMapHeaders(it) }
                                            }
                                        }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("+") }
                                    }
                                }
                                Text("Tap any preview row below to set it as the Header Row:", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(6.dp))
                                allParsedRows.take(10).forEachIndexed { idx, r ->
                                    val isHeader = idx == skipHeaderRows
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).clickable {
                                            skipHeaderRows = idx
                                            autoMapHeaders(r)
                                        },
                                        color = if (isHeader) AppTheme.Accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Row(modifier = Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text("#${idx + 1}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (isHeader) AppTheme.Accent else MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(r.take(5).joinToString(" | "), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = { prepareStep2() },
                            enabled = selectedCategory != null && dataRowsAfterHeader.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Next: Map Columns (${dataRowsAfterHeader.size} rows)")
                        }
                    }
                }

                ImportWizardStep.COLUMNS -> {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AppCard {
                            Text("Map File Columns", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.height(8.dp))
                            headersRow.forEachIndexed { idx, colHeader ->
                                val sample = dataRowsAfterHeader.firstOrNull()?.getOrNull(idx).orEmpty()
                                val currentField = columnMappings[idx] ?: TargetField.IGNORE
                                DropdownSelector(
                                    label = "Col #${idx + 1}: \"$colHeader\" (e.g. $sample)",
                                    selectedText = currentField.rawValue,
                                    options = TargetField.values().toList(),
                                    optionLabel = { it.rawValue },
                                    onSelect = { selected ->
                                        columnMappings = columnMappings.toMutableMap().apply { put(idx, selected) }
                                    }
                                )
                                Spacer(Modifier.height(6.dp))
                            }
                        }

                        val hType = selectedCategory?.let { cat ->
                            if (cat.isBankCategory) HoldingType.BANK_BALANCE
                            else state.assetsForCategory(cat.pk).firstOrNull()?.holdingType(cat) ?: HoldingType.INVESTMENT
                        } ?: HoldingType.INVESTMENT
                        val allowedRawTypes = TransactionTypeRegistry.config(hType).allowedTransactions.map { it.rawType }

                        AppCard {
                            Text("Transaction Type Mapping", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.height(8.dp))
                            if (distinctRawTxTypes.isEmpty()) {
                                DropdownSelector(
                                    label = "Default Transaction Type for All Rows",
                                    selectedText = defaultSingleRawType,
                                    options = allowedRawTypes,
                                    optionLabel = { it },
                                    onSelect = { defaultSingleRawType = it }
                                )
                            } else {
                                distinctRawTxTypes.forEach { rawT ->
                                    DropdownSelector(
                                        label = "Statement Value: \"$rawT\"",
                                        selectedText = txTypeOverrides[rawT] ?: defaultSingleRawType,
                                        options = allowedRawTypes,
                                        optionLabel = { it },
                                        onSelect = { picked ->
                                            txTypeOverrides = txTypeOverrides.toMutableMap().apply { put(rawT, picked) }
                                        }
                                    )
                                    Spacer(Modifier.height(6.dp))
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { currentStep = ImportWizardStep.SOURCE }, modifier = Modifier.weight(1f)) {
                                Text("Back")
                            }
                            Button(onClick = { prepareStep3() }, modifier = Modifier.weight(1f)) {
                                Text("Next: Map Assets")
                            }
                        }
                    }
                }

                ImportWizardStep.ASSETS -> {
                    val assetsInCat = selectedCategory?.let { state.assetsForCategory(it.pk) } ?: emptyList()
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        AppCard {
                            Text("Import Options", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.height(8.dp))
                            DropdownSelector(
                                label = "Default Broker / Account",
                                selectedText = defaultBrokerPk?.let { state.brokersByPk[it]?.name } ?: "None",
                                options = listOf<BrokerEntity?>(null) + state.brokers,
                                optionLabel = { it?.name ?: "None" },
                                onSelect = { defaultBrokerPk = it?.pk }
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Save matched statement names as asset aliases", fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Switch(checked = saveMatchedAsAlias, onCheckedChange = { saveMatchedAsAlias = it })
                            }
                        }

                        AppCard {
                            Text("Map Statement Assets (${distinctRawAssetNames.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.height(8.dp))
                            if (distinctRawAssetNames.isEmpty()) {
                                Text("No Asset Name column mapped.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                val choiceOptions: List<Pair<String, AssetMappingChoice>> =
                                    assetsInCat.map { "Existing: ${it.name}" to AssetMappingChoice.Existing(it) }
                                distinctRawAssetNames.forEach { rawName ->
                                    val curChoice = assetMappings[rawName] ?: AssetMappingChoice.CreateNew(rawName)
                                    val labelText = when (curChoice) {
                                        is AssetMappingChoice.Existing -> "Existing: ${curChoice.asset.name}"
                                        is AssetMappingChoice.CreateNew -> "Create New: ${curChoice.name}"
                                        is AssetMappingChoice.Ignore -> "Ignore Asset"
                                    }
                                    val allOpts = listOf(
                                        "Create New: $rawName" to AssetMappingChoice.CreateNew(rawName),
                                        "Ignore Asset" to AssetMappingChoice.Ignore
                                    ) + choiceOptions

                                    DropdownSelector(
                                        label = "Statement: \"$rawName\"",
                                        selectedText = labelText,
                                        options = allOpts,
                                        optionLabel = { it.first },
                                        onSelect = { picked ->
                                            assetMappings = assetMappings.toMutableMap().apply { put(rawName, picked.second) }
                                        }
                                    )
                                    if (curChoice is AssetMappingChoice.Existing && !curChoice.asset.name.equals(rawName, ignoreCase = true)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Checkbox(
                                                checked = renameAssetChoices.contains(rawName),
                                                onCheckedChange = { checked ->
                                                    renameAssetChoices = if (checked) renameAssetChoices + rawName else renameAssetChoices - rawName
                                                }
                                            )
                                            Text("Rename existing asset to \"$rawName\"", fontSize = 11.sp)
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { currentStep = ImportWizardStep.COLUMNS }, modifier = Modifier.weight(1f)) {
                                Text("Back")
                            }
                            Button(onClick = { prepareStep4() }, modifier = Modifier.weight(1f)) {
                                Text("Next: Detect Duplicates")
                            }
                        }
                    }
                }

                ImportWizardStep.REVIEW -> {
                    val selectedCount = reviewRows.count { it.isSelected && it.isValid }
                    val dupCount = reviewRows.count { it.duplicateStatus.isDuplicate }
                    val visibleRows = if (hideDuplicates) reviewRows.filter { !it.duplicateStatus.isDuplicate } else reviewRows

                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppCard(contentPadding = PaddingValues(12.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Ready: $selectedCount / ${reviewRows.size}", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                Text("Duplicates: $dupCount", color = if (dupCount > 0) AppTheme.Warning else AppTheme.Profit, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = defaultNewPriceStr,
                                    onValueChange = { defaultNewPriceStr = it },
                                    label = { Text("New Asset Default CMP") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(horizontalAlignment = Alignment.End) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("Hide Dups", fontSize = 11.sp)
                                        Switch(checked = hideDuplicates, onCheckedChange = { hideDuplicates = it })
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = {
                                    reviewRows = reviewRows.map { if (it.isValid) it.copy(isSelected = true) else it }
                                }) { Text("Select Valid") }
                                TextButton(onClick = {
                                    reviewRows = reviewRows.map { if (it.isValid && !it.duplicateStatus.isDuplicate) it.copy(isSelected = true) else it.copy(isSelected = false) }
                                }) { Text("Skip Duplicates") }
                                TextButton(onClick = {
                                    reviewRows = reviewRows.map { it.copy(isSelected = false) }
                                }) { Text("Clear") }
                            }
                        }

                        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(visibleRows, key = { it.id }) { row ->
                                val statusColor = when {
                                    !row.isValid -> AppTheme.Loss
                                    row.duplicateStatus.isDuplicate -> AppTheme.Warning
                                    else -> AppTheme.Profit
                                }
                                AppCard(contentPadding = PaddingValues(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(
                                            checked = row.isSelected,
                                            enabled = row.isValid,
                                            onCheckedChange = { c ->
                                                reviewRows = reviewRows.map { if (it.id == row.id) it.copy(isSelected = c) else it }
                                            }
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(
                                                    row.mappedAsset?.name ?: row.newAssetName ?: row.rawAssetName ?: "Row ${row.rowIndex}",
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 13.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                PillBadge(row.validationError ?: row.duplicateStatus.label, statusColor)
                                            }
                                            Spacer(Modifier.height(2.dp))
                                            val dt = row.dateMillis?.let { Formatters.formatDateAbbreviated(it) } ?: "No Date"
                                            Text(
                                                "$dt • ${row.rawTxType ?: "-"} • Qty ${(row.units ?: 0.0).formatted2()} @ ${(row.pricePerUnit ?: 0.0).formatted2()}",
                                                fontSize = 11.sp,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = { currentStep = ImportWizardStep.ASSETS }, modifier = Modifier.weight(1f)) {
                                Text("Back")
                            }
                            Button(
                                onClick = { executeImport() },
                                enabled = selectedCount > 0,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Import $selectedCount Rows")
                            }
                        }
                    }
                }
            }
        }
    }

    postImportReport?.let { report ->
        ImportResultSummaryDialog(
            report = report,
            onUndoImport = {
                store.inTransaction { db ->
                    for (txPk in report.insertedTransactionPks) {
                        store.deleteRow(db, "ZASSETTRANSACTION", txPk)
                    }
                    for (assetPk in report.insertedAssetPks) {
                        store.deleteRow(db, "ZASSET", assetPk)
                    }
                }
                postImportReport = null
            },
            onDismiss = {
                postImportReport = null
                onDone()
            }
        )
    }
}

@Composable
fun ImportResultSummaryDialog(
    report: PostImportReport,
    onUndoImport: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.88f),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.CheckCircle, null, tint = AppTheme.Profit, modifier = Modifier.size(28.dp))
                    Column {
                        Text("Import Summary Report", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("${report.categoryName} (${report.currencyCode})", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item {
                        AppCard {
                            Text("Imported ${report.totalImportedCount} Transactions", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            if (report.newAssetsCreatedCount > 0) {
                                Text("${report.newAssetsCreatedCount} new assets created", fontSize = 12.sp, color = AppTheme.Accent)
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Buys (${report.buyCount})", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${report.currencySymbol}${report.totalBuyValue.formattedComma()}", fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                                }
                                Column {
                                    Text("Sells (${report.sellCount})", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${report.currencySymbol}${report.totalSellValue.formattedComma()}", fontWeight = FontWeight.Bold, color = AppTheme.Loss)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("Div/Int (${report.dividendCount})", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("${report.currencySymbol}${report.totalDividendValue.formattedComma()}", fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                                }
                            }
                        }
                    }

                    item {
                        AppCard {
                            Text("Asset-Level Impact", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.height(6.dp))
                            report.assetImpacts.forEach { imp ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(imp.assetName, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "Net Units: ${imp.netUnits.formatted2()} | +${imp.buyCount} / -${imp.sellCount} / Div ${imp.dividendCount}",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text("${report.currencySymbol}${imp.netValue.formattedCompact(report.currencyCode)}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                }
                                Divider()
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onUndoImport,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AppTheme.Loss),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Undo, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Undo Import")
                    }
                    Button(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text("Done")
                    }
                }
            }
        }
    }
}

// MARK: - Bulk Asset Price Update Screen

@Composable
fun BulkAssetUpdateScreen(
    state: PortfolioState,
    portfolioService: PortfolioService
) {
    val context = LocalContext.current
    var selectedCategoryPks by remember(state.categories) {
        mutableStateOf(state.categories.filter { !it.isBankCategory }.map { it.pk }.toSet())
    }
    var searchQuery by remember { mutableStateOf("") }
    var showInactive by remember { mutableStateOf(false) }
    var priceInputs by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var showCsvImport by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<String?>(null) }

    val matchingAssets = remember(state, selectedCategoryPks, searchQuery, showInactive) {
        state.assets.filter { asset ->
            val cat = state.categoryFor(asset)
            if (cat != null && !selectedCategoryPks.contains(cat.pk)) return@filter false
            if (!showInactive && asset.holdingType(cat) == HoldingType.INVESTMENT) {
                val units = PortfolioMetrics.totalUnits(asset, cat, state.transactionsForAsset(asset.pk))
                if (units <= 0.0001 || asset.isCompleted) return@filter false
            } else if (!showInactive && asset.isCompleted) {
                return@filter false
            }
            if (searchQuery.isNotBlank()) {
                val q = searchQuery.trim().lowercase()
                if (!asset.name.lowercase().contains(q) && !asset.ticker.lowercase().contains(q)) return@filter false
            }
            true
        }.sortedBy { it.name.lowercase() }
    }

    LaunchedEffect(matchingAssets) {
        val next = priceInputs.toMutableMap()
        matchingAssets.forEach { a ->
            if (!next.containsKey(a.pk)) next[a.pk] = a.currentPrice.formatted2()
        }
        priceInputs = next
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppCard(contentPadding = PaddingValues(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Bulk Asset Price Update", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { showCsvImport = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Text("Import CSV", fontSize = 11.sp)
                    }
                    OutlinedButton(onClick = {
                        val sb = StringBuilder("Asset Name,Ticker,Category,Current Price\n")
                        matchingAssets.forEach { a ->
                            sb.append("\"${a.name}\",\"${a.ticker}\",\"${state.categoryFor(a)?.name.orEmpty()}\",${a.currentPrice}\n")
                        }
                        AndroidFileShare.shareTextFile(context, "Portfolio_CMP_Sheet.csv", sb.toString())
                    }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Text("Export CSV", fontSize = 11.sp)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Filter by asset name or ticker") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                state.categories.filter { !it.isBankCategory }.forEach { cat ->
                    val sel = selectedCategoryPks.contains(cat.pk)
                    FilterChip(
                        selected = sel,
                        onClick = {
                            selectedCategoryPks = if (sel) selectedCategoryPks - cat.pk else selectedCategoryPks + cat.pk
                        },
                        label = { Text(cat.name, fontSize = 11.sp) }
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text("Show Inactive / Sold-off Assets", fontSize = 12.sp)
                Switch(checked = showInactive, onCheckedChange = { showInactive = it })
            }
        }

        statusBanner?.let {
            Text(it, color = AppTheme.Profit, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
        }

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(matchingAssets, key = { it.pk }) { asset ->
                val cat = state.categoryFor(asset)
                val sym = Formatters.currencySymbol(cat?.currencyCode ?: "INR")
                AppCard(contentPadding = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(asset.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${cat?.name.orEmpty()} • Current: $sym${asset.currentPrice.formatted2()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedTextField(
                            value = priceInputs[asset.pk] ?: asset.currentPrice.formatted2(),
                            onValueChange = { priceInputs = priceInputs.toMutableMap().apply { put(asset.pk, it) } },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.width(120.dp)
                        )
                    }
                }
            }
        }

        Button(
            onClick = {
                val updates = mutableMapOf<Long, Double>()
                matchingAssets.forEach { a ->
                    val parsed = priceInputs[a.pk]?.replace(",", "")?.toDoubleOrNull()
                    if (parsed != null && parsed >= 0.0 && abs(parsed - a.currentPrice) > 0.00001) {
                        updates[a.pk] = parsed
                    }
                }
                if (updates.isNotEmpty()) {
                    portfolioService.bulkUpdateAssetPrices(updates)
                    statusBanner = "Updated prices for ${updates.size} asset(s)."
                } else {
                    statusBanner = "No price changes detected."
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Save Updated Prices (${matchingAssets.size} shown)")
        }
    }

    if (showCsvImport) {
        BulkCMPImportDialog(
            matchingAssets = matchingAssets,
            onApply = { imported ->
                priceInputs = priceInputs.toMutableMap().apply {
                    imported.forEach { (pk, v) -> put(pk, v.formatted2()) }
                }
                statusBanner = "Matched ${imported.size} prices from CSV. Review & tap Save."
                showCsvImport = false
            },
            onDismiss = { showCsvImport = false }
        )
    }
}

@Composable
fun BulkCMPImportDialog(
    matchingAssets: List<AssetEntity>,
    onApply: (Map<Long, Double>) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var csvText by remember { mutableStateOf("") }
    var previewCount by remember { mutableStateOf<Int?>(null) }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val name = getFileNameFromUri(context, uri)
            val bytes = stream.readBytes()
            val rows = if (name.endsWith(".xlsx", true)) XLSXParser.parse(bytes) else CSVParser.parse(bytes.toString(Charsets.UTF_8))
            csvText = rows.joinToString("\n") { it.joinToString(",") }
        }
    }

    fun matchFromRows(): Map<Long, Double> {
        val rows = CSVParser.parse(csvText)
        val out = mutableMapOf<Long, Double>()
        for (r in rows) {
            if (r.size < 2) continue
            val name = r[0].trim()
            val price = r.lastOrNull { ImportEngine.parseNumber(it) != null }?.let { ImportEngine.parseNumber(it) } ?: continue
            val matched = matchingAssets.firstOrNull { ImportEngine.isAssetNameMatch(it, name) }
            if (matched != null) out[matched.pk] = price
        }
        return out
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Bulk CMP CSV/XLSX") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { launcher.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Pick CSV / XLSX File")
                }
                OutlinedTextField(
                    value = csvText,
                    onValueChange = { csvText = it; previewCount = null },
                    label = { Text("Asset Name, Price per row") },
                    minLines = 4,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                previewCount?.let { Text("Matched $it assets", color = AppTheme.Profit, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = { onApply(matchFromRows()) }) { Text("Apply Matched") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// MARK: - Bulk Exchange Rate Update Screen

@Composable
fun BulkExchangeRateUpdateScreen(
    state: PortfolioState,
    portfolioService: PortfolioService
) {
    val nonInrCategories = remember(state.categories) {
        state.categories.filter { !it.currencyCode.equals("INR", ignoreCase = true) }
    }
    var selectedCategoryPk by remember(nonInrCategories) { mutableStateOf(nonInrCategories.firstOrNull()?.pk) }
    val selectedCategory = selectedCategoryPk?.let { state.categoriesByPk[it] }

    var categoryRateStr by remember(selectedCategoryPk) {
        mutableStateOf(selectedCategory?.lastInrExchangeRate?.formatted2() ?: "85.00")
    }
    var txRateInputs by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var showForexImport by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val txsInCategory = remember(selectedCategoryPk, state.transactions, state.assets) {
        val catPk = selectedCategoryPk ?: return@remember emptyList()
        val assetPks = state.assets.filter { it.categoryPk == catPk }.map { it.pk }.toSet()
        state.transactions.filter { it.assetPk in assetPks }.sortedByDescending { it.dateMillis }
    }

    LaunchedEffect(txsInCategory) {
        val next = mutableMapOf<Long, String>()
        txsInCategory.forEach { tx -> next[tx.pk] = tx.inrExchangeRate?.formatted2() ?: "" }
        txRateInputs = next
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AppCard(contentPadding = PaddingValues(12.dp)) {
            Text("Bulk INR Exchange Rate Editor", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Spacer(Modifier.height(8.dp))
            if (nonInrCategories.isEmpty()) {
                Text("No non-INR categories found.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                DropdownSelector(
                    label = "Foreign Currency Category",
                    selectedText = selectedCategory?.let { "${it.name} (${it.currencyCode})" } ?: "Select",
                    options = nonInrCategories,
                    optionLabel = { "${it.name} (${it.currencyCode})" },
                    onSelect = { selectedCategoryPk = it.pk }
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = categoryRateStr,
                        onValueChange = { categoryRateStr = it },
                        label = { Text("Current ${selectedCategory?.currencyCode.orEmpty()} -> INR Rate") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = { showForexImport = true }) {
                        Text("Import TT Rates")
                    }
                }
            }
        }

        statusMessage?.let { Text(it, color = AppTheme.Profit, fontSize = 12.sp, fontWeight = FontWeight.Medium) }

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(txsInCategory, key = { it.pk }) { tx ->
                val assetName = tx.assetPk?.let { state.assetsByPk[it]?.name } ?: "Asset"
                AppCard(contentPadding = PaddingValues(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(assetName, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${Formatters.formatDateAbbreviated(tx.dateMillis)} • ${tx.rawType} • ${tx.units.formatted2()} @ ${tx.pricePerUnit.formatted2()}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedTextField(
                            value = txRateInputs[tx.pk] ?: "",
                            onValueChange = { txRateInputs = txRateInputs.toMutableMap().apply { put(tx.pk, it) } },
                            placeholder = { Text("Rate") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.width(96.dp)
                        )
                    }
                }
            }
        }

        Button(
            onClick = {
                val catPk = selectedCategoryPk ?: return@Button
                val catUpdates = categoryRateStr.toDoubleOrNull()?.let { mapOf(catPk to it) } ?: emptyMap()
                val txUpdates = mutableMapOf<Long, Double?>()
                txsInCategory.forEach { tx ->
                    val newRate = txRateInputs[tx.pk]?.trim()?.toDoubleOrNull()
                    if (newRate != tx.inrExchangeRate) txUpdates[tx.pk] = newRate
                }
                portfolioService.bulkUpdateExchangeRates(txUpdates, catUpdates)
                statusMessage = "Saved exchange rates (${txUpdates.size} transactions updated)."
            },
            enabled = selectedCategoryPk != null,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Save Exchange Rates")
        }
    }

    if (showForexImport) {
        BulkForexImportDialog(
            transactions = txsInCategory,
            onApply = { rateMap ->
                txRateInputs = txRateInputs.toMutableMap().apply {
                    rateMap.forEach { (pk, rate) -> put(pk, rate.formatted2()) }
                }
                statusMessage = "Matched historical SBI TT rates for ${rateMap.size} transactions."
                showForexImport = false
            },
            onDismiss = { showForexImport = false }
        )
    }
}

@Composable
fun BulkForexImportDialog(
    transactions: List<AssetTransactionEntity>,
    onApply: (Map<Long, Double>) -> Unit,
    onDismiss: () -> Unit
) {
    var csvText by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Historical Forex CSV (Date, TT Buy, TT Sell)") },
        text = {
            OutlinedTextField(
                value = csvText,
                onValueChange = { csvText = it },
                label = { Text("Paste Date, TT Buy, TT Sell lines") },
                minLines = 5,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(onClick = {
                val parsed = CSVParser.parse(csvText).mapNotNull { r ->
                    if (r.size < 2) null
                    else {
                        val dt = ImportEngine.parseDate(r[0]) ?: return@mapNotNull null
                        val buy = ImportEngine.parseNumber(r[1])
                        val sell = r.getOrNull(2)?.let { ImportEngine.parseNumber(it) } ?: buy
                        Triple(dt, buy, sell)
                    }
                }
                val result = mutableMapOf<Long, Double>()
                transactions.forEach { tx ->
                    val nearest = parsed.minByOrNull { abs(it.first - tx.dateMillis) }
                    if (nearest != null) {
                        val r = if (tx.type == TransactionType.BUY) nearest.third else nearest.second
                        if (r != null) result[tx.pk] = r
                    }
                }
                onApply(result)
            }) { Text("Match Dates") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// MARK: - CMP Auto-Updater Config Dialog & Bulk Updater & Individual Fetch Dialog

@Composable
fun CategoryCmpConfigDialog(
    category: CategoryEntity,
    assetsInCategory: List<AssetEntity>,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val initCfg = remember(category.pk) { category.cmpConfig }
    var isEnabled by remember { mutableStateOf(initCfg.isEnabled) }
    var providerName by remember { mutableStateOf(initCfg.providerName) }
    var baseUrl by remember { mutableStateOf(initCfg.baseURL) }
    var httpMethod by remember { mutableStateOf(initCfg.httpMethod) }
    var headersJson by remember { mutableStateOf(initCfg.headersJSON) }
    var queryParamsJson by remember { mutableStateOf(initCfg.queryParamsJSON) }
    var symbolPlaceholder by remember { mutableStateOf(initCfg.symbolPlaceholder) }
    var cmpJsonPath by remember { mutableStateOf(initCfg.cmpJsonPath) }
    var dateJsonPath by remember { mutableStateOf(initCfg.dateJsonPath) }
    var currencyJsonPath by remember { mutableStateOf(initCfg.currencyJsonPath) }
    var dateFormat by remember { mutableStateOf(initCfg.dateFormat) }
    var testSymbol by remember { mutableStateOf(assetsInCategory.firstOrNull()?.externalCmpSymbol?.takeIf { it.isNotEmpty() } ?: "RELIANCE.NS") }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<CmpFetchResult?>(null) }

    fun currentConfig() = CategoryCmpConfig(
        isEnabled = isEnabled,
        providerName = providerName.trim(),
        baseURL = baseUrl.trim(),
        httpMethod = httpMethod,
        headersJSON = headersJson,
        queryParamsJSON = queryParamsJson,
        symbolPlaceholder = symbolPlaceholder.ifBlank { "{symbol}" },
        cmpJsonPath = cmpJsonPath.trim(),
        dateJsonPath = dateJsonPath.trim(),
        currencyJsonPath = currencyJsonPath.trim(),
        dateFormat = dateFormat.trim(),
        timeoutSeconds = 15,
        retryCount = 1
    )

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.9f),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("CMP API Config – ${category.name}", fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDismiss) { Text("Close") }
                }

                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Enable Auto CMP Fetch", fontWeight = FontWeight.SemiBold)
                            Switch(checked = isEnabled, onCheckedChange = { isEnabled = it })
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Presets", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                val p = CategoryCmpConfig.YAHOO_FINANCE
                                isEnabled = true; providerName = p.providerName; baseUrl = p.baseURL; httpMethod = p.httpMethod
                                symbolPlaceholder = p.symbolPlaceholder; cmpJsonPath = p.cmpJsonPath
                                dateJsonPath = p.dateJsonPath; currencyJsonPath = p.currencyJsonPath; dateFormat = p.dateFormat
                                headersJson = p.headersJSON; queryParamsJson = p.queryParamsJSON
                            }, modifier = Modifier.weight(1f)) { Text("Yahoo Finance", fontSize = 11.sp) }
                            OutlinedButton(onClick = {
                                val p = CategoryCmpConfig.MFAPI
                                isEnabled = true; providerName = p.providerName; baseUrl = p.baseURL; httpMethod = p.httpMethod
                                symbolPlaceholder = p.symbolPlaceholder; cmpJsonPath = p.cmpJsonPath
                                dateJsonPath = p.dateJsonPath; currencyJsonPath = p.currencyJsonPath; dateFormat = p.dateFormat
                                headersJson = p.headersJSON; queryParamsJson = p.queryParamsJSON
                            }, modifier = Modifier.weight(1f)) { Text("MFAPI India", fontSize = 11.sp) }
                        }
                    }

                    AppCard {
                        OutlinedTextField(providerName, { providerName = it }, label = { Text("Provider Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Base URL Template (with {symbol})") }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(cmpJsonPath, { cmpJsonPath = it }, label = { Text("CMP JSON Path (e.g. chart.result[0].meta.regularMarketPrice)") }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(dateJsonPath, { dateJsonPath = it }, label = { Text("Date JSON Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(currencyJsonPath, { currencyJsonPath = it }, label = { Text("Currency JSON Path") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(dateFormat, { dateFormat = it }, label = { Text("Date Format (unix_s / dd-MM-yyyy)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }

                    AppCard {
                        Text("Live Connection Test", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(testSymbol, { testSymbol = it }, label = { Text("Test Symbol") }, singleLine = true, modifier = Modifier.weight(1f))
                            Button(
                                onClick = {
                                    testing = true
                                    scope.launch {
                                        testResult = CmpDataService.fetchCmp(currentConfig(), testSymbol, captureRawPreview = true)
                                        testing = false
                                    }
                                },
                                enabled = !testing && baseUrl.isNotBlank()
                            ) {
                                Text(if (testing) "Testing..." else "Test")
                            }
                        }
                        testResult?.let { res ->
                            Spacer(Modifier.height(8.dp))
                            if (res.isSuccess) {
                                Text(
                                    "Success: ${res.price?.formatted2()} ${res.currency.orEmpty()} (${res.priceDateString.orEmpty()})",
                                    color = AppTheme.Profit,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            } else {
                                Text("Failed: ${res.errorMessage ?: "Unknown Error"}", color = AppTheme.Loss, fontSize = 12.sp)
                            }
                            res.rawResponsePreview?.let { raw ->
                                Text(raw.take(450), fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                Button(
                    onClick = {
                        portfolioService.updateCategoryCmpConfig(category.pk, currentConfig())
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Save API Configuration")
                }
            }
        }
    }
}

@Composable
fun BulkCmpUpdateDialog(
    category: CategoryEntity,
    assetsInCategory: List<AssetEntity>,
    processor: BulkCmpProcessor,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val isRunning by processor.isRunning.collectAsState()
    val isFinished by processor.isFinished.collectAsState()
    val progress by processor.progress.collectAsState()
    val items by processor.items.collectAsState()
    var applyStatus by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(category.pk) {
        if (!isRunning && items.isEmpty()) {
            processor.startBulkUpdate(category, assetsInCategory)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.9f),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Bulk CMP Update – ${category.name}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(progress.statusText, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (isRunning) {
                        OutlinedButton(onClick = { processor.cancel() }) { Text("Cancel") }
                    } else {
                        TextButton(onClick = onDismiss) { Text("Close") }
                    }
                }

                LinearProgressIndicator(
                    progress = (progress.percentage / 100.0).toFloat().coerceIn(0f, 1f),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Processed ${progress.processed}/${progress.total} • OK: ${progress.successful} • Failed: ${progress.failed} • Ignored: ${progress.ignored}",
                    fontSize = 12.sp
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { processor.selectAllSuccessful() }) { Text("Select All OK") }
                    TextButton(onClick = { processor.deselectAll() }) { Text("Deselect All") }
                    TextButton(onClick = { scope.launch { processor.startBulkUpdate(category, assetsInCategory) } }, enabled = !isRunning) {
                        Text("Re-run")
                    }
                }

                applyStatus?.let { Text(it, color = AppTheme.Profit, fontWeight = FontWeight.Bold, fontSize = 12.sp) }

                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(items, key = { it.id }) { item ->
                        val color = when (item.status) {
                            BulkCmpStatus.SUCCESS -> AppTheme.Profit
                            BulkCmpStatus.FAILED -> AppTheme.Loss
                            BulkCmpStatus.IGNORED -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> AppTheme.Accent
                        }
                        AppCard(contentPadding = PaddingValues(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = item.isSelected,
                                    enabled = item.status == BulkCmpStatus.SUCCESS,
                                    onCheckedChange = { processor.toggleSelection(item.id) }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(item.asset.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        PillBadge(item.status.rawValue, color)
                                    }
                                    val newPriceTxt = item.retrievedPrice?.formatted2() ?: "-"
                                    Text(
                                        "${item.symbol.ifEmpty { "No Symbol" }} • Old: ${item.existingPrice.formatted2()} -> New: $newPriceTxt",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    item.errorMessage?.let { Text(it, fontSize = 11.sp, color = AppTheme.Loss) }
                                }
                            }
                        }
                    }
                }

                if (isFinished) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                val (applied, _, _) = processor.applyResults(onlySelected = true)
                                applyStatus = "Applied $applied selected price update(s)."
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Apply Selected")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun IndividualCmpFetchDialog(
    asset: AssetEntity,
    category: CategoryEntity?,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var symbol by remember { mutableStateOf(asset.externalCmpSymbol.ifBlank { asset.ticker }) }
    var loading by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<CmpFetchResult?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Fetch Live Price – ${asset.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val cfg = category?.cmpConfig
                Text(
                    if (cfg?.isEnabled == true) "Provider: ${cfg.providerName.ifEmpty { "Custom API" }}"
                    else "Category CMP Auto-Updater is not configured yet.",
                    fontSize = 12.sp,
                    color = if (cfg?.isEnabled == true) AppTheme.Accent else AppTheme.Loss
                )
                OutlinedTextField(
                    value = symbol,
                    onValueChange = { symbol = it },
                    label = { Text("External CMP Symbol") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (cfg == null) return@Button
                        loading = true
                        scope.launch {
                            result = CmpDataService.fetchCmp(cfg, symbol.trim(), captureRawPreview = true)
                            loading = false
                        }
                    },
                    enabled = !loading && cfg?.isEnabled == true && symbol.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (loading) "Fetching..." else "Fetch Latest Price")
                }
                result?.let { res ->
                    if (res.isSuccess && res.price != null) {
                        Text(
                            "Retrieved: ${res.price.formatted2()} ${res.currency.orEmpty()} (${res.priceDateString.orEmpty()})",
                            color = AppTheme.Profit,
                            fontWeight = FontWeight.Bold
                        )
                    } else {
                        Text(res.errorMessage ?: "Fetch failed", color = AppTheme.Loss, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            val fetched = result
            if (fetched?.isSuccess == true && fetched.price != null) {
                Button(onClick = {
                    portfolioService.updateAssetPrice(asset.pk, fetched.price, fetched.priceDateMillis, fetched.retrievedAtMillis)
                    onDismiss()
                }) { Text("Apply Price (${fetched.price.formatted2()})") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun CmpDiagnosticsScreen() {
    val reports = remember { CmpAutoUpdaterTests.runAllTests() }
    val passedCount = reports.count { it.passed }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            AppCard {
                Text("CMP Auto-Updater Diagnostics", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text("$passedCount / ${reports.size} tests passed", color = if (passedCount == reports.size) AppTheme.Profit else AppTheme.Loss, fontWeight = FontWeight.SemiBold)
            }
        }
        items(reports, key = { it.id }) { rep ->
            AppCard(contentPadding = PaddingValues(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (rep.passed) Icons.Default.CheckCircle else Icons.Default.Error,
                        null,
                        tint = if (rep.passed) AppTheme.Profit else AppTheme.Loss
                    )
                    Column {
                        Text(rep.name, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(rep.message, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
