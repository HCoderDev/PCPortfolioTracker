package com.portfoliotracker.domain

import com.portfoliotracker.data.AssetEntity
import com.portfoliotracker.data.AssetTransactionEntity
import com.portfoliotracker.data.CashDirection
import com.portfoliotracker.data.CategoryEntity
import com.portfoliotracker.data.CurrencyEntity
import com.portfoliotracker.data.HoldingType
import com.portfoliotracker.data.PortfolioState
import com.portfoliotracker.data.TaxAssetType
import com.portfoliotracker.data.TaxCountry
import com.portfoliotracker.data.TransactionType
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class XirrMode(val rawValue: String, val title: String, val shortTitle: String) {
    LIFETIME("Lifetime XIRR", "Lifetime XIRR", "Lifetime"),
    ACTIVE("Active XIRR", "Active XIRR", "Active")
}

object PortfolioMetrics {

    fun defaultCurrency(currencies: List<CurrencyEntity>): CurrencyEntity? =
        currencies.firstOrNull { it.isDefault } ?: currencies.firstOrNull()

    fun orderedTransactions(transactions: List<AssetTransactionEntity>): List<AssetTransactionEntity> =
        transactions.sortedWith(compareBy<AssetTransactionEntity> { it.dateMillis }.thenBy { it.createdAtMillis })

    fun reverseOrderedTransactions(transactions: List<AssetTransactionEntity>): List<AssetTransactionEntity> =
        orderedTransactions(transactions).reversed()

    fun totalUnits(transactions: List<AssetTransactionEntity>, holdingType: HoldingType = HoldingType.INVESTMENT): Double {
        val total = transactions.fold(0.0) { acc, tx ->
            if (tx.type == TransactionType.DIVIDEND ||
                tx.rawType.uppercase(Locale.US).contains("DIVIDEND") ||
                !tx.config(holdingType).isUnitBased
            ) {
                acc
            } else {
                when (tx.type) {
                    TransactionType.BUY -> acc + tx.units
                    TransactionType.SELL -> acc - tx.units
                    TransactionType.DIVIDEND -> acc
                }
            }
        }
        return if (abs(total) < 0.000001) 0.0 else total
    }

    fun totalUnits(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        asOfMillis: Long? = null
    ): Double {
        if (isSoldOff(asset, category, transactions, asOfMillis)) return 0.0
        if (asset.holdingType(category).isNonUnitized) return 1.0
        val txs = if (asOfMillis != null) transactions.filter { it.dateMillis <= asOfMillis } else transactions
        return totalUnits(txs, asset.holdingType(category))
    }

    fun isSoldOff(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        asOfMillis: Long? = null
    ): Boolean {
        if (asset.isCompleted) return true
        val txs = if (asOfMillis != null) transactions.filter { it.dateMillis <= asOfMillis } else transactions
        val hType = asset.holdingType(category)
        if (hType.isNonUnitized) {
            if (hType.isCashPosition) {
                return txs.any { it.config(hType).closesAsset }
            }
            if (txs.any {
                    val cfg = it.config(hType)
                    val u = it.rawType.uppercase(Locale.US)
                    cfg.closesAsset || it.type == TransactionType.SELL ||
                        u == "SELL" || u == "MATURITY" || u == "SURRENDER" || u == "CLOSURE"
                }) return true

            val hasOutflow = txs.any { it.config(hType).cashDirection == CashDirection.OUTFLOW || it.type == TransactionType.BUY }
            val hasInflow = txs.any { it.config(hType).cashDirection == CashDirection.INFLOW || it.type == TransactionType.SELL }
            if (hasOutflow && hasInflow) {
                val txBalance = txs.sumOf { tx ->
                    val cfg = tx.config(hType)
                    if (!cfg.affectsAssetValue) 0.0
                    else when (cfg.cashDirection) {
                        CashDirection.OUTFLOW, CashDirection.INTERNAL_ACCRUAL -> tx.amount(hType)
                        CashDirection.INFLOW -> -tx.amount(hType)
                    }
                }
                if (txBalance <= 0.0001) return true
            }
            return false
        }
        val remaining = totalUnits(txs, hType)
        return abs(remaining) <= 0.000001 && txs.any { it.type == TransactionType.BUY }
    }

    fun totalInterestAccrued(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        asOfMillis: Long? = null
    ): Double {
        val hType = asset.holdingType(category)
        val txs = if (asOfMillis != null) transactions.filter { it.dateMillis <= asOfMillis } else transactions
        return txs.filter { it.config(hType).affectsProfit }.sumOf { it.amount(hType) }
    }

    fun investedValue(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        asOfMillis: Long? = null
    ): Double {
        if (isSoldOff(asset, category, transactions, asOfMillis)) return 0.0
        val hType = asset.holdingType(category)
        val txs = if (asOfMillis != null) transactions.filter { it.dateMillis <= asOfMillis } else transactions
        if (hType.isNonUnitized) {
            val investedAffecting = txs.filter { it.config(hType).affectsInvestedAmount }
            if (investedAffecting.isNotEmpty()) {
                val txInvested = investedAffecting.sumOf { tx ->
                    when (tx.config(hType).cashDirection) {
                        CashDirection.OUTFLOW -> tx.amount(hType)
                        CashDirection.INFLOW -> -tx.amount(hType)
                        CashDirection.INTERNAL_ACCRUAL -> 0.0
                    }
                }
                return max(0.0, txInvested)
            }
            if (asset.principalAmount > 0) return asset.principalAmount
            if (asset.premiumAmount > 0) return asset.premiumAmount
            val totalProfit = totalInterestAccrued(asset, category, transactions, asOfMillis)
            return max(0.0, asset.currentPrice - totalProfit)
        }
        return FifoCalculator.calculate(txs, hType).holdings.sumOf { it.remainingUnits * it.buyPrice }
    }

    fun lifetimeInvested(asset: AssetEntity, category: CategoryEntity?, transactions: List<AssetTransactionEntity>): Double {
        val hType = asset.holdingType(category)
        if (hType.isNonUnitized) {
            val sumOut = transactions.filter {
                val cfg = it.config(hType)
                cfg.affectsInvestedAmount && cfg.cashDirection == CashDirection.OUTFLOW
            }.sumOf { it.amount(hType) }
            if (sumOut > 0) return sumOut
            if (asset.principalAmount > 0) return asset.principalAmount
            if (asset.premiumAmount > 0) return asset.premiumAmount
            return investedValue(asset, category, transactions)
        }
        return FifoCalculator.calculate(transactions, hType).lifetimeInvested
    }

    fun lifetimeRetrieved(asset: AssetEntity, category: CategoryEntity?, transactions: List<AssetTransactionEntity>): Double {
        val hType = asset.holdingType(category)
        if (hType.isNonUnitized) {
            return transactions.filter { it.config(hType).cashDirection == CashDirection.INFLOW }.sumOf { it.amount(hType) }
        }
        return FifoCalculator.calculate(transactions, hType).lifetimeRetrieved
    }

    fun currentValue(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        asOfMillis: Long? = null
    ): Double {
        if (isSoldOff(asset, category, transactions, asOfMillis)) return 0.0
        val hType = asset.holdingType(category)
        val txs = if (asOfMillis != null) transactions.filter { it.dateMillis <= asOfMillis } else transactions
        if (hType.isNonUnitized) {
            val valueAffecting = txs.filter { it.config(hType).affectsAssetValue }
            if (valueAffecting.isNotEmpty()) {
                val txBal = valueAffecting.sumOf { tx ->
                    when (tx.config(hType).cashDirection) {
                        CashDirection.OUTFLOW, CashDirection.INTERNAL_ACCRUAL -> tx.amount(hType)
                        CashDirection.INFLOW -> -tx.amount(hType)
                    }
                }
                return if (txBal > 0) {
                    if (hType.isCashPosition) txBal else max(txBal, asset.currentPrice)
                } else 0.0
            }
            if (asset.currentPrice > 0) return asset.currentPrice
            if (asset.principalAmount > 0) return asset.principalAmount
            if (asset.premiumAmount > 0) return asset.premiumAmount
            return 0.0
        }
        return totalUnits(txs, hType) * asset.currentPrice
    }

    fun currentInrExchangeRate(category: CategoryEntity, currencies: List<CurrencyEntity>): Double {
        if (category.currencyCode == "INR") return 1.0
        category.lastInrExchangeRate?.let { return it }
        val inrCurrency = currencies.firstOrNull { it.code == "INR" }
        val catCurrency = currencies.firstOrNull { it.code == category.currencyCode }
        if (inrCurrency == null || catCurrency == null || catCurrency.exchangeRate == 0.0) {
            return if (category.currencyCode == "USD") 83.0 else 1.0
        }
        return catCurrency.exchangeRate / inrCurrency.exchangeRate
    }

    fun investedValueInINR(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        rate: Double,
        asOfMillis: Long? = null
    ): Double {
        val hType = asset.holdingType(category)
        if (hType.isNonUnitized) return investedValue(asset, category, transactions, asOfMillis) * rate
        val txs = if (asOfMillis != null) transactions.filter { it.dateMillis <= asOfMillis } else transactions
        return FifoCalculator.calculateInINR(txs, rate, hType).holdings.sumOf { it.remainingUnits * it.buyPriceINR }
    }

    fun lifetimeInvestedInINR(asset: AssetEntity, category: CategoryEntity?, transactions: List<AssetTransactionEntity>, rate: Double): Double {
        val hType = asset.holdingType(category)
        if (hType.isNonUnitized) return lifetimeInvested(asset, category, transactions) * rate
        return FifoCalculator.calculateInINR(transactions, rate, hType).lifetimeInvested
    }

    fun lifetimeRetrievedInINR(asset: AssetEntity, category: CategoryEntity?, transactions: List<AssetTransactionEntity>, rate: Double): Double {
        val hType = asset.holdingType(category)
        if (hType.isNonUnitized) return lifetimeRetrieved(asset, category, transactions) * rate
        return FifoCalculator.calculateInINR(transactions, rate, hType).lifetimeRetrieved
    }

    fun currentValueInINR(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        rate: Double,
        asOfMillis: Long? = null
    ): Double {
        val hType = asset.holdingType(category)
        if (hType.isNonUnitized) return currentValue(asset, category, transactions, asOfMillis) * rate
        val txs = if (asOfMillis != null) transactions.filter { it.dateMillis <= asOfMillis } else transactions
        return totalUnits(txs, hType) * asset.currentPrice * rate
    }

    fun lifetimeDividend(asset: AssetEntity, category: CategoryEntity?, transactions: List<AssetTransactionEntity>): Double {
        val hType = asset.holdingType(category)
        return transactions.filter {
            it.type == TransactionType.DIVIDEND || it.rawType.uppercase(Locale.US).contains("DIVIDEND")
        }.sumOf { it.amount(hType) }
    }

    fun lifetimeDividendInINR(asset: AssetEntity, category: CategoryEntity?, transactions: List<AssetTransactionEntity>, rate: Double): Double {
        val hType = asset.holdingType(category)
        return transactions.filter {
            it.type == TransactionType.DIVIDEND || it.rawType.uppercase(Locale.US).contains("DIVIDEND")
        }.sumOf { it.amount(hType) * (it.inrExchangeRate ?: rate) }
    }

    fun cashFlows(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        mode: XirrMode = XirrMode.LIFETIME,
        valuationDateMillis: Long = System.currentTimeMillis()
    ): List<CashFlow> {
        val hType = asset.holdingType(category)
        val hasSell = transactions.any { it.type == TransactionType.SELL || it.rawType.uppercase(Locale.US).contains("SELL") }
        if (mode == XirrMode.ACTIVE && !hType.isNonUnitized && hasSell) {
            val holdings = FifoCalculator.calculate(transactions, hType).holdings
            if (holdings.isEmpty()) return emptyList()
            val cfs = mutableListOf<CashFlow>()
            for (lot in holdings) cfs.add(CashFlow(-(lot.remainingUnits * lot.buyPrice), lot.dateMillis))
            val oldestActive = holdings.minOf { it.dateMillis }
            for (tx in transactions) {
                val u = tx.rawType.uppercase(Locale.US)
                if ((tx.type == TransactionType.DIVIDEND || u.contains("DIVIDEND") || u.contains("INTEREST") || u.contains("COUPON")) &&
                    tx.dateMillis >= oldestActive
                ) {
                    cfs.add(CashFlow(tx.amount(hType), tx.dateMillis))
                }
            }
            val currVal = currentValue(asset, category, transactions)
            if (currVal > 0 && !isSoldOff(asset, category, transactions)) {
                cfs.add(CashFlow(currVal, valuationDateMillis))
            }
            return cfs
        }

        val cfs = mutableListOf<CashFlow>()
        for (tx in orderedTransactions(transactions)) {
            val cfg = tx.config(hType)
            val amt = tx.amount(hType)
            val u = tx.rawType.uppercase(Locale.US)
            if (cfg.cashDirection == CashDirection.OUTFLOW) {
                cfs.add(CashFlow(-amt, tx.dateMillis))
            } else if (cfg.cashDirection == CashDirection.INFLOW ||
                cfg.cashDirection == CashDirection.INTERNAL_ACCRUAL ||
                tx.type == TransactionType.DIVIDEND ||
                u.contains("DIVIDEND") || u.contains("INTEREST") || u.contains("COUPON")
            ) {
                cfs.add(CashFlow(amt, tx.dateMillis))
            }
        }
        val currVal = currentValue(asset, category, transactions)
        if (currVal > 0 && !isSoldOff(asset, category, transactions)) {
            cfs.add(CashFlow(currVal, valuationDateMillis))
        }
        return cfs
    }

    fun cashFlowsInINR(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        rate: Double,
        mode: XirrMode = XirrMode.LIFETIME,
        valuationDateMillis: Long = System.currentTimeMillis()
    ): List<CashFlow> {
        val hType = asset.holdingType(category)
        val hasSell = transactions.any { it.type == TransactionType.SELL || it.rawType.uppercase(Locale.US).contains("SELL") }
        if (mode == XirrMode.ACTIVE && !hType.isNonUnitized && hasSell) {
            val holdings = FifoCalculator.calculateInINR(transactions, rate, hType).holdings
            if (holdings.isEmpty()) return emptyList()
            val cfs = mutableListOf<CashFlow>()
            for (lot in holdings) cfs.add(CashFlow(-(lot.remainingUnits * lot.buyPriceINR), lot.dateMillis))
            val oldestActive = holdings.minOf { it.dateMillis }
            for (tx in transactions) {
                val u = tx.rawType.uppercase(Locale.US)
                if ((tx.type == TransactionType.DIVIDEND || u.contains("DIVIDEND") || u.contains("INTEREST") || u.contains("COUPON")) &&
                    tx.dateMillis >= oldestActive
                ) {
                    val txRate = tx.inrExchangeRate ?: rate
                    cfs.add(CashFlow(tx.amount(hType) * txRate, tx.dateMillis))
                }
            }
            val currValINR = currentValueInINR(asset, category, transactions, rate)
            if (currValINR > 0 && !isSoldOff(asset, category, transactions)) {
                cfs.add(CashFlow(currValINR, valuationDateMillis))
            }
            return cfs
        }

        val cfs = mutableListOf<CashFlow>()
        for (tx in orderedTransactions(transactions)) {
            val cfg = tx.config(hType)
            val txRate = tx.inrExchangeRate ?: rate
            val amtINR = tx.amount(hType) * txRate
            val u = tx.rawType.uppercase(Locale.US)
            if (cfg.cashDirection == CashDirection.OUTFLOW) {
                cfs.add(CashFlow(-amtINR, tx.dateMillis))
            } else if (cfg.cashDirection == CashDirection.INFLOW ||
                cfg.cashDirection == CashDirection.INTERNAL_ACCRUAL ||
                tx.type == TransactionType.DIVIDEND ||
                u.contains("DIVIDEND") || u.contains("INTEREST") || u.contains("COUPON")
            ) {
                cfs.add(CashFlow(amtINR, tx.dateMillis))
            }
        }
        val currValINR = currentValueInINR(asset, category, transactions, rate)
        if (currValINR > 0 && !isSoldOff(asset, category, transactions)) {
            cfs.add(CashFlow(currValINR, valuationDateMillis))
        }
        return cfs
    }

    fun xirr(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        mode: XirrMode = XirrMode.LIFETIME,
        valuationDateMillis: Long = System.currentTimeMillis()
    ): Double? = XirrCalculator.calculateXirr(cashFlows(asset, category, transactions, mode, valuationDateMillis))

    fun xirrInINR(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        rate: Double,
        mode: XirrMode = XirrMode.LIFETIME,
        valuationDateMillis: Long = System.currentTimeMillis()
    ): Double? = XirrCalculator.calculateXirr(cashFlowsInINR(asset, category, transactions, rate, mode, valuationDateMillis))

    // MARK: - Flow & Recency

    data class TransactionCounts(
        val buyCount: Int,
        val sellCount: Int,
        val rebalancedSellCount: Int,
        val cashedOutSellCount: Int,
        val unclassifiedSellCount: Int,
        val dividendCount: Int,
        val totalCount: Int
    ) {
        val buyPercentage: Double
            get() {
                val total = buyCount + sellCount
                return if (total > 0) (buyCount.toDouble() / total.toDouble()) * 100.0 else 100.0
            }
        val disciplineRatioText: String
            get() = when {
                buyCount + sellCount == 0 -> "No Trades"
                sellCount == 0 -> "100% Buy / Contribution"
                rebalancedSellCount > 0 && cashedOutSellCount == 0 -> String.format(Locale.US, "%.0f%% Buy / Rebalance (0%% Cashed Out)", buyPercentage)
                else -> String.format(Locale.US, "%.0f%% Inflow / %.0f%% Outflow", buyPercentage, 100.0 - buyPercentage)
            }
    }

    data class RebalancedFlowSummary(
        val totalBuyVolume: Double,
        val totalSellVolume: Double,
        val reinvestedSellVolume: Double,
        val cashedOutSellVolume: Double,
        val rebalancedVolume: Double,
        val newInvestmentInflow: Double,
        val netCashFlow: Double,
        val buyCount: Int,
        val sellCount: Int,
        val rebalancedSellCount: Int,
        val cashedOutSellCount: Int,
        val unclassifiedSellCount: Int,
        val dividendCount: Int
    )

    fun calculateFlowSummary(
        transactions: List<AssetTransactionEntity>,
        state: PortfolioState,
        rateProvider: ((AssetTransactionEntity) -> Double)? = null
    ): RebalancedFlowSummary {
        var buyVol = 0.0
        var sellVol = 0.0
        var reinvestedSellVol = 0.0
        var cashedOutSellVol = 0.0
        var buyCount = 0
        var sellCount = 0
        var rebalSellCount = 0
        var cashOutSellCount = 0
        var unclassifiedSellCount = 0
        var divCount = 0

        for (tx in transactions) {
            val asset = tx.assetPk?.let { state.assetsByPk[it] }
            val hType = asset?.let { state.holdingTypeFor(it) } ?: HoldingType.INVESTMENT
            val cfg = tx.config(hType)
            val rate = rateProvider?.invoke(tx) ?: 1.0
            val amount = (if (cfg.isUnitBased) tx.units * tx.pricePerUnit else tx.amount(hType)) * rate

            if (tx.type == TransactionType.DIVIDEND || tx.rawType.uppercase(Locale.US).contains("DIVIDEND")) {
                divCount++
            } else if (tx.type == TransactionType.BUY || cfg.cashDirection == CashDirection.OUTFLOW) {
                buyVol += amount
                buyCount++
            } else if (tx.type == TransactionType.SELL || cfg.cashDirection == CashDirection.INFLOW) {
                sellVol += amount
                sellCount++
                if (tx.isCapitalReinvested) {
                    reinvestedSellVol += amount
                    rebalSellCount++
                } else {
                    cashedOutSellVol += amount
                    cashOutSellCount++
                }
                if (tx.isReinvested == null) unclassifiedSellCount++
            } else {
                divCount++
            }
        }

        val rebalancedVol = reinvestedSellVol
        val newInflow = max(0.0, buyVol - reinvestedSellVol)
        val netCashFlow = newInflow - cashedOutSellVol

        return RebalancedFlowSummary(
            totalBuyVolume = buyVol,
            totalSellVolume = sellVol,
            reinvestedSellVolume = reinvestedSellVol,
            cashedOutSellVolume = cashedOutSellVol,
            rebalancedVolume = rebalancedVol,
            newInvestmentInflow = newInflow,
            netCashFlow = netCashFlow,
            buyCount = buyCount,
            sellCount = sellCount,
            rebalancedSellCount = rebalSellCount,
            cashedOutSellCount = cashOutSellCount,
            unclassifiedSellCount = unclassifiedSellCount,
            dividendCount = divCount
        )
    }

    fun transactionCounts(
        transactions: List<AssetTransactionEntity>,
        state: PortfolioState,
        year: Int? = null,
        month: Int? = null
    ): TransactionCounts {
        val cal = Calendar.getInstance()
        val filtered = transactions.filter { tx ->
            cal.timeInMillis = tx.dateMillis
            val yOk = year == null || cal.get(Calendar.YEAR) == year
            val mOk = month == null || (cal.get(Calendar.MONTH) + 1) == month
            yOk && mOk
        }

        var buy = 0
        var sell = 0
        var rebalSell = 0
        var cashOutSell = 0
        var unclassified = 0
        var div = 0

        for (tx in filtered) {
            val asset = tx.assetPk?.let { state.assetsByPk[it] }
            val hType = asset?.let { state.holdingTypeFor(it) } ?: HoldingType.INVESTMENT
            val cfg = tx.config(hType)
            if (tx.type == TransactionType.DIVIDEND || tx.rawType.uppercase(Locale.US).contains("DIVIDEND")) {
                div++
            } else if (cfg.cashDirection == CashDirection.OUTFLOW) {
                buy++
            } else if (cfg.cashDirection == CashDirection.INFLOW || tx.type == TransactionType.SELL) {
                sell++
                if (tx.isCapitalReinvested) rebalSell++ else cashOutSell++
                if (tx.isReinvested == null) unclassified++
            } else {
                div++
            }
        }
        return TransactionCounts(buy, sell, rebalSell, cashOutSell, unclassified, div, buy + sell + div)
    }

    enum class InvestmentRecencyStatus(val rawValue: String, val title: String, val shortLabel: String) {
        ACTIVE("Active (<= 30d)", "Active", "<= 30d"),
        MODERATE("Moderate (30-90d)", "Moderate", "30-90d"),
        DORMANT("Stale (> 90d)", "Stale", "> 90d"),
        NEVER("Never Invested", "Never", "Never")
    }

    fun lastInvestedTransaction(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>
    ): AssetTransactionEntity? {
        val hType = asset.holdingType(category)
        return transactions.filter {
            it.type == TransactionType.BUY || it.config(hType).cashDirection == CashDirection.OUTFLOW
        }.maxByOrNull { it.dateMillis }
    }

    fun daysSinceLastInvestment(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>
    ): Int? {
        val last = lastInvestedTransaction(asset, category, transactions) ?: return null
        return Formatters.calendarDaysBetween(last.dateMillis, System.currentTimeMillis())
    }

    fun lastInvestedFormattedText(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>
    ): String {
        val lastTx = lastInvestedTransaction(asset, category, transactions) ?: return "Never Invested"
        val days = daysSinceLastInvestment(asset, category, transactions) ?: return "Never Invested"
        val dateStr = Formatters.formatDateAbbreviated(lastTx.dateMillis)
        return when {
            days <= 0 -> "Today ($dateStr)"
            days == 1 -> "Yesterday ($dateStr)"
            days < 30 -> "$days days ago ($dateStr)"
            days < 365 -> {
                val mos = days / 30
                val rem = days % 30
                if (rem > 0 && mos < 3) "$mos mo ${rem}d ago ($dateStr)" else "$mos mo ago ($dateStr)"
            }
            else -> {
                val yrs = days / 365
                val mos = (days % 365) / 30
                if (mos > 0) "$yrs yr $mos mo ago ($dateStr)" else "$yrs yr ago ($dateStr)"
            }
        }
    }

    fun recencyStatus(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>
    ): InvestmentRecencyStatus {
        val days = daysSinceLastInvestment(asset, category, transactions) ?: return InvestmentRecencyStatus.NEVER
        return when {
            days <= 30 -> InvestmentRecencyStatus.ACTIVE
            days <= 90 -> InvestmentRecencyStatus.MODERATE
            else -> InvestmentRecencyStatus.DORMANT
        }
    }

    data class TaxBadgeInfo(
        val classification: TaxClassification,
        val label: String,
        val fullLabel: String,
        val isLTCG: Boolean,
        val daysHeld: Int,
        val isRealizedAtSale: Boolean = false
    )

    fun taxBadgeInfo(
        tx: AssetTransactionEntity,
        asset: AssetEntity,
        category: CategoryEntity?,
        fifoDetail: TransactionFifoDetail? = null
    ): TaxBadgeInfo? {
        val hType = asset.holdingType(category)
        if (tx.type != TransactionType.BUY && tx.config(hType).cashDirection != CashDirection.OUTFLOW) return null
        val thresholdMonths = category?.ltcgMonths
            ?: if (asset.taxCountry(category) == TaxCountry.US || category?.currencyCode == "USD") 24
            else if (asset.taxAssetType == TaxAssetType.EQUITY) 12 else 36
        val yrText = if (thresholdMonths % 12 == 0) "${thresholdMonths / 12}yr" else "${thresholdMonths}mo"

        val isFullySold = tx.type == TransactionType.BUY && fifoDetail?.buyStatus == BuyLotStatus.FULLY_SOLD
        if (isFullySold && fifoDetail != null && fifoDetail.matchedBuyLots.isNotEmpty()) {
            var ltcgU = 0.0
            var stcgU = 0.0
            var slabU = 0.0
            var totalU = 0.0
            var totalWeightedDays = 0.0
            for (m in fifoDetail.matchedBuyLots) {
                val (cls, _) = FifoCalculator.determineTaxClass(
                    asset.taxCountry(category), asset.taxAssetType,
                    m.buyDateMillis, m.sellDateMillis, 0.30, thresholdMonths
                )
                val u = if (m.unitsTaken > 0) m.unitsTaken else 1.0
                totalU += u
                totalWeightedDays += m.holdingDays * u
                when (cls) {
                    TaxClassification.LTCG -> ltcgU += u
                    TaxClassification.STCG -> stcgU += u
                    TaxClassification.SLAB -> slabU += u
                }
            }
            val avgDays = if (totalU > 0) (totalWeightedDays / totalU).toInt() else 0
            return when {
                asset.taxAssetType == TaxAssetType.DEBT || slabU == totalU ->
                    TaxBadgeInfo(TaxClassification.SLAB, "Slab", "Slab Rate at Sale", false, avgDays, true)
                ltcgU > 0 && stcgU > 0 -> {
                    val domLtcg = ltcgU >= stcgU
                    TaxBadgeInfo(if (domLtcg) TaxClassification.LTCG else TaxClassification.STCG, "STCG / LTCG", "Mixed at Sale (STCG / LTCG)", domLtcg, avgDays, true)
                }
                ltcgU > 0 -> TaxBadgeInfo(TaxClassification.LTCG, "LTCG ($yrText+)", "Sold as LTCG", true, avgDays, true)
                else -> TaxBadgeInfo(TaxClassification.STCG, "STCG", "Sold as STCG", false, avgDays, true)
            }
        }

        val now = System.currentTimeMillis()
        val (cls, _) = FifoCalculator.determineTaxClass(
            asset.taxCountry(category), asset.taxAssetType,
            tx.dateMillis, now, 0.30, thresholdMonths
        )
        val daysHeld = max(0, ((now - tx.dateMillis) / 86_400_000L).toInt())
        return when {
            asset.taxAssetType == TaxAssetType.DEBT ->
                TaxBadgeInfo(TaxClassification.SLAB, "Slab", "Slab Rate (Debt)", false, daysHeld)
            cls == TaxClassification.LTCG ->
                TaxBadgeInfo(TaxClassification.LTCG, "LTCG ($yrText+)", "Long-Term (>$yrText)", true, daysHeld)
            else ->
                TaxBadgeInfo(TaxClassification.STCG, "STCG", "Short-Term (<$yrText)", false, daysHeld)
        }
    }

    const val EMPTY_PASSIVE_TYPES_SENTINEL = "__NONE__"
    private val KNOWN_DISTINCT_PASSIVE_TYPE_IDS = setOf(
        "DIVIDEND", "INTEREST", "INTEREST_PAYOUT", "SURVIVAL_BENEFIT", "BONUS", "COUPON", "RENT", "ROYALTY"
    )

    fun allowedPassiveTransactionTypes(
        category: CategoryEntity,
        assets: List<AssetEntity>,
        transactions: List<AssetTransactionEntity> = emptyList(),
        includeExistingTransactions: Boolean = true
    ): List<Triple<String, String, String>> {
        val holdingTypes = assets.map { it.holdingType(category) }.toMutableSet()
        if (holdingTypes.isEmpty()) {
            val lower = category.name.lowercase(Locale.US)
            holdingTypes.add(
                when {
                    lower.contains("epf") || lower.contains("provident") -> HoldingType.EPF
                    lower.contains("lic") || lower.contains("insurance") || lower.contains("policy") || lower.contains("annuity") -> HoldingType.INSURANCE_ANNUITY
                    lower.contains("fd") || lower.contains("fixed deposit") || lower.contains("rd") -> HoldingType.FIXED_DEPOSIT
                    lower.contains("post office") || lower.contains("ppf") || lower.contains("nsc") -> HoldingType.POST_OFFICE
                    else -> HoldingType.INVESTMENT
                }
            )
        }
        val result = mutableListOf<Triple<String, String, String>>()
        for (hType in holdingTypes) {
            for (txCfg in TransactionTypeRegistry.config(hType).allowedTransactions) {
                val raw = txCfg.rawType.uppercase(Locale.US)
                if (raw in setOf("BUY", "SELL", "DEPOSIT", "WITHDRAWAL", "CONTRIBUTION", "EMPLOYEE_CONTRIBUTION", "EMPLOYER_CONTRIBUTION", "MATURITY", "SURRENDER", "PREMIUM")) continue
                if (txCfg.affectsProfit || raw.contains("DIVIDEND") || raw.contains("INTEREST") || raw.contains("BONUS") || raw.contains("SURVIVAL") || raw.contains("COUPON") || raw.contains("RENT")) {
                    if (result.none { it.first == raw }) result.add(Triple(raw, txCfg.displayName, txCfg.iconName))
                }
            }
        }
        if (includeExistingTransactions) {
            for (tx in transactions) {
                val raw = tx.rawType.uppercase(Locale.US)
                if (raw.contains("EMPLOYER") || raw.contains("EMPLOYEE") || raw in setOf("BUY", "SELL", "CONTRIBUTION", "DEPOSIT", "MATURITY", "PREMIUM")) continue
                if ((raw.contains("DIVIDEND") || raw.contains("INTEREST") || raw.contains("BONUS") || raw.contains("SURVIVAL") || raw.contains("COUPON") || raw.contains("RENT") || raw.contains("ROYALTY")) && result.none { it.first == raw }) {
                    result.add(Triple(raw, raw.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) }, "tag.fill"))
                }
            }
        }
        if (result.isEmpty()) result.add(Triple("DIVIDEND", "Dividend Received", "gift.fill"))
        return result
    }

    fun passiveTransactionTypes(
        category: CategoryEntity,
        assets: List<AssetEntity>,
        transactions: List<AssetTransactionEntity> = emptyList()
    ): Set<String> {
        val raw = category.passiveTransactionTypesRaw
            ?: return allowedPassiveTransactionTypes(category, assets, emptyList(), includeExistingTransactions = false)
                .map { it.first }.toSet()
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == EMPTY_PASSIVE_TYPES_SENTINEL) {
            return emptySet()
        }
        return trimmed.split("|||")
            .map { it.trim().uppercase(Locale.US) }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    fun isPassiveTransactionType(
        category: CategoryEntity,
        type: String,
        assets: List<AssetEntity> = emptyList(),
        transactions: List<AssetTransactionEntity> = emptyList(),
        precomputedActiveTypes: Set<String>? = null
    ): Boolean {
        val clean = type.trim().uppercase(Locale.US)
        if (clean.contains("EMPLOYER") || clean.contains("EMPLOYEE") || clean.contains("CONTRIBUTION") ||
            clean in setOf("BUY", "SELL", "DEPOSIT", "WITHDRAWAL", "MATURITY", "SURRENDER", "PREMIUM")
        ) return false
        val rawRule = category.passiveTransactionTypesRaw
        if (rawRule == null) {
            return KNOWN_DISTINCT_PASSIVE_TYPE_IDS.contains(clean) ||
                clean.contains("DIVIDEND") || clean.contains("INTEREST") || clean.contains("BONUS") ||
                clean.contains("SURVIVAL") || clean.contains("COUPON") || clean.contains("RENT") || clean.contains("ROYALTY")
        }
        val active = precomputedActiveTypes ?: passiveTransactionTypes(category, assets, transactions)
        if (active.isEmpty()) return false
        if (active.contains(clean)) return true
        if (KNOWN_DISTINCT_PASSIVE_TYPE_IDS.contains(clean)) return false
        return active.any { clean.contains(it) }
    }

    fun totalPortfolioNetworthINR(state: PortfolioState): Double {
        val assetsTotal = state.assets.sumOf { asset ->
            val cat = state.categoryFor(asset) ?: return@sumOf 0.0
            val rate = currentInrExchangeRate(cat, state.currencies)
            currentValueInINR(asset, cat, state.transactionsForAsset(asset.pk), rate)
        }
        val bankingTotal = BankingPortfolioIntegration.totalBankingAssetsINR(state)
        return assetsTotal + bankingTotal
    }

    // MARK: - Broker Allocation Breakdown

    data class BrokerAllocationAssetItem(
        val asset: AssetEntity,
        val value: Double
    )

    data class BrokerAllocationItem(
        val brokerName: String,
        val totalValue: Double,
        val assets: List<BrokerAllocationAssetItem>
    )

    private data class MutableBrokerLot(
        var remainingUnits: Double,
        val brokerPk: Long?,
        val brokerName: String?
    )

    fun brokerAllocation(
        state: PortfolioState,
        assets: List<AssetEntity>,
        isConversionActive: Boolean,
        rate: Double
    ): List<BrokerAllocationItem> {
        val factor = if (isConversionActive) rate else 1.0
        val brokerTotals = mutableMapOf<String, Double>()
        val brokerAssetsMap = mutableMapOf<String, MutableMap<Long, Pair<AssetEntity, Double>>>()

        for (asset in assets) {
            val cat = state.categoryFor(asset)
            val txs = state.transactionsForAsset(asset.pk)
            if (isSoldOff(asset, cat, txs)) continue

            val hType = asset.holdingType(cat)
            if (hType.isNonUnitized) {
                val value = currentValue(asset, cat, txs) * factor
                if (value <= 0.0) continue

                val resolvedBroker = state.brokerFor(asset)?.name?.takeIf { it.isNotBlank() }
                    ?: orderedTransactions(txs).lastOrNull { state.brokerFor(it)?.name?.isNotBlank() == true }
                        ?.let { state.brokerFor(it)?.name }
                    ?: asset.institutionName.takeIf { it.isNotBlank() }
                    ?: "Unassigned"

                brokerTotals[resolvedBroker] = (brokerTotals[resolvedBroker] ?: 0.0) + value
                val assetMap = brokerAssetsMap.getOrPut(resolvedBroker) { mutableMapOf() }
                val prev = assetMap[asset.pk]
                assetMap[asset.pk] = asset to ((prev?.second ?: 0.0) + value)
                continue
            }

            if (asset.currentPrice <= 0.0) continue
            val sortedTxs = orderedTransactions(txs)
            val lots = mutableListOf<MutableBrokerLot>()

            for (tx in sortedTxs) {
                when (tx.type) {
                    TransactionType.BUY -> {
                        if (tx.units <= 0.0) continue
                        lots.add(
                            MutableBrokerLot(
                                remainingUnits = tx.units,
                                brokerPk = tx.brokerPk,
                                brokerName = state.brokerFor(tx)?.name
                            )
                        )
                    }
                    TransactionType.SELL -> {
                        var unitsToSell = tx.units
                        if (unitsToSell <= 0.0) continue
                        val sellBrokerPk = tx.brokerPk
                        if (sellBrokerPk != null) {
                            for (lot in lots) {
                                if (unitsToSell <= 0.0) break
                                if (lot.remainingUnits > 0.0 && lot.brokerPk == sellBrokerPk) {
                                    val taken = minOf(unitsToSell, lot.remainingUnits)
                                    lot.remainingUnits -= taken
                                    unitsToSell -= taken
                                }
                            }
                        }
                        for (lot in lots) {
                            if (unitsToSell <= 0.0) break
                            if (lot.remainingUnits > 0.0) {
                                val taken = minOf(unitsToSell, lot.remainingUnits)
                                lot.remainingUnits -= taken
                                unitsToSell -= taken
                            }
                        }
                    }
                    TransactionType.DIVIDEND -> Unit
                }
            }

            val perAssetBrokerVal = mutableMapOf<String, Double>()
            val assetBrokerName = state.brokerFor(asset)?.name?.takeIf { it.isNotBlank() }
            for (lot in lots) {
                if (lot.remainingUnits > 0.000001) {
                    val value = lot.remainingUnits * asset.currentPrice * factor
                    if (value <= 0.0) continue
                    val bName = lot.brokerName?.takeIf { it.isNotBlank() }
                        ?: assetBrokerName
                        ?: "Unassigned"
                    perAssetBrokerVal[bName] = (perAssetBrokerVal[bName] ?: 0.0) + value
                }
            }

            for ((bName, value) in perAssetBrokerVal) {
                brokerTotals[bName] = (brokerTotals[bName] ?: 0.0) + value
                val assetMap = brokerAssetsMap.getOrPut(bName) { mutableMapOf() }
                val prev = assetMap[asset.pk]
                assetMap[asset.pk] = asset to ((prev?.second ?: 0.0) + value)
            }
        }

        return brokerTotals.entries
            .filter { it.value > 0.0 }
            .map { (bName, total) ->
                val items = (brokerAssetsMap[bName]?.values ?: emptyList())
                    .map { (asset, v) -> BrokerAllocationAssetItem(asset = asset, value = v) }
                    .sortedByDescending { it.value }
                BrokerAllocationItem(brokerName = bName, totalValue = total, assets = items)
            }
            .sortedByDescending { it.totalValue }
    }
}
