package com.portfoliotracker.domain

import com.portfoliotracker.data.*
import kotlin.math.floor
import kotlin.math.max

enum class MergerTargetMode(val rawValue: String) {
    EXISTING("Existing Asset"),
    CREATE_NEW("New Company")
}

enum class FractionalShareHandling(val rawValue: String) {
    KEEP_EXACT("Keep Exact"),
    ROUND_DOWN_CASH_IN_LIEU("Round Down + Cash")
}

data class CompanyMergerRequest(
    val sourceAsset: AssetEntity,
    val targetMode: MergerTargetMode,
    val existingTargetAsset: AssetEntity?,
    val newTargetName: String = "",
    val newTargetTicker: String = "",
    val newTargetPrice: Double = 0.0,
    val newTargetCategory: CategoryEntity? = null,
    val mergerDateMillis: Long = System.currentTimeMillis(),
    val sourceShares: Double = 1.0,
    val targetShares: Double = 1.0,
    val fractionalHandling: FractionalShareHandling = FractionalShareHandling.KEEP_EXACT,
    val cashInLieuAmount: Double = 0.0,
    val migrateNotesAndReminders: Boolean = true,
    val addSourceAsAlias: Boolean = true,
    val appendAuditNoteToTransactions: Boolean = true,
    val createMergerSummaryNote: Boolean = true,
    val deleteSourceIfEmpty: Boolean = true
)

data class CompanyMergerPreview(
    val ratio: Double,
    val affectedTransactionsCount: Int,
    val remainingSourceTransactionsCount: Int,
    val sourceUnitsToMerge: Double,
    val sourceCostBasisToMerge: Double,
    val rawTargetUnitsReceived: Double,
    val wholeTargetUnitsReceived: Double,
    val fractionalRemainderUnits: Double,
    val estimatedCashInLieu: Double,
    val existingTargetUnits: Double,
    val existingTargetCostBasis: Double,
    val combinedTargetUnits: Double,
    val combinedTargetCostBasis: Double,
    val combinedAvgBuyPrice: Double,
    val notesToMigrateCount: Int,
    val remindersToMigrateCount: Int,
    val sourceCurrencyCode: String,
    val targetCurrencyCode: String,
    val hasCurrencyMismatch: Boolean,
    val targetDisplayName: String,
    val targetCMP: Double
)

data class CompanyMergerResult(
    val targetAssetPk: Long,
    val targetAssetName: String,
    val mergedTransactionsCount: Int,
    val migratedNotesCount: Int,
    val migratedRemindersCount: Int,
    val sourceDeleted: Boolean,
    val cashInLieuRecorded: Double,
    val summaryMessage: String
)

object CompanyMergerEngine {
    fun buildPreview(request: CompanyMergerRequest, state: PortfolioState): CompanyMergerPreview? {
        if (request.sourceShares <= 0.0 || request.targetShares <= 0.0) return null
        val src = request.sourceAsset
        val srcCat = state.categoryFor(src)

        val targetDisplayName: String
        val targetCurrencyCode: String
        val targetCMP: Double
        val existingTargetUnits: Double
        val existingTargetCostBasis: Double

        when (request.targetMode) {
            MergerTargetMode.EXISTING -> {
                val tgt = request.existingTargetAsset ?: return null
                if (tgt.pk == src.pk) return null
                val tgtCat = state.categoryFor(tgt)
                val tgtTxs = state.transactionsForAsset(tgt.pk)
                targetDisplayName = tgt.name
                targetCurrencyCode = tgtCat?.currencyCode ?: "INR"
                targetCMP = tgt.currentPrice
                existingTargetUnits = PortfolioMetrics.totalUnits(tgt, tgtCat, tgtTxs)
                existingTargetCostBasis = PortfolioMetrics.investedValue(tgt, tgtCat, tgtTxs)
            }
            MergerTargetMode.CREATE_NEW -> {
                val cleanName = request.newTargetName.trim()
                if (cleanName.isEmpty()) return null
                targetDisplayName = cleanName
                targetCurrencyCode = (request.newTargetCategory ?: srcCat)?.currencyCode ?: "INR"
                targetCMP = max(0.0, request.newTargetPrice)
                existingTargetUnits = 0.0
                existingTargetCostBasis = 0.0
            }
        }

        val ratio = request.targetShares / request.sourceShares
        val cutoff = Formatters.endOfDayMillis(request.mergerDateMillis)
        val allSrcTxs = state.transactionsForAsset(src.pk)
        val affectedTxs = allSrcTxs.filter { it.dateMillis <= cutoff }
        val remainingTxs = allSrcTxs.filter { it.dateMillis > cutoff }

        val sourceUnitsToMerge = max(0.0, PortfolioMetrics.totalUnits(affectedTxs))
        val sourceCostBasisToMerge = max(0.0, PortfolioMetrics.investedValue(src, srcCat, affectedTxs))

        val rawTargetUnitsReceived = sourceUnitsToMerge * ratio
        val wholeTargetUnitsReceived = floor(rawTargetUnitsReceived + 0.0000001)
        val fractionalRemainderUnits = max(0.0, rawTargetUnitsReceived - wholeTargetUnitsReceived)

        val estimatedCashInLieu: Double
        val effectiveUnitsReceived: Double
        if (request.fractionalHandling == FractionalShareHandling.ROUND_DOWN_CASH_IN_LIEU && fractionalRemainderUnits > 0.000001) {
            effectiveUnitsReceived = wholeTargetUnitsReceived
            estimatedCashInLieu = if (request.cashInLieuAmount > 0.0) {
                request.cashInLieuAmount
            } else {
                fractionalRemainderUnits * targetCMP
            }
        } else {
            effectiveUnitsReceived = rawTargetUnitsReceived
            estimatedCashInLieu = 0.0
        }

        val combinedTargetUnits = existingTargetUnits + effectiveUnitsReceived
        val combinedTargetCostBasis = existingTargetCostBasis + sourceCostBasisToMerge
        val combinedAvgBuyPrice = if (combinedTargetUnits > 0.0) combinedTargetCostBasis / combinedTargetUnits else 0.0

        val sourceCurrencyCode = srcCat?.currencyCode ?: "INR"

        return CompanyMergerPreview(
            ratio = ratio,
            affectedTransactionsCount = affectedTxs.size,
            remainingSourceTransactionsCount = remainingTxs.size,
            sourceUnitsToMerge = sourceUnitsToMerge,
            sourceCostBasisToMerge = sourceCostBasisToMerge,
            rawTargetUnitsReceived = rawTargetUnitsReceived,
            wholeTargetUnitsReceived = wholeTargetUnitsReceived,
            fractionalRemainderUnits = fractionalRemainderUnits,
            estimatedCashInLieu = estimatedCashInLieu,
            existingTargetUnits = existingTargetUnits,
            existingTargetCostBasis = existingTargetCostBasis,
            combinedTargetUnits = combinedTargetUnits,
            combinedTargetCostBasis = combinedTargetCostBasis,
            combinedAvgBuyPrice = combinedAvgBuyPrice,
            notesToMigrateCount = if (request.migrateNotesAndReminders) state.notesForAsset(src.pk).size else 0,
            remindersToMigrateCount = if (request.migrateNotesAndReminders) state.remindersForAsset(src.pk).size else 0,
            sourceCurrencyCode = sourceCurrencyCode,
            targetCurrencyCode = targetCurrencyCode,
            hasCurrencyMismatch = sourceCurrencyCode != targetCurrencyCode,
            targetDisplayName = targetDisplayName,
            targetCMP = targetCMP
        )
    }
}
