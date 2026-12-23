package com.portfoliotracker.domain

import com.portfoliotracker.data.CashDirection
import com.portfoliotracker.data.HoldingType
import com.portfoliotracker.data.InvestmentTypeConfig
import com.portfoliotracker.data.TransactionTypeConfig
import java.util.Locale

object TransactionTypeRegistry {

    private val defaultMarketConfig = InvestmentTypeConfig(
        holdingType = HoldingType.INVESTMENT,
        displayName = "Stocks / Mutual Funds",
        defaultTransactionType = "BUY",
        isUnitized = true,
        allowedTransactions = listOf(
            TransactionTypeConfig(
                id = "market_buy",
                rawType = "BUY",
                displayName = "Buy Units",
                iconName = "cart.badge.plus",
                cashDirection = CashDirection.OUTFLOW,
                affectsInvestedAmount = true,
                affectsAssetValue = true,
                affectsProfit = false,
                closesAsset = false,
                isUnitBased = true,
                notesPrompt = "Order # / Strategy"
            ),
            TransactionTypeConfig(
                id = "market_sell",
                rawType = "SELL",
                displayName = "Sell Units",
                iconName = "cart.badge.minus",
                cashDirection = CashDirection.INFLOW,
                affectsInvestedAmount = true,
                affectsAssetValue = true,
                affectsProfit = true,
                closesAsset = false,
                isUnitBased = true,
                notesPrompt = "Sell Order #"
            ),
            TransactionTypeConfig(
                id = "market_dividend",
                rawType = "DIVIDEND",
                displayName = "Dividend Received",
                iconName = "gift.fill",
                cashDirection = CashDirection.INFLOW,
                affectsInvestedAmount = false,
                affectsAssetValue = false,
                affectsProfit = true,
                closesAsset = false,
                isUnitBased = false,
                notesPrompt = "Dividend Per Share or Total Payout"
            )
        )
    )

    private val configs: Map<HoldingType, InvestmentTypeConfig> = mapOf(
        HoldingType.INVESTMENT to defaultMarketConfig,
        HoldingType.FIXED_DEPOSIT to InvestmentTypeConfig(
            holdingType = HoldingType.FIXED_DEPOSIT,
            displayName = "Fixed Deposit / RD",
            defaultTransactionType = "DEPOSIT",
            isUnitized = false,
            allowedTransactions = listOf(
                TransactionTypeConfig(
                    id = "fd_deposit",
                    rawType = "DEPOSIT",
                    displayName = "Deposit / Installment",
                    iconName = "arrow.down.right.circle.fill",
                    cashDirection = CashDirection.OUTFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "FD Receipt / Account Ref"
                ),
                TransactionTypeConfig(
                    id = "fd_interest_reinvest",
                    rawType = "INTEREST",
                    displayName = "Interest Credited (Reinvested)",
                    iconName = "percent",
                    cashDirection = CashDirection.INTERNAL_ACCRUAL,
                    affectsInvestedAmount = false,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Compounded interest amount"
                ),
                TransactionTypeConfig(
                    id = "fd_interest_payout",
                    rawType = "INTEREST_PAYOUT",
                    displayName = "Interest Payout (to Bank)",
                    iconName = "banknote.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = false,
                    affectsAssetValue = false,
                    affectsProfit = true,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Payout credit ref"
                ),
                TransactionTypeConfig(
                    id = "fd_withdrawal",
                    rawType = "WITHDRAWAL",
                    displayName = "Partial Withdrawal",
                    iconName = "arrow.up.left.circle.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Premature partial withdrawal"
                ),
                TransactionTypeConfig(
                    id = "fd_maturity",
                    rawType = "MATURITY",
                    displayName = "FD Maturity / Full Payout",
                    iconName = "flag.checkered.circle.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = true,
                    isUnitBased = false,
                    notesPrompt = "Final payout amount"
                )
            )
        ),
        HoldingType.EPF to InvestmentTypeConfig(
            holdingType = HoldingType.EPF,
            displayName = "EPF / Provident Fund",
            defaultTransactionType = "EMPLOYEE_CONTRIBUTION",
            isUnitized = false,
            allowedTransactions = listOf(
                TransactionTypeConfig(
                    id = "epf_employee",
                    rawType = "EMPLOYEE_CONTRIBUTION",
                    displayName = "Employee Contribution",
                    iconName = "person.fill.badge.plus",
                    cashDirection = CashDirection.OUTFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Deducted from salary"
                ),
                TransactionTypeConfig(
                    id = "epf_employer",
                    rawType = "EMPLOYER_CONTRIBUTION",
                    displayName = "Employer Contribution",
                    iconName = "building.2.fill",
                    cashDirection = CashDirection.INTERNAL_ACCRUAL,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Employer match contribution"
                ),
                TransactionTypeConfig(
                    id = "epf_interest",
                    rawType = "INTEREST",
                    displayName = "Annual Interest Credited",
                    iconName = "percent",
                    cashDirection = CashDirection.INTERNAL_ACCRUAL,
                    affectsInvestedAmount = false,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "EPFO annual interest rate credit"
                ),
                TransactionTypeConfig(
                    id = "epf_withdrawal",
                    rawType = "WITHDRAWAL",
                    displayName = "EPF Advance / Withdrawal",
                    iconName = "arrow.up.right.circle.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Partial claim / advance"
                ),
                TransactionTypeConfig(
                    id = "epf_settlement",
                    rawType = "MATURITY",
                    displayName = "Full EPF Transfer / Settlement",
                    iconName = "checkmark.seal.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = true,
                    isUnitBased = false,
                    notesPrompt = "Final settlement"
                )
            )
        ),
        HoldingType.INSURANCE_ANNUITY to InvestmentTypeConfig(
            holdingType = HoldingType.INSURANCE_ANNUITY,
            displayName = "LIC / Insurance / Annuity",
            defaultTransactionType = "PREMIUM",
            isUnitized = false,
            allowedTransactions = listOf(
                TransactionTypeConfig(
                    id = "lic_premium",
                    rawType = "PREMIUM",
                    displayName = "Premium Payment",
                    iconName = "doc.text.fill",
                    cashDirection = CashDirection.OUTFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Policy premium receipt #"
                ),
                TransactionTypeConfig(
                    id = "lic_bonus",
                    rawType = "BONUS",
                    displayName = "Accrued Reversionary Bonus",
                    iconName = "star.fill",
                    cashDirection = CashDirection.INTERNAL_ACCRUAL,
                    affectsInvestedAmount = false,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Declared annual bonus"
                ),
                TransactionTypeConfig(
                    id = "lic_survival_benefit",
                    rawType = "SURVIVAL_BENEFIT",
                    displayName = "Survival / Money-Back Benefit",
                    iconName = "giftcard.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = false,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Periodic money-back payout"
                ),
                TransactionTypeConfig(
                    id = "lic_maturity",
                    rawType = "MATURITY",
                    displayName = "Policy Maturity Payout",
                    iconName = "flag.checkered.2.crossed",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = true,
                    isUnitBased = false,
                    notesPrompt = "Sum assured + total bonus"
                ),
                TransactionTypeConfig(
                    id = "lic_surrender",
                    rawType = "SURRENDER",
                    displayName = "Policy Surrender Value",
                    iconName = "xmark.seal.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = true,
                    isUnitBased = false,
                    notesPrompt = "Surrender payout"
                )
            )
        ),
        HoldingType.POST_OFFICE to InvestmentTypeConfig(
            holdingType = HoldingType.POST_OFFICE,
            displayName = "Post Office / PPF / NSC / SSY",
            defaultTransactionType = "CONTRIBUTION",
            isUnitized = false,
            allowedTransactions = listOf(
                TransactionTypeConfig(
                    id = "po_deposit",
                    rawType = "CONTRIBUTION",
                    displayName = "Deposit / Contribution",
                    iconName = "arrow.down.circle.fill",
                    cashDirection = CashDirection.OUTFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Deposit transaction ref"
                ),
                TransactionTypeConfig(
                    id = "po_interest",
                    rawType = "INTEREST",
                    displayName = "Annual Interest Credited",
                    iconName = "percent",
                    cashDirection = CashDirection.INTERNAL_ACCRUAL,
                    affectsInvestedAmount = false,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Fiscal year interest"
                ),
                TransactionTypeConfig(
                    id = "po_withdrawal",
                    rawType = "WITHDRAWAL",
                    displayName = "Partial Withdrawal",
                    iconName = "arrow.up.circle.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Eligible withdrawal"
                ),
                TransactionTypeConfig(
                    id = "po_sell",
                    rawType = "SELL",
                    displayName = "Scheme Closure / Maturity",
                    iconName = "flag.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = true,
                    isUnitBased = false,
                    notesPrompt = "Closure / Payout amount"
                ),
                TransactionTypeConfig(
                    id = "po_maturity",
                    rawType = "MATURITY",
                    displayName = "Scheme Maturity / Full Closure",
                    iconName = "flag.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = true,
                    isUnitBased = false,
                    notesPrompt = "Final payout amount"
                )
            )
        ),
        HoldingType.BANK_BALANCE to InvestmentTypeConfig(
            holdingType = HoldingType.BANK_BALANCE,
            displayName = "Bank Account Balance",
            defaultTransactionType = "DEPOSIT",
            isUnitized = false,
            allowedTransactions = listOf(
                TransactionTypeConfig(
                    id = "bank_deposit",
                    rawType = "DEPOSIT",
                    displayName = "Money Added / Savings",
                    iconName = "plus.circle.fill",
                    cashDirection = CashDirection.OUTFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false
                ),
                TransactionTypeConfig(
                    id = "bank_interest",
                    rawType = "INTEREST",
                    displayName = "Savings Interest Credited",
                    iconName = "percent",
                    cashDirection = CashDirection.INTERNAL_ACCRUAL,
                    affectsInvestedAmount = false,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = false,
                    isUnitBased = false
                ),
                TransactionTypeConfig(
                    id = "bank_withdrawal",
                    rawType = "WITHDRAWAL",
                    displayName = "Money Withdrawn / Spent",
                    iconName = "minus.circle.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false
                )
            )
        ),
        HoldingType.BROKER_CASH to InvestmentTypeConfig(
            holdingType = HoldingType.BROKER_CASH,
            displayName = "Broker Cash Balance",
            defaultTransactionType = "DEPOSIT",
            isUnitized = false,
            allowedTransactions = listOf(
                TransactionTypeConfig(
                    id = "broker_cash_deposit",
                    rawType = "DEPOSIT",
                    displayName = "Cash Added / Deposit",
                    iconName = "plus.circle.fill",
                    cashDirection = CashDirection.OUTFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Funds transfer to broker"
                ),
                TransactionTypeConfig(
                    id = "broker_cash_interest",
                    rawType = "INTEREST",
                    displayName = "Cash Interest Credited",
                    iconName = "percent",
                    cashDirection = CashDirection.INTERNAL_ACCRUAL,
                    affectsInvestedAmount = false,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Broker cash sweep interest"
                ),
                TransactionTypeConfig(
                    id = "broker_cash_withdrawal",
                    rawType = "WITHDRAWAL",
                    displayName = "Cash Withdrawn",
                    iconName = "minus.circle.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = false,
                    notesPrompt = "Funds withdrawn from broker"
                )
            )
        )
    )

    fun config(holdingType: HoldingType): InvestmentTypeConfig =
        configs[holdingType] ?: defaultMarketConfig

    fun config(rawType: String, holdingType: HoldingType?): TransactionTypeConfig {
        val actualHolding = holdingType ?: HoldingType.INVESTMENT
        val investmentConfig = config(actualHolding)
        investmentConfig.allowedTransactions.firstOrNull {
            it.rawType.equals(rawType, ignoreCase = true)
        }?.let { return it }

        val cleanType = rawType.uppercase(Locale.US)
        val display = cleanType.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) }
        return when (cleanType) {
            "BUY", "DEPOSIT", "CONTRIBUTION", "PREMIUM", "PURCHASE", "EMPLOYEE_CONTRIBUTION" ->
                TransactionTypeConfig(
                    id = "fallback_buy",
                    rawType = cleanType,
                    displayName = display,
                    iconName = "plus.circle.fill",
                    cashDirection = CashDirection.OUTFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = !actualHolding.isNonUnitized
                )
            "SELL", "WITHDRAWAL", "REDEMPTION", "SURRENDER", "MATURITY" ->
                TransactionTypeConfig(
                    id = "fallback_sell",
                    rawType = cleanType,
                    displayName = display,
                    iconName = "minus.circle.fill",
                    cashDirection = CashDirection.INFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = true,
                    closesAsset = cleanType == "MATURITY" || cleanType == "SURRENDER" ||
                        (actualHolding.isNonUnitized && cleanType == "SELL"),
                    isUnitBased = !actualHolding.isNonUnitized
                )
            "DIVIDEND", "INTEREST", "COUPON", "BONUS", "SURVIVAL_BENEFIT" ->
                TransactionTypeConfig(
                    id = "fallback_dividend",
                    rawType = cleanType,
                    displayName = display,
                    iconName = "gift.fill",
                    cashDirection = if (cleanType == "DIVIDEND" || cleanType == "COUPON" || cleanType == "SURVIVAL_BENEFIT")
                        CashDirection.INFLOW else CashDirection.INTERNAL_ACCRUAL,
                    affectsInvestedAmount = false,
                    affectsAssetValue = cleanType == "INTEREST" || cleanType == "BONUS",
                    affectsProfit = true,
                    closesAsset = false,
                    isUnitBased = false
                )
            else ->
                TransactionTypeConfig(
                    id = "fallback_generic",
                    rawType = cleanType,
                    displayName = display,
                    iconName = "dollarsign.circle.fill",
                    cashDirection = CashDirection.OUTFLOW,
                    affectsInvestedAmount = true,
                    affectsAssetValue = true,
                    affectsProfit = false,
                    closesAsset = false,
                    isUnitBased = !actualHolding.isNonUnitized
                )
        }
    }
}
