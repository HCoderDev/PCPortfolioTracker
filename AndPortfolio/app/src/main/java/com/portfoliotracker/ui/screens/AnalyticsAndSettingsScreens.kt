package com.portfoliotracker.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
import com.portfoliotracker.domain.Formatters.formattedINR
import com.portfoliotracker.domain.Formatters.formattedPlain
import com.portfoliotracker.ui.components.*
import com.portfoliotracker.ui.theme.*
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private enum class FlowPeriodType(val label: String) {
    MONTHLY("Monthly"), YEARLY("Yearly"), LIFETIME("Lifetime"), CUSTOM("Custom")
}

// MARK: - Portfolio Flows Screen

@Composable
fun PortfolioFlowsScreen(state: PortfolioState, portfolioService: PortfolioService) {
    var useInr by remember { mutableStateOf(true) }
    var periodType by remember { mutableStateOf(FlowPeriodType.MONTHLY) }
    val calNow = Calendar.getInstance()
    var selectedYear by remember { mutableStateOf(calNow.get(Calendar.YEAR)) }
    var selectedMonth by remember { mutableStateOf(calNow.get(Calendar.MONTH) + 1) }
    var customStartMillis by remember { mutableStateOf(Calendar.getInstance().apply { add(Calendar.MONTH, -1) }.timeInMillis) }
    var customEndMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    val expandedCatPks = remember { mutableStateMapOf<Long, Boolean>() }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current

    val unitizedTxs = remember(state.transactions, state.assets, state.categories) {
        state.transactions.filter { tx ->
            val asset = tx.assetPk?.let { state.assetsByPk[it] } ?: return@filter false
            val cat = state.categoryFor(asset)
            !asset.holdingType(cat).isNonUnitized
        }
    }

    val availableYears = remember(unitizedTxs) {
        val curYr = Calendar.getInstance().get(Calendar.YEAR)
        val c = Calendar.getInstance()
        val minYr = unitizedTxs.minOfOrNull { c.apply { timeInMillis = it.dateMillis }.get(Calendar.YEAR) } ?: curYr
        (min(minYr, curYr)..curYr).reversed().toList()
    }

    val periodTxs = remember(unitizedTxs, periodType, selectedYear, selectedMonth, customStartMillis, customEndMillis) {
        val c = Calendar.getInstance()
        val start = Formatters.startOfDayMillis(customStartMillis)
        val end = Formatters.endOfDayMillis(customEndMillis)
        unitizedTxs.filter { tx ->
            c.timeInMillis = tx.dateMillis
            when (periodType) {
                FlowPeriodType.MONTHLY -> c.get(Calendar.YEAR) == selectedYear && (c.get(Calendar.MONTH) + 1) == selectedMonth
                FlowPeriodType.YEARLY -> c.get(Calendar.YEAR) == selectedYear
                FlowPeriodType.LIFETIME -> true
                FlowPeriodType.CUSTOM -> tx.dateMillis in start..end
            }
        }
    }

    fun rateForTx(tx: AssetTransactionEntity): Double {
        if (!useInr) return 1.0
        val asset = tx.assetPk?.let { state.assetsByPk[it] } ?: return 1.0
        val cat = state.categoryFor(asset) ?: return 1.0
        if (cat.currencyCode == "INR") return 1.0
        return tx.inrExchangeRate ?: PortfolioMetrics.currentInrExchangeRate(cat, state.currencies)
    }

    val flowSummary = remember(periodTxs, useInr, state) {
        PortfolioMetrics.calculateFlowSummary(periodTxs, state, ::rateForTx)
    }
    val allUnclassifiedSells = remember(periodTxs, state) {
        periodTxs.filter { tx ->
            val asset = tx.assetPk?.let { state.assetsByPk[it] }
            val hType = asset?.let { state.holdingTypeFor(it) } ?: HoldingType.INVESTMENT
            tx.type != TransactionType.DIVIDEND && (tx.type == TransactionType.SELL || tx.isSellOrWithdrawal(hType)) && tx.isReinvested == null
        }.sortedByDescending { it.dateMillis }
    }
    val unclassifiedSells = remember(allUnclassifiedSells) { allUnclassifiedSells.take(4) }
    val monthNames = DateFormatSymbols(Locale.US).months
    val shortMonths = DateFormatSymbols(Locale.US).shortMonths
    val sym = if (useInr) "₹" else ""
    val fmtCode = if (useInr) "INR" else "USD"

    val totalTradeDecisions = flowSummary.buyCount + flowSummary.sellCount
    val buyPercentage = if (totalTradeDecisions > 0) (flowSummary.buyCount.toDouble() / totalTradeDecisions) * 100.0 else 0.0
    val disciplineRatioText = if (flowSummary.sellCount == 0 && flowSummary.buyCount > 0) {
        "Pure Accumulator (No Sells)"
    } else "${flowSummary.buyCount} Buys / ${flowSummary.sellCount} Sells"

    fun buildFlowsLlmPrompt(): String = buildString {
        appendLine("# Portfolio Cash Flows Analysis (${periodType.label})")
        appendLine("**Display Mode**: ${if (useInr) "INR (₹)" else "Native Currency"}")
        appendLine("- **New Investment Inflows**: $sym${flowSummary.newInvestmentInflow.formattedComma()}")
        appendLine("- **Rebalanced Capital**: $sym${flowSummary.rebalancedVolume.formattedComma()}")
        appendLine("- **Total Withdrawn (Cashed Out)**: $sym${flowSummary.cashedOutSellVolume.formattedComma()}")
        appendLine("- **Net Cash Inflow**: $sym${flowSummary.netCashFlow.formattedComma()}")
        appendLine("- **Trade Discipline**: $disciplineRatioText (${flowSummary.buyCount} Buys / ${flowSummary.sellCount} Sells / ${flowSummary.dividendCount} Divs)")
        appendLine()
        appendLine("## Category Breakdown")
        for (cat in state.categories) {
            val catTxs = periodTxs.filter { tx -> tx.assetPk?.let { state.assetsByPk[it]?.categoryPk } == cat.pk }
            if (catTxs.isEmpty()) continue
            val cSum = PortfolioMetrics.calculateFlowSummary(catTxs, state, ::rateForTx)
            val cSym = if (useInr) "₹" else Formatters.currencySymbol(cat.currencyCode)
            appendLine("- **${cat.name}**: Inflow $cSym${cSum.newInvestmentInflow.formattedComma()}, Rebal $cSym${cSum.rebalancedVolume.formattedComma()}, Withdrawn $cSym${cSum.cashedOutSellVolume.formattedComma()}, Net $cSym${cSum.netCashFlow.formattedComma()}")
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (toastMsg != null) {
            item {
                Surface(color = AppTheme.Profit.copy(alpha = 0.16f), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(toastMsg!!, color = AppTheme.Profit, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(10.dp))
                }
            }
        }

        // Controls Card
        item {
            AppCard {
                Text("CURRENCY DISPLAY", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                SegmentedControl(listOf("INR (₹) Default", "Native Currency"), if (useInr) 0 else 1) { useInr = it == 0 }
                Spacer(Modifier.height(10.dp))
                SegmentedControl(FlowPeriodType.values().map { it.label }, periodType.ordinal) { periodType = FlowPeriodType.values()[it] }
                Spacer(Modifier.height(10.dp))
                when (periodType) {
                    FlowPeriodType.MONTHLY -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DropdownSelector("Month", monthNames[selectedMonth - 1], (1..12).map { monthNames[it - 1] to it }, { selectedMonth = it }, Modifier.weight(1f))
                        DropdownSelector("Year", selectedYear.toString(), availableYears.map { it.toString() to it }, { selectedYear = it }, Modifier.weight(1f))
                    }
                    FlowPeriodType.YEARLY -> DropdownSelector("Year", selectedYear.toString(), availableYears.map { it.toString() to it }, { selectedYear = it })
                    FlowPeriodType.CUSTOM -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DatePickerRow("From", customStartMillis, { customStartMillis = it })
                        DatePickerRow("To", customEndMillis, { customEndMillis = it })
                    }
                    FlowPeriodType.LIFETIME -> Unit
                }
            }
        }

        // Summary Card
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Summary & Activity (${periodType.label})", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = {
                        clipboard.setText(AnnotatedString(buildFlowsLlmPrompt()))
                        toastMsg = "Copied LLM Prompt to Clipboard!"
                    }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) {
                        Text("Copy LLM Prompt", fontSize = 10.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text("New Inflows", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${flowSummary.newInvestmentInflow.formattedCompact(fmtCode)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent) }
                    if (flowSummary.rebalancedVolume > 0) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("Rebalanced", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${flowSummary.rebalancedVolume.formattedCompact(fmtCode)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.AccentSecondary) }
                    }
                    Column(horizontalAlignment = Alignment.End) { Text("Total Withdrawn", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${flowSummary.cashedOutSellVolume.formattedCompact(fmtCode)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.Loss) }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Net Cash Inflow", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    GainLossBadge(flowSummary.netCashFlow, currencyCode = fmtCode)
                }
                Spacer(Modifier.height(6.dp))
                Text("Trades: ${flowSummary.buyCount}B / ${flowSummary.sellCount}S (${flowSummary.rebalancedSellCount} Rebalanced) / ${flowSummary.dividendCount} DIV", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Hold Discipline: $disciplineRatioText", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Text("${buyPercentage.formatted1()}% Buy", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                }
            }
        }

        // Unclassified Sell Interactive Card
        if (allUnclassifiedSells.isNotEmpty()) {
            item {
                AppCard {
                    Text("${allUnclassifiedSells.size} Sell Transaction(s) Need Reinvestment Status", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Warning)
                    Spacer(Modifier.height(8.dp))
                    unclassifiedSells.forEach { tx ->
                        val asset = tx.assetPk?.let { state.assetsByPk[it] }
                        val aName = asset?.name ?: "Asset"
                        val cCode = if (useInr) "INR" else (asset?.let { state.categoryFor(it)?.currencyCode } ?: "INR")
                        val cSym = Formatters.currencySymbol(cCode)
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(aName, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text("${Formatters.formatDateAbbreviated(tx.dateMillis)} · $cSym${(tx.amount(HoldingType.INVESTMENT) * rateForTx(tx)).formattedCompact(cCode)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { portfolioService.setTransactionReinvested(tx.pk, true) }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(28.dp)) { Text("Reinvest", fontSize = 10.sp) }
                                OutlinedButton(onClick = { portfolioService.setTransactionReinvested(tx.pk, false) }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(28.dp)) { Text("Cash Out", fontSize = 10.sp) }
                            }
                        }
                    }
                }
            }
        }

        if (periodTxs.isEmpty()) {
            item {
                AppCard {
                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.SwapVert, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(32.dp))
                        Text("No Cash Flows for This Period", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Try selecting a different time range or adding transactions.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else when (periodType) {
            FlowPeriodType.YEARLY -> {
                item {
                    val hScroll = rememberScrollState()
                    val c = Calendar.getInstance()
                    AppCard {
                        Text("Breakdown by Category ($selectedYear)", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            state.categories.forEach { cat ->
                                val catTxs = periodTxs.filter { tx -> tx.assetPk?.let { state.assetsByPk[it]?.categoryPk } == cat.pk }
                                if (catTxs.isNotEmpty()) {
                                    val cCode = if (useInr) "INR" else cat.currencyCode
                                    val cSym = Formatters.currencySymbol(cCode)
                                    val isExp = expandedCatPks[cat.pk] == true
                                    val catTot = PortfolioMetrics.calculateFlowSummary(catTxs, state, ::rateForTx)
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable { expandedCatPks[cat.pk] = !isExp }.padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(modifier = Modifier.width(115.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(if (isExp) Icons.Default.ExpandMore else Icons.Default.ChevronRight, null, modifier = Modifier.size(14.dp), tint = AppTheme.Accent)
                                            Text(cat.name, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Row(modifier = Modifier.weight(1f).horizontalScroll(hScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            (1..12).forEach { m ->
                                                val mTxs = catTxs.filter { tx -> c.timeInMillis = tx.dateMillis; (c.get(Calendar.MONTH) + 1) == m }
                                                val ms = PortfolioMetrics.calculateFlowSummary(mTxs, state, ::rateForTx)
                                                Column(modifier = Modifier.width(74.dp)) {
                                                    Text(shortMonths[m - 1], fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    if (mTxs.isEmpty()) {
                                                        Text("—", fontSize = 10.sp)
                                                    } else {
                                                        Text("$cSym${ms.netCashFlow.formattedCompact(cCode)}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (ms.netCashFlow >= 0) AppTheme.Profit else AppTheme.Loss)
                                                        if (ms.rebalancedVolume > 0) Text("R:${ms.rebalancedVolume.formattedCompact(cCode)}", fontSize = 8.sp, color = AppTheme.AccentSecondary)
                                                        Text("${ms.buyCount}B/${ms.sellCount}S", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    }
                                                }
                                            }
                                            Column(modifier = Modifier.width(78.dp)) {
                                                Text("Total", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                                                Text("$cSym${catTot.netCashFlow.formattedCompact(cCode)}", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                Text("${catTot.buyCount}B/${catTot.sellCount}S", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                    if (isExp) {
                                        catTxs.groupBy { it.assetPk }.forEach { (aPk, aTxs) ->
                                            val aName = aPk?.let { state.assetsByPk[it]?.name } ?: "Asset"
                                            val aSum = PortfolioMetrics.calculateFlowSummary(aTxs, state, ::rateForTx)
                                            Row(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 2.dp, bottom = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(aName, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                                Text("$cSym${aSum.netCashFlow.formattedCompact(cCode)} (${aSum.buyCount}B/${aSum.sellCount}S)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
            FlowPeriodType.LIFETIME -> {
                item {
                    val hScroll = rememberScrollState()
                    val yrs = availableYears.reversed()
                    val c = Calendar.getInstance()
                    AppCard {
                        Text("Lifetime Net Flows (Decade View)", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            state.categories.forEach { cat ->
                                val catTxs = periodTxs.filter { tx -> tx.assetPk?.let { state.assetsByPk[it]?.categoryPk } == cat.pk }
                                if (catTxs.isNotEmpty()) {
                                    val cCode = if (useInr) "INR" else cat.currencyCode
                                    val cSym = Formatters.currencySymbol(cCode)
                                    val isExp = expandedCatPks[cat.pk] == true
                                    val catTot = PortfolioMetrics.calculateFlowSummary(catTxs, state, ::rateForTx)
                                    Row(
                                        modifier = Modifier.fillMaxWidth().clickable { expandedCatPks[cat.pk] = !isExp }.padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(modifier = Modifier.width(115.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(if (isExp) Icons.Default.ExpandMore else Icons.Default.ChevronRight, null, modifier = Modifier.size(14.dp), tint = AppTheme.Accent)
                                            Text(cat.name, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Row(modifier = Modifier.weight(1f).horizontalScroll(hScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            yrs.forEach { yr ->
                                                val yTxs = catTxs.filter { tx -> c.timeInMillis = tx.dateMillis; c.get(Calendar.YEAR) == yr }
                                                val ys = PortfolioMetrics.calculateFlowSummary(yTxs, state, ::rateForTx)
                                                Column(modifier = Modifier.width(74.dp)) {
                                                    Text(yr.toString(), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    if (yTxs.isEmpty()) {
                                                        Text("—", fontSize = 10.sp)
                                                    } else {
                                                        Text("$cSym${ys.netCashFlow.formattedCompact(cCode)}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (ys.netCashFlow >= 0) AppTheme.Profit else AppTheme.Loss)
                                                        if (ys.rebalancedVolume > 0) Text("R:${ys.rebalancedVolume.formattedCompact(cCode)}", fontSize = 8.sp, color = AppTheme.AccentSecondary)
                                                        Text("${ys.buyCount}B/${ys.sellCount}S", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    }
                                                }
                                            }
                                            Column(modifier = Modifier.width(78.dp)) {
                                                Text("Total", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                                                Text("$cSym${catTot.netCashFlow.formattedCompact(cCode)}", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                                Text("${catTot.buyCount}B/${catTot.sellCount}S", fontSize = 8.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                    if (isExp) {
                                        catTxs.groupBy { it.assetPk }.forEach { (aPk, aTxs) ->
                                            val aName = aPk?.let { state.assetsByPk[it]?.name } ?: "Asset"
                                            val aSum = PortfolioMetrics.calculateFlowSummary(aTxs, state, ::rateForTx)
                                            Row(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 2.dp, bottom = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(aName, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                                Text("$cSym${aSum.netCashFlow.formattedCompact(cCode)} (${aSum.buyCount}B/${aSum.sellCount}S)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                    HorizontalDivider()
                                }
                            }
                        }
                    }
                }
            }
            FlowPeriodType.MONTHLY, FlowPeriodType.CUSTOM -> {
                items(state.categories, key = { it.pk }) { cat ->
                    val catTxs = periodTxs.filter { tx ->
                        tx.assetPk?.let { state.assetsByPk[it]?.categoryPk } == cat.pk
                    }
                    if (catTxs.isNotEmpty()) {
                        val cCode = if (useInr) "INR" else cat.currencyCode
                        val cSym = Formatters.currencySymbol(cCode)
                        val cSum = PortfolioMetrics.calculateFlowSummary(catTxs, state, ::rateForTx)
                        val expanded = expandedCatPks[cat.pk] == true
                        AppCard(modifier = Modifier.clickable { expandedCatPks[cat.pk] = !expanded }) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(cat.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                GainLossBadge(cSum.netCashFlow, currencyCode = cCode)
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Inflow: $cSym${cSum.newInvestmentInflow.formattedCompact(cCode)}", fontSize = 11.sp, color = AppTheme.Accent)
                                Text("Rebal: $cSym${cSum.rebalancedVolume.formattedCompact(cCode)}", fontSize = 11.sp, color = AppTheme.AccentSecondary)
                                Text("Out: $cSym${cSum.cashedOutSellVolume.formattedCompact(cCode)}", fontSize = 11.sp, color = AppTheme.Loss)
                            }
                            if (expanded) {
                                Spacer(Modifier.height(8.dp))
                                HorizontalDivider()
                                Spacer(Modifier.height(6.dp))
                                Row(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                                    Text("Asset", fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1.4f))
                                    Text("B/S", fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.6f))
                                    Text("In", fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.8f))
                                    Text("Out", fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.8f))
                                    Text("Net", fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.8f))
                                }
                                catTxs.groupBy { it.assetPk }.forEach { (aPk, txs) ->
                                    val aName = aPk?.let { state.assetsByPk[it]?.name } ?: "Asset"
                                    val aSum = PortfolioMetrics.calculateFlowSummary(txs, state, ::rateForTx)
                                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(aName, fontSize = 10.sp, modifier = Modifier.weight(1.4f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("${aSum.buyCount}/${aSum.sellCount}", fontSize = 10.sp, modifier = Modifier.weight(0.6f))
                                        Text(aSum.newInvestmentInflow.formattedCompact(cCode), fontSize = 10.sp, modifier = Modifier.weight(0.8f))
                                        Text(aSum.cashedOutSellVolume.formattedCompact(cCode), fontSize = 10.sp, modifier = Modifier.weight(0.8f))
                                        Text(aSum.netCashFlow.formattedCompact(cCode), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (aSum.netCashFlow >= 0) AppTheme.Profit else AppTheme.Loss, modifier = Modifier.weight(0.8f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// MARK: - Passive Income Screen

private enum class IncomeTypeFilter(val label: String) {
    ALL("All Types"), DIVIDENDS("Dividends"), INTEREST("Interest"), COUPONS("Coupons & Benefits")
}

@Composable
fun PassiveIncomeScreen(
    state: PortfolioState,
    prefs: AppPreferences,
    prefsStore: PrefsStore,
    portfolioService: PortfolioService
) {
    var periodType by remember { mutableStateOf(FlowPeriodType.MONTHLY) }
    val calNow = Calendar.getInstance()
    var selectedYear by remember { mutableStateOf(calNow.get(Calendar.YEAR)) }
    var selectedMonth by remember { mutableStateOf(calNow.get(Calendar.MONTH) + 1) }
    var customStartMillis by remember { mutableStateOf(Calendar.getInstance().apply { add(Calendar.MONTH, -1) }.timeInMillis) }
    var customEndMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var typeFilter by remember { mutableStateOf(IncomeTypeFilter.ALL) }
    var searchText by remember { mutableStateOf("") }
    var showLogIncome by remember { mutableStateOf(false) }
    var showIncomeRules by remember { mutableStateOf(false) }

    val ignoredRuleLabels = remember(state.categories, state.assets, prefs) {
        buildList {
            addAll(BankingPortfolioIntegration.ignoredGlobalTypeLabels(prefs))
            for (cat in state.categories) {
                val catAssets = state.assetsForCategory(cat.pk)
                if (cat.isBankCategory && catAssets.isEmpty()) continue
                val allowed = PortfolioMetrics.allowedPassiveTransactionTypes(
                    cat, catAssets, emptyList(), includeExistingTransactions = false
                )
                val active = PortfolioMetrics.passiveTransactionTypes(cat, catAssets, emptyList())
                if (active.isEmpty()) {
                    add(cat.name)
                } else if (active.size < allowed.size) {
                    add("${cat.name} (Partial)")
                }
            }
        }
    }

    val allRecords = remember(state, prefs) { BankingPortfolioIntegration.consolidatedIncomeRecords(state, prefs) }
    val availableYears = remember(allRecords) {
        val c = Calendar.getInstance()
        val yrs = allRecords.map { c.apply { timeInMillis = it.dateMillis }.get(Calendar.YEAR) }.toMutableSet()
        yrs.add(Calendar.getInstance().get(Calendar.YEAR))
        yrs.sortedDescending()
    }

    val filtered = remember(allRecords, periodType, selectedYear, selectedMonth, customStartMillis, customEndMillis, typeFilter, searchText) {
        val c = Calendar.getInstance()
        val q = searchText.trim()
        val start = Formatters.startOfDayMillis(customStartMillis)
        val end = Formatters.endOfDayMillis(customEndMillis)
        allRecords.filter { rec ->
            c.timeInMillis = rec.dateMillis
            val pOk = when (periodType) {
                FlowPeriodType.MONTHLY -> c.get(Calendar.YEAR) == selectedYear && (c.get(Calendar.MONTH) + 1) == selectedMonth
                FlowPeriodType.YEARLY -> c.get(Calendar.YEAR) == selectedYear
                FlowPeriodType.LIFETIME -> true
                FlowPeriodType.CUSTOM -> rec.dateMillis in start..end
            }
            val tOk = when (typeFilter) {
                IncomeTypeFilter.ALL -> true
                IncomeTypeFilter.DIVIDENDS -> rec.category == ConsolidatedPassiveIncomeCategory.DIVIDEND_INCOME
                IncomeTypeFilter.INTEREST -> rec.category == ConsolidatedPassiveIncomeCategory.BANK_SAVINGS_INTEREST ||
                    rec.category == ConsolidatedPassiveIncomeCategory.FD_INTEREST ||
                    rec.category == ConsolidatedPassiveIncomeCategory.BOND_INTEREST
                IncomeTypeFilter.COUPONS -> rec.category == ConsolidatedPassiveIncomeCategory.REIT_DISTRIBUTIONS ||
                    rec.category == ConsolidatedPassiveIncomeCategory.OTHER_INVESTMENT_INCOME
            }
            val sOk = q.isEmpty() || rec.sourceName.contains(q, true) || rec.subtitle.contains(q, true)
            pOk && tOk && sOk
        }
    }

    // Single-pass summary metrics for filtered period
    val summaryStats = remember(filtered) {
        var total = 0.0
        var divs = 0.0
        var ints = 0.0
        var other = 0.0
        val sourceTotals = HashMap<String, Double>()
        for (rec in filtered) {
            val amt = rec.grossAmountINR
            total += amt
            when (rec.category) {
                ConsolidatedPassiveIncomeCategory.DIVIDEND_INCOME -> divs += amt
                ConsolidatedPassiveIncomeCategory.BANK_SAVINGS_INTEREST,
                ConsolidatedPassiveIncomeCategory.FD_INTEREST,
                ConsolidatedPassiveIncomeCategory.BOND_INTEREST -> ints += amt
                else -> other += amt
            }
            sourceTotals[rec.sourceName] = (sourceTotals[rec.sourceName] ?: 0.0) + amt
        }
        val top = sourceTotals.maxByOrNull { it.value }
        listOf(total, divs, ints, other) to top
    }
    val totalGross = summaryStats.first[0]
    val divTotal = summaryStats.first[1]
    val intTotal = summaryStats.first[2]
    val otherTotal = summaryStats.first[3]
    val topSource = summaryStats.second
    val avgRatePerMonth = when (periodType) {
        FlowPeriodType.MONTHLY -> totalGross
        FlowPeriodType.YEARLY -> totalGross / 12.0
        FlowPeriodType.LIFETIME -> {
            val spanMonths = max(1, availableYears.size * 12)
            totalGross / spanMonths.toDouble()
        }
        FlowPeriodType.CUSTOM -> {
            val days = max(1, Formatters.calendarDaysBetween(Formatters.startOfDayMillis(customStartMillis), Formatters.endOfDayMillis(customEndMillis)) + 1)
            totalGross / max(1.0, days / 30.4375)
        }
    }
    val monthNames = DateFormatSymbols(Locale.US).months
    val shortMonths = DateFormatSymbols(Locale.US).shortMonths

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("PASSIVE INCOME DASHBOARD", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Dividend & Income Insights", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val ignoredCount = ignoredRuleLabels.size
                    val ruleTint = if (ignoredCount > 0) AppTheme.Warning else AppTheme.Accent
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(ruleTint.copy(alpha = 0.14f))
                            .clickable { showIncomeRules = true }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = null, tint = ruleTint, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (ignoredCount > 0) "Income Rules ($ignoredCount Ignored)" else "Income Rules",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = ruleTint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = { showLogIncome = true },
                        enabled = state.assets.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).height(34.dp)
                    ) {
                        Icon(Icons.Default.AddCircle, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Log Income", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(10.dp))
                SegmentedControl(FlowPeriodType.values().map { it.label }, periodType.ordinal) { periodType = FlowPeriodType.values()[it] }
                Spacer(Modifier.height(8.dp))
                when (periodType) {
                    FlowPeriodType.MONTHLY -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DropdownSelector("Month", monthNames[selectedMonth - 1], (1..12).map { monthNames[it - 1] to it }, { selectedMonth = it }, Modifier.weight(1f))
                        DropdownSelector("Year", selectedYear.toString(), availableYears.map { it.toString() to it }, { selectedYear = it }, Modifier.weight(1f))
                    }
                    FlowPeriodType.YEARLY -> DropdownSelector("Year", selectedYear.toString(), availableYears.map { it.toString() to it }, { selectedYear = it })
                    FlowPeriodType.CUSTOM -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        DatePickerRow("From", customStartMillis, { customStartMillis = it })
                        DatePickerRow("To", customEndMillis, { customEndMillis = it })
                    }
                    FlowPeriodType.LIFETIME -> Unit
                }
                Spacer(Modifier.height(8.dp))
                DropdownSelector("Filter Type", typeFilter.label, IncomeTypeFilter.values().map { it.label to it }, { typeFilter = it })
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = searchText, onValueChange = { searchText = it }, placeholder = { Text("Search asset, category, or note...", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.fillMaxWidth())

                if (ignoredRuleLabels.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(AppTheme.Warning.copy(alpha = 0.12f))
                            .clickable { showIncomeRules = true }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.FilterList, contentDescription = null, tint = AppTheme.Warning, modifier = Modifier.size(14.dp))
                        Text(
                            "Ignoring: ${ignoredRuleLabels.joinToString(", ")}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text("Edit", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                    }
                }
            }
        }

        // 4 Insight KPI Cards
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppCard(modifier = Modifier.weight(1f)) {
                    Text("TOTAL PASSIVE INCOME", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("₹${totalGross.formattedComma()}", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                    Text("Avg/mo: ₹${avgRatePerMonth.formattedCompact("INR")}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AppCard(modifier = Modifier.weight(1f)) {
                    Text("TOP PRODUCING SOURCE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(topSource?.key ?: "N/A", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(topSource?.let { "₹${it.value.formattedComma()}" } ?: "—", fontSize = 11.sp, color = AppTheme.Accent)
                }
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppCard(modifier = Modifier.weight(1f)) {
                    Text("PAYOUTS & RATE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${filtered.size} Payouts", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("₹${avgRatePerMonth.formattedComma()}/mo", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AppCard(modifier = Modifier.weight(1f)) {
                    Text("SOURCE MIX", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Div: ₹${divTotal.formattedCompact("INR")}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                    Text("Int: ₹${intTotal.formattedCompact("INR")} · Oth: ₹${otherTotal.formattedCompact("INR")}", fontSize = 10.sp, color = AppTheme.Profit)
                }
            }
        }

        // Consolidated Passive Income Section (All Sources)
        if (allRecords.isNotEmpty()) {
            item { ConsolidatedPassiveIncomeSection(allRecords) }
        }

        // Period Matrix / Bank Summary / Trend Chart
        if (periodType == FlowPeriodType.YEARLY) {
            item {
                val c = Calendar.getInstance()
                val bars = (1..12).map { m ->
                    val sum = filtered.filter { c.timeInMillis = it.dateMillis; (c.get(Calendar.MONTH) + 1) == m }.sumOf { it.grossAmountINR }
                    shortMonths[m - 1] to sum
                }
                AppCard {
                    Text("Monthly Passive Income Trend ($selectedYear)", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    SimpleBarChartView(bars, barColor = AppTheme.Profit)
                }
            }
            val yearlyBySource = filtered.groupBy { it.sourceName }.entries.sortedByDescending { e -> e.value.sumOf { it.grossAmountINR } }
            if (yearlyBySource.isNotEmpty()) {
                item {
                    val hScroll = rememberScrollState()
                    val c = Calendar.getInstance()
                    AppCard {
                        Text("Yearly Breakdown Matrix ($selectedYear)", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        yearlyBySource.take(25).forEach { (src, recs) ->
                            val rowTot = recs.sumOf { it.grossAmountINR }
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(src, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(110.dp))
                                Row(modifier = Modifier.weight(1f).horizontalScroll(hScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    (1..12).forEach { m ->
                                        val mSum = recs.filter { c.timeInMillis = it.dateMillis; (c.get(Calendar.MONTH) + 1) == m }.sumOf { it.grossAmountINR }
                                        Column(modifier = Modifier.width(62.dp)) {
                                            Text(shortMonths[m - 1], fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(if (mSum > 0) "₹${mSum.formattedCompact("INR")}" else "—", fontSize = 10.sp)
                                        }
                                    }
                                    Column(modifier = Modifier.width(70.dp)) {
                                        Text("Total", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                                        Text("₹${rowTot.formattedCompact("INR")}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        } else if (periodType == FlowPeriodType.LIFETIME) {
            item {
                val c = Calendar.getInstance()
                val bars = availableYears.reversed().map { yr ->
                    val sum = filtered.filter { c.timeInMillis = it.dateMillis; c.get(Calendar.YEAR) == yr }.sumOf { it.grossAmountINR }
                    yr.toString() to sum
                }
                AppCard {
                    Text("Lifetime Income Growth Trend", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    SimpleBarChartView(bars, barColor = AppTheme.Profit)
                }
            }
            val lifeBySource = filtered.groupBy { it.sourceName }.entries.sortedByDescending { e -> e.value.sumOf { it.grossAmountINR } }
            if (lifeBySource.isNotEmpty()) {
                item {
                    val hScroll = rememberScrollState()
                    val c = Calendar.getInstance()
                    val yrs = availableYears.reversed()
                    AppCard {
                        Text("Lifetime Income Matrix", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        lifeBySource.take(25).forEach { (src, recs) ->
                            val rowTot = recs.sumOf { it.grossAmountINR }
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(src, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(110.dp))
                                Row(modifier = Modifier.weight(1f).horizontalScroll(hScroll), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    yrs.forEach { yr ->
                                        val ySum = recs.filter { c.timeInMillis = it.dateMillis; c.get(Calendar.YEAR) == yr }.sumOf { it.grossAmountINR }
                                        Column(modifier = Modifier.width(66.dp)) {
                                            Text(yr.toString(), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(if (ySum > 0) "₹${ySum.formattedCompact("INR")}" else "—", fontSize = 10.sp)
                                        }
                                    }
                                    Column(modifier = Modifier.width(70.dp)) {
                                        Text("Total", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                                        Text("₹${rowTot.formattedCompact("INR")}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        } else {
            val bankRecs = filtered.filter { it.isBankingModuleEntry }
            if (bankRecs.isNotEmpty()) {
                item {
                    val bankGross = bankRecs.sumOf { it.grossAmountINR }
                    val bankTds = bankRecs.sumOf { it.tdsAmountINR }
                    AppCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Bank Interest Summary", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            PillBadge("₹${bankGross.formattedComma()}", AppTheme.Profit)
                        }
                        if (bankTds > 0) Text("Total TDS Deducted: ₹${bankTds.formattedComma()}", fontSize = 11.sp, color = AppTheme.Warning)
                        Spacer(Modifier.height(6.dp))
                        bankRecs.take(10).forEach { bRec ->
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(bRec.sourceName, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text("₹${bRec.grossAmountINR.formattedComma()}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Profit)
                            }
                        }
                    }
                }
            }
            val catBreak = filtered.groupBy { it.category }.entries.sortedByDescending { e -> e.value.sumOf { it.grossAmountINR } }
            if (catBreak.isNotEmpty()) {
                item {
                    AppCard {
                        Text("Period Category & Source Breakdown", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        catBreak.forEach { (catEnum, recs) ->
                            val sum = recs.sumOf { it.grossAmountINR }
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("${catEnum.rawValue} (${recs.size})", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text("₹${sum.formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                            }
                        }
                    }
                }
            }
        }

        // Receipts List
        item { Text("Income Receipts (${filtered.size})", fontSize = 15.sp, fontWeight = FontWeight.Bold) }
        if (filtered.isEmpty()) {
            item { AppCard { Text("No passive income receipts for this filter.", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        } else {
            items(filtered.take(100), key = { it.id }) { rec ->
                AppCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(rec.sourceName, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                PillBadge(rec.category.rawValue, if (rec.isBankingModuleEntry) AppTheme.Accent else AppTheme.AccentSecondary)
                            }
                            Text("${Formatters.formatDateAbbreviated(rec.dateMillis)} · ${rec.subtitle}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("₹${rec.grossAmountINR.formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit, fontFamily = FontFamily.Monospace)
                            if (rec.tdsAmountINR > 0) Text("TDS: ₹${rec.tdsAmountINR.formatted2()}", fontSize = 10.sp, color = AppTheme.Warning)
                        }
                    }
                }
            }
        }
    }

    if (showLogIncome) {
        LogIncomeFormDialog(state, portfolioService) { showLogIncome = false }
    }
    if (showIncomeRules) {
        CategoryPassiveIncomeRulesDialog(state, prefs, prefsStore, portfolioService) { showIncomeRules = false }
    }
}

@Composable
fun ConsolidatedPassiveIncomeSection(records: List<ConsolidatedIncomeRecord>) {
    var expanded by remember { mutableStateOf(true) }
    val curFY = remember { BankingCalculator.indianFinancialYear(System.currentTimeMillis()) }

    val analytics = remember(records, curFY) {
        val nowCal = Calendar.getInstance()
        val curYear = nowCal.get(Calendar.YEAR)
        val curMonth = nowCal.get(Calendar.MONTH) + 1
        val curQuarter = (curMonth - 1) / 3
        val cal = Calendar.getInstance()

        var thisMonth = 0.0
        var thisQuarter = 0.0
        var thisFY = 0.0
        var prevFY = 0.0
        var lifetime = 0.0
        val fyStartYear = curFY.removePrefix("FY ").substringBefore("-").toIntOrNull()
        val prevFYStr = fyStartYear?.let { yPrev ->
            val pStart = yPrev - 1
            "FY $pStart-${(yPrev % 100).toString().padStart(2, '0')}"
        } ?: ""
        val monthsSet = mutableSetOf<Int>()
        val catTotals = HashMap<ConsolidatedPassiveIncomeCategory, Double>()
        val fyBankTotals = HashMap<String, Double>()
        val fyInvTotals = HashMap<String, Double>()

        for (rec in records) {
            val amt = rec.grossAmountINR
            lifetime += amt
            cal.timeInMillis = rec.dateMillis
            val y = cal.get(Calendar.YEAR)
            val m = cal.get(Calendar.MONTH) + 1
            monthsSet.add(y * 12 + m)
            if (y == curYear && m == curMonth) thisMonth += amt
            if (y == curYear && (m - 1) / 3 == curQuarter) thisQuarter += amt
            if (rec.financialYear == curFY) thisFY += amt
            if (rec.financialYear == prevFYStr) prevFY += amt
            catTotals[rec.category] = (catTotals[rec.category] ?: 0.0) + amt
            if (rec.isBankingModuleEntry) {
                fyBankTotals[rec.financialYear] = (fyBankTotals[rec.financialYear] ?: 0.0) + amt
            } else {
                fyInvTotals[rec.financialYear] = (fyInvTotals[rec.financialYear] ?: 0.0) + amt
            }
        }
        val avgMonthly = if (monthsSet.isNotEmpty()) lifetime / monthsSet.size else 0.0
        val fyGrowth = if (prevFY > 0) ((thisFY - prevFY) / prevFY) * 100.0 else null
        val allFYs = (fyBankTotals.keys + fyInvTotals.keys).toSet().sorted().takeLast(6)
        object {
            val tm = thisMonth; val tq = thisQuarter; val tfy = thisFY
            val avg = avgMonthly; val growth = fyGrowth; val life = lifetime
            val cats = catTotals; val fys = allFYs
            val bankFy = fyBankTotals; val invFy = fyInvTotals
        }
    }

    AppCard {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("CONSOLIDATED PASSIVE INCOME", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("All Sources (Banking + Investments)", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PillBadge("₹${analytics.life.formattedCompact("INR")} Life", AppTheme.Profit)
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) { Text("This Month", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${analytics.tm.formattedCompact("INR")}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                Column(modifier = Modifier.weight(1f)) { Text("This Quarter", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${analytics.tq.formattedCompact("INR")}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                Column(modifier = Modifier.weight(1f)) { Text(curFY, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${analytics.tfy.formattedCompact("INR")}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent) }
            }
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f)) { Text("Avg Monthly", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${analytics.avg.formattedCompact("INR")}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                Column(modifier = Modifier.weight(1f)) {
                    Text("FY Growth %", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val g = analytics.growth
                    Text(g?.let { "${if (it >= 0) "+" else ""}${it.formatted1()}%" } ?: "N/A", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if ((g ?: 0.0) >= 0) AppTheme.Profit else AppTheme.Loss)
                }
                Column(modifier = Modifier.weight(1f)) { Text("Lifetime", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${analytics.life.formattedCompact("INR")}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit) }
            }
            Spacer(Modifier.height(10.dp))
            Text("Income by Category (Lifetime)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            ConsolidatedPassiveIncomeCategory.values().forEach { cat ->
                val sum = analytics.cats[cat] ?: 0.0
                if (sum > 0) {
                    val pct = if (analytics.life > 0) (sum / analytics.life) * 100.0 else 0.0
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${cat.rawValue} (${pct.formatted1()}%)", fontSize = 11.sp)
                        Text("₹${sum.formattedComma()}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Profit, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            if (analytics.fys.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Text("FY Comparison (Bank Interest vs Investments)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                val maxFy = analytics.fys.maxOf { (analytics.bankFy[it] ?: 0.0) + (analytics.invFy[it] ?: 0.0) }.coerceAtLeast(1.0)
                analytics.fys.forEach { fy ->
                    val b = analytics.bankFy[fy] ?: 0.0
                    val inv = analytics.invFy[fy] ?: 0.0
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(fy, fontSize = 10.sp, modifier = Modifier.width(68.dp))
                        Row(modifier = Modifier.weight(1f).height(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
                            val bF = (b / maxFy).toFloat()
                            val iF = (inv / maxFy).toFloat()
                            if (bF > 0f) Box(Modifier.fillMaxWidth(bF).fillMaxHeight().background(AppTheme.Accent))
                            if (iF > 0f) Box(Modifier.fillMaxWidth(min(1f - bF, iF)).fillMaxHeight().background(AppTheme.Profit))
                        }
                        Text("₹${(b + inv).formattedCompact("INR")}", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(58.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun LogIncomeFormDialog(state: PortfolioState, portfolioService: PortfolioService, onDismiss: () -> Unit) {
    var selectedAssetPk by remember { mutableStateOf(state.assets.firstOrNull()?.pk) }
    var incomeType by remember { mutableStateOf("DIVIDEND") }
    var amountStr by remember { mutableStateOf("") }
    var dateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var brokerPk by remember { mutableStateOf<Long?>(null) }
    var notes by remember { mutableStateOf("") }

    val types = listOf(
        "DIVIDEND" to "Dividend",
        "INTEREST" to "Interest Payout",
        "COUPON" to "Bond Coupon",
        "BONUS" to "Bonus Payout",
        "SURVIVAL_BENEFIT" to "Survival Benefit"
    )
    val amt = amountStr.toDoubleOrNull() ?: 0.0
    val selectedAsset = selectedAssetPk?.let { state.assetsByPk[it] }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Passive Income") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector(
                    label = "Select Asset",
                    selectedLabel = selectedAsset?.let { "${it.name} (${state.categoryFor(it)?.name ?: ""})" } ?: "Choose Asset",
                    options = state.assets.map { "${it.name} (${state.categoryFor(it)?.name ?: ""})" to it.pk },
                    onSelect = { selectedAssetPk = it }
                )
                DropdownSelector(
                    label = "Income Type",
                    selectedLabel = types.firstOrNull { it.first == incomeType }?.second ?: incomeType,
                    options = types.map { it.second to it.first },
                    onSelect = { incomeType = it }
                )
                OutlinedTextField(value = amountStr, onValueChange = { amountStr = it }, label = { Text("Payout Amount") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                DatePickerRow("Date Received", dateMillis, { dateMillis = it })
                if (state.brokers.isNotEmpty()) {
                    val bLbl = brokerPk?.let { state.brokersByPk[it]?.name } ?: "None"
                    DropdownSelector("Broker / Account", bLbl, listOf("None" to null) + state.brokers.map { it.name to it.pk }, { brokerPk = it })
                }
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes (e.g. Q3 Dividend)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = selectedAsset != null && amt > 0, onClick = {
                val cat = state.categoryFor(selectedAsset!!)
                portfolioService.addAssetTransactions(
                    asset = selectedAsset,
                    category = cat,
                    entries = listOf(
                        PortfolioService.AssetTransactionInput(
                            rawType = incomeType, units = 0.0, pricePerUnit = amt,
                            dateMillis = dateMillis, brokerPk = brokerPk,
                            inrExchangeRate = null, notes = notes.trim().takeIf { it.isNotEmpty() }
                        )
                    )
                )
                onDismiss()
            }) { Text("Save Income") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun CategoryPassiveIncomeRulesDialog(
    state: PortfolioState,
    prefs: AppPreferences,
    prefsStore: PrefsStore,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    val configurableCategories = remember(state.categories, state.assets) {
        state.categories.filter { !it.isBankCategory || state.assetsForCategory(it.pk).isNotEmpty() }
    }
    val typesByCategory = remember(configurableCategories, state.assets, state.transactions) {
        configurableCategories.associate { cat ->
            val assetsInCat = state.assetsForCategory(cat.pk)
            val txsInCat = assetsInCat.flatMap { state.transactionsForAsset(it.pk) }
            cat.pk to PortfolioMetrics.allowedPassiveTransactionTypes(cat, assetsInCat, txsInCat, includeExistingTransactions = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Passive Income Settings") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("INCOME TYPES (ALL PERIODS)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PassiveToggleRow("Dividends (Stocks & Mutual Funds)", prefs.passiveIncludeDividends) {
                    prefsStore.setPassiveIncomePreferences(includeDividends = it)
                }
                PassiveToggleRow("Investment Interest (Bonds, FDs, Post Office)", prefs.passiveIncludeInterest) {
                    prefsStore.setPassiveIncomePreferences(includeInterest = it)
                }
                PassiveToggleRow("EPF Interest & Payouts", prefs.passiveIncludeEpfIncome) {
                    prefsStore.setPassiveIncomePreferences(includeEpfIncome = it)
                }
                PassiveToggleRow("Coupons, Policy Bonuses & Benefits", prefs.passiveIncludeBenefitsAndOther) {
                    prefsStore.setPassiveIncomePreferences(includeBenefitsAndOther = it)
                }

                HorizontalDivider()
                Text("BANKING MODULE INTEREST", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PassiveToggleRow("Bank Savings Interest", prefs.passiveIncludeBankSavingsInterest) {
                    prefsStore.setPassiveIncomePreferences(includeBankSavingsInterest = it)
                }
                PassiveToggleRow("Periodic FD Interest (Monthly / Quarterly)", prefs.passiveIncludeBankPeriodicFdInterest) {
                    prefsStore.setPassiveIncomePreferences(includeBankPeriodicFdInterest = it)
                }
                PassiveToggleRow("Maturity / Cumulative FD Interest", prefs.passiveIncludeBankMaturityFdInterest) {
                    prefsStore.setPassiveIncomePreferences(includeBankMaturityFdInterest = it)
                }

                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("CATEGORY-WISE RULES", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(
                        onClick = {
                            prefsStore.resetPassiveIncomePreferences()
                            configurableCategories.forEach { cat ->
                                val allIds = typesByCategory[cat.pk]?.map { it.first }?.toSet() ?: emptySet()
                                portfolioService.updateCategoryPassiveTypes(cat.pk, allIds)
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("Include All", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                configurableCategories.forEach { cat ->
                    val availableTypes = typesByCategory[cat.pk].orEmpty()
                    val activeTypes = PortfolioMetrics.passiveTransactionTypes(
                        cat, state.assetsForCategory(cat.pk), emptyList()
                    )
                    val allSelected = activeTypes.size >= availableTypes.size && availableTypes.isNotEmpty()
                    val noneSelected = activeTypes.isEmpty()
                    val badgeColor = when {
                        noneSelected -> AppTheme.Loss
                        allSelected -> AppTheme.Profit
                        else -> AppTheme.Warning
                    }
                    val badgeLabel = when {
                        noneSelected -> "IGNORED"
                        allSelected -> "INCLUDED"
                        else -> "PARTIAL"
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    "${cat.name} (${cat.currencyCode})",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                PillBadge(badgeLabel, badgeColor)
                            }
                            TextButton(
                                onClick = {
                                    val next = if (noneSelected) availableTypes.map { it.first }.toSet() else emptySet()
                                    portfolioService.updateCategoryPassiveTypes(cat.pk, next)
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                modifier = Modifier.height(26.dp)
                            ) {
                                Text(
                                    if (noneSelected) "Include" else "Ignore",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (noneSelected) AppTheme.Accent else AppTheme.Loss
                                )
                            }
                        }
                        availableTypes.forEach { (id, title, _) ->
                            val isChecked = activeTypes.contains(id)
                            PassiveToggleRow(title, isChecked) { checked ->
                                val next = if (checked) activeTypes + id else activeTypes - id
                                portfolioService.updateCategoryPassiveTypes(cat.pk, next)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
private fun PassiveToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// MARK: - Tax Liability Screen

@Composable
fun TaxLiabilityScreen(state: PortfolioState, portfolioService: PortfolioService) {
    var selectedTab by remember { mutableStateOf(0) } // 0 = Unrealized, 1 = Realized Current FY
    val slabRate = state.users.firstOrNull()?.taxSlabRate ?: 0.30
    val expandedAssets = remember { mutableStateMapOf<Long, Boolean>() }
    var assetToOverride by remember { mutableStateOf<AssetEntity?>(null) }

    val taxResults = remember(state.assets, state.transactions, state.currencies, slabRate) {
        state.assets.map { asset ->
            val cat = state.categoryFor(asset)
            val res = FifoCalculator.calculateTax(asset, cat, state.transactionsForAsset(asset.pk), state.currencies, slabRate)
            asset to res
        }
    }

    val totalTax = if (selectedTab == 0) taxResults.sumOf { it.second.totalUnrealizedTax } else taxResults.sumOf { it.second.totalRealizedTax }
    val ltcgTax = if (selectedTab == 0) taxResults.sumOf { it.second.totalUnrealizedTaxLTCG } else taxResults.sumOf { it.second.totalRealizedTaxLTCG }
    val stcgTax = if (selectedTab == 0) taxResults.sumOf { it.second.totalUnrealizedTaxSTCG } else taxResults.sumOf { it.second.totalRealizedTaxSTCG }
    val slabTax = if (selectedTab == 0) taxResults.sumOf { it.second.totalUnrealizedTaxSlab } else taxResults.sumOf { it.second.totalRealizedTaxSlab }

    val ltcgGains = if (selectedTab == 0) taxResults.sumOf { it.second.totalUnrealizedLTCGGains } else taxResults.sumOf { it.second.totalRealizedLTCGGains }
    val stcgGains = if (selectedTab == 0) taxResults.sumOf { it.second.totalUnrealizedSTCGGains } else taxResults.sumOf { it.second.totalRealizedSTCGGains }
    val slabGains = if (selectedTab == 0) taxResults.sumOf { it.second.totalUnrealizedSlabGains } else taxResults.sumOf { it.second.totalRealizedSlabGains }

    val brackets = listOf(0.05, 0.10, 0.15, 0.20, 0.30, 0.39)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SegmentedControl(listOf("Unrealized Gains", "Realized (Current FY)"), selectedTab) { selectedTab = it } }

        item {
            AppCard {
                Text("Income Tax Profile (Slab Rate: ${(slabRate * 100).formatted0()}%)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(brackets) { rate ->
                        FilterChip(
                            selected = abs(slabRate - rate) < 0.001,
                            onClick = { portfolioService.updateUserTaxSlab(rate) },
                            label = { Text("${(rate * 100).formatted0()}%", fontSize = 11.sp) }
                        )
                    }
                }
            }
        }

        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppTheme.HeroGradient)
                    .padding(18.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(if (selectedTab == 0) "Estimated Unrealized Tax" else "Realized Tax Liability (FY)", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
                    Text("₹${totalTax.formattedComma()}", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = FontFamily.Monospace)
                    HorizontalDivider(color = Color.White.copy(alpha = 0.25f))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column { Text("LTCG (12.5%)", fontSize = 10.sp, color = Color.White.copy(alpha = 0.72f)); Text("₹${ltcgTax.formattedCompact("INR")}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("STCG (20%)", fontSize = 10.sp, color = Color.White.copy(alpha = 0.72f)); Text("₹${stcgTax.formattedCompact("INR")}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                        Column(horizontalAlignment = Alignment.End) { Text("Slab (${(slabRate * 100).formatted0()}%)", fontSize = 10.sp, color = Color.White.copy(alpha = 0.72f)); Text("₹${slabTax.formattedCompact("INR")}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White) }
                    }
                }
            }
        }

        item {
            AppCard {
                Text(if (selectedTab == 0) "Consolidated Capital Gains (INR)" else "Consolidated Realized Gains (FY)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Total LTCG Gains", fontSize = 12.sp); Text("₹${ltcgGains.formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Total STCG Gains (Equity)", fontSize = 12.sp); Text("₹${stcgGains.formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Total Slab-taxed Gains", fontSize = 12.sp); Text("₹${slabGains.formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Net Taxable Profit", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("₹${(ltcgGains + stcgGains + slabGains).formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                }
            }
        }

        item {
            AppCard(containerColor = AppTheme.Accent.copy(alpha = 0.08f)) {
                Text("Did you know?", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                Text("Indian Equity LTCG (>12m, or custom category threshold) is modeled at 12.5% and STCG at 20%. US/Foreign equity defaults to 24m LTCG; Debt instruments are taxed at your income slab rate.", fontSize = 11.sp)
            }
        }

        item { Text("Asset FIFO Breakdown (Tap row to view purchase lots)", fontSize = 14.sp, fontWeight = FontWeight.Bold) }

        items(taxResults, key = { it.first.pk }) { (asset, res) ->
            val cat = state.categoryFor(asset)
            val gain = if (selectedTab == 0) res.activeLots.sumOf { it.unrealizedGainINR } else res.realizedTradesCurrentFY.sumOf { it.realizedGainINR }
            val tax = if (selectedTab == 0) res.totalUnrealizedTax else res.totalRealizedTax
            val hasItems = if (selectedTab == 0) res.activeLots.isNotEmpty() else res.realizedTradesCurrentFY.isNotEmpty()
            val expanded = expandedAssets[asset.pk] == true
            AppCard(modifier = Modifier.clickable { expandedAssets[asset.pk] = !expanded }) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(asset.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            PillBadge(asset.taxCountry(cat).rawValue, AppTheme.Accent)
                            PillBadge(asset.taxAssetType.rawValue.uppercase(), AppTheme.AccentSecondary)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Gain: ₹${gain.formattedCompact("INR")}", fontSize = 11.sp, color = if (gain >= 0) AppTheme.Profit else AppTheme.Loss)
                            Text("Tax: ₹${tax.formattedCompact("INR")}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Loss)
                        }
                        IconButton(onClick = { assetToOverride = asset }) {
                            Icon(Icons.Default.Tune, contentDescription = "Override Tax", tint = AppTheme.Accent, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                if (expanded) {
                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(6.dp))
                    if (!hasItems) {
                        Text(
                            if (selectedTab == 0) "No active holdings for this asset." else "No realized trades in current financial year.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (selectedTab == 0) {
                        res.activeLots.forEach { lot ->
                            val lotTax = kotlin.math.max(0.0, lot.unrealizedGainINR * lot.taxRate)
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Bought: ${Formatters.formatDateAbbreviated(lot.purchaseDateMillis)} (${lot.holdingAgeDays}d)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${lot.remainingUnits.formatted2()}u @ ₹${lot.buyPriceINR.formatted2()} · ${lot.taxCategory.rawValue} (${(lot.taxRate * 100.0).formatted1()}%)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("G/L: ₹${lot.unrealizedGainINR.formattedComma()}", fontSize = 10.sp, color = if (lot.unrealizedGainINR >= 0) AppTheme.Profit else AppTheme.Loss)
                                    Text("Est. Tax: ₹${lotTax.formattedComma()}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AppTheme.Loss)
                                }
                            }
                        }
                    } else {
                        res.realizedTradesCurrentFY.forEach { tr ->
                            val trTax = kotlin.math.max(0.0, tr.realizedGainINR * tr.taxRate)
                            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Bought ${Formatters.formatDateAbbreviated(tr.buyDateMillis)} → Sold ${Formatters.formatDateAbbreviated(tr.sellDateMillis)}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${tr.units.formatted2()}u · ${tr.taxCategory.rawValue} (${(tr.taxRate * 100.0).formatted1()}%)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("G/L: ₹${tr.realizedGainINR.formattedComma()}", fontSize = 10.sp, color = if (tr.realizedGainINR >= 0) AppTheme.Profit else AppTheme.Loss)
                                    Text("Est. Tax: ₹${trTax.formattedComma()}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AppTheme.Loss)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    assetToOverride?.let { a ->
        val cat = state.categoryFor(a)
        var country by remember(a.pk) { mutableStateOf(a.taxCountry(cat)) }
        var tType by remember(a.pk) { mutableStateOf(a.taxAssetType) }
        AlertDialog(
            onDismissRequest = { assetToOverride = null },
            title = { Text("Configure ${a.name} Tax") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DropdownSelector("Country / Ruleset", country.rawValue, TaxCountry.values().map { it.rawValue to it }, { country = it })
                    DropdownSelector("Asset Instrument Type", tType.displayName, TaxAssetType.values().map { it.displayName to it }, { tType = it })
                    val ruleSummary = when {
                        tType == TaxAssetType.DEBT -> "Debt / Fixed-income gains are taxed at your Income Tax Slab Rate (${(slabRate * 100).formatted0()}%)."
                        country == TaxCountry.US -> "Foreign / US Equity qualifies for 12.5% LTCG after 24 months (STCG at slab/20%)."
                        else -> "Indian Equity qualifies for 12.5% LTCG after ${cat?.ltcgMonths ?: 12} months and 20% STCG."
                    }
                    Surface(shape = RoundedCornerShape(8.dp), color = AppTheme.Accent.copy(alpha = 0.1f)) {
                        Text(ruleSummary, fontSize = 11.sp, modifier = Modifier.padding(8.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    portfolioService.updateAssetTaxOverride(a.pk, country, tType)
                    assetToOverride = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { assetToOverride = null }) { Text("Cancel") } }
        )
    }
}

// MARK: - Portfolio Rebalancer Screen

@Composable
fun PortfolioRebalancerScreen(state: PortfolioState, portfolioService: PortfolioService) {
    var showTargetConfig by remember { mutableStateOf(false) }
    var showSubCatAlloc by remember { mutableStateOf(false) }

    val totalTargetsSum = state.categories.sumOf { it.targetAllocationPercent }
    val isValid = abs(totalTargetsSum - 100.0) < 0.01

    val catRows = remember(state) {
        val list = state.categories.map { cat ->
            val rate = PortfolioMetrics.currentInrExchangeRate(cat, state.currencies)
            var v = state.assetsForCategory(cat.pk).sumOf { a ->
                val txs = state.transactionsForAsset(a.pk)
                if (PortfolioMetrics.isSoldOff(a, cat, txs)) 0.0 else PortfolioMetrics.currentValueInINR(a, cat, txs, rate)
            }
            if (cat.isBankCategory) {
                v += state.bankAccountsForCategory(cat.pk).filter { it.status != BankAccountStatus.ARCHIVED }.sumOf { bank ->
                    val bal = BankingCalculator.accountBalance(bank, state.transactionsForBankAccount(bank.pk)).toDouble()
                    val fds = state.fixedDepositsForAccount(bank.pk).filter { it.status.isOpen }.sumOf { BankingCalculator.currentFDValue(it, state.interestTransactionsForFD(it.pk)).toDouble() }
                    bal + fds
                }
            }
            cat to v
        }
        val total = list.sumOf { it.second }
        list to total
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { showSubCatAlloc = true }) { Text("Subcategory Drift", fontSize = 12.sp) }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { showTargetConfig = true }) { Text("Edit Targets", fontSize = 12.sp) }
            }
        }
        if (!isValid) {
            item {
                AppCard {
                    Text("Set Allocation Goals", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("Target allocations currently sum to ${totalTargetsSum.formatted1()}%. Configure targets to total 100%.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { showTargetConfig = true }) { Text("Configure Target Allocations") }
                }
            }
        } else {
            val (pairs, totalVal) = catRows
            fun rebalDriftColor(drift: Double): Color = when {
                abs(drift) <= 1.5 -> AppTheme.Profit
                abs(drift) <= 5.0 -> AppTheme.Warning
                else -> AppTheme.Loss
            }
            val trades = pairs.mapNotNull { (cat, valAmt) ->
                val diffAmt = (cat.targetAllocationPercent / 100.0 * totalVal) - valAmt
                if (diffAmt > 1.0) Triple(cat, "BUY", diffAmt)
                else if (diffAmt < -1.0) Triple(cat, "SELL", abs(diffAmt))
                else null
            }
            item { Text("PORTFOLIO DRIFT ANALYSIS", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(pairs, key = { it.first.pk }) { (cat, valAmt) ->
                val actualPct = if (totalVal > 0) (valAmt / totalVal) * 100.0 else 0.0
                val targetPct = cat.targetAllocationPercent
                val drift = actualPct - targetPct
                val diffAmt = (targetPct / 100.0 * totalVal) - valAmt
                val dColor = rebalDriftColor(drift)
                val actionLabel = when {
                    diffAmt > 1.0 -> "BUY"
                    diffAmt < -1.0 -> "SELL"
                    else -> "HOLD"
                }
                val actionColor = when (actionLabel) {
                    "BUY" -> AppTheme.Profit
                    "SELL" -> AppTheme.Loss
                    else -> Color.Gray
                }
                AppCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(cat.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("₹${valAmt.formattedComma()} · ${actualPct.formatted1()}% Act vs ${targetPct.formatted1()}% Tgt", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        PillBadge("${if (drift >= 0) "+" else ""}${drift.formatted1()}% Drift", dColor)
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.Gray.copy(alpha = 0.16f))) {
                        Box(modifier = Modifier.fillMaxWidth((actualPct / 100.0).coerceIn(0.005, 1.0).toFloat()).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(dColor))
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        PillBadge(actionLabel, actionColor)
                        Text(if (actionLabel == "HOLD") "Balanced (±₹1)" else "₹${abs(diffAmt).formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            item { Text("RECOMMENDED REBALANCE TRADES", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (trades.isEmpty()) {
                item {
                    AppCard {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.CheckCircle, null, tint = AppTheme.Profit)
                            Text("Portfolio is Balanced — no Buy/Sell adjustments exceeding ₹1.00 needed.", fontSize = 12.sp)
                        }
                    }
                }
            } else {
                items(trades, key = { "tr-${it.first.pk}" }) { (cat, action, amt) ->
                    val col = if (action == "BUY") AppTheme.Profit else AppTheme.Loss
                    AppCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillBadge(action, col)
                                Text(cat.name, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Text("₹${amt.formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = col)
                        }
                    }
                }
            }
        }
    }

    if (showTargetConfig) TargetAllocationConfigDialog(state, portfolioService) { showTargetConfig = false }
    if (showSubCatAlloc) SubCategoryAllocationDialog(null, state, portfolioService) { showSubCatAlloc = false }
}

// MARK: - Portfolio Snapshots & Snapshot Detail

@Composable
fun PortfolioSnapshotsScreen(
    state: PortfolioState,
    portfolioService: PortfolioService,
    onOpenSnapshot: (Long) -> Unit
) {
    var showTakeSnapshot by remember { mutableStateOf(false) }
    var snapshotToDelete by remember { mutableStateOf<PortfolioSnapshotEntity?>(null) }

    val sortedAsc = remember(state.portfolioSnapshots) { state.portfolioSnapshots.sortedBy { it.dateMillis } }
    val sortedDesc = remember(sortedAsc) { sortedAsc.reversed() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Portfolio Snapshots", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Button(onClick = { showTakeSnapshot = true }) { Text("+ Take Snapshot") }
            }
        }
        if (sortedAsc.size >= 2) {
            item {
                val last = sortedAsc.last()
                val nwColor = if (last.totalValueINR >= last.totalInvestedINR) AppTheme.Profit else AppTheme.Loss
                AppCard {
                    Text("Net Worth Growth", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    val pts = sortedAsc.map { Triple(Formatters.formatDateShort(it.dateMillis), it.totalInvestedINR, it.totalValueINR) }
                    DualLineChartCanvas(pts, "Invested", AppTheme.Accent, "Net Worth", nwColor, "INR")
                }
            }
        } else if (sortedAsc.size == 1) {
            item { AppCard { Text("Need at least 2 snapshots to plot growth chart.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        } else {
            item { AppCard { Text("No Snapshots yet. Tap '+ Take Snapshot' to capture today's net worth.", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        }

        if (sortedDesc.isNotEmpty()) {
            item { Text("Snapshot History", fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            items(sortedDesc, key = { it.pk }) { snap ->
                val gl = snap.totalValueINR - snap.totalInvestedINR
                AppCard(modifier = Modifier.clickable { onOpenSnapshot(snap.pk) }) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(Formatters.formatDateTimeAbbreviated(snap.dateMillis), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            if (!snap.note.isNullOrEmpty()) Text("\"${snap.note}\"", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("Invested: ₹${snap.totalInvestedINR.formattedCompact("INR")}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("₹${snap.totalValueINR.formattedCompact("INR")}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            GainLossBadge(gl, if (snap.totalInvestedINR > 0) (gl / snap.totalInvestedINR) * 100.0 else null, isCompact = true)
                        }
                        IconButton(onClick = { snapshotToDelete = snap }) {
                            Icon(Icons.Default.Delete, null, tint = AppTheme.Loss, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    if (showTakeSnapshot) {
        var dateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
        var note by remember { mutableStateOf("") }
        val previewTotal = remember(state, dateMillis) { portfolioService.previewSnapshotValueINR(dateMillis) }

        AlertDialog(
            onDismissRequest = { showTakeSnapshot = false },
            title = { Text("Take Snapshot") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DatePickerRow("Snapshot Date", dateMillis, { dateMillis = it })
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note / Description (Optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Estimated Portfolio Value (as of date): ₹${previewTotal.formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                }
            },
            confirmButton = {
                TextButton(enabled = previewTotal > 0, onClick = {
                    portfolioService.takePortfolioSnapshot(dateMillis, note)
                    showTakeSnapshot = false
                }) { Text("Save Snapshot") }
            },
            dismissButton = { TextButton(onClick = { showTakeSnapshot = false }) { Text("Cancel") } }
        )
    }

    snapshotToDelete?.let { snap ->
        AlertDialog(
            onDismissRequest = { snapshotToDelete = null },
            title = { Text("Delete Snapshot?") },
            confirmButton = {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss), onClick = {
                    portfolioService.deletePortfolioSnapshot(snap.pk)
                    snapshotToDelete = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { snapshotToDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
fun SnapshotDetailScreen(
    snapshotPk: Long,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDeleted: () -> Unit
) {
    val snap = state.portfolioSnapshots.firstOrNull { it.pk == snapshotPk } ?: return
    val catSnaps = state.categorySnapshotsFor(snap.pk).sortedByDescending { it.currentValueINR }
    val expandedPks = remember { mutableStateMapOf<Long, Boolean>() }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            val gl = snap.totalValueINR - snap.totalInvestedINR
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(AppTheme.HeroGradient)
                    .padding(18.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Consolidated Value at ${Formatters.formatDateAbbreviated(snap.dateMillis)}", fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
                    Text("₹ ${snap.totalValueINR.formattedComma()}", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Color.White, fontFamily = FontFamily.Monospace)
                    if (!snap.note.isNullOrEmpty()) Text("\"${snap.note}\"", fontSize = 12.sp, color = Color.White.copy(alpha = 0.85f))
                    HorizontalDivider(color = Color.White.copy(alpha = 0.25f))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Total Cost Basis", fontSize = 10.sp, color = Color.White.copy(alpha = 0.65f))
                            Text("₹ ${snap.totalInvestedINR.formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Absolute G/L", fontSize = 10.sp, color = Color.White.copy(alpha = 0.65f))
                            Text("${if (gl >= 0) "+" else ""}₹ ${gl.formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (gl >= 0) Color(0xFF8EF5A6) else Color(0xFFFF8F8A))
                        }
                    }
                }
            }
        }
        item { Text("Asset Breakdown (INR)", fontSize = 15.sp, fontWeight = FontWeight.Bold) }
        item {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                Text("Category / Asset", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1.5f))
                Text("Invested", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.9f))
                Text("Current", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.9f))
                Text("G/L", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.8f))
            }
        }
        items(catSnaps, key = { it.pk }) { cs ->
            val assetSnaps = state.assetSnapshotsFor(cs.pk).sortedByDescending { it.currentValueINR }
            val csGl = cs.currentValueINR - cs.investedValueINR
            val alloc = if (snap.totalValueINR > 0) (cs.currentValueINR / snap.totalValueINR) * 100.0 else 0.0
            val expanded = expandedPks[cs.pk] == true
            AppCard(modifier = Modifier.clickable { expandedPks[cs.pk] = !expanded }) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1.5f)) {
                        Icon(if (expanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight, null, modifier = Modifier.size(14.dp), tint = AppTheme.Accent)
                        Column {
                            Text(cs.categoryName, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${alloc.formatted1()}%", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("₹${cs.investedValueINR.formattedCompact("INR")}", fontSize = 11.sp, modifier = Modifier.weight(0.9f))
                    Text("₹${cs.currentValueINR.formattedCompact("INR")}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent, modifier = Modifier.weight(0.9f))
                    Text("${if (csGl >= 0) "+" else ""}₹${csGl.formattedCompact("INR")}", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (csGl >= 0) AppTheme.Profit else AppTheme.Loss, modifier = Modifier.weight(0.8f))
                }
                if (expanded && assetSnaps.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(6.dp))
                    assetSnaps.forEach { a ->
                        val aGl = a.currentValueINR - a.investedValueINR
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(a.assetName, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1.5f))
                            Text("₹${a.investedValueINR.formattedCompact("INR")}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.9f))
                            Text("₹${a.currentValueINR.formattedCompact("INR")}", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.9f))
                            Text("${if (aGl >= 0) "+" else ""}₹${aGl.formattedCompact("INR")}", fontSize = 10.sp, color = if (aGl >= 0) AppTheme.Profit else AppTheme.Loss, modifier = Modifier.weight(0.8f))
                        }
                    }
                }
            }
        }
        item {
            OutlinedButton(
                onClick = { showDeleteConfirm = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppTheme.Loss),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Delete Snapshot") }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Snapshot?") },
            confirmButton = {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss), onClick = {
                    portfolioService.deletePortfolioSnapshot(snap.pk)
                    showDeleteConfirm = false
                    onDeleted()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }
}

// MARK: - Stock Splits & Company Merger

@Composable
fun StockSplitMergeScreen(state: PortfolioState, portfolioService: PortfolioService) {
    var tab by remember { mutableStateOf(0) } // 0 = Stock Split, 1 = Company Merger
    val investmentAssets = remember(state.assets, state.categories) {
        state.assets.filter { state.holdingTypeFor(it) == HoldingType.INVESTMENT }
    }
    var splitAssetPk by remember { mutableStateOf<Long?>(null) }
    var splitDateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var oldSharesStr by remember { mutableStateOf("1") }
    var newSharesStr by remember { mutableStateOf("") }
    var adjustPrice by remember { mutableStateOf(true) }

    var showConfirm by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (toastMsg != null) {
            Surface(color = AppTheme.Profit.copy(alpha = 0.16f), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(toastMsg!!, color = AppTheme.Profit, fontWeight = FontWeight.Bold, modifier = Modifier.padding(10.dp))
            }
        }
        SegmentedControl(listOf("Stock Split", "Asset Merger"), tab) { tab = it }

        if (tab == 0) {
            val asset = splitAssetPk?.let { state.assetsByPk[it] }
            val oldS = oldSharesStr.toDoubleOrNull() ?: 0.0
            val newS = newSharesStr.toDoubleOrNull() ?: 0.0
            val ratio = if (oldS > 0 && newS > 0) newS / oldS else 0.0
            val valid = asset != null && ratio > 0

            AppCard {
                DropdownSelector("Stock", asset?.name ?: "Select Stock", investmentAssets.map { it.name to it.pk }, { splitAssetPk = it })
                Spacer(Modifier.height(8.dp))
                DatePickerRow("Split Date", splitDateMillis, { splitDateMillis = it })
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = oldSharesStr, onValueChange = { oldSharesStr = it }, label = { Text("Old Shares") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = newSharesStr, onValueChange = { newSharesStr = it }, label = { Text("New Shares") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Adjust Current Price", fontSize = 13.sp)
                    Switch(checked = adjustPrice, onCheckedChange = { adjustPrice = it })
                }
            }
            if (valid) {
                val catCode = state.categoryFor(asset!!)?.currencyCode ?: "INR"
                val cSym = Formatters.currencySymbol(catCode)
                val affected = state.transactionsForAsset(asset.pk).filter { it.dateMillis <= splitDateMillis && it.type != TransactionType.DIVIDEND }
                val oldUnits = PortfolioMetrics.totalUnits(affected)
                AppCard {
                    Text("Split Summary Preview", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("Affected Transactions: ${affected.size} · Split Factor: ${ratio.formatted2()}x", fontSize = 12.sp)
                    Text(
                        "Units: ${String.format(Locale.US, "%.4f", oldUnits)} → ${String.format(Locale.US, "%.4f", oldUnits * ratio)}",
                        fontSize = 12.sp,
                        color = AppTheme.Accent
                    )
                    Text(
                        if (adjustPrice) "Price: $cSym${asset.currentPrice.formatted2()} → $cSym${(asset.currentPrice / ratio).formatted2()}"
                        else "Current Price: No adjustment ($cSym${asset.currentPrice.formatted2()})",
                        fontSize = 12.sp
                    )
                }
            }
            Button(onClick = { showConfirm = true }, enabled = valid, modifier = Modifier.fillMaxWidth()) {
                Text("Execute Stock Split")
            }
        } else {
            CompanyMergerContent(state = state, portfolioService = portfolioService)
        }
    }

    if (showConfirm) {
        val aName = splitAssetPk?.let { state.assetsByPk[it]?.name } ?: "Stock"
        val msg = "This will scale all pre-split transactions for '$aName' by $newSharesStr-for-$oldSharesStr. This cannot be automatically undone."
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("Confirm Stock Split?") },
            text = { Text(msg) },
            confirmButton = {
                TextButton(onClick = {
                    val r = (newSharesStr.toDoubleOrNull() ?: 1.0) / (oldSharesStr.toDoubleOrNull() ?: 1.0)
                    portfolioService.executeStockSplit(splitAssetPk!!, splitDateMillis, r, adjustPrice)
                    toastMsg = "Stock Split completed cleanly!"
                    showConfirm = false
                }) { Text("Execute Split") }
            },
            dismissButton = { TextButton(onClick = { showConfirm = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun CompanyMergerScreen(state: PortfolioState, portfolioService: PortfolioService) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CompanyMergerContent(state = state, portfolioService = portfolioService)
    }
}

@Composable
fun CompanyMergerContent(state: PortfolioState, portfolioService: PortfolioService) {
    val investmentAssets = remember(state.assets, state.categories) {
        state.assets.filter { state.holdingTypeFor(it) == HoldingType.INVESTMENT }
    }
    val nonBankCategories = remember(state.categories) {
        state.categories.filter { !it.isBankCategory }
    }

    var sourceAssetPk by remember { mutableStateOf<Long?>(null) }
    var targetMode by remember { mutableStateOf(MergerTargetMode.EXISTING) }
    var targetAssetPk by remember { mutableStateOf<Long?>(null) }
    var newTargetName by remember { mutableStateOf("") }
    var newTargetTicker by remember { mutableStateOf("") }
    var newTargetPriceStr by remember { mutableStateOf("") }
    var newTargetCatPk by remember { mutableStateOf<Long?>(null) }

    var mergerDateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var srcSharesStr by remember { mutableStateOf("1") }
    var tgtSharesStr by remember { mutableStateOf("1") }
    var fractionalHandling by remember { mutableStateOf(FractionalShareHandling.KEEP_EXACT) }
    var cashInLieuStr by remember { mutableStateOf("") }

    var migrateNotesAndReminders by remember { mutableStateOf(true) }
    var addSourceAsAlias by remember { mutableStateOf(true) }
    var appendAuditNoteToTxs by remember { mutableStateOf(true) }
    var createSummaryNote by remember { mutableStateOf(true) }
    var deleteSourceIfEmpty by remember { mutableStateOf(true) }

    var showConfirm by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var successMsg by remember { mutableStateOf<String?>(null) }

    val sourceAsset = sourceAssetPk?.let { state.assetsByPk[it] }
    val targetAsset = targetAssetPk?.let { state.assetsByPk[it] }
    val availableTargets = remember(investmentAssets, sourceAssetPk) {
        investmentAssets.filter { it.pk != sourceAssetPk }
    }

    val request = remember(
        sourceAsset, targetMode, targetAsset, newTargetName, newTargetTicker,
        newTargetPriceStr, newTargetCatPk, mergerDateMillis, srcSharesStr, tgtSharesStr,
        fractionalHandling, cashInLieuStr, migrateNotesAndReminders, addSourceAsAlias,
        appendAuditNoteToTxs, createSummaryNote, deleteSourceIfEmpty, state
    ) {
        val src = sourceAsset ?: return@remember null
        CompanyMergerRequest(
            sourceAsset = src,
            targetMode = targetMode,
            existingTargetAsset = targetAsset,
            newTargetName = newTargetName,
            newTargetTicker = newTargetTicker,
            newTargetPrice = newTargetPriceStr.toDoubleOrNull() ?: 0.0,
            newTargetCategory = (newTargetCatPk ?: src.categoryPk)?.let { state.categoriesByPk[it] },
            mergerDateMillis = mergerDateMillis,
            sourceShares = srcSharesStr.toDoubleOrNull() ?: 0.0,
            targetShares = tgtSharesStr.toDoubleOrNull() ?: 0.0,
            fractionalHandling = fractionalHandling,
            cashInLieuAmount = cashInLieuStr.toDoubleOrNull() ?: 0.0,
            migrateNotesAndReminders = migrateNotesAndReminders,
            addSourceAsAlias = addSourceAsAlias,
            appendAuditNoteToTransactions = appendAuditNoteToTxs,
            createMergerSummaryNote = createSummaryNote,
            deleteSourceIfEmpty = deleteSourceIfEmpty
        )
    }

    val preview = remember(request, state) {
        request?.let { CompanyMergerEngine.buildPreview(it, state) }
    }
    val isFormValid = preview != null && preview.affectedTransactionsCount > 0 && preview.ratio > 0.0

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (successMsg != null) {
            Surface(color = AppTheme.Profit.copy(alpha = 0.16f), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(successMsg!!, color = AppTheme.Profit, fontWeight = FontWeight.Bold, modifier = Modifier.padding(10.dp))
            }
        }
        if (errorMsg != null) {
            Surface(color = AppTheme.Loss.copy(alpha = 0.16f), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(errorMsg!!, color = AppTheme.Loss, fontWeight = FontWeight.Bold, modifier = Modifier.padding(10.dp))
            }
        }

        // Visual flow banner
        AppCard {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(sourceAsset?.name ?: "Source (e.g. REC)", fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (sourceAsset != null) {
                        val u = PortfolioMetrics.totalUnits(state.transactionsForAsset(sourceAsset.pk))
                        Text("${u.formatted2()} units", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Icon(Icons.Default.ArrowForward, null, tint = AppTheme.Accent, modifier = Modifier.padding(horizontal = 8.dp))
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val targetTitle = if (targetMode == MergerTargetMode.EXISTING) {
                        targetAsset?.name ?: "Target (e.g. PFC)"
                    } else {
                        newTargetName.trim().ifEmpty { "New Company" }
                    }
                    Text(targetTitle, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = AppTheme.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (targetMode == MergerTargetMode.CREATE_NEW) "Will be created" else "Surviving company", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        // Companies Card
        AppCard {
            Text("COMPANIES", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            DropdownSelector(
                label = "Source Company (Merging Out)",
                selectedLabel = sourceAsset?.name ?: "Select Source",
                options = investmentAssets.map { it.name to it.pk },
                onSelect = { pk ->
                    sourceAssetPk = pk
                    if (targetAssetPk == pk) targetAssetPk = null
                    if (newTargetCatPk == null) newTargetCatPk = state.assetsByPk[pk]?.categoryPk
                    errorMsg = null; successMsg = null
                }
            )
            Spacer(Modifier.height(8.dp))
            SegmentedControl(
                options = MergerTargetMode.values().map { it.rawValue },
                selectedIndex = MergerTargetMode.values().indexOf(targetMode)
            ) { targetMode = MergerTargetMode.values()[it] }
            Spacer(Modifier.height(8.dp))

            if (targetMode == MergerTargetMode.EXISTING) {
                DropdownSelector(
                    label = "Target Company (Surviving)",
                    selectedLabel = targetAsset?.name ?: "Select Target",
                    options = availableTargets.map { it.name to it.pk },
                    onSelect = { targetAssetPk = it }
                )
            } else {
                OutlinedTextField(newTargetName, { newTargetName = it }, label = { Text("New Company Name (e.g. PFC)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(newTargetTicker, { newTargetTicker = it.uppercase() }, label = { Text("Ticker (Optional)") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(newTargetPriceStr, { newTargetPriceStr = it }, label = { Text("CMP (Optional)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
                DropdownSelector(
                    label = "Category",
                    selectedLabel = (newTargetCatPk?.let { state.categoriesByPk[it]?.let { c -> "${c.name} (${c.currencyCode})" } }) ?: "Same as Source",
                    options = nonBankCategories.map { "${it.name} (${it.currencyCode})" to it.pk },
                    onSelect = { newTargetCatPk = it }
                )
            }
        }

        // Swap Ratio & Date Card
        AppCard {
            Text("SWAP RATIO & DATE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            DatePickerRow("Effective Merger Date", mergerDateMillis, { mergerDateMillis = it })
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(srcSharesStr, { srcSharesStr = it }, label = { Text("Source Shares") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(tgtSharesStr, { tgtSharesStr = it }, label = { Text("Target Shares") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("1" to "1", "1" to "0.5", "10" to "6", "1" to "1.68").forEach { (s, t) ->
                    FilterChip(
                        selected = srcSharesStr == s && tgtSharesStr == t,
                        onClick = { srcSharesStr = s; tgtSharesStr = t },
                        label = { Text("$s : $t", fontSize = 11.sp) }
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text("Fractional Share Handling", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            SegmentedControl(
                options = FractionalShareHandling.values().map { it.rawValue },
                selectedIndex = FractionalShareHandling.values().indexOf(fractionalHandling)
            ) { fractionalHandling = FractionalShareHandling.values()[it] }
            if (fractionalHandling == FractionalShareHandling.ROUND_DOWN_CASH_IN_LIEU) {
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    cashInLieuStr,
                    { cashInLieuStr = it },
                    label = { Text("Cash-in-lieu received (optional, defaults to CMP)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // Migration & Cleanup Options Card
        AppCard {
            Text("MIGRATION & CLEANUP", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            MergerSwitchRow("Migrate Notes & Reminders", migrateNotesAndReminders) { migrateNotesAndReminders = it }
            MergerSwitchRow("Save Source Name as Import Alias", addSourceAsAlias) { addSourceAsAlias = it }
            MergerSwitchRow("Tag Transactions with Merger Audit Note", appendAuditNoteToTxs) { appendAuditNoteToTxs = it }
            MergerSwitchRow("Create Summary Note on Target", createSummaryNote) { createSummaryNote = it }
            MergerSwitchRow("Delete Source Asset if Empty", deleteSourceIfEmpty) { deleteSourceIfEmpty = it }
        }

        // Preview Card
        if (preview != null) {
            val srcSym = Formatters.currencySymbol(preview.sourceCurrencyCode)
            val tgtSym = Formatters.currencySymbol(preview.targetCurrencyCode)
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Merger Preview", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    PillBadge("${preview.ratio.formatted2()}x", AppTheme.Accent)
                }
                if (preview.hasCurrencyMismatch) {
                    Spacer(Modifier.height(6.dp))
                    Text("Warning: Currency mismatch (${preview.sourceCurrencyCode} → ${preview.targetCurrencyCode}). Verify swap ratio accounts for FX conversion.", fontSize = 11.sp, color = AppTheme.Warning, fontWeight = FontWeight.SemiBold)
                }
                if (preview.affectedTransactionsCount == 0) {
                    Spacer(Modifier.height(6.dp))
                    Text("No transactions found on or before ${Formatters.formatDateAbbreviated(mergerDateMillis)}.", fontSize = 11.sp, color = AppTheme.Warning)
                }
                Spacer(Modifier.height(8.dp))
                MergerMetricRow("Transactions to Move", "${preview.affectedTransactionsCount}", "Source Cost Basis", "$srcSym${preview.sourceCostBasisToMerge.formattedComma()}")
                Spacer(Modifier.height(6.dp))
                val gained = if (fractionalHandling == FractionalShareHandling.ROUND_DOWN_CASH_IN_LIEU) preview.wholeTargetUnitsReceived else preview.rawTargetUnitsReceived
                MergerMetricRow("Source Units", String.format(Locale.US, "%.4f", preview.sourceUnitsToMerge), "Target Units Gained", String.format(Locale.US, "%.4f", gained))
                if (fractionalHandling == FractionalShareHandling.ROUND_DOWN_CASH_IN_LIEU && preview.fractionalRemainderUnits > 0.000001) {
                    Spacer(Modifier.height(6.dp))
                    MergerMetricRow("Fractional Sold", String.format(Locale.US, "%.4f u", preview.fractionalRemainderUnits), "Cash-in-Lieu", "$tgtSym${preview.estimatedCashInLieu.formattedComma()}")
                }
                Spacer(Modifier.height(6.dp))
                MergerMetricRow("Combined Units", String.format(Locale.US, "%.4f", preview.combinedTargetUnits), "Combined Avg Price", "$tgtSym${preview.combinedAvgBuyPrice.formatted2()}")
                if (preview.notesToMigrateCount > 0 || preview.remindersToMigrateCount > 0) {
                    Spacer(Modifier.height(6.dp))
                    MergerMetricRow("Notes Migrated", "${preview.notesToMigrateCount}", "Reminders Migrated", "${preview.remindersToMigrateCount}")
                }
            }
        }

        Button(
            onClick = { showConfirm = true },
            enabled = isFormValid,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Execute Company Merger")
        }
    }

    if (showConfirm && preview != null && sourceAsset != null && request != null) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("Confirm Company Merger?") },
            text = {
                Text("Merge ${sourceAsset.name} into ${preview.targetDisplayName} at $srcSharesStr:$tgtSharesStr ratio (${preview.affectedTransactionsCount} transactions). Original purchase dates and cost basis are preserved.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        try {
                            val result = portfolioService.executeCompanyMerger(request)
                            successMsg = result.summaryMessage
                            errorMsg = null
                            sourceAssetPk = null
                            targetAssetPk = null
                        } catch (e: Exception) {
                            errorMsg = e.message ?: "Unable to complete merger."
                        }
                        showConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Loss)
                ) { Text("Execute Merger") }
            },
            dismissButton = { TextButton(onClick = { showConfirm = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun MergerSwitchRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onToggle)
    }
}

@Composable
private fun MergerMetricRow(lTitle: String, lVal: String, rTitle: String, rVal: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text(lTitle, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(lVal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(rTitle, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(rVal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// MARK: - Brokers, Currencies, FI Tracker, Export CSV

@Composable
fun BrokerListScreen(state: PortfolioState, portfolioService: PortfolioService) {
    var showAdd by remember { mutableStateOf(false) }
    var brokerToEdit by remember { mutableStateOf<BrokerEntity?>(null) }
    var nameInput by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Brokers (${state.brokers.size})", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Button(onClick = { nameInput = ""; showAdd = true }) { Text("+ Add Broker") }
        }
        if (state.brokers.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No Brokers configured.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.brokers, key = { it.pk }) { b ->
                    AppCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(b.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            IconButton(onClick = { nameInput = b.name; brokerToEdit = b }) { Icon(Icons.Default.Edit, null, tint = AppTheme.Accent) }
                            IconButton(onClick = { portfolioService.deleteBroker(b.pk) }) { Icon(Icons.Default.Delete, null, tint = AppTheme.Loss) }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add Broker") },
            text = { OutlinedTextField(value = nameInput, onValueChange = { nameInput = it }, label = { Text("Broker Name (e.g. Zerodha)") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { if (nameInput.trim().isNotEmpty()) portfolioService.saveBroker(null, nameInput); showAdd = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } }
        )
    }
    brokerToEdit?.let { b ->
        AlertDialog(
            onDismissRequest = { brokerToEdit = null },
            title = { Text("Edit Broker") },
            text = { OutlinedTextField(value = nameInput, onValueChange = { nameInput = it }, label = { Text("Broker Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { if (nameInput.trim().isNotEmpty()) portfolioService.saveBroker(b.pk, nameInput); brokerToEdit = null }) { Text("Save") } },
            dismissButton = {
                Row {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss), onClick = { portfolioService.deleteBroker(b.pk); brokerToEdit = null }) { Text("Delete") }
                    TextButton(onClick = { brokerToEdit = null }) { Text("Cancel") }
                }
            }
        )
    }
}

@Composable
fun CurrencyListScreen(state: PortfolioState, portfolioService: PortfolioService) {
    var showAdd by remember { mutableStateOf(false) }
    var currencyToEdit by remember { mutableStateOf<CurrencyEntity?>(null) }
    val defaultCode = remember(state.currencies) { PortfolioMetrics.defaultCurrency(state.currencies)?.code ?: "INR" }

    LaunchedEffect(state.currencies.size) {
        portfolioService.normalizeDefaultCurrencies()
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Currencies (${state.currencies.size})", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Button(onClick = { showAdd = true }) { Text("+ Add Currency") }
        }
        if (state.currencies.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.CurrencyExchange, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(44.dp))
                    Text("No Currencies Added", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Add INR or foreign currencies to enable valuation conversion.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = { showAdd = true }) { Text("Add First Currency") }
                }
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.currencies, key = { it.pk }) { c ->
                    AppCard {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(c.code, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    if (c.isDefault) PillBadge("DEFAULT", AppTheme.Profit)
                                }
                                Text(
                                    if (c.isDefault) "Base Currency (1.0)" else "1 ${c.code} = ${c.exchangeRate.formattedPlain()} $defaultCode",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (!c.isDefault) {
                                TextButton(onClick = { portfolioService.setDefaultCurrency(c.pk) }) { Text("Set Default", fontSize = 11.sp) }
                            }
                            IconButton(onClick = { currencyToEdit = c }) { Icon(Icons.Default.Edit, null, tint = AppTheme.Accent) }
                            IconButton(onClick = { portfolioService.deleteCurrency(c.pk) }) { Icon(Icons.Default.Delete, null, tint = AppTheme.Loss) }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) CurrencyFormDialog(null, defaultCode, portfolioService) { showAdd = false }
    currencyToEdit?.let { CurrencyFormDialog(it, defaultCode, portfolioService) { currencyToEdit = null } }
}

@Composable
private fun CurrencyFormDialog(
    currencyToEdit: CurrencyEntity?,
    defaultCode: String,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    var code by remember(currencyToEdit?.pk) { mutableStateOf(currencyToEdit?.code ?: "") }
    var rateStr by remember(currencyToEdit?.pk) { mutableStateOf(currencyToEdit?.exchangeRate?.formattedPlain() ?: "1.0") }
    var isDefault by remember(currencyToEdit?.pk) { mutableStateOf(currencyToEdit?.isDefault ?: false) }
    val valid = code.trim().isNotEmpty() && (rateStr.toDoubleOrNull() ?: 0.0) > 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (currencyToEdit == null) "Add Currency" else "Edit Currency") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = code, onValueChange = { code = it.uppercase() }, label = { Text("Currency Code (e.g. INR, USD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = rateStr,
                    onValueChange = { rateStr = it },
                    label = { Text("Exchange Rate (1 ${code.ifBlank { "CODE" }} = ? $defaultCode)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Set as Default", fontSize = 13.sp)
                    Switch(checked = isDefault, onCheckedChange = { isDefault = it })
                }
                if (currencyToEdit != null) {
                    TextButton(colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss), onClick = { portfolioService.deleteCurrency(currencyToEdit.pk); onDismiss() }) {
                        Text("Delete Currency")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                portfolioService.saveCurrency(currencyToEdit?.pk, code, rateStr.toDouble(), isDefault)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun FITrackerDetailScreen(
    state: PortfolioState,
    prefs: AppPreferences,
    onSaveFISettings: (Double, Long, Double, Double, Double) -> Unit
) {
    val totalNet = remember(state) { PortfolioMetrics.totalPortfolioNetworthINR(state) }
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        FICalculationCard(totalNet, prefs, onSaveFISettings)
    }
}

@Composable
fun ExportCSVScreen(state: PortfolioState) {
    val context = LocalContext.current
    var searchText by remember { mutableStateOf("") }
    val filteredAssets = remember(state.assets, state.categoriesByPk, searchText) {
        val q = searchText.trim()
        if (q.isEmpty()) state.assets
        else state.assets.filter { a ->
            a.name.contains(q, true) || (state.categoryFor(a)?.name?.contains(q, true) == true)
        }
    }
    val csvDateFmt = remember { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US) }

    fun buildTransactionsCsv(txs: List<AssetTransactionEntity>): String = buildString {
        appendLine("Asset Name,Ticker,Category,Currency,Transaction Type,Date,Units,Price Per Unit,Total Amount (Native),INR Exchange Rate,Total Amount (INR)")
        txs.sortedBy { it.dateMillis }.forEach { tx ->
            val asset = tx.assetPk?.let { state.assetsByPk[it] }
            val cat = asset?.let { state.categoryFor(it) }
            val hType = asset?.holdingType(cat) ?: HoldingType.INVESTMENT
            val cfg = tx.config(hType)
            val rate = tx.inrExchangeRate ?: cat?.lastInrExchangeRate ?: 1.0
            val nativeAmt = tx.amount(hType)
            val inrAmt = nativeAmt * rate
            val unitsStr = if (cfg.isUnitBased) tx.units.formatted2() else "0"
            val dStr = csvDateFmt.format(java.util.Date(tx.dateMillis))
            val aName = (asset?.name ?: "Unknown").replace("\"", "\"\"")
            val tkr = (asset?.ticker ?: "").replace("\"", "\"\"")
            val cName = (cat?.name ?: "").replace("\"", "\"\"")
            val cCode = cat?.currencyCode ?: "USD"
            appendLine("\"$aName\",\"$tkr\",\"$cName\",\"$cCode\",\"${tx.rawType}\",\"$dStr\",$unitsStr,${tx.pricePerUnit.formatted2()},${nativeAmt.formatted2()},${rate.formatted2()},${inrAmt.formatted2()}")
        }
    }

    fun exportMasterCsv() {
        val csv = buildTransactionsCsv(state.transactions)
        AndroidFileShare.shareTextFile(context, "All_Portfolio_Transactions.csv", csv)
    }

    fun exportAssetCsv(asset: AssetEntity) {
        val safeName = asset.name.replace(Regex("[^A-Za-z0-9]"), "_")
        val csv = buildTransactionsCsv(state.transactionsForAsset(asset.pk))
        AndroidFileShare.shareTextFile(context, "${safeName}_transactions.csv", csv)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            AppCard {
                Text("Export Portfolio Data", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Button(onClick = { exportMasterCsv() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Share All Assets Master CSV (${state.transactions.size} Txs)")
                }
            }
        }
        item {
            Text("Download Sample Import Templates", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(HoldingType.values()) { ht ->
                    OutlinedButton(onClick = {
                        val content = ImportTemplateGenerator.generateTemplateCSV(ht)
                        AndroidFileShare.shareTextFile(context, "Import_Template_${ht.rawValue.lowercase()}.csv", content)
                    }) { Text("${ht.displayName} Template", fontSize = 11.sp) }
                }
            }
        }
        item {
            OutlinedTextField(value = searchText, onValueChange = { searchText = it }, placeholder = { Text("Search asset to export...", fontSize = 13.sp) }, leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(18.dp)) }, singleLine = true, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth())
        }
        items(filteredAssets, key = { it.pk }) { asset ->
            val txs = state.transactionsForAsset(asset.pk)
            val cat = state.categoryFor(asset)
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(asset.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("${cat?.name ?: "Uncategorized"} · ${txs.size} transactions", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (txs.isEmpty()) Text("No Txs", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else OutlinedButton(onClick = { exportAssetCsv(asset) }) { Text("Share CSV", fontSize = 11.sp) }
                }
            }
        }
    }
}
