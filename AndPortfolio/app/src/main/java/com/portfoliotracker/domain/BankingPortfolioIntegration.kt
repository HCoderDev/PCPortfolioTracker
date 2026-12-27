package com.portfoliotracker.domain

import com.portfoliotracker.data.*
import com.portfoliotracker.domain.Formatters.rounded
import java.math.BigDecimal
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale

enum class ConsolidatedPassiveIncomeCategory(val rawValue: String) {
    BANK_SAVINGS_INTEREST("Bank Savings Interest"),
    FD_INTEREST("FD Interest"),
    BOND_INTEREST("Bond Interest"),
    DIVIDEND_INCOME("Dividend Income"),
    REIT_DISTRIBUTIONS("REIT Distributions"),
    OTHER_INVESTMENT_INCOME("Other Investment Income")
}

data class ConsolidatedIncomeRecord(
    val id: String,
    val dateMillis: Long,
    val financialYear: String,
    val category: ConsolidatedPassiveIncomeCategory,
    val sourceName: String,
    val subtitle: String,
    val grossAmountINR: Double,
    val tdsAmountINR: Double,
    val netAmountINR: Double,
    val isBankingModuleEntry: Boolean
)

data class ExpenseCategoryBreakdown(
    val categoryName: String,
    val colorHex: String,
    val iconName: String,
    val amount: BigDecimal,
    val count: Int
)

data class MonthlySavingsMetric(
    val year: Int,
    val month: Int,
    val salaryIncome: Double,
    val expensesTotal: Double,
    val salaryCount: Int,
    val expenseCount: Int
) {
    val hasValidComparisonData: Boolean get() = salaryIncome > 0.0 && expenseCount > 0
    val netSavings: Double? get() = if (hasValidComparisonData) salaryIncome - expensesTotal else null
    val savingsPercentage: Double?
        get() = if (hasValidComparisonData && salaryIncome > 0.0) ((salaryIncome - expensesTotal) / salaryIncome) * 100.0 else null
}

data class YearlySavingsMetric(
    val year: Int,
    val totalSalaryInYear: Double,
    val totalExpensesInYear: Double,
    val coveredMonthCount: Int,
    val coveredSalary: Double,
    val coveredExpenses: Double,
    val monthlyMetrics: List<MonthlySavingsMetric>
) {
    val hasValidComparisonData: Boolean get() = coveredMonthCount > 0 && coveredSalary > 0.0
    val netSavings: Double? get() = if (hasValidComparisonData) coveredSalary - coveredExpenses else null
    val savingsPercentage: Double?
        get() = if (hasValidComparisonData) ((coveredSalary - coveredExpenses) / coveredSalary) * 100.0 else null
}

data class LifetimeSavingsSummary(
    val yearly: List<YearlySavingsMetric>,
    val coveredMonths: Int,
    val coveredSalary: Double,
    val coveredExpenses: Double,
    val overallPercentage: Double?
)

data class CustomRangeSavingsMetric(
    val coveredMonths: Int,
    val coveredSalary: Double,
    val coveredExpenses: Double,
    val rawSalary: Double,
    val rawExpenses: Double,
    val expenseCount: Int,
    val savingsPercentage: Double?
)

object BankingPortfolioIntegration {

    const val EXPENSE_TRACKING_START_YEAR = 2026
    const val EXPENSE_TRACKING_START_MONTH = 12

    fun activeBankAccounts(accounts: List<BankAccountEntity>): List<BankAccountEntity> =
        accounts.filter { it.status != BankAccountStatus.ARCHIVED }

    fun totalBankBalance(state: PortfolioState, accounts: List<BankAccountEntity> = state.bankAccounts, asOfMillis: Long? = null): BigDecimal {
        return accounts.filter { it.status != BankAccountStatus.ARCHIVED }
            .fold(BigDecimal.ZERO) { acc, bank ->
                acc.add(BankingCalculator.accountBalance(bank, state.transactionsForBankAccount(bank.pk), asOfMillis))
            }.rounded(2)
    }

    fun savingsBalance(state: PortfolioState, accounts: List<BankAccountEntity> = state.bankAccounts, asOfMillis: Long? = null): BigDecimal {
        return accounts.filter { it.status != BankAccountStatus.ARCHIVED && it.accountType != BankAccountType.CURRENT }
            .fold(BigDecimal.ZERO) { acc, bank ->
                acc.add(BankingCalculator.accountBalance(bank, state.transactionsForBankAccount(bank.pk), asOfMillis))
            }.rounded(2)
    }

    fun currentAccountBalance(state: PortfolioState, accounts: List<BankAccountEntity> = state.bankAccounts, asOfMillis: Long? = null): BigDecimal {
        return accounts.filter { it.status != BankAccountStatus.ARCHIVED && it.accountType == BankAccountType.CURRENT }
            .fold(BigDecimal.ZERO) { acc, bank ->
                acc.add(BankingCalculator.accountBalance(bank, state.transactionsForBankAccount(bank.pk), asOfMillis))
            }.rounded(2)
    }

    fun totalFDPrincipal(fixedDeposits: List<FixedDepositEntity>, asOfMillis: Long? = null): BigDecimal {
        return fixedDeposits.filter { fd ->
            if (asOfMillis != null) {
                val booked = fd.bookingDateMillis <= asOfMillis
                val closedAt = fd.closedAtMillis
                val stillOpen = closedAt == null || closedAt > asOfMillis
                booked && (if (fd.status.isOpen) stillOpen else (closedAt != null && closedAt > asOfMillis))
            } else fd.status.isOpen
        }.fold(BigDecimal.ZERO) { acc, fd -> acc.add(fd.principalAmount) }.rounded(2)
    }

    fun totalFDCurrentValue(state: PortfolioState, fixedDeposits: List<FixedDepositEntity> = state.fixedDeposits, asOfMillis: Long = System.currentTimeMillis()): BigDecimal {
        return fixedDeposits.fold(BigDecimal.ZERO) { acc, fd ->
            acc.add(BankingCalculator.currentFDValue(fd, state.interestTransactionsForFD(fd.pk), asOfMillis))
        }.rounded(2)
    }

    fun totalFDExpectedInterest(fixedDeposits: List<FixedDepositEntity>): BigDecimal {
        return fixedDeposits.filter { it.status.isOpen }
            .fold(BigDecimal.ZERO) { acc, fd -> acc.add(BankingCalculator.expectedTotalInterest(fd)) }
            .rounded(2)
    }

    fun totalCreditCardOutstanding(state: PortfolioState, cards: List<CreditCardEntity> = state.creditCards, asOfMillis: Long? = null): BigDecimal {
        return cards.filter { it.status != CreditCardStatus.CLOSED }
            .fold(BigDecimal.ZERO) { acc, card ->
                acc.add(BankingCalculator.outstandingBalance(card, state.transactionsForCreditCard(card.pk), asOfMillis))
            }.rounded(2)
    }

    fun totalBankingAssetsINR(
        state: PortfolioState,
        accounts: List<BankAccountEntity> = state.bankAccounts,
        fixedDeposits: List<FixedDepositEntity> = state.fixedDeposits,
        creditCards: List<CreditCardEntity> = state.creditCards,
        asOfMillis: Long? = null
    ): Double {
        val bank = totalBankBalance(state, accounts, asOfMillis)
        val fds = totalFDCurrentValue(state, fixedDeposits, asOfMillis ?: System.currentTimeMillis())
        val ccDues = totalCreditCardOutstanding(state, creditCards, asOfMillis)
        return bank.add(fds).subtract(ccDues).toDouble()
    }

    fun isValidBankPassiveIncome(entry: PassiveIncomeEntryEntity, state: PortfolioState): Boolean {
        val acc = entry.bankAccountPk?.let { state.bankAccountsByPk[it] }
        if (acc != null) {
            if (acc.isCashInHand || acc.accountType == BankAccountType.CASH) return false
            val linkedTxId = entry.linkedBankTransactionId
            if (linkedTxId != null) {
                val tx = state.transactionsForBankAccount(acc.pk).firstOrNull { it.id == linkedTxId }
                if (tx != null) {
                    val t = tx.transactionType
                    if (!(t.isInterestIncome || t == BankTransactionType.FD_CLOSURE || t == BankTransactionType.FD_RENEWAL)) {
                        return false
                    }
                }
            }
        }
        return true
    }

    fun validPassiveIncomeEntries(state: PortfolioState): List<PassiveIncomeEntryEntity> =
        state.passiveIncomeEntries.filter { isValidBankPassiveIncome(it, state) }

    fun totalInterestEarned(
        entries: List<PassiveIncomeEntryEntity>,
        financialYear: String? = null,
        useNetAfterTDS: Boolean = false,
        state: PortfolioState? = null
    ): BigDecimal {
        return entries.filter { e ->
            (state == null || isValidBankPassiveIncome(e, state)) &&
                (financialYear == null || e.financialYear == financialYear)
        }
            .fold(BigDecimal.ZERO) { acc, e -> acc.add(if (useNetAfterTDS) e.netAmount else e.grossAmount) }
            .rounded(2)
    }

    fun interestEarnedForAccount(
        account: BankAccountEntity,
        entries: List<PassiveIncomeEntryEntity>,
        financialYear: String? = null,
        state: PortfolioState? = null
    ): BigDecimal {
        return entries.filter { e ->
            (state == null || isValidBankPassiveIncome(e, state)) &&
                e.bankAccountPk == account.pk &&
                (financialYear == null || e.financialYear == financialYear)
        }
            .fold(BigDecimal.ZERO) { acc, it -> acc.add(it.grossAmount) }
            .rounded(2)
    }

    fun fdsMaturingWithin(days: Int, allFDs: List<FixedDepositEntity>, asOfMillis: Long = System.currentTimeMillis()): List<FixedDepositEntity> {
        return allFDs.filter { fd ->
            if (!fd.status.isOpen) return@filter false
            val diff = BankingCalculator.daysBetween(asOfMillis, fd.maturityDateMillis)
            diff in 0..days
        }.sortedBy { it.maturityDateMillis }
    }

    fun fdsAwaitingInstructions(allFDs: List<FixedDepositEntity>, asOfMillis: Long = System.currentTimeMillis()): List<FixedDepositEntity> {
        val calStart = Calendar.getInstance().apply {
            timeInMillis = asOfMillis
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return allFDs.filter { fd ->
            if (!fd.status.isOpen) return@filter false
            val matStart = Calendar.getInstance().apply {
                timeInMillis = fd.maturityDateMillis
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            fd.status == FDStatus.AWAITING_INSTRUCTIONS || matStart < calStart
        }.sortedBy { it.maturityDateMillis }
    }

    fun pendingScheduledPayouts(state: PortfolioState, asOfMillis: Long = System.currentTimeMillis()): List<Pair<FixedDepositEntity, FDScheduledPayout>> {
        val endOfToday = Calendar.getInstance().apply {
            timeInMillis = asOfMillis
            set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59)
        }.timeInMillis
        val results = mutableListOf<Pair<FixedDepositEntity, FDScheduledPayout>>()
        for (fd in state.fixedDeposits) {
            if (fd.status.isOpen && fd.interestType == FDInterestType.NON_CUMULATIVE && fd.payoutFrequency != FDPayoutFrequency.AT_MATURITY) {
                val schedule = BankingCalculator.periodicPayoutSchedule(fd, state.interestTransactionsForFD(fd.pk))
                for (item in schedule) {
                    if (!item.isPaid && item.dueDateMillis <= endOfToday) {
                        results.add(fd to item)
                    }
                }
            }
        }
        return results.sortedBy { it.second.dueDateMillis }
    }

    fun classifyAssetTransaction(tx: AssetTransactionEntity, asset: AssetEntity?, category: CategoryEntity?): ConsolidatedPassiveIncomeCategory {
        val raw = tx.rawType.uppercase(Locale.US)
        val catName = (category?.name ?: "").lowercase(Locale.US)
        val assetName = (asset?.name ?: "").lowercase(Locale.US)
        val hType = asset?.holdingType(category)

        if (catName.contains("reit") || catName.contains("invit") || assetName.contains("reit") || assetName.contains("invit")) {
            return ConsolidatedPassiveIncomeCategory.REIT_DISTRIBUTIONS
        }
        if (raw.contains("COUPON") || catName.contains("bond") || catName.contains("ncd") || catName.contains("debenture")) {
            return ConsolidatedPassiveIncomeCategory.BOND_INTEREST
        }
        if (raw.contains("DIVIDEND") || (tx.type == TransactionType.DIVIDEND && !raw.contains("INTEREST"))) {
            return ConsolidatedPassiveIncomeCategory.DIVIDEND_INCOME
        }
        if (raw.contains("INTEREST")) {
            return when (hType) {
                HoldingType.FIXED_DEPOSIT -> ConsolidatedPassiveIncomeCategory.FD_INTEREST
                HoldingType.BANK_BALANCE -> ConsolidatedPassiveIncomeCategory.BANK_SAVINGS_INTEREST
                else -> ConsolidatedPassiveIncomeCategory.BOND_INTEREST
            }
        }
        return ConsolidatedPassiveIncomeCategory.OTHER_INVESTMENT_INCOME
    }

    fun isTransactionTypeAllowed(
        tx: AssetTransactionEntity,
        asset: AssetEntity?,
        category: CategoryEntity?,
        prefs: AppPreferences
    ): Boolean {
        val raw = tx.rawType.trim().uppercase(Locale.US)
        val hType = asset?.holdingType(category)
        if (hType == HoldingType.EPF) return prefs.passiveIncludeEpfIncome
        val catName = category?.name?.lowercase(Locale.US) ?: ""
        if (catName.contains("epf") || catName.contains("provident")) return prefs.passiveIncludeEpfIncome

        if (raw.contains("DIVIDEND") || tx.type == TransactionType.DIVIDEND) {
            return prefs.passiveIncludeDividends
        }
        if (raw.contains("INTEREST")) {
            return prefs.passiveIncludeInterest
        }
        if (raw.contains("COUPON") || raw.contains("BONUS") || raw.contains("SURVIVAL") ||
            raw.contains("RENT") || raw.contains("ROYALTY")
        ) {
            return prefs.passiveIncludeBenefitsAndOther
        }
        return prefs.passiveIncludeBenefitsAndOther
    }

    fun isBankIncomeEntryAllowed(entry: PassiveIncomeEntryEntity, prefs: AppPreferences): Boolean {
        return when (entry.incomeType) {
            BankIncomeType.SAVINGS_INTEREST, BankIncomeType.OTHER_BANK_INTEREST ->
                prefs.passiveIncludeBankSavingsInterest
            BankIncomeType.FD_INTEREST,
            BankIncomeType.MONTHLY_FD_INTEREST,
            BankIncomeType.QUARTERLY_FD_INTEREST,
            BankIncomeType.HALF_YEARLY_FD_INTEREST ->
                prefs.passiveIncludeBankPeriodicFdInterest
            BankIncomeType.MATURITY_INTEREST ->
                prefs.passiveIncludeBankMaturityFdInterest
        }
    }

    fun ignoredGlobalTypeLabels(prefs: AppPreferences): List<String> = buildList {
        if (!prefs.passiveIncludeDividends) add("Dividends")
        if (!prefs.passiveIncludeInterest) add("Interest")
        if (!prefs.passiveIncludeEpfIncome) add("EPF Payouts")
        if (!prefs.passiveIncludeBenefitsAndOther) add("Coupons & Benefits")
        if (!prefs.passiveIncludeBankSavingsInterest) add("Bank Savings Int.")
        if (!prefs.passiveIncludeBankPeriodicFdInterest) add("Periodic FD Int.")
        if (!prefs.passiveIncludeBankMaturityFdInterest) add("Maturity FD Int.")
    }

    fun consolidatedIncomeRecords(
        state: PortfolioState,
        prefs: AppPreferences = AppPreferences()
    ): List<ConsolidatedIncomeRecord> {
        val records = ArrayList<ConsolidatedIncomeRecord>(
            state.passiveIncomeEntries.size + minOf(state.transactions.size, 128)
        )
        val categoryRateCache = HashMap<Long, Double>()
        val categoryActiveTypesCache = HashMap<Long, Set<String>>()

        for (entry in state.passiveIncomeEntries) {
            if (!isValidBankPassiveIncome(entry, state)) continue
            if (!isBankIncomeEntryAllowed(entry, prefs)) continue
            val cat = if (entry.incomeType.categoryBucket == "FD Interest")
                ConsolidatedPassiveIncomeCategory.FD_INTEREST else ConsolidatedPassiveIncomeCategory.BANK_SAVINGS_INTEREST
            val acc = entry.bankAccountPk?.let { state.bankAccountsByPk[it] }
            val source = entry.linkedFDNameSnapshot ?: acc?.let { state.displayTitleFor(it) } ?: entry.bankName
            records.add(
                ConsolidatedIncomeRecord(
                    id = "bank-${entry.id}",
                    dateMillis = entry.creditDateMillis,
                    financialYear = entry.financialYear,
                    category = cat,
                    sourceName = source,
                    subtitle = "${entry.bankName} · ${entry.incomeType.rawValue}",
                    grossAmountINR = entry.grossAmount.toDouble(),
                    tdsAmountINR = entry.tdsAmount.toDouble(),
                    netAmountINR = entry.netAmount.toDouble(),
                    isBankingModuleEntry = true
                )
            )
        }

        for (tx in state.transactions) {
            val raw = tx.rawType.uppercase(Locale.US)
            if (raw.contains("EMPLOYER") || raw.contains("EMPLOYEE") || raw.contains("CONTRIBUTION") ||
                raw in setOf("BUY", "SELL", "DEPOSIT", "WITHDRAWAL", "MATURITY", "SURRENDER", "PREMIUM")
            ) continue

            val asset = tx.assetPk?.let { state.assetsByPk[it] }
            val category = asset?.let { state.categoryFor(it) }
            val hType = asset?.holdingType(category)
            if (hType == HoldingType.BANK_BALANCE && !raw.contains("INTEREST")) continue
            if (hType?.isNonUnitized == true && tx.config(hType).closesAsset) continue

            val isPassive = if (category != null) {
                val activeTypes = if (category.passiveTransactionTypesRaw != null) {
                    categoryActiveTypesCache.getOrPut(category.pk) {
                        PortfolioMetrics.passiveTransactionTypes(category, emptyList(), emptyList())
                    }
                } else null
                PortfolioMetrics.isPassiveTransactionType(category, tx.rawType, precomputedActiveTypes = activeTypes) ||
                    (tx.type == TransactionType.DIVIDEND &&
                        PortfolioMetrics.isPassiveTransactionType(category, "DIVIDEND", precomputedActiveTypes = activeTypes))
            } else {
                raw.contains("DIVIDEND") || raw.contains("INTEREST") || raw.contains("COUPON") ||
                    raw.contains("BONUS") || raw.contains("SURVIVAL") || raw.contains("RENT") ||
                    raw.contains("ROYALTY") || tx.type == TransactionType.DIVIDEND
            }
            if (!isPassive) continue
            if (!isTransactionTypeAllowed(tx, asset, category, prefs)) continue

            val rate = when {
                category == null -> 1.0
                category.currencyCode == "INR" -> 1.0
                else -> tx.inrExchangeRate ?: categoryRateCache.getOrPut(category.pk) {
                    PortfolioMetrics.currentInrExchangeRate(category, state.currencies)
                }
            }
            val cfg = tx.config(hType)
            val rawAmt = if (tx.units > 0 && tx.type == TransactionType.DIVIDEND && cfg.isUnitBased) tx.units * tx.pricePerUnit else tx.amount(hType)
            val amtINR = rawAmt * rate

            records.add(
                ConsolidatedIncomeRecord(
                    id = "asset-${tx.pk}",
                    dateMillis = tx.dateMillis,
                    financialYear = BankingCalculator.indianFinancialYear(tx.dateMillis),
                    category = classifyAssetTransaction(tx, asset, category),
                    sourceName = asset?.name ?: "Investment",
                    subtitle = "${category?.name ?: "General"} · ${tx.rawType}",
                    grossAmountINR = amtINR,
                    tdsAmountINR = 0.0,
                    netAmountINR = amtINR,
                    isBankingModuleEntry = false
                )
            )
        }
        return records.sortedByDescending { it.dateMillis }
    }

    // MARK: - Expense Analytics

    fun monthlyExpenses(entries: List<ExpenseEntryEntity>, year: Int, month: Int): List<ExpenseEntryEntity> {
        val cal = Calendar.getInstance()
        return entries.filter {
            cal.timeInMillis = it.expenseDateMillis
            cal.get(Calendar.YEAR) == year && (cal.get(Calendar.MONTH) + 1) == month
        }.sortedByDescending { it.expenseDateMillis }
    }

    fun yearlyExpenses(entries: List<ExpenseEntryEntity>, year: Int): List<ExpenseEntryEntity> {
        val cal = Calendar.getInstance()
        return entries.filter {
            cal.timeInMillis = it.expenseDateMillis
            cal.get(Calendar.YEAR) == year
        }.sortedByDescending { it.expenseDateMillis }
    }

    fun decadelyExpenses(entries: List<ExpenseEntryEntity>, startYear: Int = EXPENSE_TRACKING_START_YEAR): List<ExpenseEntryEntity> {
        val endYear = startYear + 9
        val cal = Calendar.getInstance()
        return entries.filter {
            cal.timeInMillis = it.expenseDateMillis
            val y = cal.get(Calendar.YEAR)
            y in startYear..endYear
        }.sortedByDescending { it.expenseDateMillis }
    }

    fun totalExpenseAmount(entries: List<ExpenseEntryEntity>): BigDecimal =
        entries.fold(BigDecimal.ZERO) { acc, it -> acc.add(it.amount) }.rounded(2)

    fun expenseBreakdownByCategory(entries: List<ExpenseEntryEntity>, categoriesByPk: Map<Long, ExpenseCategoryEntity>): List<ExpenseCategoryBreakdown> {
        data class Acc(val colorHex: String, val iconName: String, var amount: BigDecimal, var count: Int)
        val map = mutableMapOf<String, Acc>()
        for (e in entries) {
            val cat = e.expenseCategoryPk?.let { categoriesByPk[it] }
            val name = cat?.name ?: "Uncategorized"
            val hex = cat?.colorHex ?: "8E8E93"
            val icon = cat?.iconName ?: "tag.fill"
            val cur = map.getOrPut(name) { Acc(hex, icon, BigDecimal.ZERO, 0) }
            cur.amount = cur.amount.add(e.amount)
            cur.count++
        }
        return map.map { (name, acc) ->
            ExpenseCategoryBreakdown(name, acc.colorHex, acc.iconName, acc.amount.rounded(2), acc.count)
        }.sortedByDescending { it.amount }
    }

    fun expenseBreakdownBySource(entries: List<ExpenseEntryEntity>): List<Triple<ExpensePaymentSource, BigDecimal, Int>> {
        return ExpensePaymentSource.values().mapNotNull { src ->
            val matching = entries.filter { it.paymentSource == src }
            if (matching.isEmpty()) null
            else Triple(src, matching.fold(BigDecimal.ZERO) { a, b -> a.add(b.amount) }.rounded(2), matching.size)
        }
    }

    fun yearlyMonthlySpendSeries(entries: List<ExpenseEntryEntity>, year: Int): List<Triple<Int, String, Double>> {
        val shortMonths = DateFormatSymbols(Locale.US).shortMonths
        val startM = if (year == EXPENSE_TRACKING_START_YEAR) EXPENSE_TRACKING_START_MONTH else 1
        val cal = Calendar.getInstance()
        return (startM..12).map { m ->
            val sum = entries.filter {
                cal.timeInMillis = it.expenseDateMillis
                cal.get(Calendar.YEAR) == year && (cal.get(Calendar.MONTH) + 1) == m
            }.fold(BigDecimal.ZERO) { a, b -> a.add(b.amount) }
            Triple(m, shortMonths[m - 1], sum.toDouble())
        }
    }

    fun decadelyYearlySpendSeries(entries: List<ExpenseEntryEntity>, startYear: Int = EXPENSE_TRACKING_START_YEAR): List<Triple<Int, String, Double>> {
        val cal = Calendar.getInstance()
        return (startYear..(startYear + 9)).map { yr ->
            val sum = entries.filter {
                cal.timeInMillis = it.expenseDateMillis
                cal.get(Calendar.YEAR) == yr
            }.fold(BigDecimal.ZERO) { a, b -> a.add(b.amount) }
            Triple(yr, yr.toString(), sum.toDouble())
        }
    }

    fun monthlySavingsMetric(
        year: Int,
        month: Int,
        bankTransactions: List<BankTransactionEntity>,
        expenseEntries: List<ExpenseEntryEntity>
    ): MonthlySavingsMetric {
        val cal = Calendar.getInstance()
        var salSum = 0.0
        var salCnt = 0
        for (tx in bankTransactions) {
            if (!tx.isSalaryCredit) continue
            cal.timeInMillis = tx.transactionDateMillis
            if (cal.get(Calendar.YEAR) == year && (cal.get(Calendar.MONTH) + 1) == month) {
                salSum += tx.amount.toDouble()
                salCnt++
            }
        }
        var expSum = 0.0
        var expCnt = 0
        for (exp in expenseEntries) {
            cal.timeInMillis = exp.expenseDateMillis
            if (cal.get(Calendar.YEAR) == year && (cal.get(Calendar.MONTH) + 1) == month) {
                expSum += exp.amount.toDouble()
                expCnt++
            }
        }
        return MonthlySavingsMetric(year, month, salSum, expSum, salCnt, expCnt)
    }

    fun yearlySavingsMetric(
        year: Int,
        bankTransactions: List<BankTransactionEntity>,
        expenseEntries: List<ExpenseEntryEntity>
    ): YearlySavingsMetric {
        val cal = Calendar.getInstance()
        val salByM = HashMap<Int, Pair<Double, Int>>()
        val expByM = HashMap<Int, Pair<Double, Int>>()
        for (tx in bankTransactions) {
            if (!tx.isSalaryCredit) continue
            cal.timeInMillis = tx.transactionDateMillis
            if (cal.get(Calendar.YEAR) == year) {
                val m = cal.get(Calendar.MONTH) + 1
                val cur = salByM[m] ?: (0.0 to 0)
                salByM[m] = (cur.first + tx.amount.toDouble()) to (cur.second + 1)
            }
        }
        for (exp in expenseEntries) {
            cal.timeInMillis = exp.expenseDateMillis
            if (cal.get(Calendar.YEAR) == year) {
                val m = cal.get(Calendar.MONTH) + 1
                val cur = expByM[m] ?: (0.0 to 0)
                expByM[m] = (cur.first + exp.amount.toDouble()) to (cur.second + 1)
            }
        }
        val months = ArrayList<MonthlySavingsMetric>(12)
        var totalSal = 0.0; var totalExp = 0.0
        var covCount = 0; var covSal = 0.0; var covExp = 0.0
        for (m in 1..12) {
            val s = salByM[m] ?: (0.0 to 0)
            val e = expByM[m] ?: (0.0 to 0)
            val metric = MonthlySavingsMetric(year, m, s.first, e.first, s.second, e.second)
            months.add(metric)
            totalSal += s.first
            totalExp += e.first
            if (metric.hasValidComparisonData) {
                covCount++
                covSal += s.first
                covExp += e.first
            }
        }
        return YearlySavingsMetric(year, totalSal, totalExp, covCount, covSal, covExp, months)
    }

    fun lifetimeSavingsSummary(
        yearsRange: List<Int>,
        bankTransactions: List<BankTransactionEntity>,
        expenseEntries: List<ExpenseEntryEntity>
    ): LifetimeSavingsSummary {
        val cal = Calendar.getInstance()
        val allYears = yearsRange.toMutableSet()
        for (tx in bankTransactions) {
            if (!tx.isSalaryCredit) continue
            cal.timeInMillis = tx.transactionDateMillis
            allYears.add(cal.get(Calendar.YEAR))
        }
        for (exp in expenseEntries) {
            cal.timeInMillis = exp.expenseDateMillis
            allYears.add(cal.get(Calendar.YEAR))
        }
        val yearly = ArrayList<YearlySavingsMetric>(allYears.size)
        var totalCovMonths = 0
        var totalCovSalary = 0.0
        var totalCovExpenses = 0.0
        for (yr in allYears.sorted()) {
            val ym = yearlySavingsMetric(yr, bankTransactions, expenseEntries)
            yearly.add(ym)
            totalCovMonths += ym.coveredMonthCount
            totalCovSalary += ym.coveredSalary
            totalCovExpenses += ym.coveredExpenses
        }
        val overallPct = if (totalCovMonths > 0 && totalCovSalary > 0.0) {
            ((totalCovSalary - totalCovExpenses) / totalCovSalary) * 100.0
        } else null
        return LifetimeSavingsSummary(yearly, totalCovMonths, totalCovSalary, totalCovExpenses, overallPct)
    }

    fun customRangeSavingsMetric(
        startMillis: Long,
        endMillis: Long,
        bankTransactions: List<BankTransactionEntity>,
        expenseEntries: List<ExpenseEntryEntity>
    ): CustomRangeSavingsMetric {
        val start = Formatters.startOfDayMillis(minOf(startMillis, endMillis))
        val end = Formatters.endOfDayMillis(maxOf(startMillis, endMillis))
        val cal = Calendar.getInstance()
        val salBuckets = HashMap<Long, Double>()
        val expBuckets = HashMap<Long, Pair<Double, Int>>()
        var rawSal = 0.0
        var rawExp = 0.0
        var expCount = 0

        for (tx in bankTransactions) {
            if (!tx.isSalaryCredit || tx.transactionDateMillis !in start..end) continue
            cal.timeInMillis = tx.transactionDateMillis
            val key = cal.get(Calendar.YEAR) * 100L + (cal.get(Calendar.MONTH) + 1)
            val amt = tx.amount.toDouble()
            rawSal += amt
            salBuckets[key] = (salBuckets[key] ?: 0.0) + amt
        }
        for (exp in expenseEntries) {
            if (exp.expenseDateMillis !in start..end) continue
            cal.timeInMillis = exp.expenseDateMillis
            val key = cal.get(Calendar.YEAR) * 100L + (cal.get(Calendar.MONTH) + 1)
            val amt = exp.amount.toDouble()
            rawExp += amt
            expCount++
            val cur = expBuckets[key] ?: (0.0 to 0)
            expBuckets[key] = (cur.first + amt) to (cur.second + 1)
        }
        var covMonths = 0
        var covSal = 0.0
        var covExp = 0.0
        for ((k, sal) in salBuckets) {
            if (sal <= 0.0) continue
            val exp = expBuckets[k]
            if (exp != null && exp.second > 0) {
                covMonths++
                covSal += sal
                covExp += exp.first
            }
        }
        val pct = if (covMonths > 0 && covSal > 0.0) ((covSal - covExp) / covSal) * 100.0 else null
        return CustomRangeSavingsMetric(covMonths, covSal, covExp, rawSal, rawExp, expCount, pct)
    }
}
