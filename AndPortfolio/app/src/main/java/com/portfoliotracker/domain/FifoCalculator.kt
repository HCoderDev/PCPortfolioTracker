package com.portfoliotracker.domain

import com.portfoliotracker.data.AssetEntity
import com.portfoliotracker.data.AssetTransactionEntity
import com.portfoliotracker.data.CategoryEntity
import com.portfoliotracker.data.CurrencyEntity
import com.portfoliotracker.data.HoldingType
import com.portfoliotracker.data.TaxAssetType
import com.portfoliotracker.data.TaxCountry
import com.portfoliotracker.data.TransactionType
import java.util.Calendar
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

data class HoldingLot(
    val id: UUID = UUID.randomUUID(),
    val originalUnits: Double,
    val remainingUnits: Double,
    val buyPrice: Double,
    val dateMillis: Long
)

data class FifoResult(
    val realizedProfitLoss: Double,
    val lifetimeInvested: Double,
    val lifetimeRetrieved: Double,
    val holdings: List<HoldingLot>
)

data class HoldingLotINR(
    val id: UUID = UUID.randomUUID(),
    val originalUnits: Double,
    val remainingUnits: Double,
    val buyPrice: Double,
    val buyPriceINR: Double,
    val dateMillis: Long
)

data class FifoResultINR(
    val realizedProfitLoss: Double,
    val lifetimeInvested: Double,
    val lifetimeRetrieved: Double,
    val holdings: List<HoldingLotINR>
)

enum class TaxClassification(val rawValue: String) {
    STCG("STCG"),
    LTCG("LTCG"),
    SLAB("Slab Rate (Debt)")
}

data class FifoHoldingLot(
    val id: UUID = UUID.randomUUID(),
    val purchaseDateMillis: Long,
    val originalUnits: Double,
    val remainingUnits: Double,
    val buyPrice: Double,
    val buyPriceINR: Double,
    val taxCategory: TaxClassification,
    val taxRate: Double,
    val holdingAgeDays: Int,
    val currentPrice: Double,
    val currentPriceINR: Double
) {
    val unrealizedGain: Double get() = (currentPrice - buyPrice) * remainingUnits
    val unrealizedGainINR: Double get() = (currentPriceINR - buyPriceINR) * remainingUnits
}

data class FifoRealizedTrade(
    val id: UUID = UUID.randomUUID(),
    val sellDateMillis: Long,
    val buyDateMillis: Long,
    val units: Double,
    val buyPrice: Double,
    val buyPriceINR: Double,
    val sellPrice: Double,
    val sellPriceINR: Double,
    val taxCategory: TaxClassification,
    val taxRate: Double
) {
    val realizedGain: Double get() = (sellPrice - buyPrice) * units
    val realizedGainINR: Double get() = (sellPriceINR - buyPriceINR) * units
}

data class FifoTaxResult(
    val activeLots: List<FifoHoldingLot>,
    val realizedTradesCurrentFY: List<FifoRealizedTrade>
) {
    val totalUnrealizedSTCGGains: Double get() = activeLots.filter { it.taxCategory == TaxClassification.STCG }.sumOf { max(0.0, it.unrealizedGainINR) }
    val totalUnrealizedLTCGGains: Double get() = activeLots.filter { it.taxCategory == TaxClassification.LTCG }.sumOf { max(0.0, it.unrealizedGainINR) }
    val totalUnrealizedSlabGains: Double get() = activeLots.filter { it.taxCategory == TaxClassification.SLAB }.sumOf { max(0.0, it.unrealizedGainINR) }
    val totalUnrealizedTaxSTCG: Double get() = activeLots.filter { it.taxCategory == TaxClassification.STCG }.sumOf { max(0.0, it.unrealizedGainINR * it.taxRate) }
    val totalUnrealizedTaxLTCG: Double get() = activeLots.filter { it.taxCategory == TaxClassification.LTCG }.sumOf { max(0.0, it.unrealizedGainINR * it.taxRate) }
    val totalUnrealizedTaxSlab: Double get() = activeLots.filter { it.taxCategory == TaxClassification.SLAB }.sumOf { max(0.0, it.unrealizedGainINR * it.taxRate) }
    val totalUnrealizedTax: Double get() = totalUnrealizedTaxSTCG + totalUnrealizedTaxLTCG + totalUnrealizedTaxSlab

    val totalRealizedSTCGGains: Double get() = realizedTradesCurrentFY.filter { it.taxCategory == TaxClassification.STCG }.sumOf { it.realizedGainINR }
    val totalRealizedLTCGGains: Double get() = realizedTradesCurrentFY.filter { it.taxCategory == TaxClassification.LTCG }.sumOf { it.realizedGainINR }
    val totalRealizedSlabGains: Double get() = realizedTradesCurrentFY.filter { it.taxCategory == TaxClassification.SLAB }.sumOf { it.realizedGainINR }
    val totalRealizedTaxSTCG: Double get() = realizedTradesCurrentFY.filter { it.taxCategory == TaxClassification.STCG }.sumOf { max(0.0, it.realizedGainINR * it.taxRate) }
    val totalRealizedTaxLTCG: Double get() = realizedTradesCurrentFY.filter { it.taxCategory == TaxClassification.LTCG }.sumOf { max(0.0, it.realizedGainINR * it.taxRate) }
    val totalRealizedTaxSlab: Double get() = realizedTradesCurrentFY.filter { it.taxCategory == TaxClassification.SLAB }.sumOf { max(0.0, it.realizedGainINR * it.taxRate) }
    val totalRealizedTax: Double get() = totalRealizedTaxSTCG + totalRealizedTaxLTCG + totalRealizedTaxSlab
}

enum class BuyLotStatus(val rawValue: String) {
    FULLY_HELD("100% Held"),
    PARTIALLY_SOLD("Partially Sold"),
    FULLY_SOLD("Sold Out")
}

data class MatchedBuyLotInfo(
    val id: UUID = UUID.randomUUID(),
    val buyTxPk: Long,
    val buyDateMillis: Long,
    val sellDateMillis: Long,
    val unitsTaken: Double,
    val buyPrice: Double,
    val buyPriceINR: Double,
    val sellPrice: Double,
    val sellPriceINR: Double,
    val realizedGL: Double,
    val realizedGLINR: Double,
    val holdingDays: Int
) {
    val holdingDurationText: String get() = FifoCalculator.formattedHoldingDuration(holdingDays)
}

data class TransactionFifoDetail(
    val transactionPk: Long,
    val type: TransactionType,
    val dateMillis: Long,
    val units: Double,
    val pricePerUnit: Double,
    val pricePerUnitINR: Double,
    val amount: Double,
    val amountINR: Double,
    val remainingUnits: Double = 0.0,
    val soldUnits: Double = 0.0,
    val buyStatus: BuyLotStatus? = null,
    val activeHoldingDays: Int? = null,
    val activeHoldingDurationText: String? = null,
    val unrealizedGL: Double? = null,
    val unrealizedGLINR: Double? = null,
    val unrealizedGLPercent: Double? = null,
    val realizedGLForSoldUnits: Double? = null,
    val realizedGLForSoldUnitsINR: Double? = null,
    val realizedGLPercentForSoldUnits: Double? = null,
    val soldHoldingDurationText: String? = null,
    val realizedGLForSellTx: Double? = null,
    val realizedGLForSellTxINR: Double? = null,
    val realizedGLPercentForSellTx: Double? = null,
    val sellHoldingDurationText: String? = null,
    val matchedBuyLots: List<MatchedBuyLotInfo> = emptyList()
)

object FifoCalculator {

    private fun daysBetween(startMillis: Long, endMillis: Long): Int {
        return kotlin.math.round((endMillis - startMillis) / 86_400_000.0).toInt()
    }

    fun isInCurrentFinancialYear(dateMillis: Long): Boolean {
        val now = Calendar.getInstance()
        val curYear = now.get(Calendar.YEAR)
        val curMonth = now.get(Calendar.MONTH) + 1 // 1..12
        val fyStartYear = if (curMonth >= 4) curYear else curYear - 1
        val fyStart = Calendar.getInstance().apply {
            set(fyStartYear, Calendar.APRIL, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return dateMillis in fyStart..System.currentTimeMillis()
    }

    fun determineTaxClass(
        country: TaxCountry,
        assetType: TaxAssetType,
        buyDateMillis: Long,
        valuationDateMillis: Long,
        slabRate: Double,
        ltcgThresholdMonths: Int? = null
    ): Pair<TaxClassification, Double> {
        if (assetType == TaxAssetType.DEBT) return TaxClassification.SLAB to slabRate
        val days = daysBetween(buyDateMillis, valuationDateMillis)
        val thresholdMonths = ltcgThresholdMonths ?: when {
            country == TaxCountry.US -> 24
            assetType == TaxAssetType.EQUITY -> 12
            else -> 36
        }
        val thresholdDays = (thresholdMonths * 30.4375).toInt()
        return if (days > thresholdDays) TaxClassification.LTCG to 0.125 else TaxClassification.STCG to 0.20
    }

    private fun orderedTransactions(txs: List<AssetTransactionEntity>): List<AssetTransactionEntity> =
        txs.sortedWith(compareBy<AssetTransactionEntity> { it.dateMillis }.thenBy { it.createdAtMillis })

    fun calculateTax(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        currencies: List<CurrencyEntity>,
        slabRate: Double = 0.30
    ): FifoTaxResult {
        val customMonths = category?.ltcgMonths
        val rate = PortfolioMetrics.currentInrExchangeRate(category ?: CategoryEntity(name = "Temp", currencyCode = "INR"), currencies)
        val sortedTx = orderedTransactions(transactions)
        val taxCountry = asset.taxCountry(category)
        val taxAssetType = asset.taxAssetType
        val holdingType = asset.holdingType(category)

        data class Lot(val originalUnits: Double, var remainingUnits: Double, val buyPrice: Double, val buyRate: Double, val dateMillis: Long)
        val buyLots = mutableListOf<Lot>()
        val realizedTrades = mutableListOf<FifoRealizedTrade>()

        for (tx in sortedTx) {
            val txRate = tx.inrExchangeRate ?: rate
            when (tx.type) {
                TransactionType.BUY -> buyLots.add(Lot(tx.units, tx.units, tx.pricePerUnit, txRate, tx.dateMillis))
                TransactionType.SELL -> {
                    var unitsToSell = tx.units
                    val sellPrice = tx.pricePerUnit
                    for (lot in buyLots) {
                        if (unitsToSell <= 0) break
                        if (lot.remainingUnits > 0) {
                            val taken = min(unitsToSell, lot.remainingUnits)
                            val (taxClass, taxRateVal) = determineTaxClass(
                                country = taxCountry,
                                assetType = taxAssetType,
                                buyDateMillis = lot.dateMillis,
                                valuationDateMillis = tx.dateMillis,
                                slabRate = slabRate,
                                ltcgThresholdMonths = customMonths
                            )
                            if (isInCurrentFinancialYear(tx.dateMillis)) {
                                realizedTrades.add(
                                    FifoRealizedTrade(
                                        sellDateMillis = tx.dateMillis,
                                        buyDateMillis = lot.dateMillis,
                                        units = taken,
                                        buyPrice = lot.buyPrice,
                                        buyPriceINR = lot.buyPrice * lot.buyRate,
                                        sellPrice = sellPrice,
                                        sellPriceINR = sellPrice * txRate,
                                        taxCategory = taxClass,
                                        taxRate = taxRateVal
                                    )
                                )
                            }
                            lot.remainingUnits -= taken
                            unitsToSell -= taken
                        }
                    }
                }
                TransactionType.DIVIDEND -> {
                    if (isInCurrentFinancialYear(tx.dateMillis)) {
                        val divIncome = tx.amount(holdingType)
                        realizedTrades.add(
                            FifoRealizedTrade(
                                sellDateMillis = tx.dateMillis,
                                buyDateMillis = tx.dateMillis,
                                units = 0.0,
                                buyPrice = 0.0,
                                buyPriceINR = 0.0,
                                sellPrice = divIncome,
                                sellPriceINR = divIncome * txRate,
                                taxCategory = TaxClassification.SLAB,
                                taxRate = slabRate
                            )
                        )
                    }
                }
            }
        }

        val now = System.currentTimeMillis()
        val activeLots = if (holdingType.isNonUnitized) {
            emptyList()
        } else {
            buyLots.filter { it.remainingUnits > 0.000001 }.map { lot ->
                val (taxClass, taxRateVal) = determineTaxClass(
                    country = taxCountry,
                    assetType = taxAssetType,
                    buyDateMillis = lot.dateMillis,
                    valuationDateMillis = now,
                    slabRate = slabRate,
                    ltcgThresholdMonths = customMonths
                )
                FifoHoldingLot(
                    purchaseDateMillis = lot.dateMillis,
                    originalUnits = lot.originalUnits,
                    remainingUnits = lot.remainingUnits,
                    buyPrice = lot.buyPrice,
                    buyPriceINR = lot.buyPrice * lot.buyRate,
                    taxCategory = taxClass,
                    taxRate = taxRateVal,
                    holdingAgeDays = max(0, daysBetween(lot.dateMillis, now)),
                    currentPrice = asset.currentPrice,
                    currentPriceINR = asset.currentPrice * rate
                )
            }
        }

        return FifoTaxResult(activeLots = activeLots, realizedTradesCurrentFY = realizedTrades)
    }

    fun calculate(transactions: List<AssetTransactionEntity>, holdingType: HoldingType = HoldingType.INVESTMENT): FifoResult {
        val sortedTx = orderedTransactions(transactions)
        data class Lot(val originalUnits: Double, var remainingUnits: Double, val buyPrice: Double, val dateMillis: Long)
        val buyLots = mutableListOf<Lot>()
        var realizedPl = 0.0
        val lifetimeInvested = transactions.filter { it.type == TransactionType.BUY }.sumOf { it.amount(holdingType) }
        val lifetimeRetrieved = transactions.filter { it.type == TransactionType.SELL || it.type == TransactionType.DIVIDEND }.sumOf { it.amount(holdingType) }

        for (tx in sortedTx) {
            when (tx.type) {
                TransactionType.BUY -> buyLots.add(Lot(tx.units, tx.units, tx.pricePerUnit, tx.dateMillis))
                TransactionType.SELL -> {
                    var unitsToSell = tx.units
                    val sellPrice = tx.pricePerUnit
                    for (lot in buyLots) {
                        if (unitsToSell <= 0) break
                        if (lot.remainingUnits > 0) {
                            val taken = min(unitsToSell, lot.remainingUnits)
                            realizedPl += (sellPrice - lot.buyPrice) * taken
                            lot.remainingUnits -= taken
                            unitsToSell -= taken
                        }
                    }
                }
                TransactionType.DIVIDEND -> realizedPl += tx.amount(holdingType)
            }
        }

        val holdings = buyLots.filter { it.remainingUnits > 0.000001 }
            .map { HoldingLot(originalUnits = it.originalUnits, remainingUnits = it.remainingUnits, buyPrice = it.buyPrice, dateMillis = it.dateMillis) }
        return FifoResult(realizedPl, lifetimeInvested, lifetimeRetrieved, holdings)
    }

    fun calculateInINR(
        transactions: List<AssetTransactionEntity>,
        categoryExchangeRate: Double,
        holdingType: HoldingType = HoldingType.INVESTMENT
    ): FifoResultINR {
        val sortedTx = orderedTransactions(transactions)
        data class Lot(val originalUnits: Double, var remainingUnits: Double, val buyPrice: Double, val buyRate: Double, val dateMillis: Long)
        val buyLots = mutableListOf<Lot>()
        var realizedPl = 0.0

        val lifetimeInvested = transactions.filter { it.type == TransactionType.BUY }.sumOf {
            it.amount(holdingType) * (it.inrExchangeRate ?: categoryExchangeRate)
        }
        val lifetimeRetrieved = transactions.filter { it.type == TransactionType.SELL || it.type == TransactionType.DIVIDEND }.sumOf {
            it.amount(holdingType) * (it.inrExchangeRate ?: categoryExchangeRate)
        }

        for (tx in sortedTx) {
            val txRate = tx.inrExchangeRate ?: categoryExchangeRate
            when (tx.type) {
                TransactionType.BUY -> buyLots.add(Lot(tx.units, tx.units, tx.pricePerUnit, txRate, tx.dateMillis))
                TransactionType.SELL -> {
                    var unitsToSell = tx.units
                    val sellPrice = tx.pricePerUnit
                    for (lot in buyLots) {
                        if (unitsToSell <= 0) break
                        if (lot.remainingUnits > 0) {
                            val taken = min(unitsToSell, lot.remainingUnits)
                            val invested = lot.buyPrice * taken * lot.buyRate
                            val retrieved = sellPrice * taken * txRate
                            realizedPl += (retrieved - invested)
                            lot.remainingUnits -= taken
                            unitsToSell -= taken
                        }
                    }
                }
                TransactionType.DIVIDEND -> realizedPl += tx.amount(holdingType) * txRate
            }
        }

        val holdings = buyLots.filter { it.remainingUnits > 0.000001 }.map {
            HoldingLotINR(
                originalUnits = it.originalUnits,
                remainingUnits = it.remainingUnits,
                buyPrice = it.buyPrice,
                buyPriceINR = it.buyPrice * it.buyRate,
                dateMillis = it.dateMillis
            )
        }
        return FifoResultINR(realizedPl, lifetimeInvested, lifetimeRetrieved, holdings)
    }

    fun formattedHoldingDuration(days: Int): String {
        return when {
            days >= 365 -> {
                val yrs = days / 365
                val mos = (days % 365) / 30
                if (mos > 0) "$yrs yr $mos mo" else "$yrs yr"
            }
            days >= 30 -> {
                val mos = days / 30
                val remDays = days % 30
                if (remDays > 0 && mos < 3) "$mos mo $remDays d" else "$mos mo"
            }
            else -> "$days d"
        }
    }

    fun detailedFifoBreakdown(
        asset: AssetEntity,
        category: CategoryEntity?,
        transactions: List<AssetTransactionEntity>,
        currencies: List<CurrencyEntity>
    ): Map<Long, TransactionFifoDetail> {
        val categoryRate = PortfolioMetrics.currentInrExchangeRate(category ?: CategoryEntity(name = "Temp", currencyCode = "INR"), currencies)
        val sortedTx = orderedTransactions(transactions)
        val holdingType = asset.holdingType(category)

        data class InternalBuyLot(
            val txPk: Long,
            val buyDateMillis: Long,
            val buyPrice: Double,
            val buyPriceINR: Double,
            val originalUnits: Double,
            var remainingUnits: Double,
            val soldMatches: MutableList<MatchedBuyLotInfo> = mutableListOf()
        )

        val buyLots = mutableListOf<InternalBuyLot>()
        val sellMatchedLotsMap = mutableMapOf<Long, List<MatchedBuyLotInfo>>()

        for (tx in sortedTx) {
            val txRate = tx.inrExchangeRate ?: categoryRate
            when (tx.type) {
                TransactionType.BUY -> buyLots.add(
                    InternalBuyLot(
                        txPk = tx.pk,
                        buyDateMillis = tx.dateMillis,
                        buyPrice = tx.pricePerUnit,
                        buyPriceINR = tx.pricePerUnit * txRate,
                        originalUnits = tx.units,
                        remainingUnits = tx.units
                    )
                )
                TransactionType.SELL -> {
                    var unitsToSell = tx.units
                    val sellMatches = mutableListOf<MatchedBuyLotInfo>()
                    for (lot in buyLots) {
                        if (unitsToSell <= 0.000001) break
                        if (lot.remainingUnits > 0.000001) {
                            val taken = min(unitsToSell, lot.remainingUnits)
                            val daysHeld = max(0, daysBetween(lot.buyDateMillis, tx.dateMillis))
                            val sellPrice = tx.pricePerUnit
                            val sellPriceINR = tx.pricePerUnit * txRate
                            val rGL = (sellPrice - lot.buyPrice) * taken
                            val rGLINR = (sellPriceINR - lot.buyPriceINR) * taken
                            val match = MatchedBuyLotInfo(
                                buyTxPk = lot.txPk,
                                buyDateMillis = lot.buyDateMillis,
                                sellDateMillis = tx.dateMillis,
                                unitsTaken = taken,
                                buyPrice = lot.buyPrice,
                                buyPriceINR = lot.buyPriceINR,
                                sellPrice = sellPrice,
                                sellPriceINR = sellPriceINR,
                                realizedGL = rGL,
                                realizedGLINR = rGLINR,
                                holdingDays = daysHeld
                            )
                            sellMatches.add(match)
                            lot.soldMatches.add(match)
                            lot.remainingUnits -= taken
                            unitsToSell -= taken
                        }
                    }
                    sellMatchedLotsMap[tx.pk] = sellMatches
                }
                TransactionType.DIVIDEND -> Unit
            }
        }

        val result = mutableMapOf<Long, TransactionFifoDetail>()
        val buyLotsMap = buyLots.associateBy { it.txPk }
        val currentPrice = asset.currentPrice
        val currentPriceINR = currentPrice * categoryRate
        val today = System.currentTimeMillis()

        for (tx in sortedTx) {
            val txRate = tx.inrExchangeRate ?: categoryRate
            val priceINR = tx.pricePerUnit * txRate
            val amt = tx.amount(holdingType)
            val amtINR = amt * txRate

            when (tx.type) {
                TransactionType.BUY -> {
                    val lotState = buyLotsMap[tx.pk] ?: continue
                    val remUnits = max(0.0, lotState.remainingUnits)
                    val sUnits = max(0.0, tx.units - remUnits)
                    val status = when {
                        sUnits <= 0.000001 -> BuyLotStatus.FULLY_HELD
                        remUnits <= 0.000001 -> BuyLotStatus.FULLY_SOLD
                        else -> BuyLotStatus.PARTIALLY_SOLD
                    }
                    val ageDays = max(0, daysBetween(tx.dateMillis, today))
                    val activeDuration = formattedHoldingDuration(ageDays)
                    val uGL = if (remUnits > 0) (currentPrice - tx.pricePerUnit) * remUnits else 0.0
                    val uGLINR = if (remUnits > 0) (currentPriceINR - priceINR) * remUnits else 0.0
                    val uGLPct = if (remUnits > 0 && tx.pricePerUnit > 0) (uGL / (tx.pricePerUnit * remUnits)) * 100.0 else 0.0
                    val rGLSold = lotState.soldMatches.sumOf { it.realizedGL }
                    val rGLSoldINR = lotState.soldMatches.sumOf { it.realizedGLINR }
                    val costOfSold = tx.pricePerUnit * sUnits
                    val rGLSoldPct = if (sUnits > 0 && costOfSold > 0) (rGLSold / costOfSold) * 100.0 else 0.0
                    val soldHoldingStr = if (lotState.soldMatches.isNotEmpty()) {
                        val avgDays = lotState.soldMatches.sumOf { it.holdingDays } / lotState.soldMatches.size
                        "Held ${formattedHoldingDuration(avgDays)} before sale"
                    } else null

                    result[tx.pk] = TransactionFifoDetail(
                        transactionPk = tx.pk,
                        type = TransactionType.BUY,
                        dateMillis = tx.dateMillis,
                        units = tx.units,
                        pricePerUnit = tx.pricePerUnit,
                        pricePerUnitINR = priceINR,
                        amount = amt,
                        amountINR = amtINR,
                        remainingUnits = remUnits,
                        soldUnits = sUnits,
                        buyStatus = status,
                        activeHoldingDays = ageDays,
                        activeHoldingDurationText = activeDuration,
                        unrealizedGL = uGL,
                        unrealizedGLINR = uGLINR,
                        unrealizedGLPercent = uGLPct,
                        realizedGLForSoldUnits = rGLSold,
                        realizedGLForSoldUnitsINR = rGLSoldINR,
                        realizedGLPercentForSoldUnits = rGLSoldPct,
                        soldHoldingDurationText = soldHoldingStr
                    )
                }
                TransactionType.SELL -> {
                    val matches = sellMatchedLotsMap[tx.pk].orEmpty()
                    val rGL = matches.sumOf { it.realizedGL }
                    val rGLINR = matches.sumOf { it.realizedGLINR }
                    val costBasis = matches.sumOf { it.buyPrice * it.unitsTaken }
                    val rGLPct = if (costBasis > 0) (rGL / costBasis) * 100.0 else 0.0
                    val totalUnits = matches.sumOf { it.unitsTaken }
                    val weightedDays = if (totalUnits > 0) (matches.sumOf { it.holdingDays * it.unitsTaken } / totalUnits).toInt() else 0
                    val durationStr = if (matches.isNotEmpty()) "Held ${formattedHoldingDuration(weightedDays)}" else "N/A"

                    result[tx.pk] = TransactionFifoDetail(
                        transactionPk = tx.pk,
                        type = TransactionType.SELL,
                        dateMillis = tx.dateMillis,
                        units = tx.units,
                        pricePerUnit = tx.pricePerUnit,
                        pricePerUnitINR = priceINR,
                        amount = amt,
                        amountINR = amtINR,
                        realizedGLForSellTx = rGL,
                        realizedGLForSellTxINR = rGLINR,
                        realizedGLPercentForSellTx = rGLPct,
                        sellHoldingDurationText = durationStr,
                        matchedBuyLots = matches
                    )
                }
                TransactionType.DIVIDEND -> {
                    result[tx.pk] = TransactionFifoDetail(
                        transactionPk = tx.pk,
                        type = TransactionType.DIVIDEND,
                        dateMillis = tx.dateMillis,
                        units = tx.units,
                        pricePerUnit = tx.pricePerUnit,
                        pricePerUnitINR = priceINR,
                        amount = amt,
                        amountINR = amtINR
                    )
                }
            }
        }
        return result
    }
}
