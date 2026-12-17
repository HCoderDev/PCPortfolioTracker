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
import com.portfoliotracker.ui.components.*
import com.portfoliotracker.ui.theme.*
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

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
        val yrs = unitizedTxs.map { Calendar.getInstance().apply { timeInMillis = it.dateMillis }.get(Calendar.YEAR) }.toMutableSet()
        yrs.add(Calendar.getInstance().get(Calendar.YEAR))
        yrs.sortedDescending()
    }

    val periodTxs = remember(unitizedTxs, periodType, selectedYear, selectedMonth, customStartMillis, customEndMillis) {
        val c = Calendar.getInstance()
        unitizedTxs.filter { tx ->
            c.timeInMillis = tx.dateMillis
            when (periodType) {
                FlowPeriodType.MONTHLY -> c.get(Calendar.YEAR) == selectedYear && (c.get(Calendar.MONTH) + 1) == selectedMonth
                FlowPeriodType.YEARLY -> c.get(Calendar.YEAR) == selectedYear
                FlowPeriodType.LIFETIME -> true
                FlowPeriodType.CUSTOM -> tx.dateMillis in customStartMillis..customEndMillis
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
    val unclassifiedSells = remember(periodTxs, state) {
        periodTxs.filter { tx ->
            val asset = tx.assetPk?.let { state.assetsByPk[it] }
            val hType = asset?.let { state.holdingTypeFor(it) } ?: HoldingType.INVESTMENT
            (tx.type == TransactionType.SELL || tx.isSellOrWithdrawal(hType)) && tx.isReinvested == null
        }.take(4)
    }
    val monthNames = DateFormatSymbols(Locale.US).months
    val shortMonths = DateFormatSymbols(Locale.US).shortMonths
    val sym = if (useInr) "₹" else ""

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
                        val prompt = buildString {
                            appendLine("# Portfolio Cash Flows (${periodType.label})")
                            appendLine("New Inflows: $sym${flowSummary.newInvestmentInflow.formattedComma()}")
                            appendLine("Rebalanced: $sym${flowSummary.rebalancedVolume.formattedComma()}")
                            appendLine("Withdrawn: $sym${flowSummary.cashedOutSellVolume.formattedComma()}")
                            appendLine("Net Cash Inflow: $sym${flowSummary.netCashFlow.formattedComma()}")
                            appendLine("Trades: ${flowSummary.buyCount}B / ${flowSummary.sellCount}S / ${flowSummary.dividendCount}D")
                        }
                        clipboard.setText(AnnotatedString(prompt))
                        toastMsg = "Copied LLM Prompt to Clipboard!"
                    }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) {
                        Text("Copy LLM Prompt", fontSize = 10.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text("New Inflows", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${flowSummary.newInvestmentInflow.formattedCompact("INR")}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent) }
                    if (flowSummary.rebalancedVolume > 0) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("Rebalanced", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${flowSummary.rebalancedVolume.formattedCompact("INR")}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.AccentSecondary) }
                    }
                    Column(horizontalAlignment = Alignment.End) { Text("Total Withdrawn", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("$sym${flowSummary.cashedOutSellVolume.formattedCompact("INR")}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.Loss) }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Net Cash Inflow", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    GainLossBadge(flowSummary.netCashFlow)
                }
                Spacer(Modifier.height(6.dp))
                Text("Trades: ${flowSummary.buyCount}B / ${flowSummary.sellCount}S (${flowSummary.rebalancedSellCount} Rebalanced) / ${flowSummary.dividendCount} DIV", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        // Unclassified Sell Interactive Card
        if (unclassifiedSells.isNotEmpty()) {
            item {
                AppCard {
                    Text("${unclassifiedSells.size} Sell Transaction(s) Need Reinvestment Status", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Warning)
                    Spacer(Modifier.height(8.dp))
                    unclassifiedSells.forEach { tx ->
                        val aName = tx.assetPk?.let { state.assetsByPk[it]?.name } ?: "Asset"
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(aName, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text("${Formatters.formatDateAbbreviated(tx.dateMillis)} · $sym${(tx.amount(HoldingType.INVESTMENT) * rateForTx(tx)).formattedCompact("INR")}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

        when (periodType) {
            FlowPeriodType.YEARLY -> {
                item {
                    val hScroll = rememberScrollState()
                    val c = Calendar.getInstance()
                    AppCard {
                        Text("Breakdown by Category ($selectedYear)", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.width(120.dp)) {
                                Text("Category", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                state.categories.forEach { cat ->
                                    Text(cat.name, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.height(26.dp))
                                }
                            }
                            Row(modifier = Modifier.weight(1f).horizontalScroll(hScroll)) {
                                (1..12).forEach { m ->
                                    Column(modifier = Modifier.width(64.dp)) {
                                        Text(shortMonths[m - 1], fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        state.categories.forEach { cat ->
                                            val catTxs = periodTxs.filter { tx ->
                                                c.timeInMillis = tx.dateMillis
                                                val asset = tx.assetPk?.let { state.assetsByPk[it] }
                                                asset?.categoryPk == cat.pk && (c.get(Calendar.MONTH) + 1) == m
                                            }
                                            val sum = PortfolioMetrics.calculateFlowSummary(catTxs, state, ::rateForTx).netCashFlow
                                            Text(if (abs(sum) < 0.01) "—" else sum.formattedCompact("INR"), fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.height(26.dp))
                                        }
                                    }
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
                        Row(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.width(120.dp)) {
                                Text("Category", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                state.categories.forEach { cat ->
                                    Text(cat.name, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.height(26.dp))
                                }
                            }
                            Row(modifier = Modifier.weight(1f).horizontalScroll(hScroll)) {
                                yrs.forEach { yr ->
                                    Column(modifier = Modifier.width(72.dp)) {
                                        Text(yr.toString(), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        state.categories.forEach { cat ->
                                            val catTxs = periodTxs.filter { tx ->
                                                c.timeInMillis = tx.dateMillis
                                                val asset = tx.assetPk?.let { state.assetsByPk[it] }
                                                asset?.categoryPk == cat.pk && c.get(Calendar.YEAR) == yr
                                            }
                                            val sum = PortfolioMetrics.calculateFlowSummary(catTxs, state, ::rateForTx).netCashFlow
                                            Text(if (abs(sum) < 0.01) "—" else sum.formattedCompact("INR"), fontSize = 10.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.height(26.dp))
                                        }
                                    }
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
                        val cSum = PortfolioMetrics.calculateFlowSummary(catTxs, state, ::rateForTx)
                        val expanded = expandedCatPks[cat.pk] == true
                        AppCard(modifier = Modifier.clickable { expandedCatPks[cat.pk] = !expanded }) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column {
                                    Text(cat.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Text("Inflow: $sym${cSum.newInvestmentInflow.formattedCompact("INR")} · Outflow: $sym${cSum.cashedOutSellVolume.formattedCompact("INR")}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                GainLossBadge(cSum.netCashFlow)
                            }
                            if (expanded) {
                                Spacer(Modifier.height(8.dp))
                                HorizontalDivider()
                                Spacer(Modifier.height(6.dp))
                                val byAsset = catTxs.groupBy { it.assetPk }
                                byAsset.forEach { (aPk, txs) ->
                                    val aName = aPk?.let { state.assetsByPk[it]?.name } ?: "Asset"
                                    val aSum = PortfolioMetrics.calculateFlowSummary(txs, state, ::rateForTx)
                                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(aName, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("$sym${aSum.netCashFlow.formattedCompact("INR")}", fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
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
fun PassiveIncomeScreen(state: PortfolioState, portfolioService: PortfolioService) {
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

    val allRecords = remember(state) { BankingPortfolioIntegration.consolidatedIncomeRecords(state) }
    val availableYears = remember(allRecords) {
        val yrs = allRecords.map { Calendar.getInstance().apply { timeInMillis = it.dateMillis }.get(Calendar.YEAR) }.toMutableSet()
        yrs.add(Calendar.getInstance().get(Calendar.YEAR))
        yrs.sortedDescending()
    }

    val filtered = remember(allRecords, periodType, selectedYear, selectedMonth, customStartMillis, customEndMillis, typeFilter, searchText) {
        val c = Calendar.getInstance()
        allRecords.filter { rec ->
            c.timeInMillis = rec.dateMillis
            val pOk = when (periodType) {
                FlowPeriodType.MONTHLY -> c.get(Calendar.YEAR) == selectedYear && (c.get(Calendar.MONTH) + 1) == selectedMonth
                FlowPeriodType.YEARLY -> c.get(Calendar.YEAR) == selectedYear
                FlowPeriodType.LIFETIME -> true
                FlowPeriodType.CUSTOM -> rec.dateMillis in customStartMillis..customEndMillis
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
            val sOk = searchText.trim().isEmpty() || rec.sourceName.contains(searchText, true) || rec.subtitle.contains(searchText, true)
            pOk && tOk && sOk
        }
    }

    val totalGross = filtered.sumOf { it.grossAmountINR }
    val divTotal = filtered.filter { it.category == ConsolidatedPassiveIncomeCategory.DIVIDEND_INCOME }.sumOf { it.grossAmountINR }
    val intTotal = filtered.filter { it.category != ConsolidatedPassiveIncomeCategory.DIVIDEND_INCOME }.sumOf { it.grossAmountINR }
    val topSource = filtered.groupBy { it.sourceName }.mapValues { e -> e.value.sumOf { it.grossAmountINR } }.maxByOrNull { it.value }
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
                    Column {
                        Text("PASSIVE INCOME DASHBOARD", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Dividend & Income Insights", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { showIncomeRules = true }, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) {
                            Text("Income Rules", fontSize = 11.sp)
                        }
                        Button(onClick = { showLogIncome = true }, enabled = state.assets.isNotEmpty(), contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) {
                            Text("Log Income", fontSize = 11.sp)
                        }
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
            }
        }

        // 4 Insight KPI Cards
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppCard(modifier = Modifier.weight(1f)) {
                    Text("TOTAL PASSIVE INCOME", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("₹${totalGross.formattedCompact("INR")}", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                    Text("${filtered.size} Receipts", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AppCard(modifier = Modifier.weight(1f)) {
                    Text("TOP PRODUCING ASSET", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(topSource?.key ?: "N/A", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(topSource?.let { "₹${it.value.formattedCompact("INR")}" } ?: "—", fontSize = 11.sp, color = AppTheme.Accent)
                }
            }
        }
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text("Dividends", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${divTotal.formattedCompact("INR")}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent) }
                    Column(horizontalAlignment = Alignment.End) { Text("Interest & Other", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${intTotal.formattedCompact("INR")}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit) }
                }
            }
        }

        // Consolidated Passive Income Section (All Sources)
        if (allRecords.isNotEmpty()) {
            item { ConsolidatedPassiveIncomeSection(allRecords) }
        }

        // Trend Bar Chart for Yearly / Lifetime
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
        }

        // Receipts List
        item { Text("Income Receipts (${filtered.size})", fontSize = 15.sp, fontWeight = FontWeight.Bold) }
        if (filtered.isEmpty()) {
            item { AppCard { Text("No passive income receipts for this filter.", color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        } else {
            items(filtered.take(100), key = { it.id }) { rec ->
                AppCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rec.sourceName, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            Text("${Formatters.formatDateAbbreviated(rec.dateMillis)} · ${rec.subtitle}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("₹${rec.grossAmountINR.formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit, fontFamily = FontFamily.Monospace)
                            if (rec.tdsAmountINR > 0) Text("TDS: ₹${rec.tdsAmountINR.formatted2()}", fontSize = 10.sp, color = AppTheme.Loss)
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
        CategoryPassiveIncomeRulesDialog(state, portfolioService) { showIncomeRules = false }
    }
}

@Composable
fun ConsolidatedPassiveIncomeSection(records: List<ConsolidatedIncomeRecord>) {
    var expanded by remember { mutableStateOf(true) }
    val nowCal = Calendar.getInstance()
    val curYear = nowCal.get(Calendar.YEAR)
    val curMonth = nowCal.get(Calendar.MONTH) + 1
    val curFY = BankingCalculator.indianFinancialYear(System.currentTimeMillis())

    val thisMonth = records.filter {
        val c = Calendar.getInstance().apply { timeInMillis = it.dateMillis }
        c.get(Calendar.YEAR) == curYear && (c.get(Calendar.MONTH) + 1) == curMonth
    }.sumOf { it.grossAmountINR }
    val thisFY = records.filter { it.financialYear == curFY }.sumOf { it.grossAmountINR }
    val lifetime = records.sumOf { it.grossAmountINR }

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
            Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
        }
        if (expanded) {
            Spacer(Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column { Text("This Month", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${thisMonth.formattedCompact("INR")}", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(curFY, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${thisFY.formattedCompact("INR")}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent) }
                Column(horizontalAlignment = Alignment.End) { Text("Lifetime", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${lifetime.formattedCompact("INR")}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit) }
            }
            Spacer(Modifier.height(10.dp))
            Text("Income by Category (Lifetime)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            ConsolidatedPassiveIncomeCategory.values().forEach { cat ->
                val sum = records.filter { it.category == cat }.sumOf { it.grossAmountINR }
                if (sum > 0) {
                    val pct = if (lifetime > 0) (sum / lifetime) * 100.0 else 0.0
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${cat.rawValue} (${pct.formatted1()}%)", fontSize = 11.sp)
                        Text("₹${sum.formattedCompact("INR")}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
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

    val types = listOf("DIVIDEND", "INTEREST", "COUPON", "BONUS", "SURVIVAL_BENEFIT")
    val amt = amountStr.toDoubleOrNull() ?: 0.0
    val selectedAsset = selectedAssetPk?.let { state.assetsByPk[it] }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Passive Income") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector("Select Asset", selectedAsset?.name ?: "Choose Asset", state.assets.map { it.name to it.pk }, { selectedAssetPk = it })
                DropdownSelector("Income Type", incomeType, types.map { it to it }, { incomeType = it })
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
fun CategoryPassiveIncomeRulesDialog(state: PortfolioState, portfolioService: PortfolioService, onDismiss: () -> Unit) {
    var selectedCatPk by remember { mutableStateOf(state.categories.firstOrNull()?.pk) }
    val cat = selectedCatPk?.let { state.categoriesByPk[it] } ?: state.categories.firstOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Income Rules") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (cat != null) {
                    DropdownSelector("Asset Category", cat.name, state.categories.map { it.name to it.pk }, { selectedCatPk = it })
                    val assetsInCat = state.assetsForCategory(cat.pk)
                    val txsInCat = assetsInCat.flatMap { state.transactionsForAsset(it.pk) }
                    val allowed = PortfolioMetrics.allowedPassiveTransactionTypes(cat, assetsInCat, txsInCat)
                    val active = PortfolioMetrics.passiveTransactionTypes(cat, assetsInCat, txsInCat)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { portfolioService.updateCategoryPassiveTypes(cat.pk, allowed.map { it.first }.toSet()) }) { Text("Select All", fontSize = 11.sp) }
                        OutlinedButton(onClick = { portfolioService.updateCategoryPassiveTypes(cat.pk, emptySet()) }) { Text("Deselect All", fontSize = 11.sp) }
                    }
                    allowed.forEach { (id, title, _) ->
                        val isSel = active.contains(id)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(title, fontSize = 12.sp)
                            Switch(checked = isSel, onCheckedChange = { checked ->
                                val next = if (checked) active + id else active - id
                                portfolioService.updateCategoryPassiveTypes(cat.pk, next)
                            })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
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
            AppCard {
                Text(if (selectedTab == 0) "Estimated Unrealized Tax" else "Realized Tax Liability (FY)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("₹${totalTax.formattedComma()}", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = AppTheme.Loss, fontFamily = FontFamily.Monospace)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text("LTCG (12.5%)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${ltcgTax.formattedCompact("INR")}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) { Text("STCG (20%)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${stcgTax.formattedCompact("INR")}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    Column(horizontalAlignment = Alignment.End) { Text("Slab (${(slabRate * 100).formatted0()}%)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text("₹${slabTax.formattedCompact("INR")}", fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                }
            }
        }

        item {
            AppCard {
                Text(if (selectedTab == 0) "Consolidated Capital Gains (INR)" else "Consolidated Realized Gains (FY)", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("Total LTCG Gains: ₹${ltcgGains.formattedComma()}", fontSize = 12.sp)
                Text("Total STCG Gains (Equity): ₹${stcgGains.formattedComma()}", fontSize = 12.sp)
                Text("Total Slab-taxed Gains: ₹${slabGains.formattedComma()}", fontSize = 12.sp)
                Text("Net Taxable Profit: ₹${(ltcgGains + stcgGains + slabGains).formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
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
            if (hasItems) {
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
                        if (selectedTab == 0) {
                            res.activeLots.forEach { lot ->
                                Text(
                                    "${Formatters.formatDateAbbreviated(lot.purchaseDateMillis)} · ${lot.remainingUnits.formatted2()}u · ${lot.taxCategory.rawValue} (${lot.holdingAgeDays}d) · G/L ₹${lot.unrealizedGainINR.formattedComma()}",
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                            }
                        } else {
                            res.realizedTradesCurrentFY.forEach { tr ->
                                Text(
                                    "Sold ${Formatters.formatDateAbbreviated(tr.sellDateMillis)} · ${tr.units.formatted2()}u · ${tr.taxCategory.rawValue} · G/L ₹${tr.realizedGainINR.formattedComma()}",
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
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
            item { Text("PORTFOLIO DRIFT ANALYSIS", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(pairs, key = { it.first.pk }) { (cat, valAmt) ->
                val actualPct = if (totalVal > 0) (valAmt / totalVal) * 100.0 else 0.0
                val targetPct = cat.targetAllocationPercent
                val drift = actualPct - targetPct
                val diffAmt = (targetPct / 100.0 * totalVal) - valAmt
                AppCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(cat.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("${if (drift >= 0) "+" else ""}${drift.formatted1()}% Drift", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (abs(drift) > 5) AppTheme.Warning else AppTheme.Profit)
                    }
                    Text("${actualPct.formatted1()}% Act vs. ${targetPct.formatted1()}% Tgt", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        val actionLabel = when {
                            diffAmt > 500 -> "BUY"
                            diffAmt < -500 -> "SELL"
                            else -> "HOLD"
                        }
                        val actionColor = when (actionLabel) {
                            "BUY" -> AppTheme.Profit
                            "SELL" -> AppTheme.Loss
                            else -> Color.Gray
                        }
                        PillBadge(actionLabel, actionColor)
                        Text(if (actionLabel == "HOLD") "—" else "₹${abs(diffAmt).formattedCompact("INR")}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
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
                AppCard {
                    Text("Net Worth Growth", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    val pts = sortedAsc.map { Triple(Formatters.formatDateShort(it.dateMillis), it.totalInvestedINR, it.totalValueINR) }
                    DualLineChartCanvas(pts, "Invested", AppTheme.Accent, "Net Worth", AppTheme.Profit, "INR")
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
        val previewTotal = remember(state) { PortfolioMetrics.totalPortfolioNetworthINR(state) }

        AlertDialog(
            onDismissRequest = { showTakeSnapshot = false },
            title = { Text("Take Snapshot") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DatePickerRow("Snapshot Date", dateMillis, { dateMillis = it })
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note / Description (Optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Estimated Portfolio Value: ₹${previewTotal.formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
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
            AppCard {
                Text("Consolidated Value at ${Formatters.formatDateAbbreviated(snap.dateMillis)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("₹${snap.totalValueINR.formattedComma()}", fontSize = 24.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                if (!snap.note.isNullOrEmpty()) Text("\"${snap.note}\"", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Total Cost Basis: ₹${snap.totalInvestedINR.formattedCompact("INR")}", fontSize = 12.sp)
                    Text("Absolute G/L: ₹${gl.formattedCompact("INR")}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (gl >= 0) AppTheme.Profit else AppTheme.Loss)
                }
            }
        }
        item { Text("Asset Breakdown (INR)", fontSize = 15.sp, fontWeight = FontWeight.Bold) }
        items(catSnaps, key = { it.pk }) { cs ->
            val assetSnaps = state.assetSnapshotsFor(cs.pk).sortedByDescending { it.currentValueINR }
            val alloc = if (snap.totalValueINR > 0) (cs.currentValueINR / snap.totalValueINR) * 100.0 else 0.0
            val expanded = expandedPks[cs.pk] == true
            AppCard(modifier = Modifier.clickable { expandedPks[cs.pk] = !expanded }) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text(cs.categoryName, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Invested: ₹${cs.investedValueINR.formattedCompact("INR")} · ${alloc.formatted1()}%", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("₹${cs.currentValueINR.formattedCompact("INR")}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                }
                if (expanded && assetSnaps.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(6.dp))
                    assetSnaps.forEach { a ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(a.assetName, fontSize = 11.sp, modifier = Modifier.weight(1f))
                            Text("₹${a.currentValueINR.formattedCompact("INR")}", fontSize = 11.sp, fontFamily = FontFamily.Monospace)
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

// MARK: - Stock Splits & Mergers

@Composable
fun StockSplitMergeScreen(state: PortfolioState, portfolioService: PortfolioService) {
    var tab by remember { mutableStateOf(0) } // 0 = Stock Split, 1 = Asset Merger
    val investmentAssets = remember(state.assets, state.categories) {
        state.assets.filter { state.holdingTypeFor(it) == HoldingType.INVESTMENT }
    }
    var splitAssetPk by remember { mutableStateOf<Long?>(null) }
    var splitDateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var oldSharesStr by remember { mutableStateOf("1") }
    var newSharesStr by remember { mutableStateOf("") }
    var adjustPrice by remember { mutableStateOf(true) }

    var sourceAssetPk by remember { mutableStateOf<Long?>(null) }
    var targetAssetPk by remember { mutableStateOf<Long?>(null) }
    var mergerDateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var srcSharesStr by remember { mutableStateOf("1") }
    var tgtSharesStr by remember { mutableStateOf("") }
    var deleteSource by remember { mutableStateOf(true) }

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
                val affected = state.transactionsForAsset(asset!!.pk).filter { it.dateMillis <= splitDateMillis && it.type != TransactionType.DIVIDEND }
                val oldUnits = PortfolioMetrics.totalUnits(affected)
                AppCard {
                    Text("Split Summary Preview", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text("Affected Transactions: ${affected.size} · Split Factor: ${ratio.formatted2()}x", fontSize = 12.sp)
                    Text("Units: ${oldUnits.formatted2()} → ${(oldUnits * ratio).formatted2()}", fontSize = 12.sp, color = AppTheme.Accent)
                    Text("Price: ${asset.currentPrice.formatted2()} → ${(asset.currentPrice / ratio).formatted2()}", fontSize = 12.sp)
                }
            }
            Button(onClick = { showConfirm = true }, enabled = valid, modifier = Modifier.fillMaxWidth()) {
                Text("Execute Stock Split")
            }
        } else {
            val src = sourceAssetPk?.let { state.assetsByPk[it] }
            val tgt = targetAssetPk?.let { state.assetsByPk[it] }
            val sS = srcSharesStr.toDoubleOrNull() ?: 0.0
            val tS = tgtSharesStr.toDoubleOrNull() ?: 0.0
            val ratio = if (sS > 0 && tS > 0) tS / sS else 0.0
            val valid = src != null && tgt != null && src.pk != tgt.pk && ratio > 0

            AppCard {
                DropdownSelector("Source Stock", src?.name ?: "Select Source", investmentAssets.map { it.name to it.pk }, {
                    sourceAssetPk = it
                    if (targetAssetPk == it) targetAssetPk = null
                })
                Spacer(Modifier.height(8.dp))
                DropdownSelector("Target Stock", tgt?.name ?: "Select Target", investmentAssets.filter { it.pk != sourceAssetPk }.map { it.name to it.pk }, { targetAssetPk = it })
                Spacer(Modifier.height(8.dp))
                DatePickerRow("Merger Date", mergerDateMillis, { mergerDateMillis = it })
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = srcSharesStr, onValueChange = { srcSharesStr = it }, label = { Text("Source Shares") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = tgtSharesStr, onValueChange = { tgtSharesStr = it }, label = { Text("Target Shares") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Delete Source Asset if Empty", fontSize = 13.sp)
                    Switch(checked = deleteSource, onCheckedChange = { deleteSource = it })
                }
            }
            if (valid) {
                val srcCode = state.categoryFor(src!!)?.currencyCode
                val tgtCode = state.categoryFor(tgt!!)?.currencyCode
                val txs = state.transactionsForAsset(src.pk).filter { it.dateMillis <= mergerDateMillis }
                AppCard {
                    Text("Merger Summary Preview", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (srcCode != tgtCode) {
                        Text("Warning: Currency Mismatch ($srcCode vs $tgtCode)", fontSize = 12.sp, color = AppTheme.Warning, fontWeight = FontWeight.Bold)
                    }
                    Text("Txs to Convert: ${txs.size} · Merger Ratio: ${ratio.formatted2()}x", fontSize = 12.sp)
                }
            }
            Button(onClick = { showConfirm = true }, enabled = valid, modifier = Modifier.fillMaxWidth()) {
                Text("Execute Asset Merger")
            }
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text(if (tab == 0) "Confirm Stock Split?" else "Confirm Asset Merger?") },
            text = { Text("This will update historical transactions in the database.") },
            confirmButton = {
                TextButton(onClick = {
                    if (tab == 0) {
                        val r = (newSharesStr.toDoubleOrNull() ?: 1.0) / (oldSharesStr.toDoubleOrNull() ?: 1.0)
                        portfolioService.executeStockSplit(splitAssetPk!!, splitDateMillis, r, adjustPrice)
                        toastMsg = "Split applied successfully!"
                    } else {
                        val r = (tgtSharesStr.toDoubleOrNull() ?: 1.0) / (srcSharesStr.toDoubleOrNull() ?: 1.0)
                        portfolioService.executeAssetMerger(sourceAssetPk!!, targetAssetPk!!, mergerDateMillis, r, deleteSource)
                        toastMsg = "Merger applied successfully!"
                    }
                    showConfirm = false
                }) { Text(if (tab == 0) "Execute Split" else "Execute Merger") }
            },
            dismissButton = { TextButton(onClick = { showConfirm = false }) { Text("Cancel") } }
        )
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

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Currencies (${state.currencies.size})", fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Button(onClick = { showAdd = true }) { Text("+ Add Currency") }
        }
        if (state.currencies.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No Currencies configured.", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                                Text("Exchange Rate: ${c.exchangeRate.formatted2()}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

    if (showAdd) CurrencyFormDialog(null, portfolioService) { showAdd = false }
    currencyToEdit?.let { CurrencyFormDialog(it, portfolioService) { currencyToEdit = null } }
}

@Composable
private fun CurrencyFormDialog(currencyToEdit: CurrencyEntity?, portfolioService: PortfolioService, onDismiss: () -> Unit) {
    var code by remember(currencyToEdit?.pk) { mutableStateOf(currencyToEdit?.code ?: "") }
    var rateStr by remember(currencyToEdit?.pk) { mutableStateOf(currencyToEdit?.exchangeRate?.formatted2() ?: "1.0") }
    var isDefault by remember(currencyToEdit?.pk) { mutableStateOf(currencyToEdit?.isDefault ?: false) }
    val valid = code.trim().isNotEmpty() && (rateStr.toDoubleOrNull() ?: 0.0) > 0

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (currencyToEdit == null) "Add Currency" else "Edit Currency") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = code, onValueChange = { code = it.uppercase() }, label = { Text("Currency Code (e.g. INR, USD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = rateStr, onValueChange = { rateStr = it }, label = { Text("Exchange Rate") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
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
    val filteredAssets = remember(state.assets, searchText) {
        if (searchText.trim().isEmpty()) state.assets
        else state.assets.filter { it.name.contains(searchText, true) }
    }

    fun exportMasterCsv() {
        val csv = buildString {
            appendLine("Date,Category,Asset,Type,Units,Price,Amount,INR_Rate,Notes")
            state.transactions.sortedByDescending { it.dateMillis }.forEach { tx ->
                val asset = tx.assetPk?.let { state.assetsByPk[it] }
                val cat = asset?.let { state.categoryFor(it) }
                val hType = asset?.holdingType(cat) ?: HoldingType.INVESTMENT
                val amt = tx.amount(hType)
                appendLine("${Formatters.formatIsoDate(tx.dateMillis)},\"${cat?.name ?: ""}\",\"${asset?.name ?: ""}\",${tx.rawType},${tx.units},${tx.pricePerUnit},$amt,${tx.inrExchangeRate ?: ""},\"${(tx.notes ?: "").replace("\"", "\"\"")}\"")
            }
        }
        AndroidFileShare.shareTextFile(context, "Portfolio_Master_${Formatters.formatIsoDate(System.currentTimeMillis())}.csv", csv)
    }

    fun exportAssetCsv(asset: AssetEntity) {
        val cat = state.categoryFor(asset)
        val hType = asset.holdingType(cat)
        val csv = buildString {
            appendLine("Date,Type,Units,Price,Amount,INR_Rate,Notes")
            state.transactionsForAsset(asset.pk).sortedByDescending { it.dateMillis }.forEach { tx ->
                appendLine("${Formatters.formatIsoDate(tx.dateMillis)},${tx.rawType},${tx.units},${tx.pricePerUnit},${tx.amount(hType)},${tx.inrExchangeRate ?: ""},\"${(tx.notes ?: "").replace("\"", "\"\"")}\"")
            }
        }
        AndroidFileShare.shareTextFile(context, "${asset.name.replace(" ", "_")}_Transactions.csv", csv)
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
