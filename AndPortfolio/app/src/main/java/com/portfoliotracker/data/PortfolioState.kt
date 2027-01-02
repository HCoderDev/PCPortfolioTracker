package com.portfoliotracker.data

import java.util.UUID

data class PortfolioState(
    val users: List<UserEntity> = emptyList(),
    val currencies: List<CurrencyEntity> = emptyList(),
    val categories: List<CategoryEntity> = emptyList(),
    val subCategories: List<SubCategoryEntity> = emptyList(),
    val assets: List<AssetEntity> = emptyList(),
    val brokers: List<BrokerEntity> = emptyList(),
    val transactions: List<AssetTransactionEntity> = emptyList(),
    val notes: List<AssetNoteEntity> = emptyList(),
    val appIdeaNotes: List<AppIdeaNoteEntity> = emptyList(),
    val reminders: List<AssetReminderEntity> = emptyList(),
    val stockValueAnalyses: List<StockValueAnalysisEntity> = emptyList(),
    val stockDcfAnalyses: List<StockDCFAnalysisEntity> = emptyList(),
    val buyDecisionHelpers: List<BuyDecisionHelperEntity> = emptyList(),
    val portfolioSnapshots: List<PortfolioSnapshotEntity> = emptyList(),
    val categorySnapshots: List<CategorySnapshotEntity> = emptyList(),
    val assetSnapshots: List<AssetSnapshotEntity> = emptyList(),
    val bankInstitutions: List<BankInstitutionEntity> = emptyList(),
    val bankAccounts: List<BankAccountEntity> = emptyList(),
    val bankTransactions: List<BankTransactionEntity> = emptyList(),
    val fixedDeposits: List<FixedDepositEntity> = emptyList(),
    val fdInterestTransactions: List<FDInterestTransactionEntity> = emptyList(),
    val fdMaturityInstructions: List<FDMaturityInstructionEntity> = emptyList(),
    val fdRenewalHistories: List<FDRenewalHistoryEntity> = emptyList(),
    val passiveIncomeEntries: List<PassiveIncomeEntryEntity> = emptyList(),
    val expenseCategories: List<ExpenseCategoryEntity> = emptyList(),
    val expenseEntries: List<ExpenseEntryEntity> = emptyList(),
    val creditCards: List<CreditCardEntity> = emptyList(),
    val creditCardTransactions: List<CreditCardTransactionEntity> = emptyList(),
    val isLoaded: Boolean = false
) {
    val categoriesByPk: Map<Long, CategoryEntity> by lazy { categories.associateBy { it.pk } }
    val subCategoriesByPk: Map<Long, SubCategoryEntity> by lazy { subCategories.associateBy { it.pk } }
    val assetsByPk: Map<Long, AssetEntity> by lazy { assets.associateBy { it.pk } }
    val brokersByPk: Map<Long, BrokerEntity> by lazy { brokers.associateBy { it.pk } }
    val valueAnalysesByAssetPk: Map<Long, StockValueAnalysisEntity> by lazy {
        val map = mutableMapOf<Long, StockValueAnalysisEntity>()
        val byPk = stockValueAnalyses.associateBy { it.pk }
        for (a in stockValueAnalyses) {
            a.assetPk?.let { map[it] = a }
        }
        for (asset in assets) {
            asset.valueAnalysisPk?.let { vPk ->
                byPk[vPk]?.let { map.putIfAbsent(asset.pk, it) }
            }
        }
        map
    }
    val dcfAnalysesByAssetPk: Map<Long, StockDCFAnalysisEntity> by lazy {
        val map = mutableMapOf<Long, StockDCFAnalysisEntity>()
        val byPk = stockDcfAnalyses.associateBy { it.pk }
        for (d in stockDcfAnalyses) {
            d.assetPk?.let { map[it] = d }
        }
        for (asset in assets) {
            asset.dcfAnalysisPk?.let { dPk ->
                byPk[dPk]?.let { map.putIfAbsent(asset.pk, it) }
            }
        }
        map
    }
    val institutionsByPk: Map<Long, BankInstitutionEntity> by lazy { bankInstitutions.associateBy { it.pk } }
    val bankAccountsByPk: Map<Long, BankAccountEntity> by lazy { bankAccounts.associateBy { it.pk } }
    val bankAccountsById: Map<UUID, BankAccountEntity> by lazy { bankAccounts.associateBy { it.id } }
    val fixedDepositsByPk: Map<Long, FixedDepositEntity> by lazy { fixedDeposits.associateBy { it.pk } }
    val fixedDepositsById: Map<UUID, FixedDepositEntity> by lazy { fixedDeposits.associateBy { it.id } }
    val creditCardsByPk: Map<Long, CreditCardEntity> by lazy { creditCards.associateBy { it.pk } }
    val creditCardsById: Map<UUID, CreditCardEntity> by lazy { creditCards.associateBy { it.id } }
    val expenseCategoriesByPk: Map<Long, ExpenseCategoryEntity> by lazy { expenseCategories.associateBy { it.pk } }

    fun categoryFor(asset: AssetEntity): CategoryEntity? = asset.categoryPk?.let { categoriesByPk[it] }
    fun subCategoryFor(asset: AssetEntity): SubCategoryEntity? = asset.subCategoryPk?.let { subCategoriesByPk[it] }
    fun brokerFor(asset: AssetEntity): BrokerEntity? = asset.brokerPk?.let { brokersByPk[it] }
    fun brokerFor(tx: AssetTransactionEntity): BrokerEntity? = tx.brokerPk?.let { brokersByPk[it] }
    fun holdingTypeFor(asset: AssetEntity): HoldingType = asset.holdingType(categoryFor(asset))
    fun taxCountryFor(asset: AssetEntity): TaxCountry = asset.taxCountry(categoryFor(asset))

    fun assetsForCategory(categoryPk: Long): List<AssetEntity> = assets.filter { it.categoryPk == categoryPk }
    fun subCategoriesForCategory(categoryPk: Long): List<SubCategoryEntity> = subCategories.filter { it.categoryPk == categoryPk }
    fun bankAccountsForCategory(categoryPk: Long): List<BankAccountEntity> = bankAccounts.filter { it.categoryPk == categoryPk }

    fun transactionsForAsset(assetPk: Long): List<AssetTransactionEntity> = transactions.filter { it.assetPk == assetPk }
    fun notesForAsset(assetPk: Long): List<AssetNoteEntity> = notes.filter { it.assetPk == assetPk }
    fun remindersForAsset(assetPk: Long): List<AssetReminderEntity> = reminders.filter { it.assetPk == assetPk }
    fun valueAnalysisForAsset(assetPk: Long): StockValueAnalysisEntity? = valueAnalysesByAssetPk[assetPk]
    fun dcfAnalysisForAsset(assetPk: Long): StockDCFAnalysisEntity? = dcfAnalysesByAssetPk[assetPk]
    fun buyHelperForAsset(assetPk: Long): BuyDecisionHelperEntity? = buyDecisionHelpers.firstOrNull { it.assetPk == assetPk }

    fun bankNameFor(account: BankAccountEntity): String =
        account.bankName(account.institutionPk?.let { institutionsByPk[it] })

    fun displayTitleFor(account: BankAccountEntity): String =
        account.displayTitle(account.institutionPk?.let { institutionsByPk[it] })

    fun transactionsForBankAccount(accountPk: Long): List<BankTransactionEntity> =
        bankTransactions.filter { it.accountPk == accountPk }

    fun fixedDepositsForAccount(accountPk: Long): List<FixedDepositEntity> =
        fixedDeposits.filter { it.bankAccountPk == accountPk }

    fun creditCardsForAccount(accountPk: Long): List<CreditCardEntity> =
        creditCards.filter { it.bankAccountPk == accountPk }

    fun interestTransactionsForFD(fdPk: Long): List<FDInterestTransactionEntity> =
        fdInterestTransactions.filter { it.fixedDepositPk == fdPk }

    fun maturityInstructionsForFD(fdPk: Long): List<FDMaturityInstructionEntity> =
        fdMaturityInstructions.filter { it.fixedDepositPk == fdPk }

    fun renewalHistoriesForFD(fdPk: Long): List<FDRenewalHistoryEntity> =
        fdRenewalHistories.filter { it.sourceFDPk == fdPk }

    fun transactionsForCreditCard(cardPk: Long): List<CreditCardTransactionEntity> =
        creditCardTransactions.filter { it.creditCardPk == cardPk }

    fun categorySnapshotsFor(portfolioSnapshotPk: Long): List<CategorySnapshotEntity> =
        categorySnapshots.filter { it.portfolioSnapshotPk == portfolioSnapshotPk }

    fun assetSnapshotsFor(categorySnapshotPk: Long): List<AssetSnapshotEntity> =
        assetSnapshots.filter { it.categorySnapshotPk == categorySnapshotPk }
}
