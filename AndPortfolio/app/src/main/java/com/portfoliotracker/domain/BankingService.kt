package com.portfoliotracker.domain

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.portfoliotracker.data.*
import com.portfoliotracker.data.SwiftDataSqliteStore.Companion.putBool
import com.portfoliotracker.data.SwiftDataSqliteStore.Companion.putDecimal
import com.portfoliotracker.data.SwiftDataSqliteStore.Companion.putTimestamp
import com.portfoliotracker.data.SwiftDataSqliteStore.Companion.putUuid
import com.portfoliotracker.domain.Formatters.formattedINR
import com.portfoliotracker.domain.Formatters.rounded
import java.math.BigDecimal
import java.util.Calendar
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

class BankingException(message: String) : Exception(message)

data class FDMaturityConfirmationSummary(
    val fixedDeposit: FixedDepositEntity,
    val instructionType: FDMaturityInstructionType,
    val executionDateMillis: Long,
    val isPremature: Boolean,
    val originalPrincipal: BigDecimal,
    val totalInterestEarned: BigDecimal,
    val unrecognizedInterestToLog: BigDecimal,
    val tdsDeducted: BigDecimal,
    val totalMaturityAmount: BigDecimal,
    val amountCreditedToBank: BigDecimal,
    val amountReinvested: BigDecimal,
    val newFDPrincipal: BigDecimal?,
    val newFDInterestRate: BigDecimal?,
    val newFDTenureSummary: String?,
    val newFDMaturityDateMillis: Long?
)

class BankingService(private val store: SwiftDataSqliteStore) {

    private fun findOrCreateInstitutionLocked(db: SQLiteDatabase, name: String, shortCode: String = ""): Long {
        val trimmed = name.trim()
        db.rawQuery("SELECT Z_PK, ZNAME FROM ZBANKINSTITUTION", null).use { c ->
            while (c.moveToNext()) {
                val existingName = c.getString(1) ?: ""
                if (existingName.equals(trimmed, ignoreCase = true)) return c.getLong(0)
            }
        }
        val cv = ContentValues().apply {
            putUuid("ZID", UUID.randomUUID())
            put("ZNAME", trimmed)
            put("ZSHORTCODE", shortCode.trim().uppercase())
            put("ZDEFAULTCOMPOUNDINGFREQUENCYRAW", InterestFrequency.QUARTERLY.rawValue)
            put("ZDEFAULTDAYCOUNTCONVENTIONRAW", FDCalculationConvention.INDIAN_QUARTERLY.rawValue)
            putNull("ZNOTES")
            putTimestamp("ZCREATEDAT", System.currentTimeMillis())
        }
        return store.insertRow(db, "BankInstitution", "ZBANKINSTITUTION", cv)
    }

    fun createBankAccount(
        bankName: String,
        nickname: String,
        categoryPk: Long? = null,
        accountNumber: String? = null,
        accountType: BankAccountType = BankAccountType.SAVINGS,
        ifsc: String? = null,
        branch: String? = null,
        accountHolder: String? = null,
        openingBalance: BigDecimal = BigDecimal.ZERO,
        openingBalanceDateMillis: Long = System.currentTimeMillis(),
        interestRate: BigDecimal = BigDecimal.ZERO,
        interestCalculationFrequency: InterestFrequency = InterestFrequency.QUARTERLY,
        interestCreditFrequency: InterestFrequency = InterestFrequency.QUARTERLY,
        notes: String? = null
    ): Long {
        val cleanBank = bankName.trim()
        val cleanNick = nickname.trim()
        if (cleanBank.isEmpty() || cleanNick.isEmpty()) {
            throw BankingException("Bank name and account nickname are required.")
        }
        return store.inTransaction { db ->
            val instPk = findOrCreateInstitutionLocked(db, cleanBank)
            val accId = UUID.randomUUID()
            val now = System.currentTimeMillis()
            val safeOpen = if (openingBalance > BigDecimal.ZERO) openingBalance else BigDecimal.ZERO
            val safeRate = if (interestRate > BigDecimal.ZERO) interestRate else BigDecimal.ZERO
            val isCash = accountType == BankAccountType.CASH
            val cv = ContentValues().apply {
                putUuid("ZID", accId)
                put("ZINSTITUTION", instPk)
                if (categoryPk != null) put("ZCATEGORY", categoryPk) else putNull("ZCATEGORY")
                put("ZBANKNAMESNAPSHOT", cleanBank)
                put("ZNICKNAME", cleanNick)
                put("ZACCOUNTNUMBER", accountNumber?.trim()?.takeIf { it.isNotEmpty() })
                put("ZACCOUNTTYPERAW", accountType.rawValue)
                putBool("ZISCASHINHAND", isCash)
                put("ZIFSC", ifsc?.trim()?.uppercase()?.takeIf { it.isNotEmpty() })
                put("ZBRANCH", branch?.trim()?.takeIf { it.isNotEmpty() })
                put("ZACCOUNTHOLDER", accountHolder?.trim()?.takeIf { it.isNotEmpty() })
                putDecimal("ZOPENINGBALANCE", safeOpen)
                putTimestamp("ZOPENINGBALANCEDATE", openingBalanceDateMillis)
                putDecimal("ZINTERESTRATE", safeRate)
                put("ZINTERESTCALCULATIONFREQUENCYRAW", interestCalculationFrequency.rawValue)
                put("ZINTERESTCREDITFREQUENCYRAW", interestCreditFrequency.rawValue)
                put("ZSTATUSRAW", BankAccountStatus.ACTIVE.rawValue)
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                putTimestamp("ZCREATEDAT", now)
                putTimestamp("ZUPDATEDAT", now)
            }
            val accPk = store.insertRow(db, "BankAccount", "ZBANKACCOUNT", cv)

            if (safeOpen > BigDecimal.ZERO) {
                val txCv = ContentValues().apply {
                    putUuid("ZID", UUID.randomUUID())
                    putTimestamp("ZTRANSACTIONDATE", openingBalanceDateMillis)
                    put("ZTRANSACTIONTYPERAW", BankTransactionType.OPENING_BALANCE.rawValue)
                    put("ZENTRYSIDERAW", LedgerEntrySide.CREDIT.rawValue)
                    putDecimal("ZAMOUNT", safeOpen)
                    put("ZACCOUNT", accPk)
                    put("ZTXDESCRIPTION", "Opening Balance – $cleanNick")
                    put("ZNOTES", "Initial account opening balance")
                    put("ZIDEMPOTENCYKEY", "opening-$accId")
                    put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                    putTimestamp("ZCREATEDAT", now)
                }
                store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", txCv)
            }
            accPk
        }
    }

    fun updateBankAccount(
        account: BankAccountEntity,
        bankName: String,
        nickname: String,
        categoryPk: Long? = null,
        accountNumber: String?,
        accountType: BankAccountType,
        ifsc: String?,
        branch: String?,
        accountHolder: String?,
        interestRate: BigDecimal,
        interestCalculationFrequency: InterestFrequency,
        interestCreditFrequency: InterestFrequency,
        status: BankAccountStatus,
        notes: String?
    ) {
        val cleanBank = bankName.trim()
        val cleanNick = nickname.trim()
        if (cleanBank.isEmpty() || cleanNick.isEmpty()) {
            throw BankingException("Bank name and account nickname are required.")
        }
        store.inTransaction { db ->
            val instPk = findOrCreateInstitutionLocked(db, cleanBank)
            val safeRate = if (interestRate > BigDecimal.ZERO) interestRate else BigDecimal.ZERO
            val cv = ContentValues().apply {
                put("ZINSTITUTION", instPk)
                if (categoryPk != null) put("ZCATEGORY", categoryPk) else putNull("ZCATEGORY")
                put("ZBANKNAMESNAPSHOT", cleanBank)
                put("ZNICKNAME", cleanNick)
                put("ZACCOUNTNUMBER", accountNumber?.trim()?.takeIf { it.isNotEmpty() })
                put("ZACCOUNTTYPERAW", accountType.rawValue)
                putBool("ZISCASHINHAND", accountType == BankAccountType.CASH || account.isCashInHand)
                put("ZIFSC", ifsc?.trim()?.uppercase()?.takeIf { it.isNotEmpty() })
                put("ZBRANCH", branch?.trim()?.takeIf { it.isNotEmpty() })
                put("ZACCOUNTHOLDER", accountHolder?.trim()?.takeIf { it.isNotEmpty() })
                putDecimal("ZINTERESTRATE", safeRate)
                put("ZINTERESTCALCULATIONFREQUENCYRAW", interestCalculationFrequency.rawValue)
                put("ZINTERESTCREDITFREQUENCYRAW", interestCreditFrequency.rawValue)
                put("ZSTATUSRAW", status.rawValue)
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                putTimestamp("ZUPDATEDAT", System.currentTimeMillis())
            }
            store.updateRow(db, "ZBANKACCOUNT", account.pk, cv)
        }
    }

    fun setBankAccountStatus(accountPk: Long, status: BankAccountStatus) {
        store.inTransaction { db ->
            val cv = ContentValues().apply {
                put("ZSTATUSRAW", status.rawValue)
                putTimestamp("ZUPDATEDAT", System.currentTimeMillis())
            }
            store.updateRow(db, "ZBANKACCOUNT", accountPk, cv)
        }
    }

    fun recordBankTransaction(
        account: BankAccountEntity,
        displayTitle: String,
        type: BankTransactionType,
        amount: BigDecimal,
        dateMillis: Long = System.currentTimeMillis(),
        description: String,
        referenceNumber: String? = null,
        notes: String? = null,
        entrySideOverride: LedgerEntrySide? = null,
        expenseCategoryPk: Long? = null,
        linkAsExpense: Boolean = false,
        expenseMerchant: String? = null,
        idempotencyKey: String? = null
    ) {
        recordBankTransactionReturningId(
            account = account,
            displayTitle = displayTitle,
            type = type,
            amount = amount,
            dateMillis = dateMillis,
            description = description,
            referenceNumber = referenceNumber,
            notes = notes,
            entrySideOverride = entrySideOverride,
            expenseCategoryPk = expenseCategoryPk,
            linkAsExpense = linkAsExpense,
            expenseMerchant = expenseMerchant,
            idempotencyKey = idempotencyKey
        )
    }

    fun recordBankTransactionReturningId(
        account: BankAccountEntity,
        displayTitle: String,
        type: BankTransactionType,
        amount: BigDecimal,
        dateMillis: Long = System.currentTimeMillis(),
        description: String,
        referenceNumber: String? = null,
        notes: String? = null,
        entrySideOverride: LedgerEntrySide? = null,
        expenseCategoryPk: Long? = null,
        linkAsExpense: Boolean = false,
        expenseMerchant: String? = null,
        idempotencyKey: String? = null
    ): UUID? {
        if (amount <= BigDecimal.ZERO) throw BankingException("Transaction amount must be greater than zero.")
        val side = entrySideOverride ?: type.defaultSide
        if (linkAsExpense && !(type.canLinkAsExpense && side == LedgerEntrySide.DEBIT)) {
            throw BankingException("${type.rawValue} cannot be marked as an expense.")
        }
        return store.inTransaction { db ->
            if (!idempotencyKey.isNullOrEmpty()) {
                db.rawQuery("SELECT Z_PK FROM ZBANKTRANSACTION WHERE ZIDEMPOTENCYKEY = ?", arrayOf(idempotencyKey)).use { c ->
                    if (c.moveToFirst()) return@inTransaction null
                }
            }
            val now = System.currentTimeMillis()
            val txId = UUID.randomUUID()
            val finalDesc = description.trim().ifEmpty { type.rawValue }
            var linkedExpenseId: UUID? = null
            if (linkAsExpense) {
                val expId = UUID.randomUUID()
                linkedExpenseId = expId
                val src = if (account.isCashInHand) ExpensePaymentSource.CASH_IN_HAND else ExpensePaymentSource.BANK_ACCOUNT
                val expCv = ContentValues().apply {
                    putUuid("ZID", expId)
                    put("ZTITLE", finalDesc)
                    putDecimal("ZAMOUNT", amount.rounded(2))
                    putTimestamp("ZEXPENSEDATE", dateMillis)
                    if (expenseCategoryPk != null) put("ZEXPENSECATEGORY", expenseCategoryPk) else putNull("ZEXPENSECATEGORY")
                    put("ZPAYMENTSOURCERAW", src.rawValue)
                    put("ZSOURCELABELSNAPSHOT", displayTitle)
                    putUuid("ZLINKEDBANKACCOUNTID", account.id)
                    putUuid("ZLINKEDBANKTRANSACTIONID", txId)
                    put("ZMERCHANT", expenseMerchant?.trim()?.takeIf { it.isNotEmpty() })
                    put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                    putTimestamp("ZCREATEDAT", now)
                }
                store.insertRow(db, "ExpenseEntry", "ZEXPENSEENTRY", expCv)
            }
            val txCv = ContentValues().apply {
                putUuid("ZID", txId)
                putTimestamp("ZTRANSACTIONDATE", dateMillis)
                put("ZTRANSACTIONTYPERAW", type.rawValue)
                put("ZENTRYSIDERAW", side.rawValue)
                putDecimal("ZAMOUNT", amount.rounded(2))
                put("ZACCOUNT", account.pk)
                putUuid("ZLINKEDEXPENSEID", linkedExpenseId)
                put("ZREFERENCENUMBER", referenceNumber?.trim()?.takeIf { it.isNotEmpty() })
                put("ZTXDESCRIPTION", finalDesc)
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                put("ZIDEMPOTENCYKEY", idempotencyKey)
                put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                putTimestamp("ZCREATEDAT", now)
            }
            store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", txCv)
            store.updateRow(db, "ZBANKACCOUNT", account.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            txId
        }
    }

    fun updateBankTransaction(
        tx: BankTransactionEntity,
        amount: BigDecimal,
        dateMillis: Long,
        description: String,
        referenceNumber: String?,
        notes: String?,
        transactionType: BankTransactionType? = null,
        entrySide: LedgerEntrySide? = null,
        tdsAmount: BigDecimal? = null,
        linkAsExpense: Boolean? = null,
        expenseCategoryPk: Long? = null,
        expenseMerchant: String? = null
    ) {
        val oldType = tx.transactionType
        val effectiveType = transactionType ?: oldType
        if (effectiveType == BankTransactionType.FD_RENEWAL) {
            if (amount < BigDecimal.ZERO) throw BankingException("Amount cannot be negative.")
        } else {
            if (amount <= BigDecimal.ZERO) throw BankingException("Transaction amount must be greater than zero.")
        }
        val state = store.state.value
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val descTrim = description.trim()
            val cleanDesc = when {
                descTrim.isEmpty() -> effectiveType.rawValue
                transactionType != null && transactionType != oldType && descTrim == oldType.rawValue -> effectiveType.rawValue
                else -> descTrim
            }
            val cleanRef = referenceNumber?.trim()?.takeIf { it.isNotEmpty() }
            val cleanNotes = notes?.trim()?.takeIf { it.isNotEmpty() }
            val resolvedSide = when {
                entrySide != null -> entrySide
                transactionType != null && transactionType != oldType && transactionType != BankTransactionType.ADJUSTMENT -> transactionType.defaultSide
                else -> tx.entrySide
            }

            val linkedIncome = state.passiveIncomeEntries.firstOrNull { it.linkedBankTransactionId == tx.id }
            val linkedFDInt = state.fdInterestTransactions.firstOrNull { it.linkedBankTransactionId == tx.id }
            val txAccount = tx.accountPk?.let { state.bankAccountsByPk[it] }
            val isCashAccount = txAccount?.let { it.isCashInHand || it.accountType == BankAccountType.CASH } == true
            val finalAmount: BigDecimal
            if (linkedFDInt != null) {
                val gross = amount
                val baseTds = tdsAmount ?: linkedIncome?.tdsAmount ?: linkedFDInt.tdsAmount
                val safeTds = maxOf(BigDecimal.ZERO, minOf(baseTds, gross))
                val netCredit = maxOf(BigDecimal.ZERO, gross.subtract(safeTds)).rounded(2)
                finalAmount = netCredit
                if (linkedIncome != null) {
                    store.updateRow(db, "ZPASSIVEINCOMEENTRY", linkedIncome.pk, ContentValues().apply {
                        putDecimal("ZGROSSAMOUNT", gross)
                        putDecimal("ZTDSAMOUNT", safeTds)
                        putDecimal("ZNETAMOUNT", netCredit)
                        putTimestamp("ZCREDITDATE", dateMillis)
                        put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(dateMillis))
                        put("ZNOTES", cleanNotes)
                    })
                }
                val oldTds = linkedFDInt.tdsAmount
                store.updateRow(db, "ZFDINTERESTTRANSACTION", linkedFDInt.pk, ContentValues().apply {
                    putDecimal("ZGROSSINTEREST", gross)
                    putDecimal("ZTDSAMOUNT", safeTds)
                    putDecimal("ZNETINTEREST", netCredit)
                    putTimestamp("ZCREDITDATE", dateMillis)
                    put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(dateMillis))
                    put("ZNOTES", cleanNotes)
                })
                linkedFDInt.fixedDepositPk?.let { fdPk ->
                    state.fixedDepositsByPk[fdPk]?.let { fd ->
                        val newTotalTds = maxOf(BigDecimal.ZERO, fd.tdsDeductedTotal.subtract(oldTds).add(safeTds))
                        store.updateRow(db, "ZFIXEDDEPOSIT", fdPk, ContentValues().apply {
                            putDecimal("ZTDSDEDUCTEDTOTAL", newTotalTds)
                            putTimestamp("ZUPDATEDAT", now)
                        })
                    }
                }
            } else if (effectiveType == BankTransactionType.INTEREST_CREDIT && !isCashAccount && txAccount != null) {
                val gross = amount
                val baseTds = tdsAmount ?: linkedIncome?.tdsAmount ?: BigDecimal.ZERO
                val safeTds = maxOf(BigDecimal.ZERO, minOf(baseTds, gross))
                val netCredit = maxOf(BigDecimal.ZERO, gross.subtract(safeTds)).rounded(2)
                finalAmount = netCredit
                if (linkedIncome != null) {
                    store.updateRow(db, "ZPASSIVEINCOMEENTRY", linkedIncome.pk, ContentValues().apply {
                        putDecimal("ZGROSSAMOUNT", gross)
                        putDecimal("ZTDSAMOUNT", safeTds)
                        putDecimal("ZNETAMOUNT", netCredit)
                        putTimestamp("ZCREDITDATE", dateMillis)
                        put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(dateMillis))
                        put("ZNOTES", cleanNotes)
                    })
                } else {
                    store.insertRow(db, "PassiveIncomeEntry", "ZPASSIVEINCOMEENTRY", ContentValues().apply {
                        putUuid("ZID", UUID.randomUUID())
                        put("ZINCOMESOURCERAW", "Bank Interest Income")
                        put("ZINCOMETYPERAW", BankIncomeType.SAVINGS_INTEREST.rawValue)
                        put("ZBANKNAME", state.bankNameFor(txAccount))
                        put("ZBANKACCOUNT", txAccount.pk)
                        putUuid("ZLINKEDBANKTRANSACTIONID", tx.id)
                        putDecimal("ZGROSSAMOUNT", gross)
                        putDecimal("ZTDSAMOUNT", safeTds)
                        putDecimal("ZNETAMOUNT", netCredit)
                        putTimestamp("ZCREDITDATE", dateMillis)
                        put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(dateMillis))
                        put("ZIDEMPOTENCYKEY", "bank-int-${tx.id}")
                        put("ZNOTES", cleanNotes)
                        putTimestamp("ZCREATEDAT", now)
                    })
                }
            } else {
                if (linkedIncome != null) {
                    store.deleteRow(db, "ZPASSIVEINCOMEENTRY", linkedIncome.pk)
                }
                finalAmount = amount.rounded(2)
            }

            if (effectiveType == BankTransactionType.OPENING_BALANCE && tx.accountPk != null) {
                store.updateRow(db, "ZBANKACCOUNT", tx.accountPk, ContentValues().apply {
                    putDecimal("ZOPENINGBALANCE", finalAmount)
                    putTimestamp("ZOPENINGBALANCEDATE", dateMillis)
                })
            }

            if (tx.transferGroupId != null) {
                state.bankTransactions.filter { it.transferGroupId == tx.transferGroupId && it.id != tx.id }.forEach { peer ->
                    store.updateRow(db, "ZBANKTRANSACTION", peer.pk, ContentValues().apply {
                        putDecimal("ZAMOUNT", finalAmount)
                        putTimestamp("ZTRANSACTIONDATE", dateMillis)
                        put("ZREFERENCENUMBER", cleanRef)
                        put("ZNOTES", cleanNotes)
                        put("ZAUDITLOG", (peer.auditLog ?: "") + "\nSynced edit on ${Formatters.formatDateTimeAbbreviated(now)}")
                    })
                    peer.accountPk?.let { pAccPk ->
                        store.updateRow(db, "ZBANKACCOUNT", pAccPk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
                    }
                }
            }

            if (tx.linkedCreditCardTransactionId != null) {
                state.creditCardTransactions.filter {
                    it.id == tx.linkedCreditCardTransactionId || it.linkedBankTransactionId == tx.id
                }.forEach { ccTx ->
                    store.updateRow(db, "ZCREDITCARDTRANSACTION", ccTx.pk, ContentValues().apply {
                        putDecimal("ZAMOUNT", finalAmount)
                        putTimestamp("ZTRANSACTIONDATE", dateMillis)
                        put("ZREFERENCENUMBER", cleanRef)
                        put("ZNOTES", cleanNotes)
                    })
                    ccTx.creditCardPk?.let { cardPk ->
                        store.updateRow(db, "ZCREDITCARD", cardPk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
                    }
                }
            }

            var linkedExpId = tx.linkedExpenseId
            val existingExp = state.expenseEntries.firstOrNull {
                it.id == tx.linkedExpenseId || it.linkedBankTransactionId == tx.id
            }
            if (linkAsExpense == false) {
                if (existingExp != null) store.deleteRow(db, "ZEXPENSEENTRY", existingExp.pk)
                linkedExpId = null
            } else if (linkAsExpense == true) {
                if (!(effectiveType.canLinkAsExpense && resolvedSide == LedgerEntrySide.DEBIT)) {
                    throw BankingException("${effectiveType.rawValue} cannot be marked as an expense.")
                }
                if (existingExp != null) {
                    store.updateRow(db, "ZEXPENSEENTRY", existingExp.pk, ContentValues().apply {
                        putDecimal("ZAMOUNT", finalAmount)
                        putTimestamp("ZEXPENSEDATE", dateMillis)
                        put("ZTITLE", cleanDesc)
                        if (expenseCategoryPk != null) put("ZEXPENSECATEGORY", expenseCategoryPk) else putNull("ZEXPENSECATEGORY")
                        put("ZMERCHANT", expenseMerchant?.trim()?.takeIf { it.isNotEmpty() })
                        put("ZNOTES", cleanNotes)
                    })
                } else {
                    val acc = tx.accountPk?.let { state.bankAccountsByPk[it] }
                    val src = if (acc?.isCashInHand == true) ExpensePaymentSource.CASH_IN_HAND else ExpensePaymentSource.BANK_ACCOUNT
                    val newExpId = UUID.randomUUID()
                    linkedExpId = newExpId
                    store.insertRow(db, "ExpenseEntry", "ZEXPENSEENTRY", ContentValues().apply {
                        putUuid("ZID", newExpId)
                        put("ZTITLE", cleanDesc)
                        putDecimal("ZAMOUNT", finalAmount)
                        putTimestamp("ZEXPENSEDATE", dateMillis)
                        if (expenseCategoryPk != null) put("ZEXPENSECATEGORY", expenseCategoryPk) else putNull("ZEXPENSECATEGORY")
                        put("ZPAYMENTSOURCERAW", src.rawValue)
                        put("ZSOURCELABELSNAPSHOT", acc?.let { state.displayTitleFor(it) } ?: "Bank Account")
                        putUuid("ZLINKEDBANKACCOUNTID", acc?.id)
                        putUuid("ZLINKEDBANKTRANSACTIONID", tx.id)
                        put("ZMERCHANT", expenseMerchant?.trim()?.takeIf { it.isNotEmpty() })
                        put("ZNOTES", cleanNotes)
                        putTimestamp("ZCREATEDAT", now)
                    })
                }
            } else if (existingExp != null) {
                if (!(effectiveType.canLinkAsExpense && resolvedSide == LedgerEntrySide.DEBIT)) {
                    store.deleteRow(db, "ZEXPENSEENTRY", existingExp.pk)
                    linkedExpId = null
                } else {
                    store.updateRow(db, "ZEXPENSEENTRY", existingExp.pk, ContentValues().apply {
                        putDecimal("ZAMOUNT", finalAmount)
                        putTimestamp("ZEXPENSEDATE", dateMillis)
                        put("ZTITLE", cleanDesc)
                        put("ZNOTES", cleanNotes)
                    })
                }
            }

            val stamp = Formatters.formatDateTimeAbbreviated(now)
            val typeNote = if (oldType != effectiveType) ", ${oldType.rawValue} → ${effectiveType.rawValue}" else ""
            val newLog = (tx.auditLog ?: "") + "\nEdited on $stamp (prev ${tx.amount.formattedINR()} → ${finalAmount.formattedINR()}$typeNote)"
            store.updateRow(db, "ZBANKTRANSACTION", tx.pk, ContentValues().apply {
                putTimestamp("ZTRANSACTIONDATE", dateMillis)
                put("ZTRANSACTIONTYPERAW", effectiveType.rawValue)
                put("ZTXDESCRIPTION", cleanDesc)
                put("ZREFERENCENUMBER", cleanRef)
                put("ZNOTES", cleanNotes)
                put("ZENTRYSIDERAW", resolvedSide.rawValue)
                putDecimal("ZAMOUNT", finalAmount)
                putUuid("ZLINKEDEXPENSEID", linkedExpId)
                put("ZAUDITLOG", newLog)
            })
            tx.accountPk?.let { accPk ->
                store.updateRow(db, "ZBANKACCOUNT", accPk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            }
        }
    }

    fun deleteBankTransactionById(txId: UUID) {
        val tx = store.state.value.bankTransactions.firstOrNull { it.id == txId } ?: return
        deleteBankTransaction(tx)
    }

    fun toggleSalaryStatus(tx: BankTransactionEntity, forceSalary: Boolean? = null) {
        if (!tx.canToggleSalaryStatus) {
            throw BankingException("This credit entry cannot be marked as Salary.")
        }
        val nextSalary = forceSalary ?: !tx.isSalaryCredit
        val newType = if (nextSalary) BankTransactionType.SALARY_CREDIT else BankTransactionType.DEPOSIT
        val prev = tx.transactionType.rawValue
        val now = System.currentTimeMillis()
        val stamp = Formatters.formatDateTimeAbbreviated(now)
        val entryNote = "Marked ${newType.rawValue} (was $prev) on $stamp"
        val newLog = listOfNotNull(tx.auditLog?.trim()?.takeIf { it.isNotEmpty() }, entryNote).joinToString("\n")
        store.inTransaction { db ->
            store.updateRow(db, "ZBANKTRANSACTION", tx.pk, ContentValues().apply {
                put("ZTRANSACTIONTYPERAW", newType.rawValue)
                put("ZAUDITLOG", newLog)
            })
            tx.accountPk?.let { accPk ->
                store.updateRow(db, "ZBANKACCOUNT", accPk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            }
        }
    }

    fun deleteBankTransaction(tx: BankTransactionEntity) {
        val state = store.state.value
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            if (tx.transferGroupId != null) {
                state.bankTransactions.filter { it.transferGroupId == tx.transferGroupId && it.id != tx.id }.forEach { peer ->
                    peer.accountPk?.let { store.updateRow(db, "ZBANKACCOUNT", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
                    store.deleteRow(db, "ZBANKTRANSACTION", peer.pk)
                }
            }
            state.passiveIncomeEntries.filter { it.linkedBankTransactionId == tx.id }.forEach {
                store.deleteRow(db, "ZPASSIVEINCOMEENTRY", it.pk)
            }
            state.fdInterestTransactions.filter { it.linkedBankTransactionId == tx.id }.forEach { fdInt ->
                fdInt.fixedDepositPk?.let { fdPk ->
                    state.fixedDepositsByPk[fdPk]?.let { fd ->
                        val newTds = maxOf(BigDecimal.ZERO, fd.tdsDeductedTotal.subtract(fdInt.tdsAmount))
                        store.updateRow(db, "ZFIXEDDEPOSIT", fdPk, ContentValues().apply {
                            putDecimal("ZTDSDEDUCTEDTOTAL", newTds)
                            putTimestamp("ZUPDATEDAT", now)
                        })
                    }
                }
                store.deleteRow(db, "ZFDINTERESTTRANSACTION", fdInt.pk)
            }
            state.expenseEntries.filter { it.id == tx.linkedExpenseId || it.linkedBankTransactionId == tx.id }.forEach {
                store.deleteRow(db, "ZEXPENSEENTRY", it.pk)
            }
            if (tx.linkedCreditCardTransactionId != null) {
                state.creditCardTransactions.filter {
                    it.id == tx.linkedCreditCardTransactionId || it.linkedBankTransactionId == tx.id
                }.forEach { ccTx ->
                    ccTx.creditCardPk?.let { store.updateRow(db, "ZCREDITCARD", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
                    store.deleteRow(db, "ZCREDITCARDTRANSACTION", ccTx.pk)
                }
            }
            if (tx.accountPk != null) {
                val accCv = ContentValues().apply {
                    if (tx.transactionType == BankTransactionType.OPENING_BALANCE) putDecimal("ZOPENINGBALANCE", BigDecimal.ZERO)
                    putTimestamp("ZUPDATEDAT", now)
                }
                store.updateRow(db, "ZBANKACCOUNT", tx.accountPk, accCv)
            }
            store.deleteRow(db, "ZBANKTRANSACTION", tx.pk)
        }
    }

    fun recordSavingsInterest(
        account: BankAccountEntity,
        displayTitle: String,
        bankName: String,
        grossInterest: BigDecimal,
        tdsAmount: BigDecimal = BigDecimal.ZERO,
        creditDateMillis: Long = System.currentTimeMillis(),
        incomeType: BankIncomeType = BankIncomeType.SAVINGS_INTEREST,
        referenceNumber: String? = null,
        notes: String? = null,
        idempotencyKey: String? = null
    ) {
        recordSavingsInterestReturningId(
            account = account,
            displayTitle = displayTitle,
            bankName = bankName,
            grossInterest = grossInterest,
            tdsAmount = tdsAmount,
            creditDateMillis = creditDateMillis,
            incomeType = incomeType,
            referenceNumber = referenceNumber,
            notes = notes,
            idempotencyKey = idempotencyKey
        )
    }

    fun recordSavingsInterestReturningId(
        account: BankAccountEntity,
        displayTitle: String,
        bankName: String,
        grossInterest: BigDecimal,
        tdsAmount: BigDecimal = BigDecimal.ZERO,
        creditDateMillis: Long = System.currentTimeMillis(),
        incomeType: BankIncomeType = BankIncomeType.SAVINGS_INTEREST,
        referenceNumber: String? = null,
        notes: String? = null,
        idempotencyKey: String? = null
    ): UUID {
        if (account.isCashInHand || account.accountType == BankAccountType.CASH) {
            throw BankingException("Cash in Hand wallets cannot record bank passive interest.")
        }
        if (grossInterest <= BigDecimal.ZERO) throw BankingException("Interest amount must be greater than zero.")
        val safeTds = maxOf(BigDecimal.ZERO, minOf(tdsAmount, grossInterest))
        val netCredit = grossInterest.subtract(safeTds).rounded(2)
        return store.inTransaction { db ->
            if (!idempotencyKey.isNullOrEmpty()) {
                db.rawQuery("SELECT Z_PK FROM ZPASSIVEINCOMEENTRY WHERE ZIDEMPOTENCYKEY = ?", arrayOf(idempotencyKey)).use { c ->
                    if (c.moveToFirst()) throw BankingException("This interest credit has already been recorded.")
                }
            }
            val now = System.currentTimeMillis()
            val txId = UUID.randomUUID()
            val noteText = if (safeTds > BigDecimal.ZERO) "Gross: ${grossInterest.formattedINR()}, TDS: ${safeTds.formattedINR()}. ${notes ?: ""}" else notes
            store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                putUuid("ZID", txId)
                putTimestamp("ZTRANSACTIONDATE", creditDateMillis)
                put("ZTRANSACTIONTYPERAW", BankTransactionType.INTEREST_CREDIT.rawValue)
                put("ZENTRYSIDERAW", LedgerEntrySide.CREDIT.rawValue)
                putDecimal("ZAMOUNT", netCredit)
                put("ZACCOUNT", account.pk)
                put("ZREFERENCENUMBER", referenceNumber?.trim()?.takeIf { it.isNotEmpty() })
                put("ZTXDESCRIPTION", "${incomeType.rawValue} – $displayTitle")
                put("ZNOTES", noteText?.trim()?.takeIf { it.isNotEmpty() })
                put("ZIDEMPOTENCYKEY", idempotencyKey)
                put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                putTimestamp("ZCREATEDAT", now)
            })
            store.insertRow(db, "PassiveIncomeEntry", "ZPASSIVEINCOMEENTRY", ContentValues().apply {
                putUuid("ZID", UUID.randomUUID())
                put("ZINCOMESOURCERAW", "Bank Interest Income")
                put("ZINCOMETYPERAW", incomeType.rawValue)
                put("ZBANKNAME", bankName)
                put("ZBANKACCOUNT", account.pk)
                putUuid("ZLINKEDBANKTRANSACTIONID", txId)
                putDecimal("ZGROSSAMOUNT", grossInterest)
                putDecimal("ZTDSAMOUNT", safeTds)
                putDecimal("ZNETAMOUNT", netCredit)
                putTimestamp("ZCREDITDATE", creditDateMillis)
                put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(creditDateMillis))
                put("ZIDEMPOTENCYKEY", idempotencyKey ?: "bank-int-$txId")
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                putTimestamp("ZCREATEDAT", now)
            })
            store.updateRow(db, "ZBANKACCOUNT", account.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            txId
        }
    }

    fun transferBetweenAccounts(
        source: BankAccountEntity,
        sourceDisplayTitle: String,
        destination: BankAccountEntity,
        destinationDisplayTitle: String,
        amount: BigDecimal,
        dateMillis: Long = System.currentTimeMillis(),
        referenceNumber: String? = null,
        notes: String? = null
    ) {
        transferBetweenAccountsReturningPair(
            source = source,
            sourceDisplayTitle = sourceDisplayTitle,
            destination = destination,
            destinationDisplayTitle = destinationDisplayTitle,
            amount = amount,
            dateMillis = dateMillis,
            referenceNumber = referenceNumber,
            notes = notes
        )
    }

    fun transferBetweenAccountsReturningPair(
        source: BankAccountEntity,
        sourceDisplayTitle: String,
        destination: BankAccountEntity,
        destinationDisplayTitle: String,
        amount: BigDecimal,
        dateMillis: Long = System.currentTimeMillis(),
        referenceNumber: String? = null,
        notes: String? = null,
        customOutDescription: String? = null,
        customInDescription: String? = null
    ): Pair<UUID, UUID> {
        if (source.id == destination.id) throw BankingException("Source and destination bank accounts must be different.")
        if (amount <= BigDecimal.ZERO) throw BankingException("Transfer amount must be greater than zero.")
        val outTxId = UUID.randomUUID()
        val inTxId = UUID.randomUUID()
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val groupId = UUID.randomUUID()
            val cleanRef = referenceNumber?.trim()?.takeIf { it.isNotEmpty() }
            val cleanNotes = notes?.trim()?.takeIf { it.isNotEmpty() }
            val outDesc = customOutDescription?.trim()?.takeIf { it.isNotEmpty() } ?: "Transfer to $destinationDisplayTitle"
            val inDesc = customInDescription?.trim()?.takeIf { it.isNotEmpty() } ?: "Transfer from $sourceDisplayTitle"
            store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                putUuid("ZID", outTxId)
                putTimestamp("ZTRANSACTIONDATE", dateMillis)
                put("ZTRANSACTIONTYPERAW", BankTransactionType.BANK_TRANSFER_OUT.rawValue)
                put("ZENTRYSIDERAW", LedgerEntrySide.DEBIT.rawValue)
                putDecimal("ZAMOUNT", amount.rounded(2))
                put("ZACCOUNT", source.pk)
                putUuid("ZCOUNTERPARTYACCOUNTID", destination.id)
                putUuid("ZTRANSFERGROUPID", groupId)
                put("ZREFERENCENUMBER", cleanRef)
                put("ZTXDESCRIPTION", outDesc)
                put("ZNOTES", cleanNotes)
                put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                putTimestamp("ZCREATEDAT", now)
            })
            store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                putUuid("ZID", inTxId)
                putTimestamp("ZTRANSACTIONDATE", dateMillis)
                put("ZTRANSACTIONTYPERAW", BankTransactionType.BANK_TRANSFER_IN.rawValue)
                put("ZENTRYSIDERAW", LedgerEntrySide.CREDIT.rawValue)
                putDecimal("ZAMOUNT", amount.rounded(2))
                put("ZACCOUNT", destination.pk)
                putUuid("ZCOUNTERPARTYACCOUNTID", source.id)
                putUuid("ZTRANSFERGROUPID", groupId)
                put("ZREFERENCENUMBER", cleanRef)
                put("ZTXDESCRIPTION", inDesc)
                put("ZNOTES", cleanNotes)
                put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                putTimestamp("ZCREATEDAT", now)
            })
            store.updateRow(db, "ZBANKACCOUNT", source.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            store.updateRow(db, "ZBANKACCOUNT", destination.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
        }
        return outTxId to inTxId
    }

    fun linkExistingTransactionsAsTransfer(
        importedTxId: UUID,
        existingPeerTxId: UUID,
        importedAccount: BankAccountEntity,
        counterpartyAccount: BankAccountEntity
    ): LinkedExistingTransferUndoRecord {
        val state = store.state.value
        val tx = state.bankTransactions.firstOrNull { it.id == importedTxId }
            ?: throw BankingException("Imported transaction could not be found for linking.")
        val peer = state.bankTransactions.firstOrNull { it.id == existingPeerTxId }
            ?: throw BankingException("Selected counterparty transaction could not be found.")
        if (importedAccount.id == counterpartyAccount.id) {
            throw BankingException("Paired transfer accounts must be different.")
        }
        if (tx.transferGroupId != null || peer.transferGroupId != null) {
            throw BankingException("One of the selected transactions is already linked to a transfer.")
        }
        if (tx.entrySide == peer.entrySide) {
            throw BankingException("Counterparty entry must be on the opposite Credit/Debit side.")
        }
        val prevPeerType = peer.transactionTypeRaw
        val isImportedDebit = tx.entrySide == LedgerEntrySide.DEBIT
        val importedTypeRaw = if (isImportedDebit) BankTransactionType.BANK_TRANSFER_OUT.rawValue else BankTransactionType.BANK_TRANSFER_IN.rawValue
        val peerTypeRaw = if (isImportedDebit) BankTransactionType.BANK_TRANSFER_IN.rawValue else BankTransactionType.BANK_TRANSFER_OUT.rawValue
        val groupId = UUID.randomUUID()

        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val stamp = Formatters.formatDateTimeAbbreviated(now)
            val importedTitle = state.displayTitleFor(importedAccount)
            val newPeerLog = listOfNotNull(
                peer.auditLog?.trim()?.takeIf { it.isNotEmpty() },
                "Paired with $importedTitle on $stamp"
            ).joinToString("\n")
            store.updateRow(db, "ZBANKTRANSACTION", tx.pk, ContentValues().apply {
                putUuid("ZTRANSFERGROUPID", groupId)
                putUuid("ZCOUNTERPARTYACCOUNTID", counterpartyAccount.id)
                put("ZTRANSACTIONTYPERAW", importedTypeRaw)
            })
            store.updateRow(db, "ZBANKTRANSACTION", peer.pk, ContentValues().apply {
                putUuid("ZTRANSFERGROUPID", groupId)
                putUuid("ZCOUNTERPARTYACCOUNTID", importedAccount.id)
                put("ZTRANSACTIONTYPERAW", peerTypeRaw)
                if (peer.referenceNumber.isNullOrBlank() && !tx.referenceNumber.isNullOrBlank()) {
                    put("ZREFERENCENUMBER", tx.referenceNumber)
                }
                put("ZAUDITLOG", newPeerLog)
            })
            store.updateRow(db, "ZBANKACCOUNT", importedAccount.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            store.updateRow(db, "ZBANKACCOUNT", counterpartyAccount.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
        }
        return LinkedExistingTransferUndoRecord(
            importedTxId = importedTxId,
            existingPeerTxId = existingPeerTxId,
            previousPeerTypeRaw = prevPeerType
        )
    }

    fun unlinkExistingTransferLinks(links: List<LinkedExistingTransferUndoRecord>) {
        if (links.isEmpty()) return
        val state = store.state.value
        val byId = state.bankTransactions.associateBy { it.id }
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            links.forEach { link ->
                byId[link.importedTxId]?.let { impTx ->
                    store.updateRow(db, "ZBANKTRANSACTION", impTx.pk, ContentValues().apply {
                        putNull("ZTRANSFERGROUPID")
                        putNull("ZCOUNTERPARTYACCOUNTID")
                    })
                    impTx.accountPk?.let { store.updateRow(db, "ZBANKACCOUNT", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
                }
                byId[link.existingPeerTxId]?.let { peerTx ->
                    store.updateRow(db, "ZBANKTRANSACTION", peerTx.pk, ContentValues().apply {
                        putNull("ZTRANSFERGROUPID")
                        putNull("ZCOUNTERPARTYACCOUNTID")
                        put("ZTRANSACTIONTYPERAW", link.previousPeerTypeRaw)
                    })
                    peerTx.accountPk?.let { store.updateRow(db, "ZBANKACCOUNT", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
                }
            }
        }
    }

    fun applyTransferLinkage(
        txId: UUID,
        counterparty: BankAccountEntity,
        isTransferOut: Boolean,
        existingUnlinkedPeer: BankTransactionEntity? = null
    ) {
        val state = store.state.value
        val tx = state.bankTransactions.firstOrNull { it.id == txId }
            ?: throw BankingException("Transaction could not be found.")
        val currentAcc = tx.accountPk?.let { state.bankAccountsByPk[it] }
            ?: throw BankingException("Missing bank account for this transaction.")
        if (currentAcc.id == counterparty.id) {
            throw BankingException("Source and destination bank accounts must be different.")
        }

        val currentTitle = state.displayTitleFor(currentAcc)
        val counterpartyTitle = state.displayTitleFor(counterparty)
        val newType = if (isTransferOut) BankTransactionType.BANK_TRANSFER_OUT else BankTransactionType.BANK_TRANSFER_IN
        val newSide = if (isTransferOut) LedgerEntrySide.DEBIT else LedgerEntrySide.CREDIT
        val peerType = if (isTransferOut) BankTransactionType.BANK_TRANSFER_IN else BankTransactionType.BANK_TRANSFER_OUT
        val peerSide = if (isTransferOut) LedgerEntrySide.CREDIT else LedgerEntrySide.DEBIT

        val descTrim = tx.txDescription.trim()
        val isGenericDesc = descTrim.isEmpty() ||
            descTrim.startsWith("Transfer to ") ||
            descTrim.startsWith("Transfer from ") ||
            BankTransactionType.values().any { it.rawValue.equals(descTrim, ignoreCase = true) }
        val resolvedDesc = if (isGenericDesc) {
            if (isTransferOut) "Transfer to $counterpartyTitle" else "Transfer from $counterpartyTitle"
        } else {
            tx.txDescription
        }

        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val stamp = Formatters.formatDateTimeAbbreviated(now)

            store.updateRow(db, "ZBANKTRANSACTION", tx.pk, ContentValues().apply {
                put("ZTRANSACTIONTYPERAW", newType.rawValue)
                put("ZENTRYSIDERAW", newSide.rawValue)
                putUuid("ZCOUNTERPARTYACCOUNTID", counterparty.id)
                put("ZTXDESCRIPTION", resolvedDesc)
                putNull("ZLINKEDEXPENSEID")
            })
            state.expenseEntries.filter { it.id == tx.linkedExpenseId || it.linkedBankTransactionId == tx.id }.forEach {
                store.deleteRow(db, "ZEXPENSEENTRY", it.pk)
            }

            val existingGroupId = tx.transferGroupId
            if (existingGroupId != null) {
                val peers = state.bankTransactions.filter { it.transferGroupId == existingGroupId && it.id != tx.id }
                val primaryPeer = peers.firstOrNull()
                if (primaryPeer != null) {
                    peers.drop(1).forEach { extra ->
                        extra.accountPk?.let { accPk ->
                            store.updateRow(db, "ZBANKACCOUNT", accPk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
                        }
                        store.deleteRow(db, "ZBANKTRANSACTION", extra.pk)
                    }
                    if (primaryPeer.accountPk != counterparty.pk) {
                        primaryPeer.accountPk?.let { oldAccPk ->
                            store.updateRow(db, "ZBANKACCOUNT", oldAccPk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
                        }
                    }
                    val pDescTrim = primaryPeer.txDescription.trim()
                    val pGeneric = pDescTrim.isEmpty() || pDescTrim.startsWith("Transfer to ") || pDescTrim.startsWith("Transfer from ")
                    val resolvedPeerDesc = if (pGeneric) {
                        if (isTransferOut) "Transfer from $currentTitle" else "Transfer to $currentTitle"
                    } else {
                        primaryPeer.txDescription
                    }
                    val newPeerLog = listOfNotNull(
                        primaryPeer.auditLog?.trim()?.takeIf { it.isNotEmpty() },
                        "Synced transfer update on $stamp"
                    ).joinToString("\n")
                    store.updateRow(db, "ZBANKTRANSACTION", primaryPeer.pk, ContentValues().apply {
                        put("ZACCOUNT", counterparty.pk)
                        put("ZTRANSACTIONTYPERAW", peerType.rawValue)
                        put("ZENTRYSIDERAW", peerSide.rawValue)
                        putDecimal("ZAMOUNT", tx.amount)
                        putTimestamp("ZTRANSACTIONDATE", tx.transactionDateMillis)
                        putUuid("ZCOUNTERPARTYACCOUNTID", currentAcc.id)
                        put("ZREFERENCENUMBER", tx.referenceNumber)
                        put("ZNOTES", tx.notes)
                        put("ZTXDESCRIPTION", resolvedPeerDesc)
                        put("ZAUDITLOG", newPeerLog)
                    })
                } else {
                    store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                        putUuid("ZID", UUID.randomUUID())
                        putTimestamp("ZTRANSACTIONDATE", tx.transactionDateMillis)
                        put("ZTRANSACTIONTYPERAW", peerType.rawValue)
                        put("ZENTRYSIDERAW", peerSide.rawValue)
                        putDecimal("ZAMOUNT", tx.amount)
                        put("ZACCOUNT", counterparty.pk)
                        putUuid("ZCOUNTERPARTYACCOUNTID", currentAcc.id)
                        putUuid("ZTRANSFERGROUPID", existingGroupId)
                        put("ZREFERENCENUMBER", tx.referenceNumber)
                        put("ZTXDESCRIPTION", if (isTransferOut) "Transfer from $currentTitle" else "Transfer to $currentTitle")
                        put("ZNOTES", tx.notes)
                        put("ZAUDITLOG", "Created on $stamp")
                        putTimestamp("ZCREATEDAT", now)
                    })
                }
            } else {
                val groupId = UUID.randomUUID()
                store.updateRow(db, "ZBANKTRANSACTION", tx.pk, ContentValues().apply {
                    putUuid("ZTRANSFERGROUPID", groupId)
                })
                if (existingUnlinkedPeer != null &&
                    existingUnlinkedPeer.transferGroupId == null &&
                    existingUnlinkedPeer.accountPk == counterparty.pk &&
                    existingUnlinkedPeer.id != tx.id
                ) {
                    val newPeerLog = listOfNotNull(
                        existingUnlinkedPeer.auditLog?.trim()?.takeIf { it.isNotEmpty() },
                        "Paired as transfer on $stamp"
                    ).joinToString("\n")
                    store.updateRow(db, "ZBANKTRANSACTION", existingUnlinkedPeer.pk, ContentValues().apply {
                        putUuid("ZTRANSFERGROUPID", groupId)
                        putUuid("ZCOUNTERPARTYACCOUNTID", currentAcc.id)
                        put("ZTRANSACTIONTYPERAW", peerType.rawValue)
                        put("ZENTRYSIDERAW", peerSide.rawValue)
                        putDecimal("ZAMOUNT", tx.amount)
                        putTimestamp("ZTRANSACTIONDATE", tx.transactionDateMillis)
                        if (existingUnlinkedPeer.referenceNumber.isNullOrBlank() && !tx.referenceNumber.isNullOrBlank()) {
                            put("ZREFERENCENUMBER", tx.referenceNumber)
                        }
                        put("ZAUDITLOG", newPeerLog)
                    })
                } else {
                    store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                        putUuid("ZID", UUID.randomUUID())
                        putTimestamp("ZTRANSACTIONDATE", tx.transactionDateMillis)
                        put("ZTRANSACTIONTYPERAW", peerType.rawValue)
                        put("ZENTRYSIDERAW", peerSide.rawValue)
                        putDecimal("ZAMOUNT", tx.amount)
                        put("ZACCOUNT", counterparty.pk)
                        putUuid("ZCOUNTERPARTYACCOUNTID", currentAcc.id)
                        putUuid("ZTRANSFERGROUPID", groupId)
                        put("ZREFERENCENUMBER", tx.referenceNumber)
                        put("ZTXDESCRIPTION", if (isTransferOut) "Transfer from $currentTitle" else "Transfer to $currentTitle")
                        put("ZNOTES", tx.notes)
                        put("ZAUDITLOG", "Created on $stamp")
                        putTimestamp("ZCREATEDAT", now)
                    })
                }
            }

            store.updateRow(db, "ZBANKACCOUNT", currentAcc.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            store.updateRow(db, "ZBANKACCOUNT", counterparty.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
        }
    }

    fun unlinkTransferRelationship(
        txId: UUID,
        deleteCounterpartyEntry: Boolean
    ) {
        val state = store.state.value
        val tx = state.bankTransactions.firstOrNull { it.id == txId } ?: return
        val groupId = tx.transferGroupId ?: return
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val stamp = Formatters.formatDateTimeAbbreviated(now)
            state.bankTransactions.filter { it.transferGroupId == groupId && it.id != tx.id }.forEach { peer ->
                if (deleteCounterpartyEntry) {
                    peer.accountPk?.let { store.updateRow(db, "ZBANKACCOUNT", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
                    store.deleteRow(db, "ZBANKTRANSACTION", peer.pk)
                } else {
                    val updatedPeerType = if (peer.transactionType.isTransfer) {
                        if (peer.entrySide == LedgerEntrySide.CREDIT) BankTransactionType.DEPOSIT else BankTransactionType.WITHDRAWAL
                    } else {
                        peer.transactionType
                    }
                    val newPeerLog = listOfNotNull(
                        peer.auditLog?.trim()?.takeIf { it.isNotEmpty() },
                        "Unlinked from transfer on $stamp"
                    ).joinToString("\n")
                    store.updateRow(db, "ZBANKTRANSACTION", peer.pk, ContentValues().apply {
                        putNull("ZTRANSFERGROUPID")
                        putNull("ZCOUNTERPARTYACCOUNTID")
                        put("ZTRANSACTIONTYPERAW", updatedPeerType.rawValue)
                        put("ZAUDITLOG", newPeerLog)
                    })
                    peer.accountPk?.let { store.updateRow(db, "ZBANKACCOUNT", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
                }
            }
            store.updateRow(db, "ZBANKTRANSACTION", tx.pk, ContentValues().apply {
                putNull("ZTRANSFERGROUPID")
                putNull("ZCOUNTERPARTYACCOUNTID")
            })
            tx.accountPk?.let { store.updateRow(db, "ZBANKACCOUNT", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
        }
    }

    companion object {
        fun matchingUnlinkedPeers(
            forDateMillis: Long,
            amount: BigDecimal,
            isTransferOut: Boolean,
            counterpartyTransactions: List<BankTransactionEntity>
        ): List<BankTransactionEntity> {
            if (amount <= BigDecimal.ZERO) return emptyList()
            val expectedPeerSide = if (isTransferOut) LedgerEntrySide.CREDIT else LedgerEntrySide.DEBIT
            val tolerance = BigDecimal("0.50")
            return counterpartyTransactions
                .filter { candidate ->
                    candidate.transferGroupId == null &&
                        candidate.entrySide == expectedPeerSide &&
                        candidate.amount.subtract(amount).abs() <= tolerance &&
                        kotlin.math.abs(Formatters.calendarDaysBetween(candidate.transactionDateMillis, forDateMillis)) <= 3
                }
                .sortedWith(
                    compareBy<BankTransactionEntity> {
                        kotlin.math.abs(Formatters.calendarDaysBetween(it.transactionDateMillis, forDateMillis))
                    }.thenByDescending { it.createdAtMillis }
                )
        }

        fun matchingUnlinkedFDCreationDebits(
            accountTransactions: List<BankTransactionEntity>,
            amount: BigDecimal,
            aroundDateMillis: Long,
            toleranceDays: Int = 5
        ): List<BankTransactionEntity> {
            if (amount <= BigDecimal.ZERO) return emptyList()
            val tolerance = BigDecimal("0.50")
            val fdKeywords = listOf(
                "fixed deposit", "term deposit", "td initial", "td payin",
                "fd creation", "open fd", "recurring deposit"
            )
            return accountTransactions
                .filter { tx ->
                    if (tx.entrySide != LedgerEntrySide.DEBIT) return@filter false
                    if (tx.linkedFDId != null) return@filter false
                    if (tx.transactionType == BankTransactionType.OPENING_BALANCE || tx.transactionType == BankTransactionType.FD_CLOSURE) {
                        return@filter false
                    }
                    if (tx.amount.subtract(amount).abs() > tolerance) return@filter false
                    val diff = abs(Formatters.calendarDaysBetween(tx.transactionDateMillis, aroundDateMillis))
                    if (diff > toleranceDays) return@filter false
                    val text = "${tx.txDescription} ${tx.notes ?: ""}".lowercase(Locale.US)
                    val hasKeyword = tx.transactionType == BankTransactionType.FD_CREATION || fdKeywords.any { text.contains(it) }
                    hasKeyword || tx.transactionType == BankTransactionType.INVESTMENT_OUTFLOW
                }
                .sortedWith(
                    compareByDescending<BankTransactionEntity> { tx ->
                        val text = "${tx.txDescription} ${tx.notes ?: ""}".lowercase(Locale.US)
                        fdKeywords.any { text.contains(it) }
                    }.thenBy { tx ->
                        abs(tx.transactionDateMillis - aroundDateMillis)
                    }
                )
        }

        fun linkedFDCreationTransactions(
            fd: FixedDepositEntity,
            accountTransactions: List<BankTransactionEntity>
        ): List<BankTransactionEntity> {
            val expectedKey = "fd-create-${fd.id}"
            return accountTransactions.filter { tx ->
                tx.transactionType == BankTransactionType.FD_CREATION &&
                    (tx.linkedFDId == fd.id || tx.idempotencyKey == expectedKey)
            }
        }
    }

    fun ensureDefaultCashInHandAccount(categoryPk: Long? = null): BankAccountEntity {
        val state = store.state.value
        if (categoryPk != null) {
            state.bankAccounts.firstOrNull { (it.isCashInHand || it.accountType == BankAccountType.CASH) && it.categoryPk == categoryPk }?.let { return it }
        }
        state.bankAccounts.firstOrNull { it.isCashInHand || it.accountType == BankAccountType.CASH }?.let { anyCash ->
            if (categoryPk != null && anyCash.categoryPk == null) {
                store.inTransaction { db ->
                    store.updateRow(db, "ZBANKACCOUNT", anyCash.pk, ContentValues().apply { put("ZCATEGORY", categoryPk) })
                }
                return store.state.value.bankAccountsByPk[anyCash.pk] ?: anyCash
            }
            return anyCash
        }
        val pk = store.inTransaction { db ->
            val instPk = findOrCreateInstitutionLocked(db, "Cash", "CASH")
            val now = System.currentTimeMillis()
            store.insertRow(db, "BankAccount", "ZBANKACCOUNT", ContentValues().apply {
                putUuid("ZID", UUID.randomUUID())
                put("ZINSTITUTION", instPk)
                if (categoryPk != null) put("ZCATEGORY", categoryPk) else putNull("ZCATEGORY")
                put("ZBANKNAMESNAPSHOT", "Cash")
                put("ZNICKNAME", "Cash in Hand")
                put("ZACCOUNTTYPERAW", BankAccountType.CASH.rawValue)
                putBool("ZISCASHINHAND", true)
                putDecimal("ZOPENINGBALANCE", BigDecimal.ZERO)
                putTimestamp("ZOPENINGBALANCEDATE", now)
                putDecimal("ZINTERESTRATE", BigDecimal.ZERO)
                put("ZINTERESTCALCULATIONFREQUENCYRAW", InterestFrequency.QUARTERLY.rawValue)
                put("ZINTERESTCREDITFREQUENCYRAW", InterestFrequency.QUARTERLY.rawValue)
                put("ZSTATUSRAW", BankAccountStatus.ACTIVE.rawValue)
                put("ZNOTES", "Default physical cash wallet funded via bank ATM/cash withdrawals")
                putTimestamp("ZCREATEDAT", now)
                putTimestamp("ZUPDATEDAT", now)
            })
        }
        return store.state.value.bankAccountsByPk[pk]!!
    }

    fun withdrawCashToHand(
        fromAccount: BankAccountEntity,
        fromDisplayTitle: String,
        amount: BigDecimal,
        dateMillis: Long = System.currentTimeMillis(),
        referenceNumber: String? = null,
        notes: String? = null
    ) {
        val cashAcc = ensureDefaultCashInHandAccount(fromAccount.categoryPk)
        if (fromAccount.id == cashAcc.id) throw BankingException("Source and destination bank accounts must be different.")
        if (amount <= BigDecimal.ZERO) throw BankingException("Transfer amount must be greater than zero.")
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val groupId = UUID.randomUUID()
            val cleanRef = referenceNumber?.trim()?.takeIf { it.isNotEmpty() }
            val cleanNotes = notes?.trim()?.takeIf { it.isNotEmpty() } ?: "Cash withdrawn to Cash in Hand"
            store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                putUuid("ZID", UUID.randomUUID())
                putTimestamp("ZTRANSACTIONDATE", dateMillis)
                put("ZTRANSACTIONTYPERAW", BankTransactionType.BANK_TRANSFER_OUT.rawValue)
                put("ZENTRYSIDERAW", LedgerEntrySide.DEBIT.rawValue)
                putDecimal("ZAMOUNT", amount.rounded(2))
                put("ZACCOUNT", fromAccount.pk)
                putUuid("ZCOUNTERPARTYACCOUNTID", cashAcc.id)
                putUuid("ZTRANSFERGROUPID", groupId)
                put("ZREFERENCENUMBER", cleanRef)
                put("ZTXDESCRIPTION", "Cash Withdrawal → Cash in Hand")
                put("ZNOTES", cleanNotes)
                put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                putTimestamp("ZCREATEDAT", now)
            })
            store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                putUuid("ZID", UUID.randomUUID())
                putTimestamp("ZTRANSACTIONDATE", dateMillis)
                put("ZTRANSACTIONTYPERAW", BankTransactionType.BANK_TRANSFER_IN.rawValue)
                put("ZENTRYSIDERAW", LedgerEntrySide.CREDIT.rawValue)
                putDecimal("ZAMOUNT", amount.rounded(2))
                put("ZACCOUNT", cashAcc.pk)
                putUuid("ZCOUNTERPARTYACCOUNTID", fromAccount.id)
                putUuid("ZTRANSFERGROUPID", groupId)
                put("ZREFERENCENUMBER", cleanRef)
                put("ZTXDESCRIPTION", "Cash Received from $fromDisplayTitle")
                put("ZNOTES", cleanNotes)
                put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                putTimestamp("ZCREATEDAT", now)
            })
            store.updateRow(db, "ZBANKACCOUNT", fromAccount.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            store.updateRow(db, "ZBANKACCOUNT", cashAcc.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
        }
    }

    // MARK: - Fixed Deposits & RD

    fun removeFDCreationBankDebit(fd: FixedDepositEntity): Int {
        val state = store.state.value
        val accountPk = fd.bankAccountPk
        if (accountPk == null) {
            store.inTransaction { db ->
                val now = System.currentTimeMillis()
                store.updateRow(db, "ZFIXEDDEPOSIT", fd.pk, ContentValues().apply {
                    put("ZDEDUCTFROMBANKBALANCE", 0)
                    putTimestamp("ZUPDATEDAT", now)
                })
            }
            return 0
        }
        val accountTxs = state.transactionsForBankAccount(accountPk)
        val matchingTxs = linkedFDCreationTransactions(fd, accountTxs)
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            matchingTxs.forEach { tx ->
                store.deleteRow(db, "ZBANKTRANSACTION", tx.pk)
            }
            store.updateRow(db, "ZFIXEDDEPOSIT", fd.pk, ContentValues().apply {
                put("ZDEDUCTFROMBANKBALANCE", 0)
                putTimestamp("ZUPDATEDAT", now)
            })
            store.updateRow(db, "ZBANKACCOUNT", accountPk, ContentValues().apply {
                putTimestamp("ZUPDATEDAT", now)
            })
        }
        return matchingTxs.size
    }

    fun createFixedDeposit(
        bankAccount: BankAccountEntity,
        bankName: String,
        fdName: String = "",
        fdNumber: String? = null,
        depositKind: DepositKind = DepositKind.FIXED_DEPOSIT,
        monthlyInstallment: BigDecimal? = null,
        totalInstallmentsCount: Int? = null,
        installmentsPaidCount: Int? = null,
        principalAmount: BigDecimal,
        bookingDateMillis: Long = System.currentTimeMillis(),
        tenureYears: Int = 1,
        tenureMonths: Int = 0,
        tenureDays: Int = 0,
        maturityDateOverrideMillis: Long? = null,
        interestRate: BigDecimal,
        interestType: FDInterestType = FDInterestType.CUMULATIVE,
        compoundingFrequency: InterestFrequency = InterestFrequency.QUARTERLY,
        payoutFrequency: FDPayoutFrequency = FDPayoutFrequency.AT_MATURITY,
        calculationConvention: FDCalculationConvention = FDCalculationConvention.INDIAN_QUARTERLY,
        bankConfirmedMaturityAmount: BigDecimal? = null,
        nominee: String? = null,
        notes: String? = null,
        deductFromBankBalance: Boolean = true,
        parentFDId: UUID? = null
    ): Long {
        val safeRate = maxOf(BigDecimal.ZERO, interestRate)
        val effectivePrincipal: BigDecimal
        val instAmt: BigDecimal?
        val totalInst: Int?
        val paidInst: Int?
        if (depositKind == DepositKind.RECURRING_DEPOSIT) {
            val inst = monthlyInstallment ?: principalAmount
            val paid = max(1, installmentsPaidCount ?: 1)
            if (inst <= BigDecimal.ZERO) throw BankingException("RD monthly installment must be greater than zero.")
            effectivePrincipal = inst.multiply(BigDecimal(paid)).rounded(2)
            instAmt = inst
            totalInst = totalInstallmentsCount ?: max(1, tenureYears * 12 + tenureMonths)
            paidInst = paid
        } else {
            if (principalAmount <= BigDecimal.ZERO) throw BankingException("FD principal amount must be greater than zero.")
            effectivePrincipal = principalAmount
            instAmt = null; totalInst = null; paidInst = null
        }

        val resolvedMat = maturityDateOverrideMillis ?: BankingCalculator.calculateMaturityDate(
            bookingDateMillis, max(0, tenureYears), max(0, tenureMonths), max(0, tenureDays)
        )
        val resolvedIntType = if (depositKind == DepositKind.RECURRING_DEPOSIT) FDInterestType.CUMULATIVE else interestType
        val resolvedPayout = if (depositKind == DepositKind.RECURRING_DEPOSIT || resolvedIntType == FDInterestType.CUMULATIVE) {
            FDPayoutFrequency.AT_MATURITY
        } else payoutFrequency

        val projectedMat = when {
            depositKind == DepositKind.RECURRING_DEPOSIT ->
                BankingCalculator.calculateRDMaturity(instAmt!!, safeRate, totalInst!!, compoundingFrequency)
            resolvedIntType == FDInterestType.CUMULATIVE ->
                BankingCalculator.calculateCumulativeMaturity(
                    effectivePrincipal, safeRate, bookingDateMillis, resolvedMat,
                    compoundingFrequency, calculationConvention
                )
            else -> effectivePrincipal
        }

        return store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val fdId = UUID.randomUUID()
            val cleanName = fdName.trim()
            val displayName = cleanName.ifEmpty {
                if (depositKind == DepositKind.RECURRING_DEPOSIT) "$bankName Recurring Deposit" else "$bankName Fixed Deposit"
            }
            val fdPk = store.insertRow(db, "FixedDeposit", "ZFIXEDDEPOSIT", ContentValues().apply {
                putUuid("ZID", fdId)
                put("ZFDNAME", cleanName)
                put("ZFDNUMBER", fdNumber?.trim()?.takeIf { it.isNotEmpty() })
                put("ZDEPOSITKINDRAW", depositKind.rawValue)
                putDecimal("ZMONTHLYINSTALLMENT", instAmt)
                if (totalInst != null) put("ZTOTALINSTALLMENTSCOUNT", totalInst) else putNull("ZTOTALINSTALLMENTSCOUNT")
                if (paidInst != null) put("ZINSTALLMENTSPAIDCOUNT", paidInst) else putNull("ZINSTALLMENTSPAIDCOUNT")
                put("ZBANKACCOUNT", bankAccount.pk)
                putDecimal("ZPRINCIPALAMOUNT", effectivePrincipal)
                putTimestamp("ZBOOKINGDATE", bookingDateMillis)
                put("ZTENUREYEARS", max(0, tenureYears))
                put("ZTENUREMONTHS", max(0, tenureMonths))
                put("ZTENUREDAYS", max(0, tenureDays))
                putTimestamp("ZMATURITYDATE", resolvedMat)
                putDecimal("ZINTERESTRATE", safeRate)
                put("ZINTERESTTYPERAW", resolvedIntType.rawValue)
                put("ZCOMPOUNDINGFREQUENCYRAW", compoundingFrequency.rawValue)
                put("ZPAYOUTFREQUENCYRAW", resolvedPayout.rawValue)
                put("ZCALCULATIONCONVENTIONRAW", calculationConvention.rawValue)
                putDecimal("ZPROJECTEDMATURITYAMOUNT", projectedMat)
                putDecimal("ZBANKCONFIRMEDMATURITYAMOUNT", bankConfirmedMaturityAmount)
                putDecimal("ZTDSDEDUCTEDTOTAL", BigDecimal.ZERO)
                put("ZNOMINEE", nominee?.trim()?.takeIf { it.isNotEmpty() })
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                put("ZSTATUSRAW", FDStatus.ACTIVE.rawValue)
                putUuid("ZPARENTFDID", parentFDId)
                putBool("ZDEDUCTFROMBANKBALANCE", deductFromBankBalance)
                putTimestamp("ZCREATEDAT", now)
                putTimestamp("ZUPDATEDAT", now)
            })

            if (deductFromBankBalance) {
                val debitAmt = if (depositKind == DepositKind.RECURRING_DEPOSIT) instAmt!! else effectivePrincipal
                val label = if (depositKind == DepositKind.RECURRING_DEPOSIT) "RD Installment #1 Created" else "FD Created"
                store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                    putUuid("ZID", UUID.randomUUID())
                    putTimestamp("ZTRANSACTIONDATE", bookingDateMillis)
                    put("ZTRANSACTIONTYPERAW", BankTransactionType.FD_CREATION.rawValue)
                    put("ZENTRYSIDERAW", LedgerEntrySide.DEBIT.rawValue)
                    putDecimal("ZAMOUNT", debitAmt.rounded(2))
                    put("ZACCOUNT", bankAccount.pk)
                    putUuid("ZLINKEDFDID", fdId)
                    put("ZLINKEDFDNAMESNAPSHOT", displayName)
                    put("ZREFERENCENUMBER", fdNumber?.trim()?.takeIf { it.isNotEmpty() })
                    put("ZTXDESCRIPTION", "$label – $displayName")
                    put("ZNOTES", "Principal locked at $safeRate% p.a. until ${Formatters.formatDateAbbreviated(resolvedMat)}")
                    put("ZIDEMPOTENCYKEY", "fd-create-$fdId")
                    put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                    putTimestamp("ZCREATEDAT", now)
                })
            }
            store.updateRow(db, "ZBANKACCOUNT", bankAccount.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            fdPk
        }
    }

    fun recordRDInstallment(
        rd: FixedDepositEntity,
        bankAccount: BankAccountEntity?,
        bankName: String,
        amount: BigDecimal? = null,
        dateMillis: Long = System.currentTimeMillis(),
        debitFromBankBalance: Boolean = true
    ) {
        if (!rd.isRecurringDeposit || !rd.status.isOpen) {
            throw BankingException("Installments can only be added to an open Recurring Deposit.")
        }
        val instAmt = amount ?: rd.monthlyInstallment ?: BigDecimal.ZERO
        if (instAmt <= BigDecimal.ZERO) throw BankingException("RD installment amount must be greater than zero.")
        val nextNum = (rd.installmentsPaidCount ?: 0) + 1
        val newPrincipal = rd.principalAmount.add(instAmt).rounded(2)
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            store.updateRow(db, "ZFIXEDDEPOSIT", rd.pk, ContentValues().apply {
                put("ZINSTALLMENTSPAIDCOUNT", nextNum)
                putDecimal("ZPRINCIPALAMOUNT", newPrincipal)
                putTimestamp("ZUPDATEDAT", now)
            })
            if (debitFromBankBalance && bankAccount != null) {
                val displayName = rd.displayName(bankName)
                store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                    putUuid("ZID", UUID.randomUUID())
                    putTimestamp("ZTRANSACTIONDATE", dateMillis)
                    put("ZTRANSACTIONTYPERAW", BankTransactionType.FD_CREATION.rawValue)
                    put("ZENTRYSIDERAW", LedgerEntrySide.DEBIT.rawValue)
                    putDecimal("ZAMOUNT", instAmt.rounded(2))
                    put("ZACCOUNT", bankAccount.pk)
                    putUuid("ZLINKEDFDID", rd.id)
                    put("ZLINKEDFDNAMESNAPSHOT", displayName)
                    put("ZREFERENCENUMBER", rd.fdNumber)
                    put("ZTXDESCRIPTION", "RD Installment #$nextNum – $displayName")
                    put("ZNOTES", "Recurring deposit monthly installment")
                    put("ZIDEMPOTENCYKEY", "rd-inst-${rd.id}-$nextNum")
                    put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                    putTimestamp("ZCREATEDAT", now)
                })
                store.updateRow(db, "ZBANKACCOUNT", bankAccount.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            }
        }
    }

    fun recordFDInterestPayout(
        fd: FixedDepositEntity,
        bankAccount: BankAccountEntity?,
        bankName: String,
        existingInterests: List<FDInterestTransactionEntity>,
        grossInterest: BigDecimal,
        tdsAmount: BigDecimal = BigDecimal.ZERO,
        creditDateMillis: Long = System.currentTimeMillis(),
        creditToBankAccount: Boolean = true,
        schedulePeriodKey: String? = null,
        isAutoGenerated: Boolean = false,
        notes: String? = null
    ) {
        if (grossInterest <= BigDecimal.ZERO) throw BankingException("FD interest amount must be greater than zero.")
        if (!schedulePeriodKey.isNullOrEmpty() && existingInterests.any { it.schedulePeriodKey == schedulePeriodKey }) {
            throw BankingException("Interest for period $schedulePeriodKey has already been recorded for this FD.")
        }
        val kind = if (creditToBankAccount) FDInterestKind.PERIODIC_PAYOUT else FDInterestKind.CUMULATIVE_ACCRUAL
        if (existingInterests.any {
                BankingCalculator.daysBetween(it.creditDateMillis, creditDateMillis) == 0 &&
                    it.grossInterest.subtract(grossInterest).abs() < BigDecimal("0.01") &&
                    it.interestKind == kind
            }) {
            throw BankingException("A matching FD interest entry on ${Formatters.formatDateAbbreviated(creditDateMillis)} already exists.")
        }

        val safeTds = maxOf(BigDecimal.ZERO, minOf(tdsAmount, grossInterest))
        val netInt = grossInterest.subtract(safeTds).rounded(2)
        val displayName = fd.displayName(bankName)

        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            var bankTxId: UUID? = null
            if (creditToBankAccount && bankAccount != null && netInt > BigDecimal.ZERO) {
                val txId = UUID.randomUUID()
                bankTxId = txId
                store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                    putUuid("ZID", txId)
                    putTimestamp("ZTRANSACTIONDATE", creditDateMillis)
                    put("ZTRANSACTIONTYPERAW", BankTransactionType.FD_INTEREST_PAYOUT.rawValue)
                    put("ZENTRYSIDERAW", LedgerEntrySide.CREDIT.rawValue)
                    putDecimal("ZAMOUNT", netInt)
                    put("ZACCOUNT", bankAccount.pk)
                    putUuid("ZLINKEDFDID", fd.id)
                    put("ZLINKEDFDNAMESNAPSHOT", displayName)
                    put("ZREFERENCENUMBER", fd.fdNumber)
                    put("ZTXDESCRIPTION", "FD Interest Payout – $displayName")
                    put("ZNOTES", if (safeTds > BigDecimal.ZERO) "Gross: ${grossInterest.formattedINR()}, TDS: ${safeTds.formattedINR()}. ${notes ?: ""}" else notes)
                    put("ZIDEMPOTENCYKEY", schedulePeriodKey?.let { "fd-int-${fd.id}-$it" })
                    put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                    putTimestamp("ZCREATEDAT", now)
                })
            }

            val fdIntId = UUID.randomUUID()
            store.insertRow(db, "FDInterestTransaction", "ZFDINTERESTTRANSACTION", ContentValues().apply {
                putUuid("ZID", fdIntId)
                put("ZFIXEDDEPOSIT", fd.pk)
                putTimestamp("ZCREDITDATE", creditDateMillis)
                putDecimal("ZGROSSINTEREST", grossInterest)
                putDecimal("ZTDSAMOUNT", safeTds)
                putDecimal("ZNETINTEREST", netInt)
                put("ZINTERESTKINDRAW", kind.rawValue)
                put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(creditDateMillis))
                putBool("ZCREDITEDTOBANKACCOUNT", creditToBankAccount)
                putUuid("ZLINKEDBANKTRANSACTIONID", bankTxId)
                put("ZSCHEDULEPERIODKEY", schedulePeriodKey)
                putBool("ZISAUTOGENERATED", isAutoGenerated)
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                putTimestamp("ZCREATEDAT", now)
            })

            store.updateRow(db, "ZFIXEDDEPOSIT", fd.pk, ContentValues().apply {
                putDecimal("ZTDSDEDUCTEDTOTAL", fd.tdsDeductedTotal.add(safeTds))
                putTimestamp("ZUPDATEDAT", now)
            })

            val incomeType = when (fd.payoutFrequency) {
                FDPayoutFrequency.MONTHLY -> BankIncomeType.MONTHLY_FD_INTEREST
                FDPayoutFrequency.QUARTERLY -> BankIncomeType.QUARTERLY_FD_INTEREST
                FDPayoutFrequency.HALF_YEARLY -> BankIncomeType.HALF_YEARLY_FD_INTEREST
                else -> BankIncomeType.FD_INTEREST
            }
            store.insertRow(db, "PassiveIncomeEntry", "ZPASSIVEINCOMEENTRY", ContentValues().apply {
                putUuid("ZID", UUID.randomUUID())
                put("ZINCOMESOURCERAW", "Bank Interest Income")
                put("ZINCOMETYPERAW", incomeType.rawValue)
                put("ZBANKNAME", bankName)
                if (bankAccount != null) put("ZBANKACCOUNT", bankAccount.pk) else putNull("ZBANKACCOUNT")
                putUuid("ZLINKEDFDID", fd.id)
                put("ZLINKEDFDNAMESNAPSHOT", displayName)
                putUuid("ZLINKEDBANKTRANSACTIONID", bankTxId)
                putUuid("ZLINKEDFDINTERESTID", fdIntId)
                putDecimal("ZGROSSAMOUNT", grossInterest)
                putDecimal("ZTDSAMOUNT", safeTds)
                putDecimal("ZNETAMOUNT", netInt)
                putTimestamp("ZCREDITDATE", creditDateMillis)
                put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(creditDateMillis))
                put("ZIDEMPOTENCYKEY", schedulePeriodKey?.let { "pi-fd-${fd.id}-$it" } ?: "pi-fd-$fdIntId")
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                putTimestamp("ZCREATEDAT", now)
            })
        }
    }

    fun updateConfirmedMaturityAmount(fdPk: Long, confirmed: BigDecimal?) {
        store.inTransaction { db ->
            store.updateRow(db, "ZFIXEDDEPOSIT", fdPk, ContentValues().apply {
                putDecimal("ZBANKCONFIRMEDMATURITYAMOUNT", confirmed)
                putTimestamp("ZUPDATEDAT", System.currentTimeMillis())
            })
        }
    }

    fun buildMaturityConfirmationSummary(
        fd: FixedDepositEntity,
        interestTxs: List<FDInterestTransactionEntity>,
        instructionType: FDMaturityInstructionType,
        executionDateMillis: Long,
        isPremature: Boolean,
        penaltyRatePercent: BigDecimal,
        tdsAmount: BigDecimal,
        manualMaturityOverride: BigDecimal?,
        newRate: BigDecimal?,
        newTenureYears: Int?,
        newTenureMonths: Int?,
        newTenureDays: Int?
    ): FDMaturityConfirmationSummary {
        val quote = BankingCalculator.maturityQuote(
            fd = fd,
            interestTxs = interestTxs,
            closureDateMillis = executionDateMillis,
            isPremature = isPremature,
            penaltyRatePercent = penaltyRatePercent,
            tdsAmount = tdsAmount,
            manualMaturityAmountOverride = manualMaturityOverride
        )
        return when (instructionType) {
            FDMaturityInstructionType.CLOSE_FD -> FDMaturityConfirmationSummary(
                fd, instructionType, executionDateMillis, isPremature,
                quote.principalAmount, quote.grossInterestEarned, quote.unrecognizedGrossInterest,
                quote.tdsAmount, quote.totalNetPayoutIfClosed, quote.totalNetPayoutIfClosed,
                BigDecimal.ZERO, null, null, null, null
            )
            FDMaturityInstructionType.RENEW_PRINCIPAL_ONLY -> {
                val y = newTenureYears ?: fd.tenureYears
                val m = newTenureMonths ?: fd.tenureMonths
                val d = newTenureDays ?: fd.tenureDays
                FDMaturityConfirmationSummary(
                    fd, instructionType, executionDateMillis, isPremature,
                    quote.principalAmount, quote.grossInterestEarned, quote.unrecognizedGrossInterest,
                    quote.tdsAmount, quote.totalNetPayoutIfClosed, quote.netUnpaidInterest,
                    quote.principalAmount, quote.principalAmount, newRate ?: fd.interestRate,
                    formatTenure(y, m, d), BankingCalculator.calculateMaturityDate(executionDateMillis, y, m, d)
                )
            }
            FDMaturityInstructionType.RENEW_PRINCIPAL_AND_INTEREST -> {
                val newP = quote.totalNetPayoutIfClosed
                val y = newTenureYears ?: fd.tenureYears
                val m = newTenureMonths ?: fd.tenureMonths
                val d = newTenureDays ?: fd.tenureDays
                FDMaturityConfirmationSummary(
                    fd, instructionType, executionDateMillis, isPremature,
                    quote.principalAmount, quote.grossInterestEarned, quote.unrecognizedGrossInterest,
                    quote.tdsAmount, quote.totalNetPayoutIfClosed, BigDecimal.ZERO,
                    newP, newP, newRate ?: fd.interestRate,
                    formatTenure(y, m, d), BankingCalculator.calculateMaturityDate(executionDateMillis, y, m, d)
                )
            }
            FDMaturityInstructionType.MANUAL_DECISION -> FDMaturityConfirmationSummary(
                fd, instructionType, executionDateMillis, isPremature,
                quote.principalAmount, quote.grossInterestEarned, BigDecimal.ZERO,
                BigDecimal.ZERO, quote.totalNetPayoutIfClosed, BigDecimal.ZERO,
                BigDecimal.ZERO, null, null, null, null
            )
        }
    }

    fun executeFDMaturityInstruction(
        fd: FixedDepositEntity,
        instructionType: FDMaturityInstructionType,
        executionDateMillis: Long = System.currentTimeMillis(),
        isPremature: Boolean = false,
        penaltyRatePercent: BigDecimal = BigDecimal.ZERO,
        tdsAmount: BigDecimal = BigDecimal.ZERO,
        manualMaturityOverride: BigDecimal? = null,
        newFDName: String? = null,
        newRate: BigDecimal? = null,
        newTenureYears: Int? = null,
        newTenureMonths: Int? = null,
        newTenureDays: Int? = null,
        newInterestType: FDInterestType? = null,
        newCompounding: InterestFrequency? = null,
        newPayoutFrequency: FDPayoutFrequency? = null,
        newConvention: FDCalculationConvention? = null,
        notes: String? = null
    ) {
        if (!fd.status.isOpen) {
            throw BankingException("This Fixed Deposit is already ${fd.status.rawValue}. Duplicate closure/renewal blocked.")
        }
        val state = store.state.value
        val account = fd.bankAccountPk?.let { state.bankAccountsByPk[it] } ?: throw BankingException("A linked bank account is required for this operation.")
        val bankName = state.bankNameFor(account)
        val displayName = fd.displayName(bankName)
        val interestTxs = state.interestTransactionsForFD(fd.pk)

        if (instructionType == FDMaturityInstructionType.MANUAL_DECISION) {
            store.inTransaction { db ->
                val now = System.currentTimeMillis()
                store.updateRow(db, "ZFIXEDDEPOSIT", fd.pk, ContentValues().apply {
                    put("ZSTATUSRAW", FDStatus.AWAITING_INSTRUCTIONS.rawValue)
                    putTimestamp("ZUPDATEDAT", now)
                })
                store.insertRow(db, "FDMaturityInstruction", "ZFDMATURITYINSTRUCTION", ContentValues().apply {
                    putUuid("ZID", UUID.randomUUID())
                    put("ZFIXEDDEPOSIT", fd.pk)
                    put("ZINSTRUCTIONTYPERAW", FDMaturityInstructionType.MANUAL_DECISION.rawValue)
                    put("ZEXECUTIONSTATUSRAW", FDMaturityExecutionStatus.DEFERRED.rawValue)
                    putNull("ZEXECUTIONDATE")
                    putDecimal("ZPRINCIPALAMOUNT", fd.principalAmount)
                    putDecimal("ZINTERESTAMOUNT", BankingCalculator.accruedInterest(fd, interestTxs, executionDateMillis))
                    putDecimal("ZTDSAMOUNT", BigDecimal.ZERO)
                    putDecimal("ZTOTALMATURITYAMOUNT", BankingCalculator.currentFDValue(fd, interestTxs, executionDateMillis))
                    putDecimal("ZAMOUNTCREDITEDTOBANK", BigDecimal.ZERO)
                    putDecimal("ZAMOUNTREINVESTED", BigDecimal.ZERO)
                    putBool("ZISPREMATURE", false)
                    putDecimal("ZPENALTYAPPLIED", BigDecimal.ZERO)
                    put("ZIDEMPOTENCYKEY", "defer-${fd.id}-${executionDateMillis / 1000}")
                    put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() } ?: "Deferred for manual decision")
                    putTimestamp("ZCREATEDAT", now)
                })
            }
            return
        }

        val execKey = "maturity-exec-${fd.id}"
        if (state.fdMaturityInstructions.any { it.idempotencyKey == execKey && it.executionStatus == FDMaturityExecutionStatus.EXECUTED }) {
            throw BankingException("Maturity execution already completed for $displayName.")
        }

        val quote = BankingCalculator.maturityQuote(
            fd, interestTxs, executionDateMillis, isPremature, penaltyRatePercent, tdsAmount, manualMaturityOverride
        )
        val rootID = findRootFDId(fd, state.fixedDeposits)
        val unrecognizedGross = quote.unrecognizedGrossInterest
        val tdsOnFinal = quote.tdsAmount
        val netUnrecognized = maxOf(BigDecimal.ZERO, unrecognizedGross.subtract(tdsOnFinal)).rounded(2)
        val netIntToBank = quote.netUnpaidInterest

        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            var intBankTxId: UUID? = null

            when (instructionType) {
                FDMaturityInstructionType.CLOSE_FD -> {
                    store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                        putUuid("ZID", UUID.randomUUID())
                        putTimestamp("ZTRANSACTIONDATE", executionDateMillis)
                        put("ZTRANSACTIONTYPERAW", BankTransactionType.FD_CLOSURE.rawValue)
                        put("ZENTRYSIDERAW", LedgerEntrySide.CREDIT.rawValue)
                        putDecimal("ZAMOUNT", quote.principalAmount.rounded(2))
                        put("ZACCOUNT", account.pk)
                        putUuid("ZLINKEDFDID", fd.id)
                        put("ZLINKEDFDNAMESNAPSHOT", displayName)
                        put("ZREFERENCENUMBER", fd.fdNumber)
                        put("ZTXDESCRIPTION", "FD Principal Return – $displayName")
                        put("ZNOTES", if (isPremature) "Premature closure principal return" else "Maturity principal return")
                        put("ZIDEMPOTENCYKEY", "fd-close-prin-${fd.id}")
                        put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                        putTimestamp("ZCREATEDAT", now)
                    })
                    if (netIntToBank > BigDecimal.ZERO) {
                        val txId = UUID.randomUUID()
                        intBankTxId = txId
                        store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                            putUuid("ZID", txId)
                            putTimestamp("ZTRANSACTIONDATE", executionDateMillis)
                            put("ZTRANSACTIONTYPERAW", BankTransactionType.FD_INTEREST_PAYOUT.rawValue)
                            put("ZENTRYSIDERAW", LedgerEntrySide.CREDIT.rawValue)
                            putDecimal("ZAMOUNT", netIntToBank)
                            put("ZACCOUNT", account.pk)
                            putUuid("ZLINKEDFDID", fd.id)
                            put("ZLINKEDFDNAMESNAPSHOT", displayName)
                            put("ZREFERENCENUMBER", fd.fdNumber)
                            put("ZTXDESCRIPTION", "FD Maturity Interest – $displayName")
                            put("ZNOTES", if (tdsOnFinal > BigDecimal.ZERO) "Gross: ${quote.netUnpaidInterest.add(tdsOnFinal)}, TDS: $tdsOnFinal" else notes)
                            put("ZIDEMPOTENCYKEY", "fd-close-int-${fd.id}")
                            put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                            putTimestamp("ZCREATEDAT", now)
                        })
                    }
                    if (unrecognizedGross > BigDecimal.ZERO) {
                        val fdIntId = UUID.randomUUID()
                        store.insertRow(db, "FDInterestTransaction", "ZFDINTERESTTRANSACTION", ContentValues().apply {
                            putUuid("ZID", fdIntId)
                            put("ZFIXEDDEPOSIT", fd.pk)
                            putTimestamp("ZCREDITDATE", executionDateMillis)
                            putDecimal("ZGROSSINTEREST", unrecognizedGross)
                            putDecimal("ZTDSAMOUNT", tdsOnFinal)
                            putDecimal("ZNETINTEREST", netUnrecognized)
                            put("ZINTERESTKINDRAW", (if (isPremature) FDInterestKind.PREMATURE_CLOSURE_INTEREST else FDInterestKind.MATURITY_INTEREST).rawValue)
                            put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(executionDateMillis))
                            putBool("ZCREDITEDTOBANKACCOUNT", true)
                            putUuid("ZLINKEDBANKTRANSACTIONID", intBankTxId)
                            put("ZSCHEDULEPERIODKEY", "maturity-${fd.id}")
                            putBool("ZISAUTOGENERATED", false)
                            put("ZNOTES", notes)
                            putTimestamp("ZCREATEDAT", now)
                        })
                        store.insertRow(db, "PassiveIncomeEntry", "ZPASSIVEINCOMEENTRY", ContentValues().apply {
                            putUuid("ZID", UUID.randomUUID())
                            put("ZINCOMESOURCERAW", "Bank Interest Income")
                            put("ZINCOMETYPERAW", BankIncomeType.MATURITY_INTEREST.rawValue)
                            put("ZBANKNAME", bankName)
                            put("ZBANKACCOUNT", account.pk)
                            putUuid("ZLINKEDFDID", fd.id)
                            put("ZLINKEDFDNAMESNAPSHOT", displayName)
                            putUuid("ZLINKEDBANKTRANSACTIONID", intBankTxId)
                            putUuid("ZLINKEDFDINTERESTID", fdIntId)
                            putDecimal("ZGROSSAMOUNT", unrecognizedGross)
                            putDecimal("ZTDSAMOUNT", tdsOnFinal)
                            putDecimal("ZNETAMOUNT", netUnrecognized)
                            putTimestamp("ZCREDITDATE", executionDateMillis)
                            put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(executionDateMillis))
                            put("ZIDEMPOTENCYKEY", "pi-fd-mat-${fd.id}")
                            put("ZNOTES", notes)
                            putTimestamp("ZCREATEDAT", now)
                        })
                    }
                    store.updateRow(db, "ZFIXEDDEPOSIT", fd.pk, ContentValues().apply {
                        put("ZSTATUSRAW", (if (isPremature) FDStatus.PREMATURELY_CLOSED else FDStatus.CLOSED).rawValue)
                        putDecimal("ZACTUALMATURITYAMOUNT", quote.totalNetPayoutIfClosed)
                        putDecimal("ZACTUALINTERESTEARNED", quote.grossInterestEarned)
                        putDecimal("ZPREMATUREPENALTYRATE", if (isPremature) penaltyRatePercent else null)
                        putDecimal("ZTDSDEDUCTEDTOTAL", fd.tdsDeductedTotal.add(tdsOnFinal))
                        putTimestamp("ZCLOSEDAT", executionDateMillis)
                        putTimestamp("ZUPDATEDAT", now)
                    })
                    store.insertRow(db, "FDMaturityInstruction", "ZFDMATURITYINSTRUCTION", ContentValues().apply {
                        putUuid("ZID", UUID.randomUUID())
                        put("ZFIXEDDEPOSIT", fd.pk)
                        put("ZINSTRUCTIONTYPERAW", FDMaturityInstructionType.CLOSE_FD.rawValue)
                        put("ZEXECUTIONSTATUSRAW", FDMaturityExecutionStatus.EXECUTED.rawValue)
                        putTimestamp("ZEXECUTIONDATE", executionDateMillis)
                        putDecimal("ZPRINCIPALAMOUNT", quote.principalAmount)
                        putDecimal("ZINTERESTAMOUNT", quote.grossInterestEarned)
                        putDecimal("ZTDSAMOUNT", tdsOnFinal)
                        putDecimal("ZTOTALMATURITYAMOUNT", quote.totalNetPayoutIfClosed)
                        putDecimal("ZAMOUNTCREDITEDTOBANK", quote.totalNetPayoutIfClosed)
                        putDecimal("ZAMOUNTREINVESTED", BigDecimal.ZERO)
                        putBool("ZISPREMATURE", isPremature)
                        putDecimal("ZPENALTYAPPLIED", quote.penaltyApplied)
                        put("ZIDEMPOTENCYKEY", execKey)
                        put("ZNOTES", notes)
                        putTimestamp("ZCREATEDAT", now)
                    })
                }
                FDMaturityInstructionType.RENEW_PRINCIPAL_ONLY,
                FDMaturityInstructionType.RENEW_PRINCIPAL_AND_INTEREST -> {
                    val isPrinAndInt = instructionType == FDMaturityInstructionType.RENEW_PRINCIPAL_AND_INTEREST
                    if (!isPrinAndInt && netIntToBank > BigDecimal.ZERO) {
                        val txId = UUID.randomUUID()
                        intBankTxId = txId
                        store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                            putUuid("ZID", txId)
                            putTimestamp("ZTRANSACTIONDATE", executionDateMillis)
                            put("ZTRANSACTIONTYPERAW", BankTransactionType.FD_INTEREST_PAYOUT.rawValue)
                            put("ZENTRYSIDERAW", LedgerEntrySide.CREDIT.rawValue)
                            putDecimal("ZAMOUNT", netIntToBank)
                            put("ZACCOUNT", account.pk)
                            putUuid("ZLINKEDFDID", fd.id)
                            put("ZLINKEDFDNAMESNAPSHOT", displayName)
                            put("ZREFERENCENUMBER", fd.fdNumber)
                            put("ZTXDESCRIPTION", "FD Renewal Interest Payout – $displayName")
                            put("ZNOTES", if (tdsOnFinal > BigDecimal.ZERO) "TDS: ${tdsOnFinal.formattedINR()}" else notes)
                            put("ZIDEMPOTENCYKEY", "fd-ren-int-${fd.id}")
                            put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                            putTimestamp("ZCREATEDAT", now)
                        })
                    }
                    if (unrecognizedGross > BigDecimal.ZERO) {
                        val fdIntId = UUID.randomUUID()
                        store.insertRow(db, "FDInterestTransaction", "ZFDINTERESTTRANSACTION", ContentValues().apply {
                            putUuid("ZID", fdIntId)
                            put("ZFIXEDDEPOSIT", fd.pk)
                            putTimestamp("ZCREDITDATE", executionDateMillis)
                            putDecimal("ZGROSSINTEREST", unrecognizedGross)
                            putDecimal("ZTDSAMOUNT", tdsOnFinal)
                            putDecimal("ZNETINTEREST", netUnrecognized)
                            put("ZINTERESTKINDRAW", (if (isPremature) FDInterestKind.PREMATURE_CLOSURE_INTEREST else FDInterestKind.MATURITY_INTEREST).rawValue)
                            put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(executionDateMillis))
                            putBool("ZCREDITEDTOBANKACCOUNT", !isPrinAndInt)
                            putUuid("ZLINKEDBANKTRANSACTIONID", intBankTxId)
                            put("ZSCHEDULEPERIODKEY", "maturity-${fd.id}")
                            putBool("ZISAUTOGENERATED", false)
                            put("ZNOTES", if (isPrinAndInt) "Reinvested into renewed FD" else notes)
                            putTimestamp("ZCREATEDAT", now)
                        })
                        store.insertRow(db, "PassiveIncomeEntry", "ZPASSIVEINCOMEENTRY", ContentValues().apply {
                            putUuid("ZID", UUID.randomUUID())
                            put("ZINCOMESOURCERAW", "Bank Interest Income")
                            put("ZINCOMETYPERAW", BankIncomeType.MATURITY_INTEREST.rawValue)
                            put("ZBANKNAME", bankName)
                            put("ZBANKACCOUNT", account.pk)
                            putUuid("ZLINKEDFDID", fd.id)
                            put("ZLINKEDFDNAMESNAPSHOT", displayName)
                            putUuid("ZLINKEDBANKTRANSACTIONID", intBankTxId)
                            putUuid("ZLINKEDFDINTERESTID", fdIntId)
                            putDecimal("ZGROSSAMOUNT", unrecognizedGross)
                            putDecimal("ZTDSAMOUNT", tdsOnFinal)
                            putDecimal("ZNETAMOUNT", netUnrecognized)
                            putTimestamp("ZCREDITDATE", executionDateMillis)
                            put("ZFINANCIALYEAR", BankingCalculator.indianFinancialYear(executionDateMillis))
                            put("ZIDEMPOTENCYKEY", "pi-fd-mat-${fd.id}")
                            put("ZNOTES", if (isPrinAndInt) "Reinvested on FD renewal" else notes)
                            putTimestamp("ZCREATEDAT", now)
                        })
                    }

                    val y = max(0, newTenureYears ?: fd.tenureYears)
                    val m = max(0, newTenureMonths ?: fd.tenureMonths)
                    val d = max(0, newTenureDays ?: fd.tenureDays)
                    val r = newRate ?: fd.interestRate
                    val iType = newInterestType ?: fd.interestType
                    val comp = newCompounding ?: fd.compoundingFrequency
                    val payout = if (iType == FDInterestType.CUMULATIVE) FDPayoutFrequency.AT_MATURITY else (newPayoutFrequency ?: fd.payoutFrequency)
                    val conv = newConvention ?: fd.calculationConvention
                    val newPrincipal = if (isPrinAndInt) quote.totalNetPayoutIfClosed else quote.principalAmount
                    val resolvedNewName = newFDName?.trim()?.takeIf { it.isNotEmpty() }
                        ?: if (isPrinAndInt) "$displayName (Compounded Renewal)" else "$displayName (Renewed)"
                    val newMatDate = BankingCalculator.calculateMaturityDate(executionDateMillis, y, m, d)
                    val projectedMat = if (iType == FDInterestType.CUMULATIVE) {
                        BankingCalculator.calculateCumulativeMaturity(newPrincipal, r, executionDateMillis, newMatDate, comp, conv)
                    } else newPrincipal
                    val newFDId = UUID.randomUUID()

                    store.insertRow(db, "FixedDeposit", "ZFIXEDDEPOSIT", ContentValues().apply {
                        putUuid("ZID", newFDId)
                        put("ZFDNAME", resolvedNewName)
                        put("ZDEPOSITKINDRAW", DepositKind.FIXED_DEPOSIT.rawValue)
                        put("ZBANKACCOUNT", account.pk)
                        putDecimal("ZPRINCIPALAMOUNT", newPrincipal)
                        putTimestamp("ZBOOKINGDATE", executionDateMillis)
                        put("ZTENUREYEARS", y)
                        put("ZTENUREMONTHS", m)
                        put("ZTENUREDAYS", d)
                        putTimestamp("ZMATURITYDATE", newMatDate)
                        putDecimal("ZINTERESTRATE", r)
                        put("ZINTERESTTYPERAW", iType.rawValue)
                        put("ZCOMPOUNDINGFREQUENCYRAW", comp.rawValue)
                        put("ZPAYOUTFREQUENCYRAW", payout.rawValue)
                        put("ZCALCULATIONCONVENTIONRAW", conv.rawValue)
                        putDecimal("ZPROJECTEDMATURITYAMOUNT", projectedMat)
                        putDecimal("ZTDSDEDUCTEDTOTAL", BigDecimal.ZERO)
                        put("ZNOMINEE", fd.nominee)
                        put("ZNOTES", if (isPrinAndInt) "Renewed (Principal + Interest) from $displayName" else "Renewed (Principal Only) from $displayName")
                        put("ZSTATUSRAW", FDStatus.ACTIVE.rawValue)
                        putUuid("ZPARENTFDID", fd.id)
                        putBool("ZDEDUCTFROMBANKBALANCE", false)
                        putTimestamp("ZCREATEDAT", now)
                        putTimestamp("ZUPDATEDAT", now)
                    })

                    store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                        putUuid("ZID", UUID.randomUUID())
                        putTimestamp("ZTRANSACTIONDATE", executionDateMillis)
                        put("ZTRANSACTIONTYPERAW", BankTransactionType.FD_RENEWAL.rawValue)
                        put("ZENTRYSIDERAW", LedgerEntrySide.CREDIT.rawValue)
                        putDecimal("ZAMOUNT", BigDecimal.ZERO)
                        put("ZACCOUNT", account.pk)
                        putUuid("ZLINKEDFDID", newFDId)
                        put("ZLINKEDFDNAMESNAPSHOT", resolvedNewName)
                        put("ZTXDESCRIPTION", if (isPrinAndInt) "FD Principal + Interest Renewed (${newPrincipal.formattedINR()}) – $displayName → $resolvedNewName"
                        else "FD Principal Renewed (${quote.principalAmount.formattedINR()}) – $displayName → $resolvedNewName")
                        put("ZNOTES", if (isPrinAndInt) "Full maturity value reinvested directly; interest ${netUnrecognized.formattedINR()} logged as passive income"
                        else "Principal rolled over directly without bank cash outflow")
                        put("ZIDEMPOTENCYKEY", "fd-ren-audit-${fd.id}")
                        put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                        putTimestamp("ZCREATEDAT", now)
                    })

                    store.updateRow(db, "ZFIXEDDEPOSIT", fd.pk, ContentValues().apply {
                        put("ZSTATUSRAW", FDStatus.RENEWED.rawValue)
                        putDecimal("ZACTUALMATURITYAMOUNT", quote.totalNetPayoutIfClosed)
                        putDecimal("ZACTUALINTERESTEARNED", quote.grossInterestEarned)
                        putDecimal("ZTDSDEDUCTEDTOTAL", fd.tdsDeductedTotal.add(tdsOnFinal))
                        putUuid("ZRENEWEDTOFDID", newFDId)
                        putTimestamp("ZCLOSEDAT", executionDateMillis)
                        putTimestamp("ZUPDATEDAT", now)
                    })

                    val tenureParts = listOfNotNull(
                        if (y > 0) "${y}y" else null,
                        if (m > 0) "${m}m" else null,
                        if (d > 0) "${d}d" else null
                    ).joinToString(" ").ifEmpty { "0d" }

                    store.insertRow(db, "FDRenewalHistory", "ZFDRENEWALHISTORY", ContentValues().apply {
                        putUuid("ZID", UUID.randomUUID())
                        put("ZSOURCEFD", fd.pk)
                        putUuid("ZSOURCEFDID", fd.id)
                        putUuid("ZRENEWEDFDID", newFDId)
                        putUuid("ZROOTFDID", rootID)
                        putTimestamp("ZRENEWALDATE", executionDateMillis)
                        put("ZRENEWALTYPERAW", (if (isPrinAndInt) FDRenewalType.RENEW_PRINCIPAL_AND_INTEREST else FDRenewalType.RENEW_PRINCIPAL_ONLY).rawValue)
                        putDecimal("ZPREVIOUSPRINCIPAL", quote.principalAmount)
                        putDecimal("ZINTERESTEARNED", quote.grossInterestEarned)
                        putDecimal("ZINTERESTPAIDOUT", if (isPrinAndInt) BigDecimal.ZERO else netIntToBank)
                        putDecimal("ZTDSDEDUCTED", tdsOnFinal)
                        putDecimal("ZNEWPRINCIPAL", newPrincipal)
                        putDecimal("ZNEWINTERESTRATE", r)
                        put("ZNEWTENURESUMMARY", tenureParts)
                        put("ZNOTES", notes)
                        putTimestamp("ZCREATEDAT", now)
                    })

                    store.insertRow(db, "FDMaturityInstruction", "ZFDMATURITYINSTRUCTION", ContentValues().apply {
                        putUuid("ZID", UUID.randomUUID())
                        put("ZFIXEDDEPOSIT", fd.pk)
                        put("ZINSTRUCTIONTYPERAW", instructionType.rawValue)
                        put("ZEXECUTIONSTATUSRAW", FDMaturityExecutionStatus.EXECUTED.rawValue)
                        putTimestamp("ZEXECUTIONDATE", executionDateMillis)
                        putDecimal("ZPRINCIPALAMOUNT", quote.principalAmount)
                        putDecimal("ZINTERESTAMOUNT", quote.grossInterestEarned)
                        putDecimal("ZTDSAMOUNT", tdsOnFinal)
                        putDecimal("ZTOTALMATURITYAMOUNT", quote.totalNetPayoutIfClosed)
                        putDecimal("ZAMOUNTCREDITEDTOBANK", if (isPrinAndInt) BigDecimal.ZERO else netIntToBank)
                        putDecimal("ZAMOUNTREINVESTED", newPrincipal)
                        putUuid("ZTARGETNEWFDID", newFDId)
                        putBool("ZISPREMATURE", isPremature)
                        putDecimal("ZPENALTYAPPLIED", quote.penaltyApplied)
                        put("ZIDEMPOTENCYKEY", execKey)
                        put("ZNOTES", notes)
                        putTimestamp("ZCREATEDAT", now)
                    })
                }
                FDMaturityInstructionType.MANUAL_DECISION -> Unit
            }
            store.updateRow(db, "ZBANKACCOUNT", account.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
        }
    }

    fun findRootFDId(fd: FixedDepositEntity, allFDs: List<FixedDepositEntity>): UUID {
        var current = fd
        val visited = mutableSetOf(fd.id)
        while (current.parentFDId != null && !visited.contains(current.parentFDId)) {
            val parent = allFDs.firstOrNull { it.id == current.parentFDId } ?: break
            visited.add(parent.id)
            current = parent
        }
        return current.id
    }

    fun renewalChain(fd: FixedDepositEntity, allFDs: List<FixedDepositEntity>): List<FixedDepositEntity> {
        val rootId = findRootFDId(fd, allFDs)
        var cursor = allFDs.firstOrNull { it.id == rootId } ?: return listOf(fd)
        val chain = mutableListOf(cursor)
        val visited = mutableSetOf(cursor.id)
        while (cursor.renewedToFDId != null && !visited.contains(cursor.renewedToFDId)) {
            val next = allFDs.firstOrNull { it.id == cursor.renewedToFDId } ?: break
            visited.add(next.id)
            chain.add(next)
            cursor = next
        }
        return chain
    }

    fun formatTenure(years: Int, months: Int, days: Int): String {
        val parts = mutableListOf<String>()
        if (years > 0) parts.add("$years yr")
        if (months > 0) parts.add("$months mo")
        if (days > 0) parts.add("$days d")
        return parts.joinToString(" ").ifEmpty { "0 d" }
    }

    // MARK: - Expense Categories & Expenses

    fun seedDefaultExpenseCategoriesIfNeeded() {
        if (store.state.value.expenseCategories.isNotEmpty()) return
        val defaults = listOf(
            Triple("Groceries", "cart.fill", "30D158"),
            Triple("Dining & Food", "fork.knife", "FF9F0A"),
            Triple("Transport & Fuel", "car.fill", "0A84FF"),
            Triple("Bills & Utilities", "bolt.fill", "5E5CE6"),
            Triple("Shopping", "bag.fill", "BF5AF2"),
            Triple("Healthcare", "cross.case.fill", "FF453A"),
            Triple("Travel", "airplane", "64D2FF"),
            Triple("Entertainment", "film.fill", "FF375F"),
            Triple("Rent & Housing", "house.fill", "AC8E68"),
            Triple("Other Expenses", "tag.fill", "8E8E93")
        )
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            for ((name, icon, hex) in defaults) {
                store.insertRow(db, "ExpenseCategory", "ZEXPENSECATEGORY", ContentValues().apply {
                    putUuid("ZID", UUID.randomUUID())
                    put("ZNAME", name)
                    put("ZICONNAME", icon)
                    put("ZCOLORHEX", hex)
                    putNull("ZMONTHLYBUDGET")
                    putBool("ZISARCHIVED", false)
                    putNull("ZNOTES")
                    putTimestamp("ZCREATEDAT", now)
                })
            }
        }
    }

    fun createExpenseCategory(name: String, iconName: String, colorHex: String, monthlyBudget: BigDecimal?, notes: String?) {
        val clean = name.trim()
        if (clean.isEmpty()) throw BankingException("Expense category name is required.")
        store.inTransaction { db ->
            store.insertRow(db, "ExpenseCategory", "ZEXPENSECATEGORY", ContentValues().apply {
                putUuid("ZID", UUID.randomUUID())
                put("ZNAME", clean)
                put("ZICONNAME", iconName)
                put("ZCOLORHEX", colorHex)
                putDecimal("ZMONTHLYBUDGET", monthlyBudget)
                putBool("ZISARCHIVED", false)
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                putTimestamp("ZCREATEDAT", System.currentTimeMillis())
            })
        }
    }

    fun updateExpenseCategory(categoryPk: Long, name: String, iconName: String, colorHex: String, monthlyBudget: BigDecimal?, isArchived: Boolean, notes: String?) {
        val clean = name.trim()
        if (clean.isEmpty()) throw BankingException("Expense category name is required.")
        store.inTransaction { db ->
            store.updateRow(db, "ZEXPENSECATEGORY", categoryPk, ContentValues().apply {
                put("ZNAME", clean)
                put("ZICONNAME", iconName)
                put("ZCOLORHEX", colorHex)
                putDecimal("ZMONTHLYBUDGET", monthlyBudget)
                putBool("ZISARCHIVED", isArchived)
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
            })
        }
    }

    fun deleteExpenseCategory(categoryPk: Long) {
        store.inTransaction { db ->
            db.execSQL("UPDATE ZEXPENSEENTRY SET ZEXPENSECATEGORY = NULL WHERE ZEXPENSECATEGORY = ?", arrayOf<Any>(categoryPk))
            store.deleteRow(db, "ZEXPENSECATEGORY", categoryPk)
        }
    }

    // MARK: - Credit Cards & Credit Card Transactions

    fun createCreditCard(
        bankAccount: BankAccountEntity,
        cardName: String,
        lastFourDigits: String? = null,
        creditLimit: BigDecimal,
        openingOutstanding: BigDecimal = BigDecimal.ZERO,
        openingDateMillis: Long = System.currentTimeMillis(),
        billingCycleDay: Int = 15,
        paymentDueDay: Int = 5,
        notes: String? = null
    ) {
        val cleanName = cardName.trim()
        if (cleanName.isEmpty()) throw BankingException("Credit card name is required.")
        if (creditLimit <= BigDecimal.ZERO) throw BankingException("Credit limit must be greater than zero.")
        if (openingOutstanding > creditLimit) throw BankingException("Opening outstanding cannot exceed the credit limit.")
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            store.insertRow(db, "CreditCard", "ZCREDITCARD", ContentValues().apply {
                putUuid("ZID", UUID.randomUUID())
                put("ZCARDNAME", cleanName)
                put("ZLASTFOURDIGITS", lastFourDigits?.trim()?.takeIf { it.isNotEmpty() })
                put("ZBANKACCOUNT", bankAccount.pk)
                putDecimal("ZCREDITLIMIT", maxOf(BigDecimal.ZERO, creditLimit))
                putDecimal("ZOPENINGOUTSTANDING", maxOf(BigDecimal.ZERO, openingOutstanding))
                putTimestamp("ZOPENINGDATE", openingDateMillis)
                put("ZBILLINGCYCLEDAY", billingCycleDay.coerceIn(1, 28))
                put("ZPAYMENTDUEDAY", paymentDueDay.coerceIn(1, 28))
                put("ZSTATUSRAW", CreditCardStatus.ACTIVE.rawValue)
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                putTimestamp("ZCREATEDAT", now)
                putTimestamp("ZUPDATEDAT", now)
            })
            store.updateRow(db, "ZBANKACCOUNT", bankAccount.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
        }
    }

    fun updateCreditCard(
        cardPk: Long,
        bankAccountPk: Long,
        cardName: String,
        lastFourDigits: String?,
        creditLimit: BigDecimal,
        billingCycleDay: Int,
        paymentDueDay: Int,
        status: CreditCardStatus,
        notes: String?
    ) {
        val cleanName = cardName.trim()
        if (cleanName.isEmpty()) throw BankingException("Credit card name is required.")
        if (creditLimit <= BigDecimal.ZERO) throw BankingException("Credit limit must be greater than zero.")
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            store.updateRow(db, "ZCREDITCARD", cardPk, ContentValues().apply {
                put("ZCARDNAME", cleanName)
                put("ZLASTFOURDIGITS", lastFourDigits?.trim()?.takeIf { it.isNotEmpty() })
                put("ZBANKACCOUNT", bankAccountPk)
                putDecimal("ZCREDITLIMIT", maxOf(BigDecimal.ZERO, creditLimit))
                put("ZBILLINGCYCLEDAY", billingCycleDay.coerceIn(1, 28))
                put("ZPAYMENTDUEDAY", paymentDueDay.coerceIn(1, 28))
                put("ZSTATUSRAW", status.rawValue)
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                putTimestamp("ZUPDATEDAT", now)
            })
        }
    }

    fun recordCreditCardTransaction(
        card: CreditCardEntity,
        cardDisplayTitle: String,
        currentOutstanding: BigDecimal,
        type: CreditCardTransactionType = CreditCardTransactionType.PURCHASE,
        amount: BigDecimal,
        dateMillis: Long = System.currentTimeMillis(),
        description: String,
        merchant: String? = null,
        markAsExpense: Boolean = false,
        expenseCategoryPk: Long? = null,
        referenceNumber: String? = null,
        notes: String? = null
    ) {
        if (amount <= BigDecimal.ZERO) throw BankingException("Transaction amount must be greater than zero.")
        if (type == CreditCardTransactionType.PURCHASE || type == CreditCardTransactionType.FEE_OR_INTEREST) {
            val projected = currentOutstanding.add(amount)
            if (projected > card.creditLimit) {
                val avail = maxOf(BigDecimal.ZERO, card.creditLimit.subtract(currentOutstanding)).rounded(2)
                throw BankingException("Exceeds credit limit (${card.creditLimit.formattedINR()}). Available credit: ${avail.formattedINR()}.")
            }
        }
        if (markAsExpense && !type.canLinkAsExpense) {
            throw BankingException("${type.rawValue} cannot be marked as an expense.")
        }
        val cleanMerchant = merchant?.trim()?.takeIf { it.isNotEmpty() }
        val finalDesc = description.trim().ifEmpty { cleanMerchant ?: type.rawValue }
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val ccTxId = UUID.randomUUID()
            var expId: UUID? = null
            if (markAsExpense) {
                expId = UUID.randomUUID()
                store.insertRow(db, "ExpenseEntry", "ZEXPENSEENTRY", ContentValues().apply {
                    putUuid("ZID", expId)
                    put("ZTITLE", finalDesc)
                    putDecimal("ZAMOUNT", amount.rounded(2))
                    putTimestamp("ZEXPENSEDATE", dateMillis)
                    if (expenseCategoryPk != null) put("ZEXPENSECATEGORY", expenseCategoryPk) else putNull("ZEXPENSECATEGORY")
                    put("ZPAYMENTSOURCERAW", ExpensePaymentSource.CREDIT_CARD.rawValue)
                    put("ZSOURCELABELSNAPSHOT", cardDisplayTitle)
                    putUuid("ZLINKEDCREDITCARDID", card.id)
                    putUuid("ZLINKEDCREDITCARDTRANSACTIONID", ccTxId)
                    put("ZMERCHANT", cleanMerchant)
                    put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                    putTimestamp("ZCREATEDAT", now)
                })
            }
            store.insertRow(db, "CreditCardTransaction", "ZCREDITCARDTRANSACTION", ContentValues().apply {
                putUuid("ZID", ccTxId)
                put("ZCREDITCARD", card.pk)
                putTimestamp("ZTRANSACTIONDATE", dateMillis)
                put("ZTRANSACTIONTYPERAW", type.rawValue)
                putDecimal("ZAMOUNT", amount.rounded(2))
                put("ZMERCHANT", cleanMerchant)
                put("ZTXDESCRIPTION", finalDesc)
                putBool("ZISMARKEDASEXPENSE", markAsExpense)
                putUuid("ZLINKEDEXPENSEID", expId)
                put("ZREFERENCENUMBER", referenceNumber?.trim()?.takeIf { it.isNotEmpty() })
                put("ZNOTES", notes?.trim()?.takeIf { it.isNotEmpty() })
                putTimestamp("ZCREATEDAT", now)
            })
            store.updateRow(db, "ZCREDITCARD", card.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
        }
    }

    fun payCreditCardBill(
        card: CreditCardEntity,
        cardDisplayTitle: String,
        fromBankAccount: BankAccountEntity,
        fromBankDisplayTitle: String,
        fromBankName: String,
        amount: BigDecimal,
        dateMillis: Long = System.currentTimeMillis(),
        referenceNumber: String? = null,
        notes: String? = null
    ) {
        if (amount <= BigDecimal.ZERO) throw BankingException("Bill payment amount must be greater than zero.")
        if (fromBankAccount.isCashInHand) throw BankingException("Please select a bank account to pay the credit card bill.")
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val bankTxId = UUID.randomUUID()
            val cardTxId = UUID.randomUUID()
            val cleanRef = referenceNumber?.trim()?.takeIf { it.isNotEmpty() }
            val cleanNotes = notes?.trim()?.takeIf { it.isNotEmpty() }
            store.insertRow(db, "BankTransaction", "ZBANKTRANSACTION", ContentValues().apply {
                putUuid("ZID", bankTxId)
                putTimestamp("ZTRANSACTIONDATE", dateMillis)
                put("ZTRANSACTIONTYPERAW", BankTransactionType.CREDIT_CARD_BILL_PAYMENT.rawValue)
                put("ZENTRYSIDERAW", LedgerEntrySide.DEBIT.rawValue)
                putDecimal("ZAMOUNT", amount.rounded(2))
                put("ZACCOUNT", fromBankAccount.pk)
                putUuid("ZLINKEDCREDITCARDID", card.id)
                putUuid("ZLINKEDCREDITCARDTRANSACTIONID", cardTxId)
                put("ZREFERENCENUMBER", cleanRef)
                put("ZTXDESCRIPTION", "Credit Card Bill Paid – $cardDisplayTitle")
                put("ZNOTES", cleanNotes)
                put("ZAUDITLOG", "Created on ${Formatters.formatDateTimeAbbreviated(now)}")
                putTimestamp("ZCREATEDAT", now)
            })
            store.insertRow(db, "CreditCardTransaction", "ZCREDITCARDTRANSACTION", ContentValues().apply {
                putUuid("ZID", cardTxId)
                put("ZCREDITCARD", card.pk)
                putTimestamp("ZTRANSACTIONDATE", dateMillis)
                put("ZTRANSACTIONTYPERAW", CreditCardTransactionType.BILL_PAYMENT.rawValue)
                putDecimal("ZAMOUNT", amount.rounded(2))
                put("ZMERCHANT", fromBankName)
                put("ZTXDESCRIPTION", "Bill Payment from $fromBankDisplayTitle")
                putBool("ZISMARKEDASEXPENSE", false)
                putUuid("ZLINKEDBANKACCOUNTID", fromBankAccount.id)
                putUuid("ZLINKEDBANKTRANSACTIONID", bankTxId)
                put("ZREFERENCENUMBER", cleanRef)
                put("ZNOTES", cleanNotes)
                putTimestamp("ZCREATEDAT", now)
            })
            store.updateRow(db, "ZBANKACCOUNT", fromBankAccount.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
            store.updateRow(db, "ZCREDITCARD", card.pk, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) })
        }
    }

    fun updateCreditCardTransaction(
        ccTx: CreditCardTransactionEntity,
        card: CreditCardEntity?,
        cardDisplayTitle: String,
        currentOutstanding: BigDecimal,
        amount: BigDecimal,
        dateMillis: Long,
        description: String,
        merchant: String?,
        markAsExpense: Boolean,
        expenseCategoryPk: Long?,
        referenceNumber: String?,
        notes: String?
    ) {
        if (amount <= BigDecimal.ZERO) throw BankingException("Transaction amount must be greater than zero.")
        if (card != null && (ccTx.transactionType == CreditCardTransactionType.PURCHASE || ccTx.transactionType == CreditCardTransactionType.FEE_OR_INTEREST)) {
            val projected = currentOutstanding.subtract(ccTx.amount).add(amount)
            if (projected > card.creditLimit) {
                throw BankingException("Edited amount exceeds credit limit (${card.creditLimit.formattedINR()}).")
            }
        }
        if (markAsExpense && !ccTx.transactionType.canLinkAsExpense) {
            throw BankingException("${ccTx.transactionType.rawValue} cannot be marked as an expense.")
        }
        val state = store.state.value
        val roundedAmt = amount.rounded(2)
        val cleanDesc = description.trim()
        val cleanMerch = merchant?.trim()?.takeIf { it.isNotEmpty() }
        val cleanRef = referenceNumber?.trim()?.takeIf { it.isNotEmpty() }
        val cleanNotes = notes?.trim()?.takeIf { it.isNotEmpty() }

        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            if (ccTx.linkedBankTransactionId != null) {
                state.bankTransactions.filter { it.id == ccTx.linkedBankTransactionId }.forEach { bTx ->
                    store.updateRow(db, "ZBANKTRANSACTION", bTx.pk, ContentValues().apply {
                        putDecimal("ZAMOUNT", roundedAmt)
                        putTimestamp("ZTRANSACTIONDATE", dateMillis)
                        put("ZREFERENCENUMBER", cleanRef)
                        put("ZNOTES", cleanNotes)
                    })
                    bTx.accountPk?.let { store.updateRow(db, "ZBANKACCOUNT", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
                }
            }
            var linkedExpId = ccTx.linkedExpenseId
            val existingExp = state.expenseEntries.firstOrNull {
                it.id == ccTx.linkedExpenseId || it.linkedCreditCardTransactionId == ccTx.id
            }
            if (markAsExpense) {
                if (existingExp != null) {
                    store.updateRow(db, "ZEXPENSEENTRY", existingExp.pk, ContentValues().apply {
                        put("ZTITLE", cleanDesc)
                        putDecimal("ZAMOUNT", roundedAmt)
                        putTimestamp("ZEXPENSEDATE", dateMillis)
                        if (expenseCategoryPk != null) put("ZEXPENSECATEGORY", expenseCategoryPk) else putNull("ZEXPENSECATEGORY")
                        put("ZMERCHANT", cleanMerch)
                        put("ZNOTES", cleanNotes)
                    })
                } else {
                    val newExpId = UUID.randomUUID()
                    linkedExpId = newExpId
                    store.insertRow(db, "ExpenseEntry", "ZEXPENSEENTRY", ContentValues().apply {
                        putUuid("ZID", newExpId)
                        put("ZTITLE", cleanDesc)
                        putDecimal("ZAMOUNT", roundedAmt)
                        putTimestamp("ZEXPENSEDATE", dateMillis)
                        if (expenseCategoryPk != null) put("ZEXPENSECATEGORY", expenseCategoryPk) else putNull("ZEXPENSECATEGORY")
                        put("ZPAYMENTSOURCERAW", ExpensePaymentSource.CREDIT_CARD.rawValue)
                        put("ZSOURCELABELSNAPSHOT", cardDisplayTitle)
                        putUuid("ZLINKEDCREDITCARDID", card?.id)
                        putUuid("ZLINKEDCREDITCARDTRANSACTIONID", ccTx.id)
                        put("ZMERCHANT", cleanMerch)
                        put("ZNOTES", cleanNotes)
                        putTimestamp("ZCREATEDAT", now)
                    })
                }
            } else if (existingExp != null) {
                store.deleteRow(db, "ZEXPENSEENTRY", existingExp.pk)
                linkedExpId = null
            }

            store.updateRow(db, "ZCREDITCARDTRANSACTION", ccTx.pk, ContentValues().apply {
                putDecimal("ZAMOUNT", roundedAmt)
                putTimestamp("ZTRANSACTIONDATE", dateMillis)
                put("ZTXDESCRIPTION", cleanDesc)
                put("ZMERCHANT", cleanMerch)
                putBool("ZISMARKEDASEXPENSE", markAsExpense)
                putUuid("ZLINKEDEXPENSEID", linkedExpId)
                put("ZREFERENCENUMBER", cleanRef)
                put("ZNOTES", cleanNotes)
            })
            card?.pk?.let { store.updateRow(db, "ZCREDITCARD", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
        }
    }

    fun deleteCreditCardTransaction(ccTx: CreditCardTransactionEntity) {
        val state = store.state.value
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            state.expenseEntries.filter { it.id == ccTx.linkedExpenseId || it.linkedCreditCardTransactionId == ccTx.id }.forEach {
                store.deleteRow(db, "ZEXPENSEENTRY", it.pk)
            }
            if (ccTx.linkedBankTransactionId != null) {
                state.bankTransactions.filter { it.id == ccTx.linkedBankTransactionId || it.linkedCreditCardTransactionId == ccTx.id }.forEach { bTx ->
                    bTx.accountPk?.let { store.updateRow(db, "ZBANKACCOUNT", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
                    store.deleteRow(db, "ZBANKTRANSACTION", bTx.pk)
                }
            }
            ccTx.creditCardPk?.let { store.updateRow(db, "ZCREDITCARD", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
            store.deleteRow(db, "ZCREDITCARDTRANSACTION", ccTx.pk)
        }
    }

    fun recordStandaloneExpense(
        paymentSource: ExpensePaymentSource,
        bankAccount: BankAccountEntity?,
        bankDisplayTitle: String?,
        creditCard: CreditCardEntity?,
        cardDisplayTitle: String?,
        cardOutstanding: BigDecimal?,
        expenseCategoryPk: Long?,
        title: String,
        merchant: String?,
        amount: BigDecimal,
        dateMillis: Long,
        notes: String?
    ) {
        if (amount <= BigDecimal.ZERO) throw BankingException("Expense amount must be greater than zero.")
        when (paymentSource) {
            ExpensePaymentSource.CASH_IN_HAND -> {
                val cashAcc = bankAccount ?: ensureDefaultCashInHandAccount()
                recordBankTransaction(
                    account = cashAcc,
                    displayTitle = bankDisplayTitle ?: "Cash – Cash in Hand",
                    type = BankTransactionType.CASH_SPEND,
                    amount = amount,
                    dateMillis = dateMillis,
                    description = title,
                    notes = notes,
                    expenseCategoryPk = expenseCategoryPk,
                    linkAsExpense = true,
                    expenseMerchant = merchant
                )
            }
            ExpensePaymentSource.BANK_ACCOUNT -> {
                val acc = bankAccount ?: throw BankingException("Please select a bank account.")
                recordBankTransaction(
                    account = acc,
                    displayTitle = bankDisplayTitle ?: acc.nickname,
                    type = BankTransactionType.WITHDRAWAL,
                    amount = amount,
                    dateMillis = dateMillis,
                    description = title,
                    notes = notes,
                    expenseCategoryPk = expenseCategoryPk,
                    linkAsExpense = true,
                    expenseMerchant = merchant
                )
            }
            ExpensePaymentSource.CREDIT_CARD -> {
                val card = creditCard ?: throw BankingException("Please select a credit card.")
                recordCreditCardTransaction(
                    card = card,
                    cardDisplayTitle = cardDisplayTitle ?: card.cardName,
                    currentOutstanding = cardOutstanding ?: BigDecimal.ZERO,
                    type = CreditCardTransactionType.PURCHASE,
                    amount = amount,
                    dateMillis = dateMillis,
                    description = title,
                    merchant = merchant,
                    markAsExpense = true,
                    expenseCategoryPk = expenseCategoryPk,
                    notes = notes
                )
            }
        }
    }

    fun deleteExpenseEntry(entry: ExpenseEntryEntity) {
        val state = store.state.value
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            if (entry.linkedBankTransactionId != null) {
                state.bankTransactions.firstOrNull { it.id == entry.linkedBankTransactionId }?.let { bTx ->
                    bTx.accountPk?.let { store.updateRow(db, "ZBANKACCOUNT", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
                    store.deleteRow(db, "ZBANKTRANSACTION", bTx.pk)
                }
            }
            if (entry.linkedCreditCardTransactionId != null) {
                state.creditCardTransactions.firstOrNull { it.id == entry.linkedCreditCardTransactionId }?.let { ccTx ->
                    ccTx.creditCardPk?.let { store.updateRow(db, "ZCREDITCARD", it, ContentValues().apply { putTimestamp("ZUPDATEDAT", now) }) }
                    store.deleteRow(db, "ZCREDITCARDTRANSACTION", ccTx.pk)
                }
            }
            store.deleteRow(db, "ZEXPENSEENTRY", entry.pk)
        }
    }
}
