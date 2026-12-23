package com.portfoliotracker.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.portfoliotracker.data.*
import com.portfoliotracker.domain.*
import com.portfoliotracker.domain.Formatters.formatted0
import com.portfoliotracker.domain.Formatters.formatted1
import com.portfoliotracker.domain.Formatters.formatted2
import com.portfoliotracker.domain.Formatters.formattedComma
import com.portfoliotracker.domain.Formatters.formattedCompact
import com.portfoliotracker.domain.Formatters.formattedIndianRupees
import com.portfoliotracker.domain.Formatters.formattedPlain
import com.portfoliotracker.ui.components.*
import com.portfoliotracker.ui.theme.*
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// MARK: - Asset Detail Router

@Composable
fun AssetDetailScreen(
    assetPk: Long,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDeleted: () -> Unit = {}
) {
    val asset = state.assetsByPk[assetPk] ?: return
    val category = state.categoryFor(asset)
    val hType = asset.holdingType(category)
    if (hType.isNonUnitized) {
        ContractAssetDetailView(asset, category, state, portfolioService, onDeleted)
    } else {
        MarketAssetDetailView(asset, category, state, portfolioService, onDeleted)
    }
}

// MARK: - Market Asset Detail View

private enum class MarketTab(val title: String) {
    OVERVIEW("Overview"), TRANSACTIONS("Transactions"), INFLOWS("Inflows"),
    VALUATION("Valuation"), NOTES("Notes"), REMINDERS("Reminders")
}

@Composable
fun MarketAssetDetailView(
    asset: AssetEntity,
    category: CategoryEntity?,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDeleted: () -> Unit = {}
) {
    val transactions = remember(state.transactions, asset.pk) { state.transactionsForAsset(asset.pk) }
    val notes = remember(state.notes, asset.pk) { state.notesForAsset(asset.pk) }
    val reminders = remember(state.reminders, asset.pk) { state.remindersForAsset(asset.pk) }
    val valueAnalysis = state.valueAnalysisForAsset(asset.pk)
    val dcfAnalysis = state.dcfAnalysisForAsset(asset.pk)
    val buyHelper = state.buyHelperForAsset(asset.pk)

    val catCode = category?.currencyCode ?: "INR"
    val isForeign = catCode != "INR"
    var displayInINR by remember { mutableStateOf(true) }
    val useInr = isForeign && displayInINR
    val activeCode = if (useInr || !isForeign) "INR" else catCode
    val sym = Formatters.currencySymbol(activeCode)
    val rate = category?.let { PortfolioMetrics.currentInrExchangeRate(it, state.currencies) } ?: 1.0

    var selectedTab by remember { mutableStateOf(MarketTab.OVERVIEW) }
    var xirrMode by remember { mutableStateOf(XirrMode.LIFETIME) }
    var txPage by remember { mutableStateOf(1) }
    val expandedFifoPks = remember { mutableStateMapOf<Long, Boolean>() }

    var showUpdatePriceAlert by remember { mutableStateOf(false) }
    var priceInput by remember { mutableStateOf(asset.currentPrice.formatted2()) }
    var showCmpFetch by remember { mutableStateOf(false) }
    var missingCmpMsg by remember { mutableStateOf<String?>(null) }

    var showAddTx by remember { mutableStateOf(false) }
    var txToEdit by remember { mutableStateOf<AssetTransactionEntity?>(null) }
    var showAddNote by remember { mutableStateOf(false) }
    var noteToEdit by remember { mutableStateOf<AssetNoteEntity?>(null) }
    var showAddReminder by remember { mutableStateOf(false) }
    var reminderToEdit by remember { mutableStateOf<AssetReminderEntity?>(null) }
    var showEditAsset by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showValueForm by remember { mutableStateOf(false) }
    var showValueDetail by remember { mutableStateOf(false) }
    var showDcfForm by remember { mutableStateOf(false) }
    var showBuyHelperForm by remember { mutableStateOf(false) }
    var showPlusMenu by remember { mutableStateOf(false) }

    val units = PortfolioMetrics.totalUnits(asset, category, transactions)
    val currentVal = if (useInr) PortfolioMetrics.currentValueInINR(asset, category, transactions, rate) else PortfolioMetrics.currentValue(asset, category, transactions)
    val investedVal = if (useInr) PortfolioMetrics.investedValueInINR(asset, category, transactions, rate) else PortfolioMetrics.investedValue(asset, category, transactions)
    val unrealizedGL = currentVal - investedVal
    val avgPrice = if (units > 0) investedVal / units else 0.0
    val xirr = if (useInr) PortfolioMetrics.xirrInINR(asset, category, transactions, rate, xirrMode)
    else PortfolioMetrics.xirr(asset, category, transactions, xirrMode)

    val hType = asset.holdingType(category)
    val fifoRes = remember(transactions, useInr, rate, hType) {
        if (useInr) null else FifoCalculator.calculate(transactions, hType)
    }
    val fifoResInr = remember(transactions, useInr, rate, hType) {
        if (useInr) FifoCalculator.calculateInINR(transactions, rate, hType) else null
    }
    val lifeInv = if (useInr) PortfolioMetrics.lifetimeInvestedInINR(asset, category, transactions, rate) else PortfolioMetrics.lifetimeInvested(asset, category, transactions)
    val lifeRet = if (useInr) PortfolioMetrics.lifetimeRetrievedInINR(asset, category, transactions, rate) else PortfolioMetrics.lifetimeRetrieved(asset, category, transactions)
    val lifeDiv = if (useInr) PortfolioMetrics.lifetimeDividendInINR(asset, category, transactions, rate) else PortfolioMetrics.lifetimeDividend(asset, category, transactions)
    val realizedPL = if (useInr) (fifoResInr?.realizedProfitLoss ?: 0.0) else (fifoRes?.realizedProfitLoss ?: 0.0)
    val overallPL = realizedPL + unrealizedGL
    val overallGLPercent = if (lifeInv > 0) (overallPL / lifeInv) * 100.0 else 0.0

    val fifoMap = remember(asset, category, transactions, state.currencies) {
        FifoCalculator.detailedFifoBreakdown(asset, category, transactions, state.currencies)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(asset.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        if (asset.ticker.isNotEmpty()) PillBadge(asset.ticker, AppTheme.Accent)
                    }
                    Text(category?.name ?: "Market Investment", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (isForeign) {
                        OutlinedButton(
                            onClick = { displayInINR = !displayInINR },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.height(32.dp)
                        ) {
                            Text(if (displayInINR) "INR (₹)" else "$catCode (${Formatters.currencySymbol(catCode)})", fontSize = 11.sp)
                        }
                    }
                    Box {
                        IconButton(onClick = { showPlusMenu = true }) {
                            Icon(Icons.Default.AddCircle, contentDescription = "Actions", tint = AppTheme.Accent)
                        }
                        DropdownMenu(expanded = showPlusMenu, onDismissRequest = { showPlusMenu = false }) {
                            DropdownMenuItem(text = { Text("Add Transaction") }, onClick = { showPlusMenu = false; showAddTx = true })
                            DropdownMenuItem(text = { Text("Add Note") }, onClick = { showPlusMenu = false; showAddNote = true })
                            DropdownMenuItem(text = { Text("Schedule Reminder") }, onClick = { showPlusMenu = false; showAddReminder = true })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Edit Asset") }, onClick = { showPlusMenu = false; showEditAsset = true })
                            DropdownMenuItem(text = { Text("Delete Asset", color = AppTheme.Loss) }, onClick = { showPlusMenu = false; showDeleteConfirm = true })
                        }
                    }
                }
            }
        }

        // Main Valuation Hero Card
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Column {
                        Text("Current Valuation", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$sym${currentVal.formattedComma()}", fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Unrealized P&L", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        GainLossBadge(unrealizedGL, if (investedVal > 0) (unrealizedGL / investedVal) * 100.0 else null, currencyCode = activeCode)
                    }
                }
                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("Cost Basis", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$sym${investedVal.formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Units Held", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(units.formatted2(), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Avg Price", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$sym${avgPrice.formatted2()}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        // Quick Stats Row (Current Price + XIRR)
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppCard(modifier = Modifier.weight(1f)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Current Price", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        IconButton(onClick = { priceInput = asset.currentPrice.formattedPlain(); showUpdatePriceAlert = true }, modifier = Modifier.size(22.dp)) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit Price", tint = AppTheme.Accent, modifier = Modifier.size(16.dp))
                        }
                    }
                    val displayCmp = if (useInr) asset.currentPrice * rate else asset.currentPrice
                    Text("$sym${displayCmp.formatted2()}", fontSize = 17.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            if (category == null || !category.cmpConfig.isEnabled) {
                                missingCmpMsg = "CMP Auto Update is not configured or enabled for '${category?.name ?: "this category"}'."
                            } else if (asset.externalCmpSymbol.isEmpty() && asset.ticker.isEmpty()) {
                                missingCmpMsg = "No External CMP Symbol or Ticker is set on '${asset.name}'."
                            } else {
                                showCmpFetch = true
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Text("Fetch Latest CMP", fontSize = 10.sp)
                    }
                }
                AppCard(modifier = Modifier.weight(1f)) {
                    Text("${xirrMode.shortTitle} XIRR", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        xirr?.let { "${it.formatted2()}%" } ?: "N/A",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = if ((xirr ?: 0.0) >= 0) AppTheme.Profit else AppTheme.Loss
                    )
                    Spacer(Modifier.height(4.dp))
                    DropdownSelector(
                        label = "",
                        selectedLabel = xirrMode.shortTitle,
                        options = XirrMode.values().map { it.title to it },
                        onSelect = { xirrMode = it }
                    )
                }
            }
        }

        // Freshness Card
        item {
            AssetLastUpdatedCard(asset = asset) { millis ->
                portfolioService.updateAssetLastUpdatedDate(asset.pk, millis)
            }
        }

        // Horizontal Tabs
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(MarketTab.values()) { tab ->
                    FilterChip(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        label = { Text(tab.title, fontSize = 12.sp) }
                    )
                }
            }
        }

        when (selectedTab) {
            MarketTab.OVERVIEW -> {
                item {
                    val totalCatVal = category?.let { c ->
                        state.assetsForCategory(c.pk).sumOf { PortfolioMetrics.currentValueInINR(it, c, state.transactionsForAsset(it.pk), rate) }
                    } ?: 0.0
                    val totalNet = PortfolioMetrics.totalPortfolioNetworthINR(state)
                    val curInr = PortfolioMetrics.currentValueInINR(asset, category, transactions, rate)
                    val catShare = if (totalCatVal > 0) (curInr / totalCatVal) * 100.0 else 0.0
                    val netShare = if (totalNet > 0) (curInr / totalNet) * 100.0 else 0.0

                    AppCard {
                        Text("Portfolio Allocations", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Category Share", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${catShare.formatted2()}% of ${category?.name ?: "Category"}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Net Worth Share", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${netShare.formatted2()}% of Total Portfolio", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                            }
                        }
                    }
                }
                item {
                    val taxRes = FifoCalculator.calculateTax(asset, category, transactions, state.currencies, state.users.firstOrNull()?.taxSlabRate ?: 0.30)
                    val ltcgLots = taxRes.activeLots.filter { it.taxCategory == TaxClassification.LTCG }
                    val stcgLots = taxRes.activeLots.filter { it.taxCategory == TaxClassification.STCG || it.taxCategory == TaxClassification.SLAB }
                    val ltcgUnits = ltcgLots.sumOf { it.remainingUnits }
                    val stcgUnits = stcgLots.sumOf { it.remainingUnits }
                    val ltcgGainInr = ltcgLots.sumOf { it.remainingUnits * (it.currentPriceINR - it.buyPriceINR) }
                    val stcgGainInr = stcgLots.sumOf { it.remainingUnits * (it.currentPriceINR - it.buyPriceINR) }
                    val totActiveUnits = ltcgUnits + stcgUnits
                    val ltcgUnitPct = if (totActiveUnits > 0) (ltcgUnits / totActiveUnits) * 100.0 else 0.0
                    val stcgUnitPct = if (totActiveUnits > 0) (stcgUnits / totActiveUnits) * 100.0 else 0.0
                    val yrs = (category?.ltcgMonths ?: 12) / 12.0
                    val yrStr = if (yrs == yrs.toInt().toDouble()) "${yrs.toInt()} yr" else "${yrs.formatted1()} yr"

                    AppCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Capital Gains Breakdown (STCG vs LTCG)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            PillBadge("${category?.ltcgMonths ?: 12}m LTCG", AppTheme.Accent)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("HOLDINGS (> $yrStr)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${ltcgUnits.formatted2()} units (${ltcgUnitPct.formatted1()}%)", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                                Text("Gain: ₹${ltcgGainInr.formattedComma()}", fontSize = 11.sp, color = if (ltcgGainInr >= 0) AppTheme.Profit else AppTheme.Loss)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("HOLDINGS (<= $yrStr)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${stcgUnits.formatted2()} units (${stcgUnitPct.formatted1()}%)", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Warning)
                                Text("Gain: ₹${stcgGainInr.formattedComma()}", fontSize = 11.sp, color = if (stcgGainInr >= 0) AppTheme.Profit else AppTheme.Loss)
                            }
                        }
                        if (totActiveUnits > 0) {
                            Spacer(Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)) {
                                if (ltcgUnitPct > 0) Box(Modifier.weight(ltcgUnitPct.toFloat()).fillMaxHeight().background(AppTheme.Profit))
                                if (stcgUnitPct > 0) Box(Modifier.weight(stcgUnitPct.toFloat()).fillMaxHeight().background(AppTheme.Warning))
                            }
                        }
                    }
                }
                item {
                    HoldingAgeDistributionCard(assets = listOf(asset), state = state, displayInINR = useInr || !isForeign, currencyCode = catCode)
                }
                item {
                    val counts = PortfolioMetrics.transactionCounts(transactions, state)
                    val recStatus = PortfolioMetrics.recencyStatus(asset, category, transactions)
                    val recColor = when (recStatus) {
                        PortfolioMetrics.InvestmentRecencyStatus.ACTIVE -> AppTheme.Profit
                        PortfolioMetrics.InvestmentRecencyStatus.MODERATE -> AppTheme.Warning
                        PortfolioMetrics.InvestmentRecencyStatus.DORMANT -> AppTheme.Loss
                        PortfolioMetrics.InvestmentRecencyStatus.NEVER -> Color.Gray
                    }
                    val firstTx = PortfolioMetrics.orderedTransactions(transactions).firstOrNull()
                    AppCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Investment History & Recency", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                PillBadge(recStatus.rawValue, recColor)
                                Button(onClick = { showAddTx = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) {
                                    Text("Add Trade", fontSize = 11.sp)
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Last Invested Date: ${PortfolioMetrics.lastInvestedFormattedText(asset, category, transactions)}", fontSize = 12.sp)
                        Text("First Investment Date: ${firstTx?.let { Formatters.formatDateAbbreviated(it.dateMillis) } ?: "N/A"}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val rebalTxt = if (counts.rebalancedSellCount > 0) " (${counts.rebalancedSellCount} Rebalanced)" else ""
                        Text("Trading Activity: ${counts.buyCount} Buys · ${counts.sellCount} Sells$rebalTxt", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(6.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Hold Discipline: ${counts.disciplineRatioText}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text("${counts.buyPercentage.formatted1()}% Buy", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                        }
                        Spacer(Modifier.height(4.dp))
                        val buyFrac = (counts.buyPercentage / 100.0).coerceIn(0.0, 1.0).toFloat()
                        Box(modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(AppTheme.Warning.copy(alpha = 0.25f))) {
                            Box(modifier = Modifier.fillMaxWidth(buyFrac).fillMaxHeight().clip(CircleShape).background(AppTheme.Profit))
                        }
                    }
                }
                item {
                    AppCard {
                        Text("Lifetime Cash Flow & Performance", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column { Text("Lifetime Invested", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${lifeInv.formattedCompact(activeCode)}", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("Lifetime Retrieved", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${lifeRet.formattedCompact(activeCode)}", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                            Column(horizontalAlignment = Alignment.End) { Text("Lifetime Dividends", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${lifeDiv.formattedCompact(activeCode)}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit) }
                        }
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Overall Gain / Loss", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            GainLossBadge(overallPL, if (lifeInv > 0) overallGLPercent else null, isCompact = true, currencyCode = activeCode)
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Realized Gain/Loss", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("$sym${realizedPL.formattedComma()}", fontSize = 12.sp, color = if (realizedPL >= 0) AppTheme.Profit else AppTheme.Loss)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Unrealized Gain/Loss", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("$sym${unrealizedGL.formattedComma()}", fontSize = 12.sp, color = if (unrealizedGL >= 0) AppTheme.Profit else AppTheme.Loss)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${xirrMode.shortTitle} XIRR", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(xirr?.let { "${it.formatted2()}%" } ?: "N/A", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if ((xirr ?: 0.0) >= 0) AppTheme.Profit else AppTheme.Loss)
                        }
                    }
                }
                item {
                    AssetNotesSectionCard(notes, { showAddNote = true }, { noteToEdit = it }, { portfolioService.deleteAssetNote(it.pk) })
                }
                item {
                    AssetRemindersSectionCard(reminders, { showAddReminder = true }, { portfolioService.toggleReminderCompleted(it.pk, !it.isCompleted) }, { reminderToEdit = it }, { portfolioService.deleteAssetReminder(it.pk) })
                }
            }

            MarketTab.TRANSACTIONS -> {
                val ordered = PortfolioMetrics.reverseOrderedTransactions(transactions)
                val itemsPerPage = 10
                val totalPages = max(1, (ordered.size + itemsPerPage - 1) / itemsPerPage)
                val safePage = txPage.coerceIn(1, totalPages)
                val pageItems = ordered.drop((safePage - 1) * itemsPerPage).take(itemsPerPage)

                val soldUnitsTotal = transactions.filter { it.type == TransactionType.SELL }.sumOf { it.units }
                item {
                    AppCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("All Transactions (${ordered.size})", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Button(onClick = { showAddTx = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) {
                                Text("Add Transaction", fontSize = 11.sp)
                            }
                        }
                        if (ordered.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Surface(shape = RoundedCornerShape(10.dp), color = AppTheme.Accent.copy(alpha = 0.08f), modifier = Modifier.weight(1f)) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("ACTIVE HOLDINGS", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                                        Text("${units.formatted2()} units", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Text("$sym${currentVal.formattedCompact(activeCode)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Surface(shape = RoundedCornerShape(10.dp), color = (if (realizedPL >= 0) AppTheme.Profit else AppTheme.Loss).copy(alpha = 0.08f), modifier = Modifier.weight(1f)) {
                                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text("REALIZED SALES", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = if (realizedPL >= 0) AppTheme.Profit else AppTheme.Loss)
                                        Text("${soldUnitsTotal.formatted2()} sold", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        Text("$sym${realizedPL.formattedCompact(activeCode)}", fontSize = 11.sp, color = if (realizedPL >= 0) AppTheme.Profit else AppTheme.Loss)
                                    }
                                }
                            }
                        }
                    }
                }
                if (pageItems.isEmpty()) {
                    item { AppCard { Text("No transactions found.", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                } else {
                    items(pageItems, key = { it.pk }) { tx ->
                        val fifo = fifoMap[tx.pk]
                        val txRate = tx.inrExchangeRate ?: rate
                        val dispAmt = tx.amount(hType) * (if (useInr) txRate else 1.0)
                        val taxBadge = PortfolioMetrics.taxBadgeInfo(tx, asset, category, fifo)
                        val isExpanded = expandedFifoPks[tx.pk] == true
                        val isSell = tx.type == TransactionType.SELL || tx.isSellOrWithdrawal(hType)
                        val sellGain = if (useInr) (fifo?.realizedGLForSellTxINR ?: 0.0) else (fifo?.realizedGLForSellTx ?: 0.0)
                        val txIcon = when {
                            tx.type == TransactionType.BUY -> Icons.Default.ArrowDownward
                            isSell -> Icons.Default.ArrowUpward
                            tx.type == TransactionType.DIVIDEND -> Icons.Default.Payments
                            else -> Icons.Default.SwapHoriz
                        }
                        val txIconTint = when {
                            tx.type == TransactionType.BUY -> AppTheme.Profit
                            isSell -> AppTheme.Warning
                            tx.type == TransactionType.DIVIDEND -> AppTheme.AccentSecondary
                            else -> AppTheme.Accent
                        }
                        var menuOpen by remember { mutableStateOf(false) }

                        AppCard(modifier = Modifier.clickable { txToEdit = tx }) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                                Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                                    Box(
                                        modifier = Modifier.size(30.dp).clip(CircleShape).background(txIconTint.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(txIcon, contentDescription = null, tint = txIconTint, modifier = Modifier.size(16.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(tx.config(hType).displayName, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                            if (tx.type == TransactionType.BUY && fifo?.buyStatus != null) {
                                                val (bTxt, bCol) = when (fifo.buyStatus) {
                                                    BuyLotStatus.FULLY_HELD -> "100% HELD" to AppTheme.Profit
                                                    BuyLotStatus.PARTIALLY_SOLD -> {
                                                        val pct = if (tx.units > 0) (fifo.remainingUnits / tx.units) * 100.0 else 0.0
                                                        "PARTIALLY SOLD (${pct.formatted1()}% Held)" to AppTheme.Warning
                                                    }
                                                    BuyLotStatus.FULLY_SOLD -> "SOLD OUT (0 Units)" to AppTheme.Loss
                                                }
                                                PillBadge(bTxt, bCol)
                                            } else if (isSell) {
                                                if (tx.isReinvested == null) {
                                                    OutlinedButton(
                                                        onClick = { portfolioService.setTransactionReinvested(tx.pk, true) },
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                                        modifier = Modifier.height(22.dp)
                                                    ) { Text("Reinvest?", fontSize = 10.sp) }
                                                } else {
                                                    PillBadge(
                                                        if (tx.isReinvested) "REBALANCED" else "REALIZED SALE",
                                                        if (tx.isReinvested) AppTheme.AccentSecondary else if (sellGain >= 0) AppTheme.Profit else AppTheme.Loss
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            "${Formatters.formatDateAbbreviated(tx.dateMillis)} · ${tx.units.formatted2()}u @ ${Formatters.currencySymbol(catCode)}${tx.pricePerUnit.formatted2()}",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (taxBadge != null) {
                                            Text("${taxBadge.fullLabel} (Held ${FifoCalculator.formattedHoldingDuration(taxBadge.daysHeld)})", fontSize = 10.sp, color = if (taxBadge.isLTCG) AppTheme.Profit else AppTheme.Warning)
                                        } else {
                                            val heldDays = Formatters.calendarDaysBetween(tx.dateMillis, System.currentTimeMillis())
                                            if (tx.type == TransactionType.BUY) {
                                                Text("Held ${FifoCalculator.formattedHoldingDuration(heldDays)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("$sym${dispAmt.formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                        Box {
                                            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(22.dp)) {
                                                Icon(Icons.Default.MoreVert, contentDescription = null, modifier = Modifier.size(16.dp))
                                            }
                                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                                DropdownMenuItem(text = { Text("Edit Transaction") }, onClick = { menuOpen = false; txToEdit = tx })
                                                if (isSell) {
                                                    DropdownMenuItem(
                                                        text = { Text(if (tx.isCapitalReinvested) "Mark as Cashed Out" else "Mark as Rebalanced") },
                                                        onClick = { menuOpen = false; portfolioService.setTransactionReinvested(tx.pk, !tx.isCapitalReinvested) }
                                                    )
                                                }
                                                DropdownMenuItem(text = { Text("Delete Transaction", color = AppTheme.Loss) }, onClick = { menuOpen = false; portfolioService.deleteAssetTransaction(tx.pk) })
                                            }
                                        }
                                    }
                                    if (fifo != null && (tx.type == TransactionType.BUY || tx.type == TransactionType.SELL)) {
                                        TextButton(
                                            onClick = { expandedFifoPks[tx.pk] = !isExpanded },
                                            contentPadding = PaddingValues(0.dp),
                                            modifier = Modifier.height(24.dp)
                                        ) {
                                            Text(if (isExpanded) "Hide FIFO" else "FIFO Details", fontSize = 10.sp)
                                        }
                                    }
                                }
                            }
                            if (isExpanded && fifo != null) {
                                Spacer(Modifier.height(6.dp))
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                Spacer(Modifier.height(6.dp))
                                if (tx.type == TransactionType.BUY) {
                                    if (fifo.remainingUnits > 0) {
                                        val ugl = if (useInr) fifo.unrealizedGLINR ?: 0.0 else fifo.unrealizedGL ?: 0.0
                                        Text("Held: ${fifo.remainingUnits.formatted2()}u · Unrealized G/L: $sym${ugl.formattedComma()} (${fifo.unrealizedGLPercent?.formatted2() ?: "0.00"}%)", fontSize = 11.sp, color = if (ugl >= 0) AppTheme.Profit else AppTheme.Loss)
                                    }
                                    if (fifo.soldUnits > 0) {
                                        val rgl = if (useInr) fifo.realizedGLForSoldUnitsINR ?: 0.0 else fifo.realizedGLForSoldUnits ?: 0.0
                                        val rPct = fifo.realizedGLPercentForSoldUnits?.let { " (${it.formatted2()}%)" } ?: ""
                                        Text("Sold: ${fifo.soldUnits.formatted2()}u · Realized G/L: $sym${rgl.formattedComma()}$rPct · ${fifo.soldHoldingDurationText ?: ""}", fontSize = 11.sp, color = if (rgl >= 0) AppTheme.Profit else AppTheme.Loss)
                                    }
                                } else if (tx.type == TransactionType.SELL) {
                                    val rgl = if (useInr) fifo.realizedGLForSellTxINR ?: 0.0 else fifo.realizedGLForSellTx ?: 0.0
                                    Text("Realized G/L on Sale: $sym${rgl.formattedComma()} (${fifo.realizedGLPercentForSellTx?.formatted2() ?: "0.00"}%) · ${fifo.sellHoldingDurationText ?: ""}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = if (rgl >= 0) AppTheme.Profit else AppTheme.Loss)
                                    if (fifo.matchedBuyLots.isNotEmpty()) {
                                        Text("Matched Buy Lots (FIFO):", fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                                        fifo.matchedBuyLots.forEach { m ->
                                            val mgl = if (useInr) m.realizedGLINR else m.realizedGL
                                            Text("• ${Formatters.formatDateAbbreviated(m.buyDateMillis)}: ${m.unitsTaken.formatted2()}u @ ${Formatters.currencySymbol(catCode)}${m.buyPrice.formatted2()} → G/L $sym${mgl.formattedComma()} (${m.holdingDurationText})", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        PaginationView(safePage, totalPages) { txPage = it }
                    }
                }
            }

            MarketTab.INFLOWS -> {
                item {
                    AssetInflowsView(asset, category, transactions, state.currencies, state, displayInINR) { txPk, r ->
                        portfolioService.setTransactionReinvested(txPk, r)
                    }
                }
            }

            MarketTab.VALUATION -> {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Valuation & Intrinsic Analysis", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        // 1. Stock Value Analysis
                        AppCard {
                            if (valueAnalysis != null) {
                                val ivDisp = valueAnalysis.intrinsicValue * (if (useInr) rate else 1.0)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column {
                                        Text("Stock Value Analysis", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        Text("Intrinsic Value: $sym${ivDisp.formatted2()}", fontSize = 13.sp, color = AppTheme.Accent)
                                        Text("Margin of Safety: ${(valueAnalysis.valuationMarginPercent * 100.0).formatted1()}%", fontSize = 11.sp, color = if (valueAnalysis.isUndervalued) AppTheme.Profit else AppTheme.Loss)
                                    }
                                    PillBadge(if (valueAnalysis.isUndervalued) "UNDERVALUED" else "OVERVALUED", if (valueAnalysis.isUndervalued) AppTheme.Profit else AppTheme.Loss)
                                }
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { showValueDetail = true }) { Text("View Analysis Details", fontSize = 12.sp) }
                                    OutlinedButton(onClick = { showValueForm = true }) { Text("Edit Sheet", fontSize = 12.sp) }
                                }
                            } else {
                                Text("Stock Value Analysis Worksheet", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("Analyze historical EPS, DPS, P/E multiples, and 3–10Y CAGR projections.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = { showValueForm = true }) { Text("Perform Stock Value Analysis") }
                            }
                        }
                        // 2. DCF Valuation
                        AppCard {
                            if (dcfAnalysis != null) {
                                val dcfDisp = dcfAnalysis.intrinsicValuePerShare * (if (useInr) rate else 1.0)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column {
                                        Text("DCF Intrinsic Valuation", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        Text("Intrinsic Price: $sym${dcfDisp.formatted2()}", fontSize = 13.sp, color = AppTheme.Accent)
                                        Text("Margin of Safety: ${(dcfAnalysis.valuationMarginPercent * 100.0).formatted1()}%", fontSize = 11.sp, color = if (dcfAnalysis.isUndervalued) AppTheme.Profit else AppTheme.Loss)
                                    }
                                    PillBadge(if (dcfAnalysis.isUndervalued) "UNDERVALUED" else "OVERVALUED", if (dcfAnalysis.isUndervalued) AppTheme.Profit else AppTheme.Loss)
                                }
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(onClick = { showDcfForm = true }) { Text("Edit DCF Valuation", fontSize = 12.sp) }
                            } else {
                                Text("DCF Intrinsic Valuation Model", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("10-year discounted free cash flow model with terminal growth rate.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = { showDcfForm = true }) { Text("Perform DCF Valuation") }
                            }
                        }
                        // 3. Buy Decision Helper
                        AppCard {
                            if (buyHelper != null) {
                                val rating = buyHelper.currentRating(asset.currentPrice)
                                val rColor = ratingColor(rating)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column {
                                        Text("Buy Decision Helper", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        Text("TARGET THRESHOLDS ($catCode)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Surface(shape = RoundedCornerShape(8.dp), color = rColor.copy(alpha = 0.14f)) {
                                        Row(modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(ratingIcon(rating), contentDescription = null, tint = rColor, modifier = Modifier.size(14.dp))
                                            Text(rating.rawValue, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = rColor)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                                val symLocal = Formatters.currencySymbol(catCode)
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    DecisionBandBox("Strong Buy", buyHelper.strongBuyPrice, symLocal, rating == BuyDecisionRating.STRONG_BUY, Color(0xFF28CD41), Modifier.weight(1f))
                                    DecisionBandBox("Buy", buyHelper.buyPrice, symLocal, rating == BuyDecisionRating.BUY, AppTheme.Gain, Modifier.weight(1f))
                                }
                                Spacer(Modifier.height(6.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    DecisionBandBox("Accumulate", buyHelper.accumulatePrice, symLocal, rating == BuyDecisionRating.ACCUMULATE, AppTheme.Accent, Modifier.weight(1f))
                                    DecisionBandBox("Hold", buyHelper.holdPrice, symLocal, rating == BuyDecisionRating.HOLD, AppTheme.Warning, Modifier.weight(1f))
                                }
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(onClick = { showBuyHelperForm = true }) { Text("Edit Bands", fontSize = 12.sp) }
                            } else {
                                Text("Buy Decision Target Bands", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text("Set price thresholds for Strong Buy, Buy, Accumulate, Hold, and Avoid.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = { showBuyHelperForm = true }) { Text("Set Decision Target Bands") }
                            }
                        }
                    }
                }
            }

            MarketTab.NOTES -> item {
                AssetNotesSectionCard(notes, { showAddNote = true }, { noteToEdit = it }, { portfolioService.deleteAssetNote(it.pk) })
            }

            MarketTab.REMINDERS -> item {
                AssetRemindersSectionCard(reminders, { showAddReminder = true }, { portfolioService.toggleReminderCompleted(it.pk, !it.isCompleted) }, { reminderToEdit = it }, { portfolioService.deleteAssetReminder(it.pk) })
            }
        }
    }

    if (showUpdatePriceAlert) {
        AlertDialog(
            onDismissRequest = { showUpdatePriceAlert = false },
            title = { Text("Update Current Price") },
            text = {
                OutlinedTextField(
                    value = priceInput,
                    onValueChange = { priceInput = it },
                    label = { Text("Current Price ($catCode)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    priceInput.toDoubleOrNull()?.takeIf { it >= 0 }?.let {
                        portfolioService.updateAssetPrice(asset.pk, it)
                    }
                    showUpdatePriceAlert = false
                }) { Text("Update") }
            },
            dismissButton = { TextButton(onClick = { showUpdatePriceAlert = false }) { Text("Cancel") } }
        )
    }
    if (missingCmpMsg != null) {
        AlertDialog(
            onDismissRequest = { missingCmpMsg = null },
            title = { Text("CMP Auto Update") },
            text = { Text(missingCmpMsg!!) },
            confirmButton = { TextButton(onClick = { missingCmpMsg = null }) { Text("OK") } }
        )
    }
    if (showCmpFetch) {
        IndividualCmpFetchDialog(asset, category, portfolioService) { showCmpFetch = false }
    }
    if (showAddTx) {
        TransactionFormDialog(asset, category, state, portfolioService) { showAddTx = false }
    }
    txToEdit?.let { tx ->
        EditTransactionDialog(tx, asset, category, state, portfolioService) { txToEdit = null }
    }
    if (showAddNote) {
        AssetNoteFormDialog(asset, state, portfolioService) { showAddNote = false }
    }
    noteToEdit?.let { n ->
        EditAssetNoteDialog(n, portfolioService) { noteToEdit = null }
    }
    if (showAddReminder) {
        AssetReminderFormDialog(null, asset, state, portfolioService) { showAddReminder = false }
    }
    reminderToEdit?.let { r ->
        AssetReminderFormDialog(r, asset, state, portfolioService) { reminderToEdit = null }
    }
    if (showValueForm) {
        StockValueAnalysisFormDialog(asset, valueAnalysis, portfolioService) { showValueForm = false }
    }
    if (showValueDetail && valueAnalysis != null) {
        StockValueAnalysisDetailDialog(asset, valueAnalysis, portfolioService) { showValueDetail = false }
    }
    if (showDcfForm) {
        StockDCFAnalysisFormDialog(asset, dcfAnalysis, valueAnalysis, portfolioService) { showDcfForm = false }
    }
    if (showBuyHelperForm) {
        BuyDecisionHelperFormDialog(buyHelper, asset, state, portfolioService) { showBuyHelperForm = false }
    }
    if (showEditAsset) {
        AssetFormDialog(state = state, assetToEdit = asset, initialCategory = category, portfolioService = portfolioService) { showEditAsset = false }
    }
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete ${asset.name}?") },
            text = { Text("This will permanently remove '${asset.name}' and its transactions, notes, and reminders.") },
            confirmButton = {
                TextButton(
                    colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss),
                    onClick = { portfolioService.deleteAsset(asset.pk); showDeleteConfirm = false; onDeleted() }
                ) { Text("Delete Asset") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }
}

// MARK: - Contract Asset Detail View

private enum class ContractTab(val title: String) {
    OVERVIEW("Overview"), TRANSACTIONS("Transactions"), INFLOWS("Inflows"), NOTES("Notes"), REMINDERS("Reminders")
}

@Composable
fun ContractAssetDetailView(
    asset: AssetEntity,
    category: CategoryEntity?,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDeleted: () -> Unit = {}
) {
    val transactions = remember(state.transactions, asset.pk) { state.transactionsForAsset(asset.pk) }
    val notes = remember(state.notes, asset.pk) { state.notesForAsset(asset.pk) }
    val reminders = remember(state.reminders, asset.pk) { state.remindersForAsset(asset.pk) }
    val hType = asset.holdingType(category)
    val catCode = category?.currencyCode ?: "INR"
    val isForeign = catCode != "INR"
    var displayInINR by remember { mutableStateOf(true) }
    val useInr = isForeign && displayInINR
    val activeCode = if (useInr || !isForeign) "INR" else catCode
    val sym = Formatters.currencySymbol(activeCode)
    val rate = category?.let { PortfolioMetrics.currentInrExchangeRate(it, state.currencies) } ?: 1.0

    var selectedTab by remember { mutableStateOf(ContractTab.OVERVIEW) }
    var xirrMode by remember { mutableStateOf(XirrMode.LIFETIME) }
    var txPage by remember { mutableStateOf(1) }
    var showPlusMenu by remember { mutableStateOf(false) }
    var showStatusMenu by remember { mutableStateOf(false) }
    var showAddTx by remember { mutableStateOf(false) }
    var txToEdit by remember { mutableStateOf<AssetTransactionEntity?>(null) }
    var showAddNote by remember { mutableStateOf(false) }
    var noteToEdit by remember { mutableStateOf<AssetNoteEntity?>(null) }
    var showAddReminder by remember { mutableStateOf(false) }
    var reminderToEdit by remember { mutableStateOf<AssetReminderEntity?>(null) }
    var showEditAsset by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showUpdateCashBalance by remember { mutableStateOf(false) }
    var cashBalanceInput by remember { mutableStateOf("") }

    val isSoldOff = PortfolioMetrics.isSoldOff(asset, category, transactions)
    val currentVal = if (useInr) PortfolioMetrics.currentValueInINR(asset, category, transactions, rate) else PortfolioMetrics.currentValue(asset, category, transactions)
    val investedVal = if (useInr) PortfolioMetrics.investedValueInINR(asset, category, transactions, rate) else PortfolioMetrics.investedValue(asset, category, transactions)
    val interestAccrued = PortfolioMetrics.totalInterestAccrued(asset, category, transactions) * (if (useInr) rate else 1.0)
    val xirr = if (useInr) PortfolioMetrics.xirrInINR(asset, category, transactions, rate, xirrMode)
    else PortfolioMetrics.xirr(asset, category, transactions, xirrMode)
    val lifeInv = if (useInr) PortfolioMetrics.lifetimeInvestedInINR(asset, category, transactions, rate) else PortfolioMetrics.lifetimeInvested(asset, category, transactions)
    val lifeRet = if (useInr) PortfolioMetrics.lifetimeRetrievedInINR(asset, category, transactions, rate) else PortfolioMetrics.lifetimeRetrieved(asset, category, transactions)
    val lifeDiv = if (useInr) PortfolioMetrics.lifetimeDividendInINR(asset, category, transactions, rate) else PortfolioMetrics.lifetimeDividend(asset, category, transactions)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(asset.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        PillBadge(hType.displayName, AppTheme.AccentSecondary)
                        Box {
                            PillBadge(
                                if (isSoldOff) "COMPLETED" else "ACTIVE POLICY",
                                if (isSoldOff) Color.Gray else AppTheme.Profit,
                                modifier = Modifier.clickable { showStatusMenu = true }
                            )
                            DropdownMenu(expanded = showStatusMenu, onDismissRequest = { showStatusMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text(if (asset.isCompleted) "Mark as Active Policy" else "Mark as Completed / Matured") },
                                    onClick = { showStatusMenu = false; portfolioService.setAssetCompleted(asset.pk, !asset.isCompleted) }
                                )
                            }
                        }
                    }
                    val brokerName = state.brokerFor(asset)?.name
                    if (!brokerName.isNullOrBlank()) {
                        Text("Broker: $brokerName", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = AppTheme.Accent)
                    } else if (asset.institutionName.isNotEmpty()) {
                        Text(asset.institutionName, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isForeign) {
                        OutlinedButton(onClick = { displayInINR = !displayInINR }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) {
                            Text(if (displayInINR) "INR (₹)" else catCode, fontSize = 11.sp)
                        }
                    }
                    Box {
                        IconButton(onClick = { showPlusMenu = true }) { Icon(Icons.Default.AddCircle, contentDescription = "Add", tint = AppTheme.Accent) }
                        DropdownMenu(expanded = showPlusMenu, onDismissRequest = { showPlusMenu = false }) {
                            DropdownMenuItem(text = { Text("Add Entry") }, onClick = { showPlusMenu = false; showAddTx = true })
                            DropdownMenuItem(text = { Text("Add Note") }, onClick = { showPlusMenu = false; showAddNote = true })
                            DropdownMenuItem(text = { Text("Schedule Reminder") }, onClick = { showPlusMenu = false; showAddReminder = true })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text("Edit Asset") }, onClick = { showPlusMenu = false; showEditAsset = true })
                            DropdownMenuItem(text = { Text("Delete Asset", color = AppTheme.Loss) }, onClick = { showPlusMenu = false; showDeleteConfirm = true })
                        }
                    }
                }
            }
        }

        item {
            AppCard {
                if (isSoldOff) {
                    Text("Closed / Matured Contract", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Warning)
                    Spacer(Modifier.height(4.dp))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Column {
                        Text(
                            if (hType.isCashPosition) "Current Cash Balance"
                            else if (isSoldOff) "Current Account Valuation"
                            else "Current Active Valuation",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text("$sym${currentVal.formattedComma()}", fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    }
                    if (hType.isCashPosition) {
                        OutlinedButton(
                            onClick = {
                                cashBalanceInput = PortfolioMetrics.currentValue(asset, category, transactions).formattedPlain()
                                showUpdateCashBalance = true
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(14.dp), tint = AppTheme.Accent)
                            Spacer(Modifier.width(4.dp))
                            Text("Update Balance", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.End) {
                            var xMenu by remember { mutableStateOf(false) }
                            Box {
                                Row(
                                    modifier = Modifier.clickable { xMenu = true },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text("${xirrMode.shortTitle} XIRR", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                DropdownMenu(expanded = xMenu, onDismissRequest = { xMenu = false }) {
                                    XirrMode.values().forEach { m ->
                                        DropdownMenuItem(text = { Text(m.title) }, onClick = { xirrMode = m; xMenu = false })
                                    }
                                }
                            }
                            Text(xirr?.let { "${it.formatted2()}%" } ?: "N/A", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = if ((xirr ?: 0.0) >= 0) AppTheme.Profit else AppTheme.Loss)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text("Capital Invested", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${investedVal.formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                    Column(horizontalAlignment = Alignment.End) { Text("Total Interest / Returns", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${interestAccrued.formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit) }
                }
            }
        }

        // Contract / Cash Metadata Banner
        item {
            AppCard {
                Text(if (hType.isCashPosition) "Cash Position Details" else "Contract Details", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                val remDays = asset.maturityDateRawMillis?.let { Formatters.calendarDaysBetween(System.currentTimeMillis(), it) }
                val matTimeText = when {
                    remDays == null -> null
                    remDays < 0 -> "Matured"
                    remDays >= 365 -> "${remDays / 365} yr, ${remDays % 365} days"
                    else -> "$remDays days"
                }
                val premDisp = asset.premiumAmount * (if (useInr) rate else 1.0)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (hType.isCashPosition) {
                        val bName = state.brokerFor(asset)?.name
                        if (!bName.isNullOrBlank()) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Broker", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(bName, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Net Worth", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Included", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Profit)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Inflows", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Excluded (Cash)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (asset.interestRate > 0) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Interest Rate", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${asset.interestRate.formatted2()}% p.a.", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (asset.principalAmount > 0) {
                        val prinDisp = asset.principalAmount * (if (useInr) rate else 1.0)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Principal", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("$sym${prinDisp.formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (asset.payoutFrequency.isNotEmpty()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Payout Mode", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(asset.payoutFrequency.replaceFirstChar { it.uppercase() }, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    asset.maturityDateRawMillis?.let { mMillis ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Maturity Date", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(Formatters.formatDateAbbreviated(mMillis), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (matTimeText != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Time to Maturity", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(matTimeText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent)
                        }
                    }
                    if (asset.policyNumber.isNotEmpty()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Policy / Ref #", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(asset.policyNumber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (asset.premiumAmount > 0) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Regular Premium", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("$sym${premDisp.formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (asset.premiumTermYears > 0) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Payment Term", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${asset.premiumTermYears} Years", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        item { AssetLastUpdatedCard(asset) { portfolioService.updateAssetLastUpdatedDate(asset.pk, it) } }

        val visibleTabs = if (hType.isCashPosition) ContractTab.values().filter { it != ContractTab.INFLOWS } else ContractTab.values().toList()
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(visibleTabs) { tab ->
                    FilterChip(selected = selectedTab == tab, onClick = { selectedTab = tab }, label = { Text(tab.title, fontSize = 12.sp) })
                }
            }
        }

        when (selectedTab) {
            ContractTab.OVERVIEW -> {
                item {
                    val totalCatVal = category?.let { c ->
                        state.assetsForCategory(c.pk).sumOf { PortfolioMetrics.currentValueInINR(it, c, state.transactionsForAsset(it.pk), rate) }
                    } ?: 0.0
                    val totalNet = PortfolioMetrics.totalPortfolioNetworthINR(state)
                    val curInr = PortfolioMetrics.currentValueInINR(asset, category, transactions, rate)
                    val catShare = if (totalCatVal > 0) (curInr / totalCatVal) * 100.0 else 0.0
                    val netShare = if (totalNet > 0) (curInr / totalNet) * 100.0 else 0.0
                    AppCard {
                        Text("Portfolio Allocations", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Category Share", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${catShare.formatted2()}% of ${category?.name ?: "Category"}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Net Worth Share", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${netShare.formatted2()}% of Total Portfolio", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                            }
                        }
                    }
                }
                item {
                    val firstOutflow = PortfolioMetrics.orderedTransactions(transactions)
                        .firstOrNull { it.config(hType).cashDirection == CashDirection.OUTFLOW }
                    val counts = PortfolioMetrics.transactionCounts(transactions, state)
                    AppCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Contract History & Recency", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Button(onClick = { showAddTx = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp), modifier = Modifier.height(30.dp)) {
                                Text("Bulk Contribution / SIP", fontSize = 11.sp)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text("Last Contribution: ${PortfolioMetrics.lastInvestedFormattedText(asset, category, transactions)}", fontSize = 12.sp)
                        Text("Inception Date: ${firstOutflow?.let { Formatters.formatDateAbbreviated(it.dateMillis) } ?: "N/A"}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Total Entries: ${transactions.size} (${counts.buyCount} Contributions · ${counts.sellCount} Withdrawals)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    val totalGL = (currentVal + lifeRet) - lifeInv
                    val overallPct = if (lifeInv > 0) (totalGL / lifeInv) * 100.0 else 0.0
                    AppCard {
                        Text("Overall Performance & Cashflows", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column { Text("Lifetime Invested", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${lifeInv.formattedCompact(activeCode)}", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("Lifetime Retrieved", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${lifeRet.formattedCompact(activeCode)}", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                            Column(horizontalAlignment = Alignment.End) { Text("Interest / Divs", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${lifeDiv.formattedCompact(activeCode)}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit) }
                        }
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Overall Gain / Loss", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            GainLossBadge(totalGL, if (lifeInv > 0) overallPct else null, isCompact = true, currencyCode = activeCode)
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${xirrMode.shortTitle} XIRR", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(xirr?.let { "${it.formatted2()}%" } ?: "N/A", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if ((xirr ?: 0.0) >= 0) AppTheme.Profit else AppTheme.Loss)
                        }
                    }
                }
                item { AssetNotesSectionCard(notes, { showAddNote = true }, { noteToEdit = it }, { portfolioService.deleteAssetNote(it.pk) }) }
                item { AssetRemindersSectionCard(reminders, { showAddReminder = true }, { portfolioService.toggleReminderCompleted(it.pk, !it.isCompleted) }, { reminderToEdit = it }, { portfolioService.deleteAssetReminder(it.pk) }) }
            }
            ContractTab.TRANSACTIONS -> {
                val ordered = PortfolioMetrics.reverseOrderedTransactions(transactions)
                val totalPages = max(1, (ordered.size + 9) / 10)
                val safePage = txPage.coerceIn(1, totalPages)
                val pageItems = ordered.drop((safePage - 1) * 10).take(10)
                item {
                    AppCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("All Contract Entries (${ordered.size})", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Button(onClick = { showAddTx = true }) { Text("Add Entry", fontSize = 11.sp) }
                        }
                    }
                }
                items(pageItems, key = { it.pk }) { tx ->
                    val cfg = tx.config(hType)
                    val amt = tx.amount(hType) * (if (useInr) (tx.inrExchangeRate ?: rate) else 1.0)
                    val isSell = tx.isSellOrWithdrawal(hType)
                    val isAccrual = cfg.cashDirection == CashDirection.INTERNAL_ACCRUAL
                    val txIcon = when {
                        cfg.cashDirection == CashDirection.OUTFLOW -> Icons.Default.ArrowDownward
                        isAccrual -> Icons.Default.AddCircle
                        isSell -> Icons.Default.ArrowUpward
                        else -> Icons.Default.SwapHoriz
                    }
                    val txTint = when {
                        cfg.cashDirection == CashDirection.OUTFLOW -> AppTheme.Accent
                        isAccrual -> AppTheme.Profit
                        isSell -> AppTheme.Warning
                        else -> AppTheme.AccentSecondary
                    }
                    val heldDays = Formatters.calendarDaysBetween(tx.dateMillis, System.currentTimeMillis())
                    var menuOpen by remember { mutableStateOf(false) }

                    AppCard(modifier = Modifier.clickable { txToEdit = tx }) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(modifier = Modifier.size(30.dp).clip(CircleShape).background(txTint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                    Icon(txIcon, contentDescription = null, tint = txTint, modifier = Modifier.size(16.dp))
                                }
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(cfg.displayName, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        if (isSell) {
                                            if (tx.isReinvested == true) PillBadge("Rebalanced", AppTheme.AccentSecondary)
                                            else if (tx.isReinvested == null) {
                                                TextButton(onClick = { portfolioService.setTransactionReinvested(tx.pk, true) }, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp), modifier = Modifier.height(20.dp)) {
                                                    Text("Reinvest?", fontSize = 10.sp)
                                                }
                                            }
                                        }
                                    }
                                    Text(
                                        "${Formatters.formatDateAbbreviated(tx.dateMillis)} · ${FifoCalculator.formattedHoldingDuration(heldDays)} · ${if (tx.isReinvested == true) "Rebalanced" else cfg.cashDirection.displayName}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (!tx.notes.isNullOrEmpty()) Text(tx.notes, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${if (isAccrual) "+" else ""}$sym${amt.formattedComma()}",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (isAccrual) AppTheme.Profit else MaterialTheme.colorScheme.onSurface
                                )
                                Box {
                                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(22.dp)) {
                                        Icon(Icons.Default.MoreVert, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(text = { Text("Edit Entry") }, onClick = { menuOpen = false; txToEdit = tx })
                                        if (isSell) {
                                            DropdownMenuItem(
                                                text = { Text(if (tx.isCapitalReinvested) "Mark as Cashed Out" else "Mark as Rebalanced") },
                                                onClick = { menuOpen = false; portfolioService.setTransactionReinvested(tx.pk, !tx.isCapitalReinvested) }
                                            )
                                        }
                                        DropdownMenuItem(text = { Text("Delete Entry", color = AppTheme.Loss) }, onClick = { menuOpen = false; portfolioService.deleteAssetTransaction(tx.pk) })
                                    }
                                }
                            }
                        }
                    }
                }
                item { PaginationView(safePage, totalPages) { txPage = it } }
            }
            ContractTab.INFLOWS -> item {
                AssetInflowsView(asset, category, transactions, state.currencies, state, displayInINR) { pk, r ->
                    portfolioService.setTransactionReinvested(pk, r)
                }
            }
            ContractTab.NOTES -> item { AssetNotesSectionCard(notes, { showAddNote = true }, { noteToEdit = it }, { portfolioService.deleteAssetNote(it.pk) }) }
            ContractTab.REMINDERS -> item { AssetRemindersSectionCard(reminders, { showAddReminder = true }, { portfolioService.toggleReminderCompleted(it.pk, !it.isCompleted) }, { reminderToEdit = it }, { portfolioService.deleteAssetReminder(it.pk) }) }
        }
    }

    if (showAddTx) TransactionFormDialog(asset, category, state, portfolioService) { showAddTx = false }
    txToEdit?.let { EditTransactionDialog(it, asset, category, state, portfolioService) { txToEdit = null } }
    if (showAddNote) AssetNoteFormDialog(asset, state, portfolioService) { showAddNote = false }
    noteToEdit?.let { EditAssetNoteDialog(it, portfolioService) { noteToEdit = null } }
    if (showAddReminder) AssetReminderFormDialog(null, asset, state, portfolioService) { showAddReminder = false }
    reminderToEdit?.let { AssetReminderFormDialog(it, asset, state, portfolioService) { reminderToEdit = null } }
    if (showEditAsset) {
        AssetFormDialog(state = state, assetToEdit = asset, initialCategory = category, portfolioService = portfolioService) { showEditAsset = false }
    }
    if (showUpdateCashBalance) {
        AlertDialog(
            onDismissRequest = { showUpdateCashBalance = false },
            title = { Text("Update Cash Balance") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter current cash balance in $catCode for ${asset.name}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = cashBalanceInput,
                        onValueChange = { cashBalanceInput = it },
                        label = { Text("Balance ($catCode)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        cashBalanceInput.toDoubleOrNull()?.takeIf { it >= 0.0 }?.let { newBal ->
                            portfolioService.updateCashBalance(asset, category, transactions, newBal)
                        }
                        showUpdateCashBalance = false
                    }
                ) { Text("Update") }
            },
            dismissButton = { TextButton(onClick = { showUpdateCashBalance = false }) { Text("Cancel") } }
        )
    }
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete ${asset.name}?") },
            text = { Text("This will permanently remove '${asset.name}' and its transactions, notes, and reminders.") },
            confirmButton = {
                TextButton(
                    colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss),
                    onClick = { portfolioService.deleteAsset(asset.pk); showDeleteConfirm = false; onDeleted() }
                ) { Text("Delete Asset") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }
}

// MARK: - Transaction Form & Edit Transaction Dialogs

private enum class SIPFrequency(val label: String) {
    MONTHLY("Monthly"), QUARTERLY("Quarterly"), BI_WEEKLY("Bi-Weekly"), WEEKLY("Weekly")
}

@Composable
fun TransactionFormDialog(
    asset: AssetEntity,
    category: CategoryEntity?,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    val hType = asset.holdingType(category)
    val invConfig = TransactionTypeRegistry.config(hType)
    val catCode = category?.currencyCode ?: "INR"

    var formMode by remember { mutableStateOf(0) } // 0 = Single, 1 = SIP
    var selectedCfg by remember { mutableStateOf(invConfig.allowedTransactions.first()) }
    var unitsStr by remember { mutableStateOf("") }
    var priceStr by remember { mutableStateOf("") }
    var amountStr by remember { mutableStateOf("") }
    var dateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var notesInput by remember { mutableStateOf("") }
    var brokerPk by remember { mutableStateOf<Long?>(null) }
    var inrRateStr by remember { mutableStateOf(category?.lastInrExchangeRate?.formatted2() ?: "") }
    var isReinvested by remember { mutableStateOf(false) }
    var setAsCurrentPrice by remember { mutableStateOf(false) }
    var showReinvestConfirm by remember { mutableStateOf(false) }

    // SIP state
    val sipAllowed = remember(invConfig) {
        invConfig.allowedTransactions.filter { it.cashDirection == CashDirection.OUTFLOW || it.cashDirection == CashDirection.INTERNAL_ACCRUAL }
    }
    var sipCfg by remember { mutableStateOf(sipAllowed.firstOrNull() ?: invConfig.allowedTransactions.first()) }
    var sipFreq by remember { mutableStateOf(SIPFrequency.MONTHLY) }
    var sipDay by remember { mutableStateOf(5) }
    var sipStartMillis by remember { mutableStateOf(Formatters.startOfDayMillis(Calendar.getInstance().apply { add(Calendar.MONTH, -6) }.timeInMillis)) }
    var sipEndMillis by remember { mutableStateOf(Formatters.endOfDayMillis(System.currentTimeMillis())) }
    var sipUnitsStr by remember { mutableStateOf("") }
    var sipPriceStr by remember { mutableStateOf("") }
    var sipAmountStr by remember { mutableStateOf("") }

    data class GenEntry(val id: UUID = UUID.randomUUID(), val dateMillis: Long, val units: Double, val price: Double)
    val generatedEntries = remember { mutableStateListOf<GenEntry>() }

    fun regenerateSip() {
        generatedEntries.clear()
        val u = if (sipCfg.isUnitBased) (sipUnitsStr.toDoubleOrNull() ?: 0.0) else 0.0
        val p = if (sipCfg.isUnitBased) (sipPriceStr.toDoubleOrNull() ?: 0.0) else (sipAmountStr.toDoubleOrNull() ?: 0.0)
        val normStart = Formatters.startOfDayMillis(sipStartMillis)
        val normEnd = Formatters.endOfDayMillis(sipEndMillis)
        if ((sipCfg.isUnitBased && (u <= 0 || p <= 0)) || (!sipCfg.isUnitBased && p <= 0) || normStart > normEnd) return

        val cur = Calendar.getInstance().apply { timeInMillis = normStart }
        if (sipFreq == SIPFrequency.MONTHLY || sipFreq == SIPFrequency.QUARTERLY) {
            cur.set(Calendar.DAY_OF_MONTH, min(sipDay, cur.getActualMaximum(Calendar.DAY_OF_MONTH)))
            if (cur.timeInMillis < normStart) {
                cur.add(Calendar.MONTH, if (sipFreq == SIPFrequency.QUARTERLY) 3 else 1)
                cur.set(Calendar.DAY_OF_MONTH, min(sipDay, cur.getActualMaximum(Calendar.DAY_OF_MONTH)))
            }
        }
        var guard = 0
        while (cur.timeInMillis <= normEnd && guard < 240) {
            generatedEntries.add(GenEntry(dateMillis = cur.timeInMillis, units = u, price = p))
            when (sipFreq) {
                SIPFrequency.MONTHLY -> {
                    cur.add(Calendar.MONTH, 1)
                    cur.set(Calendar.DAY_OF_MONTH, min(sipDay, cur.getActualMaximum(Calendar.DAY_OF_MONTH)))
                }
                SIPFrequency.QUARTERLY -> {
                    cur.add(Calendar.MONTH, 3)
                    cur.set(Calendar.DAY_OF_MONTH, min(sipDay, cur.getActualMaximum(Calendar.DAY_OF_MONTH)))
                }
                SIPFrequency.BI_WEEKLY -> cur.add(Calendar.DAY_OF_YEAR, 14)
                SIPFrequency.WEEKLY -> cur.add(Calendar.DAY_OF_YEAR, 7)
            }
            guard++
        }
    }

    LaunchedEffect(sipCfg, sipFreq, sipDay, sipStartMillis, sipEndMillis, sipUnitsStr, sipPriceStr, sipAmountStr) {
        regenerateSip()
    }

    val isSellTx = selectedCfg.rawType.uppercase().contains("SELL") ||
        selectedCfg.rawType.uppercase().contains("WITHDRAWAL") ||
        selectedCfg.rawType.uppercase().contains("MATURITY") ||
        selectedCfg.rawType.uppercase().contains("SURRENDER") ||
        selectedCfg.cashDirection == CashDirection.INFLOW

    val parsedAmount = if (selectedCfg.isUnitBased) (unitsStr.toDoubleOrNull() ?: 0.0) * (priceStr.toDoubleOrNull() ?: 0.0)
    else (amountStr.toDoubleOrNull() ?: 0.0)

    val isSingleValid = if (selectedCfg.isUnitBased) (unitsStr.toDoubleOrNull() ?: 0.0) > 0 && (priceStr.toDoubleOrNull() ?: 0.0) > 0
    else parsedAmount > 0

    fun performSingleSave() {
        val u = if (selectedCfg.isUnitBased) (unitsStr.toDoubleOrNull() ?: 0.0) else 0.0
        val p = if (selectedCfg.isUnitBased) (priceStr.toDoubleOrNull() ?: 0.0) else (amountStr.toDoubleOrNull() ?: 0.0)
        val rateVal = if (catCode != "INR") inrRateStr.toDoubleOrNull() else null
        portfolioService.addAssetTransactions(
            asset = asset,
            category = category,
            entries = listOf(
                PortfolioService.AssetTransactionInput(
                    rawType = selectedCfg.rawType,
                    units = u,
                    pricePerUnit = p,
                    dateMillis = dateMillis,
                    brokerPk = brokerPk,
                    inrExchangeRate = rateVal,
                    notes = notesInput.trim().takeIf { it.isNotEmpty() },
                    isReinvested = if (isSellTx) isReinvested else null
                )
            ),
            updateCurrentPriceTo = if (setAsCurrentPrice && !hType.isNonUnitized && selectedCfg.isUnitBased) p else null,
            markAssetCompleted = selectedCfg.closesAsset || (hType.isNonUnitized && !hType.isCashPosition && isSellTx),
            updateCategoryInrRate = rateVal
        )
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (formMode == 0) "Add Transaction" else if (hType.isNonUnitized) "Bulk Contribution" else "Bulk SIP") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SegmentedControl(listOf("Single Entry", "SIP / Bulk Schedule"), formMode) { formMode = it }
                if (formMode == 0) {
                    DropdownSelector(
                        label = "Action",
                        selectedLabel = selectedCfg.displayName,
                        options = invConfig.allowedTransactions.map { it.displayName to it },
                        onSelect = { selectedCfg = it }
                    )
                    PillBadge(selectedCfg.cashDirection.displayName, AppTheme.Accent)
                    if (selectedCfg.isUnitBased) {
                        OutlinedTextField(value = unitsStr, onValueChange = { unitsStr = it }, label = { Text("Units / Quantity") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = priceStr, onValueChange = { priceStr = it }, label = { Text("Price per Unit ($catCode)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                        Text("Total Amount: ${Formatters.currencySymbol(catCode)}${parsedAmount.formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    } else {
                        OutlinedTextField(value = amountStr, onValueChange = { amountStr = it }, label = { Text("Amount ($catCode)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    DatePickerRow("Date", dateMillis, { dateMillis = it })
                    OutlinedTextField(value = notesInput, onValueChange = { notesInput = it }, label = { Text(selectedCfg.notesPrompt ?: "Notes / Remarks (Optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    val bLbl = brokerPk?.let { state.brokersByPk[it]?.name } ?: "None"
                    DropdownSelector("Broker / Account", bLbl, listOf("None" to null) + state.brokers.map { it.name to it.pk }, { brokerPk = it })
                    if (catCode != "INR") {
                        OutlinedTextField(value = inrRateStr, onValueChange = { inrRateStr = it }, label = { Text("INR Exchange Rate (1 $catCode = ? INR)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    if (isSellTx) {
                        Text("Is this capital reinvested?", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        SegmentedControl(listOf("Withdrawn", "Reinvested"), if (isReinvested) 1 else 0) { isReinvested = it == 1 }
                    }
                    if (!hType.isNonUnitized && selectedCfg.isUnitBased) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Update asset price to this unit price", fontSize = 12.sp)
                            Switch(checked = setAsCurrentPrice, onCheckedChange = { setAsCurrentPrice = it })
                        }
                    }
                } else {
                    DropdownSelector("Transaction Type", sipCfg.displayName, sipAllowed.map { it.displayName to it }, { sipCfg = it })
                    DropdownSelector("Frequency", sipFreq.label, SIPFrequency.values().map { it.label to it }, { sipFreq = it })
                    if (sipFreq == SIPFrequency.MONTHLY || sipFreq == SIPFrequency.QUARTERLY) {
                        DropdownSelector("Day of the Month", "Day $sipDay", (1..31).map { "Day $it" to it }, { sipDay = it })
                    }
                    DatePickerRow("Start Period", sipStartMillis, { sipStartMillis = it })
                    DatePickerRow("End Period", sipEndMillis, { sipEndMillis = it })
                    if (sipCfg.isUnitBased) {
                        OutlinedTextField(value = sipUnitsStr, onValueChange = { sipUnitsStr = it }, label = { Text("Units per Buy") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = sipPriceStr, onValueChange = { sipPriceStr = it }, label = { Text("Price per Unit") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                    } else {
                        OutlinedTextField(value = sipAmountStr, onValueChange = { sipAmountStr = it }, label = { Text("Installment Amount") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    val bLblSip = brokerPk?.let { state.brokersByPk[it]?.name } ?: "None"
                    DropdownSelector("Broker / Account", bLblSip, listOf("None" to null) + state.brokers.map { it.name to it.pk }, { brokerPk = it })
                    if (catCode != "INR") {
                        OutlinedTextField(value = inrRateStr, onValueChange = { inrRateStr = it }, label = { Text("INR Exchange Rate") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    if (generatedEntries.isNotEmpty()) {
                        HorizontalDivider()
                        val totU = generatedEntries.sumOf { it.units }
                        val totV = generatedEntries.sumOf { if (sipCfg.isUnitBased) it.units * it.price else it.price }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Schedule (${generatedEntries.size} entries)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { regenerateSip() }) { Text("Reset", fontSize = 11.sp) }
                        }
                        Text(
                            if (sipCfg.isUnitBased) "Total Units: ${totU.formatted2()} · Cashflow: ${Formatters.currencySymbol(catCode)}${totV.formattedComma()}"
                            else "Total Cashflow: ${Formatters.currencySymbol(catCode)}${totV.formattedComma()}",
                            fontSize = 11.sp,
                            color = AppTheme.Accent,
                            fontWeight = FontWeight.SemiBold
                        )
                        generatedEntries.forEach { ge ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${Formatters.formatDateAbbreviated(ge.dateMillis)} · ${if (sipCfg.isUnitBased) "${ge.units.formatted2()}u @ ${ge.price.formatted2()}" else ge.price.formatted2()}", fontSize = 11.sp)
                                IconButton(onClick = { generatedEntries.remove(ge) }, modifier = Modifier.size(22.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = "Remove", modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (formMode == 0) {
                TextButton(enabled = isSingleValid, onClick = {
                    if (isSellTx) showReinvestConfirm = true else performSingleSave()
                }) { Text("Save ${selectedCfg.displayName}") }
            } else {
                TextButton(enabled = generatedEntries.isNotEmpty(), onClick = {
                    val rateVal = if (catCode != "INR") inrRateStr.toDoubleOrNull() else null
                    val sorted = generatedEntries.sortedBy { it.dateMillis }
                    portfolioService.addAssetTransactions(
                        asset = asset,
                        category = category,
                        entries = sorted.map {
                            PortfolioService.AssetTransactionInput(
                                rawType = sipCfg.rawType,
                                units = it.units,
                                pricePerUnit = it.price,
                                dateMillis = it.dateMillis,
                                brokerPk = brokerPk,
                                inrExchangeRate = rateVal,
                                notes = "${sipFreq.label} Schedule"
                            )
                        },
                        updateCurrentPriceTo = if (setAsCurrentPrice && sipCfg.isUnitBased) sorted.lastOrNull()?.price else null,
                        updateCategoryInrRate = rateVal
                    )
                    onDismiss()
                }) { Text("Save ${generatedEntries.size} Transactions") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    if (showReinvestConfirm) {
        AlertDialog(
            onDismissRequest = { showReinvestConfirm = false },
            title = { Text("Is Sale Capital Reinvested?") },
            text = { Text("Choose whether proceeds were reinvested (rebalanced) or cashed out.") },
            confirmButton = {
                TextButton(onClick = { isReinvested = true; showReinvestConfirm = false; performSingleSave() }) {
                    Text("Yes, Reinvest Capital")
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { isReinvested = false; showReinvestConfirm = false; performSingleSave() }) {
                        Text("No, Cash Out / Withdrawn")
                    }
                    TextButton(onClick = { showReinvestConfirm = false }) { Text("Cancel") }
                }
            }
        )
    }
}

@Composable
fun EditTransactionDialog(
    transaction: AssetTransactionEntity,
    asset: AssetEntity?,
    category: CategoryEntity?,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    val hType = asset?.holdingType(category) ?: HoldingType.INVESTMENT
    val invConfig = TransactionTypeRegistry.config(hType)
    val catCode = category?.currencyCode ?: "INR"

    var selectedCfg by remember(transaction.pk) { mutableStateOf(transaction.config(hType)) }
    var unitsStr by remember(transaction.pk) { mutableStateOf(transaction.units.formattedPlain()) }
    var priceStr by remember(transaction.pk) { mutableStateOf(transaction.pricePerUnit.formattedPlain()) }
    var amountStr by remember(transaction.pk) { mutableStateOf(transaction.amount(hType).formattedPlain()) }
    var dateMillis by remember(transaction.pk) { mutableStateOf(transaction.dateMillis) }
    var notes by remember(transaction.pk) { mutableStateOf(transaction.notes ?: "") }
    var brokerPk by remember(transaction.pk) { mutableStateOf(transaction.brokerPk) }
    var inrRateStr by remember(transaction.pk) {
        mutableStateOf((transaction.inrExchangeRate ?: category?.lastInrExchangeRate)?.formattedPlain() ?: "")
    }
    var isReinvested by remember(transaction.pk) { mutableStateOf(transaction.isCapitalReinvested) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val isSell = selectedCfg.rawType.uppercase().contains("SELL") ||
        selectedCfg.rawType.uppercase().contains("WITHDRAWAL") ||
        selectedCfg.rawType.uppercase().contains("MATURITY") ||
        selectedCfg.rawType.uppercase().contains("SURRENDER") ||
        selectedCfg.cashDirection == CashDirection.INFLOW
    val isValid = if (selectedCfg.isUnitBased) (unitsStr.toDoubleOrNull() ?: 0.0) > 0 && (priceStr.toDoubleOrNull() ?: 0.0) > 0
    else (amountStr.toDoubleOrNull() ?: 0.0) > 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Transaction") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DropdownSelector("Action", selectedCfg.displayName, invConfig.allowedTransactions.map { it.displayName to it }, { selectedCfg = it })
                if (selectedCfg.isUnitBased) {
                    OutlinedTextField(value = unitsStr, onValueChange = { unitsStr = it }, label = { Text("Units") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = priceStr, onValueChange = { priceStr = it }, label = { Text("Price per Unit") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                } else {
                    OutlinedTextField(value = amountStr, onValueChange = { amountStr = it }, label = { Text("Amount") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                DatePickerRow("Transaction Date", dateMillis, { dateMillis = it })
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes / Remarks") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                val bLbl = brokerPk?.let { state.brokersByPk[it]?.name } ?: "None"
                DropdownSelector("Broker / Account", bLbl, listOf("None" to null) + state.brokers.map { it.name to it.pk }, { brokerPk = it })
                if (catCode != "INR") {
                    OutlinedTextField(value = inrRateStr, onValueChange = { inrRateStr = it }, label = { Text("INR Exchange Rate (1 $catCode = ? INR)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                if (isSell) {
                    Text("Capital Reinvestment", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    SegmentedControl(listOf("Cashed Out", "Rebalanced"), if (isReinvested) 1 else 0) { isReinvested = it == 1 }
                }
                TextButton(onClick = { showDeleteConfirm = true }, colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss)) {
                    Text("Delete Transaction")
                }
            }
        },
        confirmButton = {
            TextButton(enabled = isValid, onClick = {
                val u = if (selectedCfg.isUnitBased) (unitsStr.toDoubleOrNull() ?: 0.0) else 0.0
                val p = if (selectedCfg.isUnitBased) (priceStr.toDoubleOrNull() ?: 0.0) else (amountStr.toDoubleOrNull() ?: 0.0)
                portfolioService.updateAssetTransaction(
                    txPk = transaction.pk,
                    asset = asset,
                    category = category,
                    rawType = selectedCfg.rawType,
                    units = u,
                    pricePerUnit = p,
                    dateMillis = dateMillis,
                    brokerPk = brokerPk,
                    inrExchangeRate = if (catCode != "INR") inrRateStr.toDoubleOrNull() else null,
                    notes = notes.trim().takeIf { it.isNotEmpty() },
                    isReinvested = if (isSell) isReinvested else null
                )
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Transaction?") },
            text = { Text("Are you sure you want to delete this transaction?") },
            confirmButton = {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss), onClick = {
                    portfolioService.deleteAssetTransaction(transaction.pk)
                    showDeleteConfirm = false
                    onDismiss()
                }) { Text("Delete Transaction") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }
}

// MARK: - Stock Value Analysis & DCF & Buy Decision Helper

@Composable
fun StockValueAnalysisFormDialog(
    asset: AssetEntity,
    existing: StockValueAnalysisEntity?,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    var industry by remember(existing?.pk) { mutableStateOf(existing?.industry ?: "") }
    var cmpStr by remember(existing?.pk) { mutableStateOf((existing?.cmp ?: asset.currentPrice).formattedPlain()) }
    var bookValueStr by remember(existing?.pk) { mutableStateOf(existing?.bookValue?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var historicalYears by remember(existing?.pk) { mutableStateOf(max(2, existing?.epsList?.size ?: 4)) }
    val epsStrings = remember(existing?.pk) {
        mutableStateListOf<String>().apply {
            val loaded = existing?.epsList.orEmpty()
            repeat(max(4, loaded.size)) { i -> add(loaded.getOrNull(i)?.formattedPlain() ?: "") }
        }
    }
    val dpsStrings = remember(existing?.pk) {
        mutableStateListOf<String>().apply {
            val loaded = existing?.dpsList.orEmpty()
            repeat(max(4, loaded.size)) { i -> add(loaded.getOrNull(i)?.formattedPlain() ?: "") }
        }
    }
    while (epsStrings.size < historicalYears) epsStrings.add("")
    while (dpsStrings.size < historicalYears) dpsStrings.add("")

    var industryPEStr by remember(existing?.pk) { mutableStateOf(existing?.industryPE?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var intrinsicPEStr by remember(existing?.pk) { mutableStateOf(existing?.intrinsicPE?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var debtToEquityStr by remember(existing?.pk) { mutableStateOf(existing?.debtToEquity?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var priceToSalesStr by remember(existing?.pk) { mutableStateOf(existing?.priceToSales?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var fcfStr by remember(existing?.pk) { mutableStateOf(existing?.freeCashFlow?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var fcfRatioStr by remember(existing?.pk) { mutableStateOf(existing?.freeCashFlowRatio?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var investmentPeriod by remember(existing?.pk) { mutableStateOf(existing?.investmentPeriod ?: 3) }

    val epsList = epsStrings.take(historicalYears).mapNotNull { it.trim().toDoubleOrNull() }
    val dpsList = dpsStrings.take(historicalYears).mapNotNull { it.trim().toDoubleOrNull() }
    val cmpVal = cmpStr.toDoubleOrNull() ?: asset.currentPrice
    val indPE = industryPEStr.toDoubleOrNull() ?: 0.0
    val intPE = intrinsicPEStr.toDoubleOrNull() ?: 0.0

    val epsCagr = if (epsList.size >= 2 && epsList.last() > 0 && epsList.first() > 0) {
        Math.pow(epsList.first() / epsList.last(), 1.0 / (epsList.size - 1)) - 1.0
    } else 0.0
    val latestEPS = epsList.firstOrNull() ?: 0.0
    val latestDPS = dpsList.firstOrNull() ?: 0.0
    val currentPE = if (latestEPS > 0.0) cmpVal / latestEPS else 0.0
    val basePE = if (intPE > 0.0) intPE else currentPE
    val bestCasePE = if (basePE > 0.0) basePE * (1.0 + epsCagr) else 0.0
    val divPayout = if (latestEPS > 0.0) latestDPS / latestEPS else 0.0

    val previewEntity = StockValueAnalysisEntity(
        cmp = cmpVal, industry = industry,
        epsValuesString = epsList.joinToString(","), dpsValuesString = dpsList.joinToString(","),
        industryPE = indPE, intrinsicPE = intPE, bestCasePE = bestCasePE,
        bookValue = bookValueStr.toDoubleOrNull() ?: 0.0,
        debtToEquity = debtToEquityStr.toDoubleOrNull() ?: 0.0,
        priceToSales = priceToSalesStr.toDoubleOrNull() ?: 0.0,
        freeCashFlow = fcfStr.toDoubleOrNull() ?: 0.0,
        freeCashFlowRatio = fcfRatioStr.toDoubleOrNull() ?: 0.0,
        consensusGrowthRate = epsCagr, consensusDivPayoutRatio = divPayout,
        investmentPeriod = investmentPeriod
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Perform Value Analysis" else "Edit Value Analysis") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("LIVE VALUATION", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                            Text("Intrinsic: ₹${previewEntity.intrinsicValue.formatted2()}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("Proj Price: ₹${previewEntity.projectedPrice.formatted2()} · CAGR: ${(previewEntity.overallProjectedCAGR * 100.0).formatted2()}%", fontSize = 11.sp, color = AppTheme.Accent)
                        }
                        PillBadge(if (previewEntity.isUndervalued) "Undervalued" else "Overvalued", if (previewEntity.isUndervalued) AppTheme.Profit else AppTheme.Loss)
                    }
                }
                OutlinedTextField(value = industry, onValueChange = { industry = it }, label = { Text("Industry (e.g. Banking, IT)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = cmpStr, onValueChange = { cmpStr = it }, label = { Text("CMP") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = bookValueStr, onValueChange = { bookValueStr = it }, label = { Text("Book Value") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Historical Years: $historicalYears", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Row {
                        TextButton(onClick = {
                            if (historicalYears > 2) {
                                historicalYears--
                                while (epsStrings.size > historicalYears) epsStrings.removeAt(epsStrings.lastIndex)
                                while (dpsStrings.size > historicalYears) dpsStrings.removeAt(dpsStrings.lastIndex)
                            }
                        }) { Text("- Year") }
                        TextButton(onClick = { if (historicalYears < 30) { historicalYears++; epsStrings.add(""); dpsStrings.add("") } }) { Text("+ Year") }
                    }
                }
                for (i in 0 until historicalYears) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (i == 0) "Latest" else "Yr -$i", fontSize = 11.sp, modifier = Modifier.width(42.dp))
                        OutlinedTextField(value = epsStrings[i], onValueChange = { epsStrings[i] = it }, label = { Text("EPS") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = dpsStrings[i], onValueChange = { dpsStrings[i] = it }, label = { Text("DPS") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    }
                }
                Text("EPS Growth CAGR: ${(epsCagr * 100.0).formatted2()}%", fontSize = 11.sp, color = AppTheme.Accent)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = industryPEStr, onValueChange = { industryPEStr = it }, label = { Text("Industry PE") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = intrinsicPEStr, onValueChange = { intrinsicPEStr = it }, label = { Text("Intrinsic PE") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                Text("Best Case P/E: ${bestCasePE.formatted2()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = debtToEquityStr, onValueChange = { debtToEquityStr = it }, label = { Text("D/E Ratio") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = priceToSalesStr, onValueChange = { priceToSalesStr = it }, label = { Text("P/S Ratio") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = fcfStr, onValueChange = { fcfStr = it }, label = { Text("FCF") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = fcfRatioStr, onValueChange = { fcfRatioStr = it }, label = { Text("FCF Ratio") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Investment Period: $investmentPeriod years", fontSize = 12.sp)
                    Row {
                        TextButton(onClick = { if (investmentPeriod > 1) investmentPeriod-- }) { Text("-") }
                        TextButton(onClick = { if (investmentPeriod < 10) investmentPeriod++ }) { Text("+") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = industry.trim().isNotEmpty() && epsList.isNotEmpty(), onClick = {
                portfolioService.saveStockValueAnalysis(
                    existingPk = existing?.pk, assetPk = asset.pk, cmp = cmpVal, industry = industry,
                    epsValuesString = epsList.joinToString(","), dpsValuesString = dpsList.joinToString(","),
                    industryPE = indPE, intrinsicPE = intPE, bestCasePE = bestCasePE,
                    bookValue = bookValueStr.toDoubleOrNull() ?: 0.0,
                    debtToEquity = debtToEquityStr.toDoubleOrNull() ?: 0.0,
                    priceToSales = priceToSalesStr.toDoubleOrNull() ?: 0.0,
                    freeCashFlow = fcfStr.toDoubleOrNull() ?: 0.0,
                    freeCashFlowRatio = fcfRatioStr.toDoubleOrNull() ?: 0.0,
                    consensusGrowthRate = epsCagr, consensusDivPayoutRatio = divPayout,
                    investmentPeriod = investmentPeriod
                )
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun StockValueAnalysisDetailDialog(
    asset: AssetEntity,
    analysis: StockValueAnalysisEntity,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var showEditForm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    fun shareInfographicPng() {
        val bmp = Bitmap.createBitmap(1080, 1280, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(android.graphics.Color.parseColor("#0D0D14"))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 48f
        paint.isFakeBoldText = true
        canvas.drawText(asset.name, 60f, 100f, paint)
        paint.textSize = 30f
        paint.isFakeBoldText = false
        paint.color = android.graphics.Color.LTGRAY
        canvas.drawText("Industry: ${analysis.industry} | Valuation Analysis", 60f, 155f, paint)
        paint.color = if (analysis.isUndervalued) android.graphics.Color.parseColor("#30D158") else android.graphics.Color.parseColor("#FF453A")
        paint.textSize = 42f
        paint.isFakeBoldText = true
        canvas.drawText(if (analysis.isUndervalued) "UNDERVALUED" else "OVERVALUED", 60f, 230f, paint)
        paint.color = android.graphics.Color.WHITE
        paint.textSize = 34f
        val lines = listOf(
            "Intrinsic Value: ₹${analysis.intrinsicValue.formatted2()} | CMP: ₹${analysis.cmp.formatted2()}",
            "Margin of Safety: ${(analysis.valuationMarginPercent * 100.0).formatted1()}%",
            "Current P/E: ${analysis.currentPE.formatted2()} | Industry P/E: ${analysis.industryPE.formatted2()}",
            "Intrinsic P/E: ${analysis.intrinsicPE.formatted2()} | PEG Ratio: ${analysis.pegRatio.formatted2()}",
            "P/B Ratio: ${analysis.pbRatio.formatted2()} | ROE: ${(analysis.roe * 100.0).formatted1()}%",
            "D/E: ${analysis.debtToEquity.formatted2()} | P/S: ${analysis.priceToSales.formatted2()}",
            "Projected Price (${analysis.investmentPeriod}Y): ₹${analysis.projectedPrice.formatted2()}",
            "Consolidated Proj CAGR: ${(analysis.overallProjectedCAGR * 100.0).formatted1()}%"
        )
        var y = 320f
        lines.forEach { line ->
            canvas.drawText(line, 60f, y, paint)
            y += 70f
        }
        val outFile = File(context.cacheDir, "${asset.name.replace(" ", "_")}_Valuation.png")
        FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        AndroidFileShare.shareFile(context, outFile, "image/png")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${asset.name} Valuation") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text(analysis.industry, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Intrinsic: ₹${analysis.intrinsicValue.formatted2()}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                        Text("CMP: ₹${analysis.cmp.formatted2()} · Margin: ${(analysis.valuationMarginPercent * 100.0).formatted1()}%", fontSize = 11.sp)
                    }
                    PillBadge(if (analysis.isUndervalued) "UNDERVALUED" else "OVERVALUED", if (analysis.isUndervalued) AppTheme.Profit else AppTheme.Loss)
                }
                HorizontalDivider()
                Text("Round-2: Historical EPS & Value Analysis", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("Hist Growth CAGR: ${(analysis.epsGrowthRate * 100.0).formatted2()}% | Current PE: ${analysis.currentPE.formatted2()} | PEG: ${analysis.pegRatio.formatted2()}", fontSize = 11.sp)
                Text("Industry PE: ${analysis.industryPE.formatted2()} | Intrinsic PE: ${analysis.intrinsicPE.formatted2()} | Best Case PE: ${analysis.bestCasePE.formatted2()}", fontSize = 11.sp)
                if (analysis.epsList.isNotEmpty()) {
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        analysis.epsList.forEachIndexed { idx, ep ->
                            val dp = analysis.dpsList.getOrNull(idx) ?: 0.0
                            val yoy = analysis.yearWiseGrowthRates.getOrNull(idx)
                            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text(if (idx == 0) "Latest" else "Yr -$idx", fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    Text("EPS ₹${ep.formatted2()}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    Text("DPS ₹${dp.formatted2()}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (yoy != null) {
                                        Text("${if (yoy >= 0) "+" else ""}${(yoy * 100.0).formatted1()}% YoY", fontSize = 9.sp, color = if (yoy >= 0) AppTheme.Profit else AppTheme.Loss)
                                    }
                                }
                            }
                        }
                    }
                }
                Text("Round-3: Financial Strength & Cash Ratios", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("Book Value: ₹${analysis.bookValue.formatted2()} | P/B: ${analysis.pbRatio.formatted2()} | ROE: ${(analysis.roe * 100.0).formatted1()}%", fontSize = 11.sp)
                Text("D/E: ${analysis.debtToEquity.formatted2()} | P/S: ${analysis.priceToSales.formatted2()} | FCF: ${analysis.freeCashFlow.formattedIndianRupees()} | FCF Ratio: ${analysis.freeCashFlowRatio.formatted2()}", fontSize = 11.sp)
                Text("Round-4: Gains & CAGR Forecast (${analysis.investmentPeriod}Y)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text("Projected Growth: ${(analysis.consensusGrowthRate * 100.0).formatted1()}% | Payout Ratio: ${(analysis.consensusDivPayoutRatio * 100.0).formatted1()}%", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                analysis.projectedEpsYearWise.forEachIndexed { idx, eps ->
                    val div = analysis.projectedDividendsYearWise.getOrNull(idx) ?: 0.0
                    Text("Year ${idx + 1}: EPS ₹${eps.formatted2()} · Div ₹${div.formatted2()}", fontSize = 11.sp)
                }
                Text("Total Proj Cap Gains + Divs: ₹${analysis.overallProjectedCapitalGains.formatted2()}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text("Projected Price: ₹${analysis.projectedPrice.formatted2()} | Consol. CAGR: ${(analysis.overallProjectedCAGR * 100.0).formatted1()}%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { shareInfographicPng() }) { Text("Share Card", fontSize = 11.sp) }
                    OutlinedButton(onClick = { showEditForm = true }) { Text("Edit", fontSize = 11.sp) }
                    TextButton(onClick = { showDeleteConfirm = true }, colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss)) { Text("Delete", fontSize = 11.sp) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )

    if (showEditForm) {
        StockValueAnalysisFormDialog(asset, analysis, portfolioService) { showEditForm = false }
    }
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Valuation Analysis?") },
            confirmButton = {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss), onClick = {
                    portfolioService.deleteStockValueAnalysis(analysis.pk, asset.pk)
                    showDeleteConfirm = false
                    onDismiss()
                }) { Text("Delete Analysis") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun StockDCFAnalysisFormDialog(
    asset: AssetEntity,
    existing: StockDCFAnalysisEntity?,
    valueAnalysis: StockValueAnalysisEntity?,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    val initFcf = existing?.startingFCF ?: valueAnalysis?.freeCashFlow?.takeIf { it > 0 } ?: 1000.0
    val initShares = existing?.shares ?: 10.0
    var startingFCFStr by remember(existing?.pk) { mutableStateOf(initFcf.formattedPlain()) }
    var growthRate by remember(existing?.pk) { mutableStateOf(existing?.growthRate ?: 10.0) }
    var growthStr by remember(existing?.pk) { mutableStateOf((existing?.growthRate ?: 10.0).formatted1()) }
    var discountRate by remember(existing?.pk) { mutableStateOf(existing?.discountRate ?: 12.0) }
    var discountStr by remember(existing?.pk) { mutableStateOf((existing?.discountRate ?: 12.0).formatted1()) }
    var terminalGrowth by remember(existing?.pk) { mutableStateOf(existing?.terminalGrowth ?: 4.0) }
    var terminalStr by remember(existing?.pk) { mutableStateOf((existing?.terminalGrowth ?: 4.0).formatted1()) }
    var sharesStr by remember(existing?.pk) { mutableStateOf(initShares.formattedPlain()) }

    val startingFCF = startingFCFStr.toDoubleOrNull() ?: 0.0
    val shares = sharesStr.toDoubleOrNull() ?: 0.0
    val model = StockDCFAnalysisEntity(
        cmp = asset.currentPrice, startingFCF = startingFCF, growthRate = growthRate,
        discountRate = discountRate, terminalGrowth = terminalGrowth, shares = shares
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Intrinsic Value DCF Calculator") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column { Text("Enterprise Value", fontSize = 10.sp); Text("₹${model.enterpriseValue.formattedIndianRupees()} Cr", fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                        Column(horizontalAlignment = Alignment.End) { Text("Intrinsic Value/Share", fontSize = 10.sp); Text("₹${model.intrinsicValuePerShare.formatted2()}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (model.isUndervalued) AppTheme.Profit else AppTheme.Loss) }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = startingFCFStr, onValueChange = { startingFCFStr = it }, label = { Text("Starting FCF (Cr)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    IconButton(onClick = { val n = max(0.1, startingFCF - 100.0); startingFCFStr = n.formatted1() }) { Icon(Icons.Default.Remove, null) }
                    IconButton(onClick = { val n = startingFCF + 100.0; startingFCFStr = n.formatted1() }) { Icon(Icons.Default.Add, null) }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Growth Rate (%)", fontSize = 12.sp, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = growthStr, onValueChange = { growthStr = it; it.toDoubleOrNull()?.let { v -> growthRate = v.coerceIn(-20.0, 100.0) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.width(84.dp))
                }
                Slider(value = growthRate.toFloat(), onValueChange = { growthRate = it.toDouble(); growthStr = growthRate.formatted1() }, valueRange = -20f..100f)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Discount Rate (%)", fontSize = 12.sp, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = discountStr, onValueChange = { discountStr = it; it.toDoubleOrNull()?.let { v -> discountRate = v.coerceIn(1.0, 50.0) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.width(84.dp))
                }
                Slider(value = discountRate.toFloat(), onValueChange = { discountRate = it.toDouble(); discountStr = discountRate.formatted1() }, valueRange = 1f..50f)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Terminal Growth (%)", fontSize = 12.sp, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = terminalStr, onValueChange = { terminalStr = it; it.toDoubleOrNull()?.let { v -> terminalGrowth = v.coerceIn(0.0, 15.0) } }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.width(84.dp))
                }
                Slider(value = terminalGrowth.toFloat(), onValueChange = { terminalGrowth = it.toDouble(); terminalStr = terminalGrowth.formatted1() }, valueRange = 0f..15f)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = sharesStr, onValueChange = { sharesStr = it }, label = { Text("Shares (Cr)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    IconButton(onClick = { val n = max(0.1, shares - 5.0); sharesStr = n.formatted2() }) { Icon(Icons.Default.Remove, null) }
                    IconButton(onClick = { val n = shares + 5.0; sharesStr = n.formatted2() }) { Icon(Icons.Default.Add, null) }
                }
                HorizontalDivider()
                Text("10-Year FCF Projection", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                model.yearRows.forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Year ${row.year}", fontSize = 10.sp)
                        Text("FCF ${row.fcf.formatted1()}", fontSize = 10.sp)
                        Text("DF ${String.format(Locale.US, "%.3f", row.discountFactor)}", fontSize = 10.sp)
                        Text("PV ${row.pv.formatted1()}", fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                HorizontalDivider()
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Terminal Value (Undisc.)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("₹${model.terminalValue.formattedIndianRupees()} Cr", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("PV of Terminal Value", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text("₹${model.pvOfTerminalValue.formattedIndianRupees()} Cr", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = startingFCF > 0 && shares > 0, onClick = {
                portfolioService.saveStockDCFAnalysis(
                    existing?.pk, asset.pk, asset.currentPrice, startingFCF, growthRate, discountRate, terminalGrowth, shares
                )
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// MARK: - Buy Decision Helper Screens

private fun ratingColor(rating: BuyDecisionRating): Color = when (rating) {
    BuyDecisionRating.STRONG_BUY -> Color(0xFF28CD41)
    BuyDecisionRating.BUY -> AppTheme.Gain
    BuyDecisionRating.ACCUMULATE -> AppTheme.Accent
    BuyDecisionRating.HOLD -> AppTheme.Warning
    BuyDecisionRating.AVOID_SELL -> AppTheme.Loss
}

private fun ratingIcon(rating: BuyDecisionRating): androidx.compose.ui.graphics.vector.ImageVector = when (rating) {
    BuyDecisionRating.STRONG_BUY -> Icons.Default.RocketLaunch
    BuyDecisionRating.BUY -> Icons.Default.ShoppingCart
    BuyDecisionRating.ACCUMULATE -> Icons.Default.AddCircle
    BuyDecisionRating.HOLD -> Icons.Default.PauseCircle
    BuyDecisionRating.AVOID_SELL -> Icons.Default.Warning
}

@Composable
private fun DecisionBandBox(
    title: String,
    price: Double,
    sym: String,
    isActive: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    val bg = if (isActive) color.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
    val borderCol = if (isActive) color.copy(alpha = 0.6f) else Color.Transparent
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = bg,
        modifier = modifier.border(if (isActive) 1.dp else 0.dp, borderCol, RoundedCornerShape(8.dp))
    ) {
        Column(modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title.uppercase(), fontSize = 8.sp, fontWeight = FontWeight.Bold, color = if (isActive) color else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                if (price > 0) "≤ $sym${price.formattedComma()}" else "N/A",
                fontSize = 11.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isActive) color else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
fun BuyDecisionHelperListScreen(state: PortfolioState, portfolioService: PortfolioService) {
    var searchText by remember { mutableStateOf("") }
    var ratingFilter by remember { mutableStateOf<BuyDecisionRating?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var helperToEdit by remember { mutableStateOf<BuyDecisionHelperEntity?>(null) }

    val helpers = state.buyDecisionHelpers
    val filtered = remember(helpers, searchText, ratingFilter, state.assets) {
        helpers.filter { h ->
            val asset = h.assetPk?.let { state.assetsByPk[it] }
            val activeName = h.activeName(asset)
            val activeTicker = h.activeTicker(asset)
            val rating = h.currentRating(h.activePrice(asset))
            val mSearch = searchText.trim().isEmpty() || activeName.contains(searchText, true) || activeTicker.contains(searchText, true)
            val mRating = ratingFilter == null || rating == ratingFilter
            mSearch && mRating
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Buy Decision Helper & Watchlist", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    val sb = helpers.count { h -> h.currentRating(h.activePrice(h.assetPk?.let { state.assetsByPk[it] })) == BuyDecisionRating.STRONG_BUY }
                    val b = helpers.count { h -> val r = h.currentRating(h.activePrice(h.assetPk?.let { state.assetsByPk[it] })); r == BuyDecisionRating.BUY || r == BuyDecisionRating.ACCUMULATE }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(shape = CircleShape, color = Color(0xFF28CD41).copy(alpha = 0.14f)) {
                            Row(modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Icon(Icons.Default.RocketLaunch, null, tint = Color(0xFF28CD41), modifier = Modifier.size(10.dp))
                                Text("Strong Buy: $sb", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF28CD41))
                            }
                        }
                        Surface(shape = CircleShape, color = AppTheme.Accent.copy(alpha = 0.14f)) {
                            Row(modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Icon(Icons.Default.ShoppingCart, null, tint = AppTheme.Accent, modifier = Modifier.size(10.dp))
                                Text("Buy/Acc: $b", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                            }
                        }
                        PillBadge("Total: ${helpers.size}", Color.Gray)
                    }
                }
                Button(onClick = { showAdd = true }) { Text("Add Target", fontSize = 12.sp) }
            }
        }
        OutlinedTextField(
            value = searchText, onValueChange = { searchText = it },
            placeholder = { Text("Search asset or ticker...", fontSize = 13.sp) },
            leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(18.dp)) },
            trailingIcon = {
                if (searchText.isNotEmpty()) {
                    IconButton(onClick = { searchText = "" }) { Icon(Icons.Default.Clear, "Clear") }
                }
            },
            singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            item { FilterChip(selected = ratingFilter == null, onClick = { ratingFilter = null }, label = { Text("All", fontSize = 11.sp) }) }
            items(BuyDecisionRating.values()) { r ->
                FilterChip(selected = ratingFilter == r, onClick = { ratingFilter = r }, label = { Text(r.rawValue, fontSize = 11.sp) })
            }
        }
        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No Buy Decision Helpers Found", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { showAdd = true }) { Text("Add First Decision Helper") }
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(filtered, key = { it.pk }) { helper ->
                    val asset = helper.assetPk?.let { state.assetsByPk[it] }
                    val cat = asset?.let { state.categoryFor(it) }
                    val cmp = helper.activePrice(asset)
                    val code = helper.activeCurrencyCode(asset, cat)
                    val sym = Formatters.currencySymbol(code)
                    val rating = helper.currentRating(cmp)
                    val rColor = ratingColor(rating)
                    AppCard(modifier = Modifier.clickable { helperToEdit = helper }) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(helper.activeName(asset), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    val tkr = helper.activeTicker(asset)
                                    if (tkr.isNotEmpty()) PillBadge(tkr, AppTheme.Accent)
                                }
                                Text(if (asset != null) "Portfolio Asset · CMP $sym${cmp.formattedComma()}" else "Watchlist Entry · CMP $sym${cmp.formattedComma()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(shape = RoundedCornerShape(8.dp), color = rColor.copy(alpha = 0.14f)) {
                                    Row(modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Icon(ratingIcon(rating), null, tint = rColor, modifier = Modifier.size(12.dp))
                                        Text(rating.rawValue, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = rColor)
                                    }
                                }
                                IconButton(onClick = { portfolioService.deleteBuyDecisionHelper(helper.pk) }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.Delete, null, tint = AppTheme.Loss, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            DecisionBandBox("Strong", helper.strongBuyPrice, sym, rating == BuyDecisionRating.STRONG_BUY, Color(0xFF28CD41), Modifier.weight(1f))
                            DecisionBandBox("Buy", helper.buyPrice, sym, rating == BuyDecisionRating.BUY, AppTheme.Gain, Modifier.weight(1f))
                            DecisionBandBox("Acc", helper.accumulatePrice, sym, rating == BuyDecisionRating.ACCUMULATE, AppTheme.Accent, Modifier.weight(1f))
                            DecisionBandBox("Hold", helper.holdPrice, sym, rating == BuyDecisionRating.HOLD, AppTheme.Warning, Modifier.weight(1f))
                        }
                        if (helper.notes.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(helper.notes, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    if (showAdd) BuyDecisionHelperFormDialog(null, null, state, portfolioService) { showAdd = false }
    helperToEdit?.let { h ->
        BuyDecisionHelperFormDialog(h, h.assetPk?.let { state.assetsByPk[it] }, state, portfolioService) { helperToEdit = null }
    }
}

@Composable
fun BuyDecisionHelperFormDialog(
    helperToEdit: BuyDecisionHelperEntity?,
    defaultAsset: AssetEntity?,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    var selectedAssetPk by remember(helperToEdit?.pk) { mutableStateOf(helperToEdit?.assetPk ?: defaultAsset?.pk) }
    var name by remember(helperToEdit?.pk) { mutableStateOf(helperToEdit?.name ?: defaultAsset?.name ?: "") }
    var ticker by remember(helperToEdit?.pk) { mutableStateOf(helperToEdit?.ticker ?: defaultAsset?.ticker ?: "") }
    var currentPriceStr by remember(helperToEdit?.pk) {
        mutableStateOf(
            helperToEdit?.currentPrice?.takeIf { it > 0 }?.formattedPlain()
                ?: defaultAsset?.currentPrice?.takeIf { it > 0 }?.formattedPlain()
                ?: ""
        )
    }
    var currencyCode by remember(helperToEdit?.pk) {
        mutableStateOf(helperToEdit?.currencyCode ?: defaultAsset?.let { state.categoryFor(it)?.currencyCode } ?: "USD")
    }
    var strongBuyStr by remember(helperToEdit?.pk) { mutableStateOf(helperToEdit?.strongBuyPrice?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var buyStr by remember(helperToEdit?.pk) { mutableStateOf(helperToEdit?.buyPrice?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var accumulateStr by remember(helperToEdit?.pk) { mutableStateOf(helperToEdit?.accumulatePrice?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var holdStr by remember(helperToEdit?.pk) { mutableStateOf(helperToEdit?.holdPrice?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var avoidStr by remember(helperToEdit?.pk) { mutableStateOf(helperToEdit?.avoidPrice?.takeIf { it > 0 }?.formattedPlain() ?: "") }
    var notes by remember(helperToEdit?.pk) { mutableStateOf(helperToEdit?.notes ?: "") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val linkedAsset = selectedAssetPk?.let { state.assetsByPk[it] }
    val linkedCurrency = linkedAsset?.let { state.categoryFor(it)?.currencyCode } ?: currencyCode
    val linkedSym = Formatters.currencySymbol(linkedCurrency)
    val cmp = linkedAsset?.currentPrice ?: (currentPriceStr.toDoubleOrNull() ?: 0.0)
    val preview = BuyDecisionHelperEntity(
        currentPrice = cmp,
        strongBuyPrice = strongBuyStr.toDoubleOrNull() ?: 0.0,
        buyPrice = buyStr.toDoubleOrNull() ?: 0.0,
        accumulatePrice = accumulateStr.toDoubleOrNull() ?: 0.0,
        holdPrice = holdStr.toDoubleOrNull() ?: 0.0
    ).currentRating(cmp)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (helperToEdit == null) "New Buy Decision Helper" else "Edit Decision Helper") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector(
                    label = "Link to Portfolio Asset",
                    selectedLabel = linkedAsset?.name ?: "None (Standalone / Watchlist Entry)",
                    options = listOf("None (Standalone / Watchlist Entry)" to null) + state.assets.map { it.name to it.pk },
                    onSelect = { pk ->
                        selectedAssetPk = pk
                        pk?.let { state.assetsByPk[it] }?.let { a ->
                            if (helperToEdit == null) {
                                name = a.name
                                ticker = a.ticker
                                currencyCode = state.categoryFor(a)?.currencyCode ?: currencyCode
                                if (a.currentPrice > 0) currentPriceStr = a.currentPrice.formattedPlain()
                            }
                        }
                    }
                )
                if (linkedAsset != null) {
                    Text("Current Price (CMP): $linkedSym${linkedAsset.currentPrice.formatted2()} ($linkedCurrency)", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Asset Name (e.g. NVIDIA)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = ticker, onValueChange = { ticker = it.uppercase() }, label = { Text("Ticker Symbol") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = currentPriceStr, onValueChange = { currentPriceStr = it }, label = { Text("Current Price") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                        DropdownSelector("Currency", currencyCode, listOf("USD", "INR", "EUR", "GBP").map { it to it }, { currencyCode = it }, modifier = Modifier.weight(1f))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = strongBuyStr, onValueChange = { strongBuyStr = it }, label = { Text("Strong Buy ≤") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = buyStr, onValueChange = { buyStr = it }, label = { Text("Buy ≤") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = accumulateStr, onValueChange = { accumulateStr = it }, label = { Text("Accumulate ≤") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = holdStr, onValueChange = { holdStr = it }, label = { Text("Hold ≤") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = avoidStr, onValueChange = { avoidStr = it }, label = { Text("Avoid / Sell > (Auto > Hold)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Live Rating Preview:", fontSize = 12.sp)
                    PillBadge(preview.rawValue, ratingColor(preview))
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Rationale & Notes") }, maxLines = 4, modifier = Modifier.fillMaxWidth())
                if (errorMsg != null) Text(errorMsg!!, fontSize = 11.sp, color = AppTheme.Loss)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (selectedAssetPk == null && name.trim().isEmpty()) {
                    errorMsg = "Please enter an Asset Name or link to a Portfolio Asset."
                    return@TextButton
                }
                val holdV = holdStr.toDoubleOrNull() ?: 0.0
                portfolioService.saveBuyDecisionHelper(
                    existingPk = helperToEdit?.pk, assetPk = selectedAssetPk,
                    name = name, ticker = ticker, currentPrice = currentPriceStr.toDoubleOrNull() ?: 0.0,
                    currencyCode = linkedCurrency, notes = notes,
                    strongBuyPrice = strongBuyStr.toDoubleOrNull() ?: 0.0,
                    buyPrice = buyStr.toDoubleOrNull() ?: 0.0,
                    accumulatePrice = accumulateStr.toDoubleOrNull() ?: 0.0,
                    holdPrice = holdV, avoidPrice = avoidStr.toDoubleOrNull() ?: holdV
                )
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// MARK: - Notes & Reminders Screens & Forms

@Composable
fun AllAssetNotesScreen(state: PortfolioState, portfolioService: PortfolioService) {
    var searchText by remember { mutableStateOf("") }
    var selectedAssetPk by remember { mutableStateOf<Long?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var noteToEdit by remember { mutableStateOf<AssetNoteEntity?>(null) }

    val filtered = remember(state.notes, searchText, selectedAssetPk, state.assetsByPk) {
        state.notes.filter { n ->
            val assetName = n.assetPk?.let { state.assetsByPk[it]?.name } ?: ""
            val mAsset = selectedAssetPk == null || n.assetPk == selectedAssetPk
            val mSearch = searchText.trim().isEmpty() || n.title.contains(searchText, true) || n.noteDescription.contains(searchText, true) || assetName.contains(searchText, true)
            mAsset && mSearch
        }.sortedByDescending { it.dateMillis }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("INVESTMENT JOURNAL", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Asset Thought Process & Thesis Notes", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Button(onClick = { showAdd = true }, enabled = state.assets.isNotEmpty()) { Text("Add Note", fontSize = 12.sp) }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    placeholder = { Text("Search title, rationale, or asset...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp)) },
                    trailingIcon = {
                        if (searchText.isNotEmpty()) {
                            IconButton(onClick = { searchText = "" }) { Icon(Icons.Default.Clear, "Clear", modifier = Modifier.size(16.dp)) }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1.3f)
                )
                val filterLabel = selectedAssetPk?.let { state.assetsByPk[it]?.name } ?: "All Assets (${state.assets.size})"
                DropdownSelector("Filter", filterLabel, listOf("All Assets (${state.assets.size})" to null) + state.assets.map { it.name to it.pk }, { selectedAssetPk = it }, modifier = Modifier.weight(1f))
            }
        }
        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(if (state.notes.isEmpty()) "No Investment Notes Yet" else "No Matching Notes Found", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(filtered, key = { it.pk }) { note ->
                    val assetName = note.assetPk?.let { state.assetsByPk[it]?.name } ?: "Asset"
                    var menuOpen by remember { mutableStateOf(false) }
                    AppCard(modifier = Modifier.clickable { noteToEdit = note }) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            PillBadge(assetName, AppTheme.Accent)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(Formatters.formatDateAbbreviated(note.dateMillis), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Box {
                                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(26.dp)) {
                                        Icon(Icons.Default.MoreHoriz, null, modifier = Modifier.size(16.dp))
                                    }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        DropdownMenuItem(text = { Text("Edit") }, onClick = { menuOpen = false; noteToEdit = note })
                                        DropdownMenuItem(text = { Text("Delete", color = AppTheme.Loss) }, onClick = { menuOpen = false; portfolioService.deleteAssetNote(note.pk) })
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(note.title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(note.noteDescription, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    if (showAdd) AssetNoteFormDialog(selectedAssetPk?.let { state.assetsByPk[it] }, state, portfolioService) { showAdd = false }
    noteToEdit?.let { EditAssetNoteDialog(it, portfolioService) { noteToEdit = null } }
}

@Composable
fun AssetNoteFormDialog(
    defaultAsset: AssetEntity?,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    var selectedAssetPk by remember { mutableStateOf(defaultAsset?.pk ?: state.assets.firstOrNull()?.pk) }
    var title by remember { mutableStateOf("") }
    var dateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var noteDescription by remember { mutableStateOf("") }
    val valid = selectedAssetPk != null && title.trim().isNotEmpty() && noteDescription.trim().isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Investment Note") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (defaultAsset != null) {
                    Text("Asset: ${defaultAsset.name}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                } else {
                    val lbl = selectedAssetPk?.let { state.assetsByPk[it]?.name } ?: "Select an asset..."
                    DropdownSelector("Select Asset", lbl, state.assets.map { it.name to it.pk }, { selectedAssetPk = it })
                }
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title (e.g. Q3 Earnings Review)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                DatePickerRow("Note Date", dateMillis, { dateMillis = it })
                OutlinedTextField(value = noteDescription, onValueChange = { noteDescription = it }, label = { Text("Note Details / Rationale...") }, minLines = 4, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                portfolioService.saveAssetNote(null, selectedAssetPk!!, title, noteDescription, dateMillis)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun EditAssetNoteDialog(note: AssetNoteEntity, portfolioService: PortfolioService, onDismiss: () -> Unit) {
    var title by remember(note.pk) { mutableStateOf(note.title) }
    var desc by remember(note.pk) { mutableStateOf(note.noteDescription) }
    var dateMillis by remember(note.pk) { mutableStateOf(note.dateMillis) }
    val valid = title.trim().isNotEmpty() && desc.trim().isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Description") }, minLines = 4, modifier = Modifier.fillMaxWidth())
                DatePickerRow("Note Date", dateMillis, { dateMillis = it })
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                portfolioService.saveAssetNote(note.pk, note.assetPk ?: return@TextButton, title, desc, dateMillis)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun RemindersListScreen(state: PortfolioState, portfolioService: PortfolioService) {
    var filterSegment by remember { mutableStateOf(0) } // 0 = Upcoming, 1 = Completed, 2 = All
    var searchText by remember { mutableStateOf("") }
    var showAdd by remember { mutableStateOf(false) }
    var reminderToEdit by remember { mutableStateOf<AssetReminderEntity?>(null) }

    val now = System.currentTimeMillis()
    val filtered = remember(state.reminders, filterSegment, searchText, state.assetsByPk) {
        state.reminders.filter { r ->
            val assetName = r.assetPk?.let { state.assetsByPk[it]?.name } ?: ""
            val segMatch = when (filterSegment) {
                0 -> !r.isCompleted
                1 -> r.isCompleted
                else -> true
            }
            val searchMatch = searchText.trim().isEmpty() || r.title.contains(searchText, true) || r.notes.contains(searchText, true) || assetName.contains(searchText, true)
            segMatch && searchMatch
        }.sortedBy { it.eventDateMillis }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            SegmentedControl(listOf("Upcoming", "Completed", "All"), filterSegment, Modifier.weight(1f)) { filterSegment = it }
            IconButton(onClick = { showAdd = true }, enabled = state.assets.isNotEmpty()) {
                Icon(Icons.Default.AddAlert, contentDescription = "Add Reminder", tint = AppTheme.Accent)
            }
        }
        OutlinedTextField(value = searchText, onValueChange = { searchText = it }, placeholder = { Text("Search events, notes, or assets", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(18.dp)) }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (searchText.isEmpty()) "No reminders found" else "No matching reminders", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (filterSegment == 0 && searchText.isEmpty() && state.assets.isNotEmpty()) {
                        Button(onClick = { showAdd = true }) { Text("Add First Reminder") }
                    }
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filtered, key = { it.pk }) { rem ->
                    val assetName = rem.assetPk?.let { state.assetsByPk[it]?.name } ?: "Asset"
                    val overdue = !rem.isCompleted && rem.eventDateMillis < now
                    var menuOpen by remember { mutableStateOf(false) }
                    AppCard(modifier = Modifier.clickable { reminderToEdit = rem }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IconButton(onClick = { portfolioService.toggleReminderCompleted(rem.pk, !rem.isCompleted) }) {
                                Icon(if (rem.isCompleted) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, tint = if (rem.isCompleted) AppTheme.Profit else AppTheme.Accent)
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(rem.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, textDecoration = if (rem.isCompleted) TextDecoration.LineThrough else TextDecoration.None)
                                    if (overdue) PillBadge("OVERDUE", AppTheme.Loss)
                                }
                                PillBadge(assetName, AppTheme.Accent)
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (overdue) Icon(Icons.Default.Warning, contentDescription = null, tint = AppTheme.Loss, modifier = Modifier.size(12.dp))
                                    Text(
                                        Formatters.formatDateTimeAbbreviated(rem.eventDateMillis),
                                        fontSize = 11.sp,
                                        color = if (overdue) AppTheme.Loss else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = if (overdue) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                                if (rem.notes.isNotEmpty()) Text(rem.notes, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(Icons.Default.MoreHoriz, null, modifier = Modifier.size(18.dp))
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(text = { Text("Edit") }, onClick = { menuOpen = false; reminderToEdit = rem })
                                    DropdownMenuItem(text = { Text(if (rem.isCompleted) "Mark Upcoming" else "Mark Completed") }, onClick = { menuOpen = false; portfolioService.toggleReminderCompleted(rem.pk, !rem.isCompleted) })
                                    DropdownMenuItem(text = { Text("Delete", color = AppTheme.Loss) }, onClick = { menuOpen = false; portfolioService.deleteAssetReminder(rem.pk) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) AssetReminderFormDialog(null, null, state, portfolioService) { showAdd = false }
    reminderToEdit?.let { AssetReminderFormDialog(it, null, state, portfolioService) { reminderToEdit = null } }
}

@Composable
fun AssetReminderFormDialog(
    reminderToEdit: AssetReminderEntity?,
    defaultAsset: AssetEntity?,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    var title by remember(reminderToEdit?.pk) { mutableStateOf(reminderToEdit?.title ?: "") }
    var eventDateMillis by remember(reminderToEdit?.pk) { mutableStateOf(reminderToEdit?.eventDateMillis ?: System.currentTimeMillis()) }
    var notes by remember(reminderToEdit?.pk) { mutableStateOf(reminderToEdit?.notes ?: "") }
    var selectedAssetPk by remember(reminderToEdit?.pk) { mutableStateOf(reminderToEdit?.assetPk ?: defaultAsset?.pk ?: state.assets.firstOrNull()?.pk) }
    var isCompleted by remember(reminderToEdit?.pk) { mutableStateOf(reminderToEdit?.isCompleted ?: false) }

    val valid = title.trim().isNotEmpty() && (defaultAsset != null || selectedAssetPk != null)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (reminderToEdit == null) "Schedule Reminder" else "Edit Reminder") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Event Title (e.g. Earnings Report)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                DateTimePickerRow("Event Date & Time", eventDateMillis, { eventDateMillis = it })
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes (Optional)") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                if (defaultAsset != null) {
                    Text("Asset: ${defaultAsset.name}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                } else {
                    val lbl = selectedAssetPk?.let { state.assetsByPk[it]?.name } ?: "Choose an Asset"
                    DropdownSelector("Select Asset", lbl, state.assets.map { it.name to it.pk }, { selectedAssetPk = it })
                }
                if (reminderToEdit != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Mark as Completed", fontSize = 13.sp)
                        Switch(checked = isCompleted, onCheckedChange = { isCompleted = it })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                portfolioService.saveAssetReminder(
                    reminderToEdit?.pk, (defaultAsset?.pk ?: selectedAssetPk)!!, title, eventDateMillis, notes, isCompleted
                )
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
