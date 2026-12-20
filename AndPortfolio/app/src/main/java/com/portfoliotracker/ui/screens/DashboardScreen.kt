package com.portfoliotracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.portfoliotracker.data.*
import com.portfoliotracker.domain.*
import com.portfoliotracker.domain.Formatters.formattedComma
import com.portfoliotracker.domain.Formatters.formattedCompact
import com.portfoliotracker.domain.Formatters.formattedINR
import com.portfoliotracker.ui.components.AssetLastUpdatedBadge
import com.portfoliotracker.ui.components.FICalculationCard
import com.portfoliotracker.ui.components.PieChartView
import com.portfoliotracker.ui.components.PieSlice
import com.portfoliotracker.ui.theme.AppCard
import com.portfoliotracker.ui.theme.AppTheme
import com.portfoliotracker.ui.theme.GainLossBadge
import com.portfoliotracker.ui.theme.PillBadge
import java.math.BigDecimal
import java.util.Calendar
import java.util.UUID
import kotlin.math.abs

private data class DashboardAssetRow(val asset: AssetEntity, val value: Double)
private data class DashboardBankRow(
    val account: BankAccountEntity,
    val displayTitle: String,
    val balance: Double,
    val fdValue: Double,
    val activeFDCount: Int,
    val ccOutstanding: Double,
    val totalValue: Double
)
private data class DashboardCategoryCard(
    val category: CategoryEntity,
    val invested: Double,
    val currentValue: Double,
    val gainLoss: Double,
    val assets: List<DashboardAssetRow>,
    val bankAccounts: List<DashboardBankRow>
) {
    val totalHoldingsCount: Int get() = assets.size + bankAccounts.size
}

@Composable
fun DashboardScreen(
    state: PortfolioState,
    prefs: AppPreferences,
    onSaveFISettings: (Double, Long, Double, Double, Double) -> Unit,
    onNavigateCategory: (Long) -> Unit,
    onNavigateAsset: (Long) -> Unit,
    onNavigateBankAccount: (Long) -> Unit,
    onNavigateBanking: () -> Unit,
    onNavigateRebalancer: () -> Unit
) {
    val dashboardCurrency = "INR"

    val portfolioData = remember(state) {
        var totalValue = 0.0
        val allocations = mutableListOf<PieSlice>()
        val cards = mutableListOf<DashboardCategoryCard>()
        val linkedAccountIDs = mutableSetOf<UUID>()

        for (category in state.categories) {
            val assetsInCat = state.assetsForCategory(category.pk)
            var catInvested = 0.0
            var catCurrentValue = 0.0
            var catCurrentValueInINR = 0.0
            val assetRows = mutableListOf<DashboardAssetRow>()
            val bankRows = mutableListOf<DashboardBankRow>()
            val inrRate = PortfolioMetrics.currentInrExchangeRate(category, state.currencies)

            for (asset in assetsInCat) {
                val txs = state.transactionsForAsset(asset.pk)
                if (PortfolioMetrics.isSoldOff(asset, category, txs)) continue
                val units = PortfolioMetrics.totalUnits(asset, category, txs)
                if (units <= 0.0) continue
                val inv = PortfolioMetrics.investedValueInINR(asset, category, txs, inrRate)
                val value = PortfolioMetrics.currentValueInINR(asset, category, txs, inrRate)
                catInvested += inv
                catCurrentValue += value
                catCurrentValueInINR += value
                assetRows.add(DashboardAssetRow(asset, value))
            }

            if (category.isBankCategory) {
                val linkedBanks = state.bankAccountsForCategory(category.pk).filter { it.status != BankAccountStatus.ARCHIVED }
                for (bank in linkedBanks) {
                    linkedAccountIDs.add(bank.id)
                    val bal = BankingCalculator.accountBalance(bank, state.transactionsForBankAccount(bank.pk)).toDouble()
                    val activeFds = state.fixedDepositsForAccount(bank.pk).filter { it.status.isOpen }
                    val fdVal = activeFds.sumOf { BankingCalculator.currentFDValue(it, state.interestTransactionsForFD(it.pk)).toDouble() }
                    val fdPrin = activeFds.sumOf { it.principalAmount.toDouble() }
                    val ccOut = state.creditCardsForAccount(bank.pk).filter { it.status != CreditCardStatus.CLOSED }
                        .sumOf { BankingCalculator.outstandingBalance(it, state.transactionsForCreditCard(it.pk)).toDouble() }
                    catInvested += bal + fdPrin - ccOut
                    catCurrentValue += bal + fdVal - ccOut
                    catCurrentValueInINR += bal + fdVal - ccOut
                    bankRows.add(
                        DashboardBankRow(
                            account = bank,
                            displayTitle = state.displayTitleFor(bank),
                            balance = bal,
                            fdValue = fdVal,
                            activeFDCount = activeFds.size,
                            ccOutstanding = ccOut,
                            totalValue = bal + fdVal - ccOut
                        )
                    )
                }
            }

            totalValue += catCurrentValueInINR
            if (catCurrentValueInINR > 0) allocations.add(PieSlice(category.name, catCurrentValueInINR))
            assetRows.sortByDescending { it.value }
            bankRows.sortByDescending { it.totalValue }
            cards.add(
                DashboardCategoryCard(
                    category = category,
                    invested = catInvested,
                    currentValue = catCurrentValue,
                    gainLoss = catCurrentValue - catInvested,
                    assets = assetRows,
                    bankAccounts = bankRows
                )
            )
        }

        val standaloneAccounts = state.bankAccounts.filter { !linkedAccountIDs.contains(it.id) }
        val accsById = state.bankAccountsByPk
        val standaloneFDs = state.fixedDeposits.filter { fd ->
            val acc = fd.bankAccountPk?.let { accsById[it] }
            acc == null || !linkedAccountIDs.contains(acc.id)
        }
        val standaloneCards = state.creditCards.filter { card ->
            val acc = card.bankAccountPk?.let { accsById[it] }
            acc == null || !linkedAccountIDs.contains(acc.id)
        }

        val bankBalInr = BankingPortfolioIntegration.totalBankBalance(state, standaloneAccounts).toDouble()
        val fdValInr = BankingPortfolioIntegration.totalFDCurrentValue(state, standaloneFDs).toDouble()
        val ccOutInr = BankingPortfolioIntegration.totalCreditCardOutstanding(state, standaloneCards).toDouble()

        if (bankBalInr > 0) {
            totalValue += bankBalInr
            allocations.add(PieSlice("Bank Balances", bankBalInr))
        }
        if (fdValInr > 0) {
            totalValue += fdValInr
            allocations.add(PieSlice("Fixed Deposits", fdValInr))
        }
        if (ccOutInr > 0) totalValue -= ccOutInr

        allocations.sortByDescending { it.value }
        cards.sortByDescending { it.currentValue }
        Triple(totalValue, allocations, cards)
    }

    val driftedCategories = remember(state) {
        val targetsSum = state.categories.sumOf { it.targetAllocationPercent }
        if (abs(targetsSum - 100.0) >= 0.01) emptyList()
        else {
            val catVals = state.categories.map { cat ->
                val inrRate = PortfolioMetrics.currentInrExchangeRate(cat, state.currencies)
                var catVal = 0.0
                for (asset in state.assetsForCategory(cat.pk)) {
                    val txs = state.transactionsForAsset(asset.pk)
                    if (PortfolioMetrics.isSoldOff(asset, cat, txs)) continue
                    if (PortfolioMetrics.totalUnits(asset, cat, txs) <= 0.0) continue
                    catVal += PortfolioMetrics.currentValue(asset, cat, txs) * inrRate
                }
                if (cat.isBankCategory) {
                    for (bank in state.bankAccountsForCategory(cat.pk).filter { it.status != BankAccountStatus.ARCHIVED }) {
                        val bal = BankingCalculator.accountBalance(bank, state.transactionsForBankAccount(bank.pk))
                        val fdVal = state.fixedDepositsForAccount(bank.pk).filter { it.status.isOpen }
                            .fold(BigDecimal.ZERO) { a, fd -> a.add(BankingCalculator.currentFDValue(fd, state.interestTransactionsForFD(fd.pk))) }
                        catVal += bal.add(fdVal).toDouble()
                    }
                }
                Triple(cat.name, cat.targetAllocationPercent, catVal)
            }
            val totalVal = catVals.sumOf { it.third }
            if (totalVal <= 0.0) emptyList()
            else catVals.filter { (_, target, v) -> abs(((v / totalVal) * 100.0) - target) > 5.0 }.map { it.first }
        }
    }

    val (totalValue, allocations, categoryCards) = portfolioData

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        if (driftedCategories.isNotEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AppTheme.Warning.copy(alpha = 0.1f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AppTheme.Warning.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onNavigateRebalancer)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = AppTheme.Warning)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Portfolio Allocation Drift Alert", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "Asset allocations drifted by > ±5% in ${driftedCategories.joinToString(", ")}. Tap to rebalance.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text("Rebalance", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent)
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        // Executive Networth Hero Card
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("TOTAL PORTFOLIO NETWORTH", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.Default.PieChart, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "₹${totalValue.formattedCompact(dashboardCurrency)}",
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1
                    )
                    Text(
                        "(₹${totalValue.formattedComma()})",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // FI Card
        item {
            FICalculationCard(
                currentNetWorth = totalValue,
                prefs = prefs,
                onSaveSettings = onSaveFISettings
            )
        }

        // Banking, Cards & Expenses Summary Card
        if (state.bankAccounts.isNotEmpty() || state.fixedDeposits.isNotEmpty() || state.creditCards.isNotEmpty() || state.expenseEntries.isNotEmpty()) {
            item {
                val activeBanks = BankingPortfolioIntegration.activeBankAccounts(state.bankAccounts)
                val bankTotal = BankingPortfolioIntegration.totalBankBalance(state)
                val fdTotal = BankingPortfolioIntegration.totalFDCurrentValue(state)
                val ccTotal = BankingPortfolioIntegration.totalCreditCardOutstanding(state)
                val combined = bankTotal.add(fdTotal).subtract(ccTotal)
                val currentFY = BankingCalculator.indianFinancialYear(System.currentTimeMillis())
                val fyInterest = BankingPortfolioIntegration.totalInterestEarned(state.passiveIncomeEntries, currentFY)
                val cal = Calendar.getInstance()
                val monthlySpend = BankingPortfolioIntegration.totalExpenseAmount(
                    BankingPortfolioIntegration.monthlyExpenses(state.expenseEntries, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
                )
                val awaitingCount = BankingPortfolioIntegration.fdsAwaitingInstructions(state.fixedDeposits).size
                val maturingSoon = BankingPortfolioIntegration.fdsMaturingWithin(30, state.fixedDeposits).size
                val openDepositCount = state.fixedDeposits.count { it.status.isOpen }

                AppCard(modifier = Modifier.clickable(onClick = onNavigateBanking)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.AccountBalance, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(18.dp))
                        Text("Banking, Cards & Expenses", fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (awaitingCount > 0) PillBadge("$awaitingCount Action", AppTheme.Loss)
                        else if (maturingSoon > 0) PillBadge("$maturingSoon Maturing ≤30d", AppTheme.Warning)
                        Text(combined.formattedINR(), fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Balances (${activeBanks.size})", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(bankTotal.formattedINR(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("FDs & RDs ($openDepositCount)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(fdTotal.formattedINR(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.AccentSecondary)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Card Dues", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(ccTotal.formattedINR(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (ccTotal > BigDecimal.ZERO) AppTheme.Loss else AppTheme.Profit)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Interest ($currentFY): ${fyInterest.formattedINR()}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Profit)
                        Text("This Month Spend: ${monthlySpend.formattedINR()}", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Warning)
                    }
                }
            }
        }

        // Asset Allocation Pie Card
        if (allocations.isNotEmpty()) {
            item {
                AppCard {
                    Text("Asset Allocation", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text("Category-wise distribution of investments", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.height(12.dp))
                    PieChartView(slices = allocations, modifier = Modifier.defaultMinSize(minHeight = 200.dp))
                }
            }
        }

        item {
            Text("Category Performance", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
        }

        items(categoryCards, key = { it.category.pk }) { card ->
            val sym = "₹"
            AppCard {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onNavigateCategory(card.category.pk) },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(card.category.name, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            if (card.category.isBankCategory) PillBadge("BANK", AppTheme.Profit)
                        }
                        val noun = if (card.category.isBankCategory && card.assets.isEmpty()) "active bank" else "active holding"
                        Text(
                            "$dashboardCurrency · ${card.totalHoldingsCount} $noun${if (card.totalHoldingsCount == 1) "" else "s"}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("$sym${card.currentValue.formattedCompact(dashboardCurrency)}", fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                        GainLossBadge(
                            value = card.gainLoss,
                            percentage = if (card.invested > 0) (card.gainLoss / card.invested) * 100.0 else null,
                            isCompact = true,
                            currencyCode = dashboardCurrency
                        )
                    }
                }

                if (card.bankAccounts.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        card.bankAccounts.forEach { bankRow ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onNavigateBankAccount(bankRow.account.pk) }.padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(bankRow.displayTitle, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    val sub = buildString {
                                        append("Bal: ₹${bankRow.balance.formattedCompact("INR")}")
                                        if (bankRow.activeFDCount > 0) append(" · ${bankRow.activeFDCount} FD/RD: ₹${bankRow.fdValue.formattedCompact("INR")}")
                                        if (bankRow.ccOutstanding > 0) append(" · Card Due: ₹${bankRow.ccOutstanding.formattedCompact("INR")}")
                                    }
                                    Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text("₹${bankRow.totalValue.formattedCompact("INR")}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }

                if (card.assets.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        card.assets.forEach { row ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onNavigateAsset(row.asset.pk) }.padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(row.asset.name, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    AssetLastUpdatedBadge(row.asset, prefix = "Updated:")
                                }
                                Text("$sym${row.value.formattedCompact(dashboardCurrency)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }
        }
    }
}
