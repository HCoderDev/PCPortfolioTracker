package com.portfoliotracker.data

import com.portfoliotracker.domain.TransactionTypeRegistry
import java.math.BigDecimal
import java.util.UUID

// MARK: - Core Portfolio Enums

enum class TaxAssetType(val rawValue: String, val displayName: String) {
    EQUITY("equity", "Equity (Stocks/MFs)"),
    DEBT("debt", "Debt/Fixed Income"),
    OTHER("other", "Other/Alternate");

    companion object {
        fun fromRaw(raw: String?): TaxAssetType =
            values().firstOrNull { it.rawValue.equals(raw, ignoreCase = true) } ?: EQUITY
    }
}

enum class TaxCountry(val rawValue: String) {
    INDIA("India"),
    US("United States");

    companion object {
        fun fromRaw(raw: String?): TaxCountry? =
            values().firstOrNull { it.rawValue.equals(raw, ignoreCase = true) }
    }
}

enum class HoldingType(val rawValue: String, val displayName: String) {
    INVESTMENT("investment", "Stocks / Mutual Funds"),
    BROKER_CASH("brokerCash", "Broker Cash Balance"),
    BANK_BALANCE("bankBalance", "Bank Balance"),
    FIXED_DEPOSIT("fixedDeposit", "Fixed Deposit / RD"),
    POST_OFFICE("postOffice", "Post Office Scheme (PPF/NSC/MIS)"),
    EPF("epf", "EPF / Provident Fund"),
    INSURANCE_ANNUITY("insuranceAnnuity", "LIC / Insurance / Annuity");

    val isNonUnitized: Boolean get() = this != INVESTMENT
    val isCashPosition: Boolean get() = this == BANK_BALANCE || this == BROKER_CASH

    companion object {
        fun fromRaw(raw: String?): HoldingType =
            values().firstOrNull { it.rawValue.equals(raw, ignoreCase = true) } ?: INVESTMENT
    }
}

enum class TransactionType(val rawValue: String) {
    BUY("BUY"),
    SELL("SELL"),
    DIVIDEND("DIVIDEND");

    companion object {
        fun fromRaw(raw: String?): TransactionType? =
            values().firstOrNull { it.rawValue.equals(raw, ignoreCase = true) }
    }
}

enum class BuyDecisionRating(val rawValue: String) {
    STRONG_BUY("Strong Buy"),
    BUY("Buy"),
    ACCUMULATE("Accumulate"),
    HOLD("Hold"),
    AVOID_SELL("Avoid / Sell")
}

enum class CashDirection(val rawValue: String, val displayName: String) {
    OUTFLOW("outflow", "Outflow (Invested)"),
    INFLOW("inflow", "Inflow (Payout)"),
    INTERNAL_ACCRUAL("internalAccrual", "Internal Accrual")
}

data class TransactionTypeConfig(
    val id: String,
    val rawType: String,
    val displayName: String,
    val iconName: String = "dollarsign.circle",
    val cashDirection: CashDirection,
    val affectsInvestedAmount: Boolean,
    val affectsAssetValue: Boolean,
    val affectsProfit: Boolean,
    val closesAsset: Boolean = false,
    val isUnitBased: Boolean = false,
    val notesPrompt: String? = null
)

data class InvestmentTypeConfig(
    val holdingType: HoldingType,
    val displayName: String,
    val defaultTransactionType: String,
    val isUnitized: Boolean,
    val allowedTransactions: List<TransactionTypeConfig>
)

data class CategoryCmpConfig(
    val isEnabled: Boolean = false,
    val providerName: String = "",
    val baseURL: String = "",
    val httpMethod: String = "GET",
    val headersJSON: String = "{}",
    val queryParamsJSON: String = "{}",
    val symbolPlaceholder: String = "{symbol}",
    val cmpJsonPath: String = "",
    val dateJsonPath: String = "",
    val currencyJsonPath: String = "",
    val dateFormat: String = "",
    val timeoutSeconds: Int = 15,
    val retryCount: Int = 1
) {
    companion object {
        val EMPTY = CategoryCmpConfig()
        val YAHOO_FINANCE = CategoryCmpConfig(
            isEnabled = true,
            providerName = "Yahoo Finance",
            baseURL = "https://query1.finance.yahoo.com/v8/finance/chart/{symbol}?range=1d&interval=1m",
            httpMethod = "GET",
            headersJSON = "{\n  \"User-Agent\": \"Mozilla/5.0\"\n}",
            queryParamsJSON = "{}",
            symbolPlaceholder = "{symbol}",
            cmpJsonPath = "chart.result[0].meta.regularMarketPrice",
            dateJsonPath = "chart.result[0].meta.regularMarketTime",
            currencyJsonPath = "chart.result[0].meta.currency",
            dateFormat = "",
            timeoutSeconds = 15,
            retryCount = 1
        )
        val MFAPI = CategoryCmpConfig(
            isEnabled = true,
            providerName = "MFAPI (Mutual Funds)",
            baseURL = "https://api.mfapi.in/mf/{symbol}/latest",
            httpMethod = "GET",
            headersJSON = "{}",
            queryParamsJSON = "{}",
            symbolPlaceholder = "{symbol}",
            cmpJsonPath = "data[0].nav",
            dateJsonPath = "data[0].date",
            currencyJsonPath = "",
            dateFormat = "dd-MM-yyyy",
            timeoutSeconds = 15,
            retryCount = 1
        )
    }
}

// MARK: - Banking Enums

enum class BankAccountType(val rawValue: String) {
    SAVINGS("Savings"),
    CURRENT("Current"),
    SALARY("Salary"),
    CASH("Cash in Hand"),
    OTHER("Other");

    companion object {
        fun fromRaw(raw: String?): BankAccountType =
            values().firstOrNull { it.rawValue == raw } ?: SAVINGS
    }
}

enum class BankAccountStatus(val rawValue: String) {
    ACTIVE("Active"),
    INACTIVE("Inactive"),
    ARCHIVED("Archived");

    companion object {
        fun fromRaw(raw: String?): BankAccountStatus =
            values().firstOrNull { it.rawValue == raw } ?: ACTIVE
    }
}

enum class InterestFrequency(val rawValue: String, val periodsPerYear: Int, val monthsPerPeriod: Int) {
    MONTHLY("Monthly", 12, 1),
    QUARTERLY("Quarterly", 4, 3),
    HALF_YEARLY("Half-yearly", 2, 6),
    YEARLY("Yearly", 1, 12);

    companion object {
        fun fromRaw(raw: String?): InterestFrequency =
            values().firstOrNull { it.rawValue == raw } ?: QUARTERLY
    }
}

enum class LedgerEntrySide(val rawValue: String, val signMultiplier: BigDecimal) {
    CREDIT("Credit", BigDecimal.ONE),
    DEBIT("Debit", BigDecimal(-1));

    companion object {
        fun fromRaw(raw: String?): LedgerEntrySide =
            values().firstOrNull { it.rawValue == raw } ?: CREDIT
    }
}

enum class BankTransactionType(val rawValue: String, val defaultSide: LedgerEntrySide) {
    OPENING_BALANCE("Opening Balance", LedgerEntrySide.CREDIT),
    DEPOSIT("Deposit", LedgerEntrySide.CREDIT),
    SALARY_CREDIT("Salary / Income Credit", LedgerEntrySide.CREDIT),
    DIVIDEND_CREDIT("Dividend / Payout Credit", LedgerEntrySide.CREDIT),
    REFUND_CASHBACK("Refund / Cashback", LedgerEntrySide.CREDIT),
    REIMBURSEMENT("Reimbursement", LedgerEntrySide.CREDIT),
    RENTAL_INCOME("Rental / Side Income", LedgerEntrySide.CREDIT),
    LOAN_PROCEEDS("Loan / Borrowed Credit", LedgerEntrySide.CREDIT),
    WITHDRAWAL("Withdrawal", LedgerEntrySide.DEBIT),
    UPI_TRANSFER("UPI / Online Transfer Out", LedgerEntrySide.DEBIT),
    BILL_UTILITY_PAYMENT("Bill / Utility Payment", LedgerEntrySide.DEBIT),
    CASH_SPEND("Cash Spend", LedgerEntrySide.DEBIT),
    ATM_CASH_WITHDRAWAL("ATM / Branch Cash Withdrawal", LedgerEntrySide.DEBIT),
    EMI_LOAN_PAYMENT("EMI / Loan Repayment", LedgerEntrySide.DEBIT),
    SUBSCRIPTION_PAYMENT("Subscription / Auto-Debit", LedgerEntrySide.DEBIT),
    INSURANCE_PREMIUM("Insurance Premium", LedgerEntrySide.DEBIT),
    TAX_PAYMENT("Tax / Advance Tax", LedgerEntrySide.DEBIT),
    INTEREST_CREDIT("Interest Credit", LedgerEntrySide.CREDIT),
    BANK_TRANSFER_IN("Bank Transfer In", LedgerEntrySide.CREDIT),
    BANK_TRANSFER_OUT("Bank Transfer Out", LedgerEntrySide.DEBIT),
    FD_CREATION("FD Creation", LedgerEntrySide.DEBIT),
    FD_CLOSURE("FD Closure", LedgerEntrySide.CREDIT),
    FD_INTEREST_PAYOUT("FD Interest Payout", LedgerEntrySide.CREDIT),
    FD_RENEWAL("FD Renewal", LedgerEntrySide.CREDIT),
    TDS_DEDUCTION("TDS Deduction", LedgerEntrySide.DEBIT),
    BANK_CHARGES("Bank Charges", LedgerEntrySide.DEBIT),
    INVESTMENT_OUTFLOW("Investment Outflow", LedgerEntrySide.DEBIT),
    INVESTMENT_REDEMPTION("Investment Redemption", LedgerEntrySide.CREDIT),
    CREDIT_CARD_BILL_PAYMENT("Credit Card Bill Payment", LedgerEntrySide.DEBIT),
    ADJUSTMENT("Adjustment", LedgerEntrySide.CREDIT);

    val isTransfer: Boolean get() = this == BANK_TRANSFER_IN || this == BANK_TRANSFER_OUT
    val isInterestIncome: Boolean get() = this == INTEREST_CREDIT || this == FD_INTEREST_PAYOUT
    val isInvestmentFlow: Boolean get() = this == INVESTMENT_OUTFLOW || this == INVESTMENT_REDEMPTION
    val canLinkAsExpense: Boolean
        get() = this == WITHDRAWAL || this == UPI_TRANSFER || this == BILL_UTILITY_PAYMENT ||
            this == CASH_SPEND || this == EMI_LOAN_PAYMENT || this == SUBSCRIPTION_PAYMENT ||
            this == INSURANCE_PREMIUM || this == TAX_PAYMENT || this == BANK_CHARGES ||
            this == ADJUSTMENT

    companion object {
        fun fromRaw(raw: String?): BankTransactionType =
            values().firstOrNull { it.rawValue == raw } ?: DEPOSIT

        fun manualCreditTypes(forCashAccount: Boolean): List<BankTransactionType> =
            if (forCashAccount) {
                listOf(DEPOSIT, SALARY_CREDIT, REFUND_CASHBACK, REIMBURSEMENT, RENTAL_INCOME, LOAN_PROCEEDS)
            } else {
                listOf(DEPOSIT, SALARY_CREDIT, INTEREST_CREDIT, DIVIDEND_CREDIT, REFUND_CASHBACK, REIMBURSEMENT, RENTAL_INCOME, LOAN_PROCEEDS, INVESTMENT_REDEMPTION)
            }

        fun manualDebitTypes(forCashAccount: Boolean): List<BankTransactionType> =
            if (forCashAccount) {
                listOf(CASH_SPEND, WITHDRAWAL, UPI_TRANSFER, BILL_UTILITY_PAYMENT, EMI_LOAN_PAYMENT, SUBSCRIPTION_PAYMENT, BANK_CHARGES)
            } else {
                listOf(WITHDRAWAL, UPI_TRANSFER, BILL_UTILITY_PAYMENT, ATM_CASH_WITHDRAWAL, CASH_SPEND, EMI_LOAN_PAYMENT, SUBSCRIPTION_PAYMENT, INSURANCE_PREMIUM, TAX_PAYMENT, TDS_DEDUCTION, BANK_CHARGES, INVESTMENT_OUTFLOW)
            }
    }
}

enum class CreditCardStatus(val rawValue: String) {
    ACTIVE("Active"),
    BLOCKED("Blocked"),
    CLOSED("Closed");

    companion object {
        fun fromRaw(raw: String?): CreditCardStatus =
            values().firstOrNull { it.rawValue == raw } ?: ACTIVE
    }
}

enum class CreditCardTransactionType(val rawValue: String, val outstandingSign: BigDecimal) {
    PURCHASE("Purchase", BigDecimal.ONE),
    FEE_OR_INTEREST("Fee / Interest", BigDecimal.ONE),
    BILL_PAYMENT("Bill Payment", BigDecimal(-1)),
    REFUND_OR_CASHBACK("Refund / Cashback", BigDecimal(-1)),
    ADJUSTMENT("Adjustment", BigDecimal.ONE);

    val canLinkAsExpense: Boolean get() = this == PURCHASE || this == FEE_OR_INTEREST

    companion object {
        fun fromRaw(raw: String?): CreditCardTransactionType =
            values().firstOrNull { it.rawValue == raw } ?: PURCHASE
    }
}

enum class ExpensePaymentSource(val rawValue: String) {
    CASH_IN_HAND("Cash in Hand"),
    BANK_ACCOUNT("Bank Account"),
    CREDIT_CARD("Credit Card");

    companion object {
        fun fromRaw(raw: String?): ExpensePaymentSource =
            values().firstOrNull { it.rawValue == raw } ?: CASH_IN_HAND
    }
}

enum class ExpensePeriodType(val rawValue: String) {
    MONTHLY("Monthly"),
    YEARLY("Yearly"),
    DECADELY("Decadely (10Y)")
}

enum class FDInterestType(val rawValue: String) {
    CUMULATIVE("Cumulative"),
    NON_CUMULATIVE("Non-Cumulative");

    companion object {
        fun fromRaw(raw: String?): FDInterestType =
            values().firstOrNull { it.rawValue == raw } ?: CUMULATIVE
    }
}

enum class DepositKind(val rawValue: String, val shortLabel: String) {
    FIXED_DEPOSIT("Fixed Deposit (FD)", "FD"),
    RECURRING_DEPOSIT("Recurring Deposit (RD)", "RD");

    companion object {
        fun fromRaw(raw: String?): DepositKind =
            values().firstOrNull { it.rawValue == raw } ?: FIXED_DEPOSIT
    }
}

enum class FDPayoutFrequency(val rawValue: String, val periodsPerYear: Int, val monthsPerPeriod: Int) {
    AT_MATURITY("At Maturity", 1, 0),
    MONTHLY("Monthly", 12, 1),
    QUARTERLY("Quarterly", 4, 3),
    HALF_YEARLY("Half-yearly", 2, 6),
    YEARLY("Yearly", 1, 12);

    companion object {
        fun fromRaw(raw: String?): FDPayoutFrequency =
            values().firstOrNull { it.rawValue == raw } ?: AT_MATURITY
    }
}

enum class FDCalculationConvention(val rawValue: String, val shortName: String) {
    INDIAN_QUARTERLY("Indian Bank Quarterly Compounding", "Indian Quarterly"),
    COMPOUND_ACTUAL_365("Compound Actual/365", "Actual/365"),
    COMPOUND_ACTUAL_ACTUAL("Compound Actual/Actual", "Actual/Actual"),
    SIMPLE_INTEREST("Simple Interest (Actual/365)", "Simple Interest");

    companion object {
        fun fromRaw(raw: String?): FDCalculationConvention =
            values().firstOrNull { it.rawValue == raw } ?: INDIAN_QUARTERLY
    }
}

enum class FDStatus(val rawValue: String) {
    ACTIVE("Active"),
    AWAITING_INSTRUCTIONS("Awaiting Instructions"),
    CLOSED("Closed"),
    PREMATURELY_CLOSED("Prematurely Closed"),
    RENEWED("Renewed");

    val isOpen: Boolean get() = this == ACTIVE || this == AWAITING_INSTRUCTIONS

    companion object {
        fun fromRaw(raw: String?): FDStatus =
            values().firstOrNull { it.rawValue == raw } ?: ACTIVE
    }
}

enum class FDInterestKind(val rawValue: String) {
    PERIODIC_PAYOUT("Periodic Payout"),
    CUMULATIVE_ACCRUAL("Cumulative Accrual"),
    MATURITY_INTEREST("Maturity Interest"),
    PREMATURE_CLOSURE_INTEREST("Premature Closure Interest");

    companion object {
        fun fromRaw(raw: String?): FDInterestKind =
            values().firstOrNull { it.rawValue == raw } ?: PERIODIC_PAYOUT
    }
}

enum class FDMaturityInstructionType(val rawValue: String, val subtitle: String) {
    CLOSE_FD("Close FD", "Return principal and accrued interest to linked bank account"),
    RENEW_PRINCIPAL_ONLY("Renew Principal Only", "Reinvest principal in a new FD; credit interest to bank account"),
    RENEW_PRINCIPAL_AND_INTEREST("Renew Principal + Interest", "Reinvest complete maturity value (principal + net interest) into a new FD"),
    MANUAL_DECISION("Manual Decision", "Defer decision and keep FD under Awaiting Instructions");

    companion object {
        fun fromRaw(raw: String?): FDMaturityInstructionType =
            values().firstOrNull { it.rawValue == raw } ?: CLOSE_FD
    }
}

enum class FDMaturityExecutionStatus(val rawValue: String) {
    PENDING("Pending"),
    CONFIRMED("Confirmed"),
    EXECUTED("Executed"),
    DEFERRED("Deferred");

    companion object {
        fun fromRaw(raw: String?): FDMaturityExecutionStatus =
            values().firstOrNull { it.rawValue == raw } ?: PENDING
    }
}

enum class FDRenewalType(val rawValue: String) {
    RENEW_PRINCIPAL_ONLY("Renew Principal Only"),
    RENEW_PRINCIPAL_AND_INTEREST("Renew Principal + Interest");

    companion object {
        fun fromRaw(raw: String?): FDRenewalType =
            values().firstOrNull { it.rawValue == raw } ?: RENEW_PRINCIPAL_ONLY
    }
}

enum class BankIncomeType(val rawValue: String) {
    SAVINGS_INTEREST("Savings Interest"),
    FD_INTEREST("FD Interest"),
    MONTHLY_FD_INTEREST("Monthly FD Interest"),
    QUARTERLY_FD_INTEREST("Quarterly FD Interest"),
    HALF_YEARLY_FD_INTEREST("Half-Yearly FD Interest"),
    MATURITY_INTEREST("Maturity Interest"),
    OTHER_BANK_INTEREST("Other Bank Interest");

    val categoryBucket: String
        get() = when (this) {
            SAVINGS_INTEREST, OTHER_BANK_INTEREST -> "Bank Savings Interest"
            FD_INTEREST, MONTHLY_FD_INTEREST, QUARTERLY_FD_INTEREST, HALF_YEARLY_FD_INTEREST, MATURITY_INTEREST -> "FD Interest"
        }

    companion object {
        fun fromRaw(raw: String?): BankIncomeType =
            values().firstOrNull { it.rawValue == raw } ?: SAVINGS_INTEREST
    }
}

enum class FDAlertUrgency(val rawValue: String) {
    ACTION_REQUIRED("Action Required"),
    NEAR_MATURITY("Near Maturity (0–7 Days)"),
    UPCOMING("Upcoming (8–30 Days)"),
    NORMAL("Normal (> 30 Days)"),
    CLOSED("Closed / Renewed")
}

// MARK: - Persistent Entity Models (27 SwiftData @Model equivalents)

data class UserEntity(
    val pk: Long = 0L,
    val ent: Int = 14,
    val opt: Int = 1,
    val username: String = "",
    val passwordHash: String = "dummy",
    val taxSlabRateRaw: Double? = 0.30,
    val birthDateRaw: String? = null,
    val fiGoalRaw: Double? = null,
    val fiMonthlySIPRaw: Double? = null,
    val fiReturnRateRaw: Double? = null,
    val fiInflationRateRaw: Double? = null,
    val fiSwrRaw: Double? = null
) {
    val taxSlabRate: Double get() = taxSlabRateRaw ?: 0.30
}

data class CurrencyEntity(
    val pk: Long = 0L,
    val ent: Int = 9,
    val opt: Int = 1,
    val code: String = "INR",
    val exchangeRate: Double = 1.0,
    val isDefault: Boolean = false
)

data class CategoryEntity(
    val pk: Long = 0L,
    val ent: Int = 7,
    val opt: Int = 1,
    val name: String = "",
    val currencyCode: String = "INR",
    val lastInrExchangeRate: Double? = null,
    val convertToInr: Boolean? = true,
    val isIndividualEquity: Boolean? = false,
    val isBank: Boolean? = false,
    val targetAllocation: Double? = 0.0,
    val ltcgThresholdMonths: Int? = 12,
    val passiveTransactionTypesRaw: String? = null,
    val cmpAutoUpdateEnabledRaw: Boolean? = false,
    val cmpProviderNameRaw: String? = null,
    val cmpBaseUrlRaw: String? = null,
    val cmpHttpMethodRaw: String? = "GET",
    val cmpHeadersJsonRaw: String? = null,
    val cmpQueryParamsJsonRaw: String? = null,
    val cmpSymbolPlaceholderRaw: String? = "{symbol}",
    val cmpJsonPathRaw: String? = null,
    val cmpDateJsonPathRaw: String? = null,
    val cmpCurrencyJsonPathRaw: String? = null,
    val cmpDateFormatRaw: String? = null,
    val cmpTimeoutSecondsRaw: Int? = 15,
    val cmpRetryCountRaw: Int? = 1
) {
    val isBankCategory: Boolean get() = isBank ?: false
    val isEquityCategory: Boolean get() = (isIndividualEquity ?: false) && !(isBank ?: false)
    val targetAllocationPercent: Double get() = targetAllocation ?: 0.0
    val isConvertToInr: Boolean get() = convertToInr ?: true

    val ltcgMonths: Int
        get() {
            val custom = ltcgThresholdMonths
            if (custom != null && custom > 0) return custom
            if (currencyCode == "USD" || name.contains("US", ignoreCase = true) || name.contains("Foreign", ignoreCase = true)) {
                return 24
            }
            return 12
        }

    val cmpConfig: CategoryCmpConfig
        get() = CategoryCmpConfig(
            isEnabled = cmpAutoUpdateEnabledRaw ?: false,
            providerName = cmpProviderNameRaw ?: "",
            baseURL = cmpBaseUrlRaw ?: "",
            httpMethod = cmpHttpMethodRaw ?: "GET",
            headersJSON = cmpHeadersJsonRaw ?: "{}",
            queryParamsJSON = cmpQueryParamsJsonRaw ?: "{}",
            symbolPlaceholder = cmpSymbolPlaceholderRaw ?: "{symbol}",
            cmpJsonPath = cmpJsonPathRaw ?: "",
            dateJsonPath = cmpDateJsonPathRaw ?: "",
            currencyJsonPath = cmpCurrencyJsonPathRaw ?: "",
            dateFormat = cmpDateFormatRaw ?: "",
            timeoutSeconds = cmpTimeoutSecondsRaw ?: 15,
            retryCount = cmpRetryCountRaw ?: 1
        )
}

data class SubCategoryEntity(
    val pk: Long = 0L,
    val ent: Int = 13,
    val opt: Int = 1,
    val name: String = "",
    val categoryPk: Long? = null,
    val targetAllocationRaw: Double? = 0.0
) {
    val targetAllocationPercent: Double get() = targetAllocationRaw ?: 0.0
}

data class AssetEntity(
    val pk: Long = 0L,
    val ent: Int = 1,
    val opt: Int = 1,
    val name: String = "",
    val currentPrice: Double = 0.0,
    val categoryPk: Long? = null,
    val subCategoryPk: Long? = null,
    val brokerPk: Long? = null,
    val valueAnalysisPk: Long? = null,
    val dcfAnalysisPk: Long? = null,
    val taxAssetTypeRaw: String? = "equity",
    val taxCountryRaw: String? = null,
    val holdingTypeRaw: String? = "investment",
    val isCompletedRaw: Boolean? = false,
    val interestRateRaw: Double? = null,
    val principalAmountRaw: Double? = null,
    val maturityDateRawMillis: Long? = null,
    val payoutFrequencyRaw: String? = null,
    val premiumAmountRaw: Double? = null,
    val premiumTermYearsRaw: Int? = null,
    val policyNumberRaw: String? = null,
    val institutionNameRaw: String? = null,
    val targetAllocationRaw: Double? = 0.0,
    val tickerRaw: String? = "",
    val externalCmpSymbolRaw: String? = "",
    val externalCmpDateRawMillis: Long? = null,
    val cmpLastRetrievedAtRawMillis: Long? = null,
    val lastUpdatedDateRawMillis: Long? = null,
    val aliasesRaw: String? = ""
) {
    val targetAllocationPercent: Double get() = targetAllocationRaw ?: 0.0
    val isCompleted: Boolean get() = isCompletedRaw ?: false
    val ticker: String get() = tickerRaw ?: ""
    val externalCmpSymbol: String get() = externalCmpSymbolRaw ?: ""
    val interestRate: Double get() = interestRateRaw ?: 0.0
    val principalAmount: Double get() = principalAmountRaw ?: 0.0
    val payoutFrequency: String get() = payoutFrequencyRaw ?: "cumulative"
    val premiumAmount: Double get() = premiumAmountRaw ?: 0.0
    val premiumTermYears: Int get() = premiumTermYearsRaw ?: 0
    val policyNumber: String get() = policyNumberRaw ?: ""
    val institutionName: String get() = institutionNameRaw ?: ""
    val taxAssetType: TaxAssetType get() = TaxAssetType.fromRaw(taxAssetTypeRaw)

    val aliases: List<String>
        get() = aliasesRaw?.split("|||")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()

    fun taxCountry(category: CategoryEntity?): TaxCountry {
        TaxCountry.fromRaw(taxCountryRaw)?.let { return it }
        return if (category?.currencyCode == "INR") TaxCountry.INDIA else TaxCountry.US
    }

    fun holdingType(category: CategoryEntity?): HoldingType {
        val rawParsed = HoldingType.values().firstOrNull { it.rawValue == holdingTypeRaw }
        if (rawParsed != null && rawParsed != HoldingType.INVESTMENT) return rawParsed
        val catName = category?.name?.lowercase() ?: ""
        return when {
            catName.contains("post office") || catName.contains("ppf") || catName.contains("nsc") -> HoldingType.POST_OFFICE
            catName.contains("bank") -> HoldingType.BANK_BALANCE
            catName.contains("fd") || catName.contains("fixed deposit") || catName.contains("rd") -> HoldingType.FIXED_DEPOSIT
            catName.contains("lic") || catName.contains("insurance") || catName.contains("annuity") -> HoldingType.INSURANCE_ANNUITY
            catName.contains("epf") || catName.contains("provident") || catName.contains("retirement") -> HoldingType.EPF
            else -> rawParsed ?: HoldingType.INVESTMENT
        }
    }
}

data class BrokerEntity(
    val pk: Long = 0L,
    val ent: Int = 6,
    val opt: Int = 1,
    val name: String = ""
)

data class AssetTransactionEntity(
    val pk: Long = 0L,
    val ent: Int = 5,
    val opt: Int = 1,
    val type: TransactionType = TransactionType.BUY,
    val units: Double = 0.0,
    val pricePerUnit: Double = 0.0,
    val dateMillis: Long = System.currentTimeMillis(),
    val createdAtMillis: Long = System.currentTimeMillis(),
    val assetPk: Long? = null,
    val brokerPk: Long? = null,
    val inrExchangeRate: Double? = null,
    val rawTypeRaw: String? = null,
    val notes: String? = null,
    val isReinvested: Boolean? = null,
    val reinvestedIntoAssetName: String? = null
) {
    val isCapitalReinvested: Boolean get() = isReinvested ?: false
    val rawType: String get() = if (!rawTypeRaw.isNullOrEmpty()) rawTypeRaw else type.rawValue

    fun config(holdingType: HoldingType?): TransactionTypeConfig =
        TransactionTypeRegistry.config(rawType, holdingType)

    fun amount(holdingType: HoldingType?): Double {
        val cfg = config(holdingType)
        return if (type == TransactionType.DIVIDEND || !cfg.isUnitBased) pricePerUnit else units * pricePerUnit
    }

    fun isSellOrWithdrawal(holdingType: HoldingType?): Boolean {
        val uRaw = rawType.uppercase()
        val cfg = config(holdingType)
        return type == TransactionType.SELL ||
            uRaw.contains("SELL") ||
            uRaw.contains("WITHDRAWAL") ||
            uRaw.contains("MATURITY") ||
            (cfg.cashDirection == CashDirection.INFLOW && type != TransactionType.DIVIDEND &&
                !uRaw.contains("DIVIDEND") && !uRaw.contains("INTEREST") && !uRaw.contains("COUPON"))
    }
}

data class AssetNoteEntity(
    val pk: Long = 0L,
    val ent: Int = 2,
    val opt: Int = 1,
    val title: String = "",
    val noteDescription: String = "",
    val dateMillis: Long = System.currentTimeMillis(),
    val createdAtMillis: Long = System.currentTimeMillis(),
    val assetPk: Long? = null
)

enum class AppIdeaStatus(val rawValue: String) {
    IDEA("Idea"),
    PLANNED("Planned"),
    IN_PROGRESS("In Progress"),
    IMPLEMENTED("Implemented");

    companion object {
        fun fromRaw(raw: String?): AppIdeaStatus =
            values().firstOrNull { it.rawValue.equals(raw?.trim(), ignoreCase = true) } ?: IDEA
    }
}

enum class AppIdeaPriority(val rawValue: String, val sortRank: Int) {
    HIGH("High", 0),
    MEDIUM("Medium", 1),
    LOW("Low", 2);

    companion object {
        fun fromRaw(raw: String?): AppIdeaPriority =
            values().firstOrNull { it.rawValue.equals(raw?.trim(), ignoreCase = true) } ?: MEDIUM
    }
}

data class AppIdeaNoteEntity(
    val pk: Long = 0L,
    val ent: Int = 28,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val title: String = "",
    val details: String = "",
    val area: String = "General",
    val statusRaw: String = AppIdeaStatus.IDEA.rawValue,
    val priorityRaw: String = AppIdeaPriority.MEDIUM.rawValue,
    val isPinned: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val implementedAtMillis: Long? = null
) {
    val status: AppIdeaStatus get() = AppIdeaStatus.fromRaw(statusRaw)
    val priority: AppIdeaPriority get() = AppIdeaPriority.fromRaw(priorityRaw)
}

data class AssetReminderEntity(
    val pk: Long = 0L,
    val ent: Int = 3,
    val opt: Int = 1,
    val title: String = "",
    val eventDateMillis: Long = System.currentTimeMillis(),
    val notes: String = "",
    val isCompleted: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val assetPk: Long? = null
)

data class PortfolioSnapshotEntity(
    val pk: Long = 0L,
    val ent: Int = 10,
    val opt: Int = 1,
    val dateMillis: Long = System.currentTimeMillis(),
    val note: String? = "",
    val totalValueINR: Double = 0.0,
    val totalInvestedINR: Double = 0.0
)

data class CategorySnapshotEntity(
    val pk: Long = 0L,
    val ent: Int = 8,
    val opt: Int = 1,
    val categoryName: String = "",
    val currencyCode: String = "INR",
    val investedValue: Double = 0.0,
    val currentValue: Double = 0.0,
    val exchangeRateToINR: Double = 1.0,
    val investedValueINR: Double = 0.0,
    val currentValueINR: Double = 0.0,
    val portfolioSnapshotPk: Long? = null
)

data class AssetSnapshotEntity(
    val pk: Long = 0L,
    val ent: Int = 4,
    val opt: Int = 1,
    val assetName: String = "",
    val units: Double = 0.0,
    val currentPrice: Double = 0.0,
    val investedValue: Double = 0.0,
    val currentValue: Double = 0.0,
    val investedValueINR: Double = 0.0,
    val currentValueINR: Double = 0.0,
    val categorySnapshotPk: Long? = null
)

data class StockValueAnalysisEntity(
    val pk: Long = 0L,
    val ent: Int = 12,
    val opt: Int = 1,
    val analysisDateMillis: Long = System.currentTimeMillis(),
    val cmp: Double = 0.0,
    val industry: String = "",
    val epsValuesString: String = "",
    val dpsValuesString: String = "",
    val industryPE: Double = 0.0,
    val intrinsicPE: Double = 0.0,
    val bestCasePE: Double = 0.0,
    val bookValue: Double = 0.0,
    val debtToEquity: Double = 0.0,
    val priceToSales: Double = 0.0,
    val freeCashFlow: Double = 0.0,
    val freeCashFlowRatio: Double = 0.0,
    val consensusGrowthRate: Double = 0.0,
    val consensusDivPayoutRatio: Double = 0.0,
    val investmentPeriod: Int = 3,
    val assetPk: Long? = null
) {
    val epsList: List<Double>
        get() = epsValuesString.split(",").mapNotNull { it.trim().toDoubleOrNull() }
    val dpsList: List<Double>
        get() = dpsValuesString.split(",").mapNotNull { it.trim().toDoubleOrNull() }
    val epsGrowthRate: Double
        get() {
            val list = epsList
            if (list.size < 2) return 0.0
            val latest = list.first()
            val oldest = list.last()
            if (oldest <= 0 || latest <= 0) return 0.0
            return Math.pow(latest / oldest, 1.0 / (list.size - 1)) - 1.0
        }
    val yearWiseGrowthRates: List<Double>
        get() {
            val list = epsList
            if (list.size < 2) return emptyList()
            return (0 until list.size - 1).map { i ->
                val latest = list[i]
                val prev = list[i + 1]
                if (prev > 0) (latest - prev) / prev else 0.0
            }
        }
    val currentPE: Double
        get() {
            val latest = epsList.firstOrNull() ?: return 0.0
            return if (latest > 0) cmp / latest else 0.0
        }
    val intrinsicValue: Double
        get() {
            val eps = epsList.firstOrNull() ?: return 0.0
            return intrinsicPE * eps
        }
    val pegRatio: Double
        get() {
            val gp = epsGrowthRate * 100.0
            return if (gp > 0) currentPE / gp else 0.0
        }
    val pbRatio: Double get() = if (bookValue > 0) cmp / bookValue else 0.0
    val roe: Double
        get() {
            val latest = epsList.firstOrNull() ?: return 0.0
            return if (bookValue > 0) latest / bookValue else 0.0
        }
    val isUndervalued: Boolean get() = cmp < intrinsicValue
    val valuationMarginPercent: Double get() = if (cmp > 0) (intrinsicValue - cmp) / cmp else 0.0
    val projectedEpsYearWise: List<Double>
        get() {
            var current = epsList.firstOrNull() ?: return emptyList()
            return (1..investmentPeriod).map {
                current *= (1.0 + consensusGrowthRate)
                current
            }
        }
    val projectedDividendsYearWise: List<Double>
        get() = projectedEpsYearWise.map { it * consensusDivPayoutRatio }
    val projectedPrice: Double
        get() {
            val lastEps = projectedEpsYearWise.lastOrNull() ?: return 0.0
            return bestCasePE * lastEps
        }
    val currentCgPotential: Double get() = intrinsicValue - cmp
    val projectedCgPotentialPercent: Double get() = if (cmp > 0) (projectedPrice - cmp) / cmp else 0.0
    val overallProjectedCapitalGains: Double
        get() = projectedPrice - cmp + projectedDividendsYearWise.sum()
    val overallProjectedCAGR: Double
        get() {
            if (cmp <= 0 || investmentPeriod <= 0) return 0.0
            val endVal = cmp + overallProjectedCapitalGains
            return if (endVal > 0) Math.pow(endVal / cmp, 1.0 / investmentPeriod) - 1.0 else 0.0
        }
}

data class StockDCFAnalysisEntity(
    val pk: Long = 0L,
    val ent: Int = 11,
    val opt: Int = 1,
    val analysisDateMillis: Long = System.currentTimeMillis(),
    val cmp: Double = 0.0,
    val startingFCF: Double = 0.0,
    val growthRate: Double = 0.0,
    val discountRate: Double = 0.0,
    val terminalGrowth: Double = 0.0,
    val shares: Double = 0.0,
    val assetPk: Long? = null
) {
    data class DCFYearRow(val year: Int, val fcf: Double, val discountFactor: Double, val pv: Double)

    val yearRows: List<DCFYearRow>
        get() {
            val g = growthRate / 100.0
            val r = discountRate / 100.0
            var currentFcf = startingFCF
            return (1..10).map { yr ->
                currentFcf *= (1.0 + g)
                val factor = 1.0 / Math.pow(1.0 + r, yr.toDouble())
                DCFYearRow(yr, currentFcf, factor, currentFcf * factor)
            }
        }
    val terminalValue: Double
        get() {
            val g = growthRate / 100.0
            val r = discountRate / 100.0
            val dg = terminalGrowth / 100.0
            if (r <= dg) return 0.0
            val fcf10 = startingFCF * Math.pow(1.0 + g, 10.0)
            return (fcf10 * (1.0 + dg)) / (r - dg)
        }
    val pvOfTerminalValue: Double
        get() = terminalValue / Math.pow(1.0 + discountRate / 100.0, 10.0)
    val enterpriseValue: Double
        get() = yearRows.sumOf { it.pv } + pvOfTerminalValue
    val intrinsicValuePerShare: Double
        get() = if (shares > 0) enterpriseValue / shares else 0.0
    val isUndervalued: Boolean get() = cmp < intrinsicValuePerShare
    val valuationMarginPercent: Double
        get() = if (cmp > 0) (intrinsicValuePerShare - cmp) / cmp else 0.0
}

data class BuyDecisionHelperEntity(
    val pk: Long = 0L,
    val ent: Int = 15,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val name: String = "",
    val ticker: String = "",
    val currentPrice: Double = 0.0,
    val currencyCode: String = "USD",
    val notes: String = "",
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val strongBuyPrice: Double = 0.0,
    val buyPrice: Double = 0.0,
    val accumulatePrice: Double = 0.0,
    val holdPrice: Double = 0.0,
    val avoidPrice: Double = 0.0,
    val assetPk: Long? = null
) {
    fun activeName(asset: AssetEntity?): String = asset?.name ?: (if (name.isEmpty()) "Unnamed Entry" else name)
    fun activeTicker(asset: AssetEntity?): String = asset?.ticker ?: ticker
    fun activePrice(asset: AssetEntity?): Double = asset?.currentPrice ?: currentPrice
    fun activeCurrencyCode(asset: AssetEntity?, category: CategoryEntity?): String =
        category?.currencyCode ?: (if (currencyCode.isEmpty()) "USD" else currencyCode)

    fun currentRating(cmp: Double): BuyDecisionRating {
        if (cmp <= 0) return BuyDecisionRating.HOLD
        return when {
            strongBuyPrice > 0 && cmp <= strongBuyPrice -> BuyDecisionRating.STRONG_BUY
            buyPrice > 0 && cmp <= buyPrice -> BuyDecisionRating.BUY
            accumulatePrice > 0 && cmp <= accumulatePrice -> BuyDecisionRating.ACCUMULATE
            holdPrice > 0 && cmp <= holdPrice -> BuyDecisionRating.HOLD
            else -> BuyDecisionRating.AVOID_SELL
        }
    }
}

data class BankInstitutionEntity(
    val pk: Long = 0L,
    val ent: Int = 16,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val name: String = "",
    val shortCode: String = "",
    val defaultCompoundingFrequencyRaw: String = InterestFrequency.QUARTERLY.rawValue,
    val defaultDayCountConventionRaw: String = FDCalculationConvention.INDIAN_QUARTERLY.rawValue,
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
)

data class BankAccountEntity(
    val pk: Long = 0L,
    val ent: Int = 17,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val institutionPk: Long? = null,
    val categoryPk: Long? = null,
    val bankNameSnapshot: String = "",
    val nickname: String = "",
    val accountNumber: String? = null,
    val accountTypeRaw: String = BankAccountType.SAVINGS.rawValue,
    val ifsc: String? = null,
    val branch: String? = null,
    val accountHolder: String? = null,
    val openingBalance: BigDecimal = BigDecimal.ZERO,
    val openingBalanceDateMillis: Long = System.currentTimeMillis(),
    val interestRate: BigDecimal = BigDecimal.ZERO,
    val interestCalculationFrequencyRaw: String = InterestFrequency.QUARTERLY.rawValue,
    val interestCreditFrequencyRaw: String = InterestFrequency.QUARTERLY.rawValue,
    val statusRaw: String = BankAccountStatus.ACTIVE.rawValue,
    val isCashInHand: Boolean = false,
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    val accountType: BankAccountType get() = BankAccountType.fromRaw(accountTypeRaw)
    val status: BankAccountStatus get() = BankAccountStatus.fromRaw(statusRaw)
    val interestCalculationFrequency: InterestFrequency get() = InterestFrequency.fromRaw(interestCalculationFrequencyRaw)
    val interestCreditFrequency: InterestFrequency get() = InterestFrequency.fromRaw(interestCreditFrequencyRaw)

    fun bankName(institution: BankInstitutionEntity?): String =
        if (!institution?.name.isNullOrEmpty()) institution!!.name else bankNameSnapshot

    fun displayTitle(institution: BankInstitutionEntity?): String =
        "${bankName(institution)} – $nickname"

    val maskedAccountNumber: String
        get() {
            val raw = accountNumber?.trim().orEmpty()
            if (raw.isEmpty()) return "Not Set"
            return if (raw.length <= 4) raw else "•••• ${raw.takeLast(4)}"
        }
}

data class BankTransactionEntity(
    val pk: Long = 0L,
    val ent: Int = 18,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val transactionDateMillis: Long = System.currentTimeMillis(),
    val transactionTypeRaw: String = BankTransactionType.DEPOSIT.rawValue,
    val entrySideRaw: String = LedgerEntrySide.CREDIT.rawValue,
    val amount: BigDecimal = BigDecimal.ZERO,
    val accountPk: Long? = null,
    val counterpartyAccountId: UUID? = null,
    val transferGroupId: UUID? = null,
    val linkedFDId: UUID? = null,
    val linkedFDNameSnapshot: String? = null,
    val linkedExpenseId: UUID? = null,
    val linkedCreditCardId: UUID? = null,
    val linkedCreditCardTransactionId: UUID? = null,
    val referenceNumber: String? = null,
    val txDescription: String = "",
    val notes: String? = null,
    val idempotencyKey: String? = null,
    val auditLog: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val transactionType: BankTransactionType get() = BankTransactionType.fromRaw(transactionTypeRaw)
    val entrySide: LedgerEntrySide get() = LedgerEntrySide.fromRaw(entrySideRaw)
    val signedAmount: BigDecimal get() = amount.multiply(entrySide.signMultiplier)
    val isSalaryCredit: Boolean get() = transactionType == BankTransactionType.SALARY_CREDIT
    val canToggleSalaryStatus: Boolean
        get() = entrySide == LedgerEntrySide.CREDIT &&
            transferGroupId == null &&
            linkedFDId == null &&
            linkedCreditCardTransactionId == null &&
            transactionType != BankTransactionType.OPENING_BALANCE &&
            transactionType != BankTransactionType.FD_CLOSURE &&
            transactionType != BankTransactionType.FD_INTEREST_PAYOUT &&
            transactionType != BankTransactionType.FD_RENEWAL &&
            !transactionType.isInterestIncome
}

data class FixedDepositEntity(
    val pk: Long = 0L,
    val ent: Int = 19,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val fdName: String = "",
    val fdNumber: String? = null,
    val depositKindRaw: String = DepositKind.FIXED_DEPOSIT.rawValue,
    val monthlyInstallment: BigDecimal? = null,
    val totalInstallmentsCount: Int? = null,
    val installmentsPaidCount: Int? = null,
    val bankAccountPk: Long? = null,
    val principalAmount: BigDecimal = BigDecimal.ZERO,
    val bookingDateMillis: Long = System.currentTimeMillis(),
    val tenureYears: Int = 1,
    val tenureMonths: Int = 0,
    val tenureDays: Int = 0,
    val maturityDateMillis: Long = System.currentTimeMillis(),
    val interestRate: BigDecimal = BigDecimal.ZERO,
    val interestTypeRaw: String = FDInterestType.CUMULATIVE.rawValue,
    val compoundingFrequencyRaw: String = InterestFrequency.QUARTERLY.rawValue,
    val payoutFrequencyRaw: String = FDPayoutFrequency.AT_MATURITY.rawValue,
    val calculationConventionRaw: String = FDCalculationConvention.INDIAN_QUARTERLY.rawValue,
    val projectedMaturityAmount: BigDecimal = BigDecimal.ZERO,
    val bankConfirmedMaturityAmount: BigDecimal? = null,
    val actualMaturityAmount: BigDecimal? = null,
    val actualInterestEarned: BigDecimal? = null,
    val prematurePenaltyRate: BigDecimal? = null,
    val tdsDeductedTotal: BigDecimal = BigDecimal.ZERO,
    val nominee: String? = null,
    val notes: String? = null,
    val statusRaw: String = FDStatus.ACTIVE.rawValue,
    val parentFDId: UUID? = null,
    val renewedToFDId: UUID? = null,
    val deductFromBankBalance: Boolean = true,
    val closedAtMillis: Long? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    val interestType: FDInterestType get() = FDInterestType.fromRaw(interestTypeRaw)
    val compoundingFrequency: InterestFrequency get() = InterestFrequency.fromRaw(compoundingFrequencyRaw)
    val payoutFrequency: FDPayoutFrequency get() = FDPayoutFrequency.fromRaw(payoutFrequencyRaw)
    val calculationConvention: FDCalculationConvention get() = FDCalculationConvention.fromRaw(calculationConventionRaw)
    val status: FDStatus get() = FDStatus.fromRaw(statusRaw)
    val depositKind: DepositKind get() = DepositKind.fromRaw(depositKindRaw)
    val isRecurringDeposit: Boolean get() = depositKind == DepositKind.RECURRING_DEPOSIT

    fun displayName(bankName: String = "Bank"): String {
        val trimmed = fdName.trim()
        if (trimmed.isNotEmpty()) return trimmed
        return if (isRecurringDeposit) "$bankName Recurring Deposit" else "$bankName Fixed Deposit"
    }

    val effectiveExpectedMaturityAmount: BigDecimal
        get() = bankConfirmedMaturityAmount?.takeIf { it > BigDecimal.ZERO } ?: projectedMaturityAmount

    val tenureSummaryText: String
        get() {
            val parts = mutableListOf<String>()
            if (tenureYears > 0) parts.add("${tenureYears}y")
            if (tenureMonths > 0) parts.add("${tenureMonths}m")
            if (tenureDays > 0) parts.add("${tenureDays}d")
            return parts.joinToString(" ").ifEmpty { "0d" }
        }
}

data class FDInterestTransactionEntity(
    val pk: Long = 0L,
    val ent: Int = 20,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val fixedDepositPk: Long? = null,
    val creditDateMillis: Long = System.currentTimeMillis(),
    val grossInterest: BigDecimal = BigDecimal.ZERO,
    val tdsAmount: BigDecimal = BigDecimal.ZERO,
    val netInterest: BigDecimal = BigDecimal.ZERO,
    val interestKindRaw: String = FDInterestKind.PERIODIC_PAYOUT.rawValue,
    val financialYear: String = "",
    val creditedToBankAccount: Boolean = true,
    val linkedBankTransactionId: UUID? = null,
    val schedulePeriodKey: String? = null,
    val isAutoGenerated: Boolean = false,
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val interestKind: FDInterestKind get() = FDInterestKind.fromRaw(interestKindRaw)
}

data class FDMaturityInstructionEntity(
    val pk: Long = 0L,
    val ent: Int = 21,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val fixedDepositPk: Long? = null,
    val instructionTypeRaw: String = FDMaturityInstructionType.CLOSE_FD.rawValue,
    val executionStatusRaw: String = FDMaturityExecutionStatus.PENDING.rawValue,
    val executionDateMillis: Long? = null,
    val principalAmount: BigDecimal = BigDecimal.ZERO,
    val interestAmount: BigDecimal = BigDecimal.ZERO,
    val tdsAmount: BigDecimal = BigDecimal.ZERO,
    val totalMaturityAmount: BigDecimal = BigDecimal.ZERO,
    val amountCreditedToBank: BigDecimal = BigDecimal.ZERO,
    val amountReinvested: BigDecimal = BigDecimal.ZERO,
    val targetNewFDId: UUID? = null,
    val isPremature: Boolean = false,
    val penaltyApplied: BigDecimal = BigDecimal.ZERO,
    val idempotencyKey: String = "",
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val instructionType: FDMaturityInstructionType get() = FDMaturityInstructionType.fromRaw(instructionTypeRaw)
    val executionStatus: FDMaturityExecutionStatus get() = FDMaturityExecutionStatus.fromRaw(executionStatusRaw)
}

data class FDRenewalHistoryEntity(
    val pk: Long = 0L,
    val ent: Int = 22,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val sourceFDPk: Long? = null,
    val sourceFDId: UUID = UUID.randomUUID(),
    val renewedFDId: UUID = UUID.randomUUID(),
    val rootFDId: UUID = UUID.randomUUID(),
    val renewalDateMillis: Long = System.currentTimeMillis(),
    val renewalTypeRaw: String = FDRenewalType.RENEW_PRINCIPAL_ONLY.rawValue,
    val previousPrincipal: BigDecimal = BigDecimal.ZERO,
    val interestEarned: BigDecimal = BigDecimal.ZERO,
    val interestPaidOut: BigDecimal = BigDecimal.ZERO,
    val tdsDeducted: BigDecimal = BigDecimal.ZERO,
    val newPrincipal: BigDecimal = BigDecimal.ZERO,
    val newInterestRate: BigDecimal = BigDecimal.ZERO,
    val newTenureSummary: String = "",
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val renewalType: FDRenewalType get() = FDRenewalType.fromRaw(renewalTypeRaw)
}

data class PassiveIncomeEntryEntity(
    val pk: Long = 0L,
    val ent: Int = 23,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val incomeSourceRaw: String = "Bank Interest Income",
    val incomeTypeRaw: String = BankIncomeType.SAVINGS_INTEREST.rawValue,
    val bankName: String = "",
    val bankAccountPk: Long? = null,
    val linkedFDId: UUID? = null,
    val linkedFDNameSnapshot: String? = null,
    val linkedBankTransactionId: UUID? = null,
    val linkedFDInterestId: UUID? = null,
    val grossAmount: BigDecimal = BigDecimal.ZERO,
    val tdsAmount: BigDecimal = BigDecimal.ZERO,
    val netAmount: BigDecimal = BigDecimal.ZERO,
    val creditDateMillis: Long = System.currentTimeMillis(),
    val financialYear: String = "",
    val idempotencyKey: String? = null,
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val incomeType: BankIncomeType get() = BankIncomeType.fromRaw(incomeTypeRaw)
}

data class ExpenseCategoryEntity(
    val pk: Long = 0L,
    val ent: Int = 24,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val name: String = "",
    val iconName: String = "tag.fill",
    val colorHex: String = "0A84FF",
    val monthlyBudget: BigDecimal? = null,
    val isArchived: Boolean = false,
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
)

data class ExpenseEntryEntity(
    val pk: Long = 0L,
    val ent: Int = 25,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val title: String = "",
    val amount: BigDecimal = BigDecimal.ZERO,
    val expenseDateMillis: Long = System.currentTimeMillis(),
    val expenseCategoryPk: Long? = null,
    val paymentSourceRaw: String = ExpensePaymentSource.CASH_IN_HAND.rawValue,
    val sourceLabelSnapshot: String = "",
    val linkedBankAccountId: UUID? = null,
    val linkedBankTransactionId: UUID? = null,
    val linkedCreditCardId: UUID? = null,
    val linkedCreditCardTransactionId: UUID? = null,
    val merchant: String? = null,
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val paymentSource: ExpensePaymentSource get() = ExpensePaymentSource.fromRaw(paymentSourceRaw)
}

data class CreditCardEntity(
    val pk: Long = 0L,
    val ent: Int = 26,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val cardName: String = "",
    val lastFourDigits: String? = null,
    val bankAccountPk: Long? = null,
    val creditLimit: BigDecimal = BigDecimal.ZERO,
    val openingOutstanding: BigDecimal = BigDecimal.ZERO,
    val openingDateMillis: Long = System.currentTimeMillis(),
    val billingCycleDay: Int = 15,
    val paymentDueDay: Int = 5,
    val statusRaw: String = CreditCardStatus.ACTIVE.rawValue,
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    val status: CreditCardStatus get() = CreditCardStatus.fromRaw(statusRaw)
    fun displayTitle(bankName: String = ""): String {
        val suffix = if (!lastFourDigits.isNullOrEmpty()) " •••• $lastFourDigits" else ""
        return if (bankName.isEmpty()) "$cardName$suffix" else "$bankName $cardName$suffix"
    }
}

data class CreditCardTransactionEntity(
    val pk: Long = 0L,
    val ent: Int = 27,
    val opt: Int = 1,
    val id: UUID = UUID.randomUUID(),
    val creditCardPk: Long? = null,
    val transactionDateMillis: Long = System.currentTimeMillis(),
    val transactionTypeRaw: String = CreditCardTransactionType.PURCHASE.rawValue,
    val amount: BigDecimal = BigDecimal.ZERO,
    val merchant: String? = null,
    val txDescription: String = "",
    val isMarkedAsExpense: Boolean = false,
    val linkedExpenseId: UUID? = null,
    val linkedBankAccountId: UUID? = null,
    val linkedBankTransactionId: UUID? = null,
    val referenceNumber: String? = null,
    val notes: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val transactionType: CreditCardTransactionType get() = CreditCardTransactionType.fromRaw(transactionTypeRaw)
}
