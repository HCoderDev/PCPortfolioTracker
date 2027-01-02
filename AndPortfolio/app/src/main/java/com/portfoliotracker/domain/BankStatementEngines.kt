package com.portfoliotracker.domain

import com.portfoliotracker.data.*
import com.portfoliotracker.domain.Formatters.formattedINR
import com.portfoliotracker.domain.Formatters.rounded
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

// MARK: - Bank Statement Import Models & Engine

enum class BankImportField(val rawValue: String) {
    IGNORE("Ignore Column"),
    DATE("Transaction Date"),
    TRANSACTION_TYPE("Transaction Type"),
    DIRECTION("Direction (Credit / Debit)"),
    AMOUNT("Amount"),
    CREDIT_AMOUNT("Credit / Deposit Amount"),
    DEBIT_AMOUNT("Debit / Withdrawal Amount"),
    TDS("TDS Amount"),
    DESCRIPTION("Description / Narration"),
    REFERENCE("Reference / UTR #"),
    NOTES("Notes")
}

sealed class BankDuplicateStatus {
    object None : BankDuplicateStatus()
    data class ReferenceMatch(val existingTx: BankTransactionEntity) : BankDuplicateStatus()
    data class Exact(val existingTx: BankTransactionEntity) : BankDuplicateStatus()
    data class FuzzyDateShift(val existingTx: BankTransactionEntity, val matchDateMillis: Long) : BankDuplicateStatus()
    data class InFileDuplicate(val firstRowNum: Int) : BankDuplicateStatus()

    val isDuplicate: Boolean get() = this !is None

    val badgeText: String
        get() = when (this) {
            is None -> "NEW"
            is ReferenceMatch -> "DUP (REF MATCH)"
            is Exact -> "EXACT DUP"
            is FuzzyDateShift -> "SHIFTED DUP (${Formatters.formatDateShort(matchDateMillis)})"
            is InFileDuplicate -> "FILE DUP (ROW $firstRowNum)"
        }
}

data class ParsedBankImportRow(
    val id: UUID = UUID.randomUUID(),
    val rowIndex: Int,
    val rawData: List<String>,
    val dateMillis: Long? = null,
    val rawTypeString: String = "",
    val transactionType: BankTransactionType = BankTransactionType.DEPOSIT,
    val entrySide: LedgerEntrySide = LedgerEntrySide.CREDIT,
    val amount: BigDecimal? = null,
    val tdsAmount: BigDecimal = BigDecimal.ZERO,
    val descriptionText: String = "",
    val referenceNumber: String? = null,
    val notes: String? = null,
    val counterpartyAccountId: UUID? = null,
    val linkedCounterpartyTransactionId: UUID? = null,
    val duplicateStatus: BankDuplicateStatus = BankDuplicateStatus.None,
    val isSelected: Boolean = true,
    val validationError: String? = null
) {
    val isValid: Boolean get() = validationError == null && dateMillis != null && (amount ?: BigDecimal.ZERO) > BigDecimal.ZERO
    val isPairedTransfer: Boolean
        get() = (transactionType == BankTransactionType.BANK_TRANSFER_OUT || transactionType == BankTransactionType.BANK_TRANSFER_IN) &&
            counterpartyAccountId != null
}

data class LinkedExistingTransferUndoRecord(
    val importedTxId: UUID,
    val existingPeerTxId: UUID,
    val previousPeerTypeRaw: String
)

data class BankPostImportReport(
    val id: UUID = UUID.randomUUID(),
    val accountName: String,
    val totalImportedCount: Int = 0,
    val creditCount: Int = 0,
    val debitCount: Int = 0,
    val totalCreditAmount: BigDecimal = BigDecimal.ZERO,
    val totalDebitAmount: BigDecimal = BigDecimal.ZERO,
    val skippedDuplicateCount: Int = 0,
    val pairedTransferCount: Int = 0,
    val typeCounts: Map<String, Int> = emptyMap(),
    val typeTotals: Map<String, BigDecimal> = emptyMap(),
    val insertedTransactionIds: List<UUID> = emptyList(),
    val linkedExistingTransfers: List<LinkedExistingTransferUndoRecord> = emptyList(),
    val updatedAccountBalance: BigDecimal = BigDecimal.ZERO
) {
    val netImpact: BigDecimal get() = totalCreditAmount.subtract(totalDebitAmount)
}

data class BankStatementParseResult(
    val sheetNames: List<String>,
    val selectedSheet: String?,
    val grid: List<List<String>>
)

object BankStatementImportEngine {

    private fun isoFormatter() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun parseStatementFile(
        fileName: String,
        bytes: ByteArray,
        requestedSheetName: String? = null
    ): BankStatementParseResult {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext == "xlsx" || ext == "xls") {
            val sheets = XLSXParser.getSheetNames(bytes)
            val chosenSheet = requestedSheetName?.takeIf { it in sheets } ?: sheets.firstOrNull()
            val grid = XLSXParser.parse(bytes, chosenSheet)
            return BankStatementParseResult(sheets, chosenSheet, grid)
        }
        val text = bytes.toString(StandardCharsets.UTF_8).removePrefix("\uFEFF")
        val grid = CSVParser.parse(text)
        return BankStatementParseResult(emptyList(), null, grid)
    }

    fun detectInitialHeaderOffset(grid: List<List<String>>): Int {
        val keywords = listOf("date", "amount", "debit", "credit", "withdrawal", "deposit", "narration", "description", "particulars", "type", "direction", "utr", "ref")
        val limit = minOf(15, grid.size)
        for (i in 0 until limit) {
            val joined = grid[i].joinToString(" ").lowercase(Locale.US)
            val matches = keywords.count { joined.contains(it) }
            if (matches >= 2) return i
        }
        return 0
    }

    fun autoDetectColumns(headerRow: List<String>): Map<Int, BankImportField> {
        val map = mutableMapOf<Int, BankImportField>()
        headerRow.forEachIndexed { idx, col ->
            val h = col.trim().lowercase(Locale.US)
            val field = when {
                h.contains("tds") -> BankImportField.TDS
                h.contains("date") || h.contains("txn dt") || h.contains("value dt") -> BankImportField.DATE
                h.contains("direction") || h == "side" || h == "dr/cr" || h == "cr/dr" || h == "drcr" -> BankImportField.DIRECTION
                (h == "type" || h.contains("transaction type") || h.contains("tx type") || h.contains("category")) -> BankImportField.TRANSACTION_TYPE
                h == "credit" || h.contains("credit amount") || h.contains("deposit") || h == "cr" || h.contains("cr amt") -> BankImportField.CREDIT_AMOUNT
                h == "debit" || h.contains("debit amount") || h.contains("withdrawal") || h == "dr" || h.contains("dr amt") -> BankImportField.DEBIT_AMOUNT
                h.contains("amount") || h == "amt" || h.contains("value") -> BankImportField.AMOUNT
                h.contains("description") || h.contains("narration") || h.contains("particular") || h.contains("remarks") || h.contains("detail") -> BankImportField.DESCRIPTION
                h.contains("reference") || h == "ref" || h.contains("utr") || h.contains("chq") || h.contains("cheque") -> BankImportField.REFERENCE
                h.contains("note") || h.contains("memo") || h.contains("comment") -> BankImportField.NOTES
                else -> BankImportField.IGNORE
            }
            if (field != BankImportField.IGNORE) {
                map[idx] = field
            }
        }
        return map
    }

    fun generateLLMPrompt(
        account: BankAccountEntity,
        bankName: String,
        startMillis: Long,
        endMillis: Long,
        existingTransactions: List<BankTransactionEntity>
    ): String {
        val fmt = isoFormatter()
        val sMillis = minOf(startMillis, endMillis)
        val eMillis = maxOf(startMillis, endMillis)
        val startStr = fmt.format(Date(sMillis))
        val endStr = fmt.format(Date(eMillis))

        val latestExistingStr = existingTransactions.maxOfOrNull { it.transactionDateMillis }
            ?.let { fmt.format(Date(it)) } ?: "None yet"

        val isCash = account.isCashInHand || account.accountType == BankAccountType.CASH
        val creditTypesList = BankTransactionType.manualCreditTypes(isCash).joinToString(", ") { it.rawValue }
        val debitTypesList = BankTransactionType.manualDebitTypes(isCash).joinToString(", ") { it.rawValue }

        return """
You are an expert financial data parser. Convert the bank statement / transaction history I provide below into a clean, import-ready **CSV** (and if your environment supports file downloads, also generate a downloadable `.csv` or Excel `.xlsx` file) for **PortfolioTracker**.

## 1. Target Bank Account & Date Range
- **Bank**: $bankName
- **Account Nickname**: ${account.nickname} (${account.accountType.rawValue})
- **Masked Account #**: ${account.maskedAccountNumber}
- **Currency**: INR
- **Requested Date Range**: `$startStr` to `$endStr` (inclusive)
- **Latest Entry Already in App**: $latestExistingStr

ONLY include actual posted transactions whose date falls within `$startStr` to `$endStr`. Do NOT invent entries, do NOT include opening/closing/brought-forward summary lines, and do NOT include failed transactions that never settled.

## 2. Exact Required CSV / Excel Header
Use these exact column names in Row 1 (comma-separated, wrap text containing commas in double quotes `"`):
`Date,Type,Direction,Amount,TDS,Description,Reference,Notes`

### Column Rules
1. **`Date`**: Strictly `YYYY-MM-DD` (e.g., `2026-12-15`).
2. **`Direction`**: Strictly either `Credit` (money entering account) or `Debit` (money leaving account).
3. **`Amount`**: Positive decimal number with no currency symbol and no commas (e.g., `15420.50`).
   - For `Interest Credit` / `FD Interest Payout`, if TDS is shown separately or combined, put the **Gross** amount in `Amount` and the TDS amount in `TDS` (the app calculates `Net = Amount - TDS`).
   - For all other transaction types, put the exact transaction amount in `Amount` and `0` in `TDS`.
4. **`TDS`**: Positive decimal number (`0` when none).
5. **`Type`**: Choose the **exact** matching name from the allowed lists below by judging the bank narration carefully:
   - **Allowed Credit Types** (`Direction` = `Credit`):
     - `Salary / Income Credit` -> Payroll, monthly salary, employer NEFT/IMPS, stipend
     - `Interest Credit` -> Bank **savings account interest only** (`SBINT`, `INT PD`, `INTEREST CREDIT`, quarterly SB interest). IMPORTANT: Do NOT use `Interest Credit` for dividends, rental income, refunds, or broker payouts.
     - `FD Interest Payout` -> Fixed deposit / term deposit periodic interest payout credited to savings (`FD INT`, `TD INT`)
     - `Dividend / Payout Credit` -> Company stock/MF dividend credits (`DIV`, `ACH CR DIV`, `NACH` dividend/company distribution)
     - `Refund / Cashback` -> Merchant refunds, failed-txn reversals, credit card/UPI cashback
     - `Reimbursement` -> Office/travel/medical expense reimbursement
     - `Rental / Side Income` -> Rental credit, consulting/freelance income
     - `Loan / Borrowed Credit` -> Loan disbursement or borrowed funds credited
     - `Investment Redemption` -> Payouts/withdrawals from brokers or mutual funds (`ZERODHA`, `GROWW`, `IBKR`, `VESTED`, `KUVERA`, `CAMS`, `KFINTECH`, `ICCL`, `CLEARING`)
     - `Bank Transfer In` -> Internal transfer clearly coming from my own other bank account (`SELF`, own name transfer)
     - `Deposit` -> General/UPI/IMPS/NEFT/cash credit when none of the more specific credit types clearly apply
     *(All allowed Credit strings: $creditTypesList)*
   - **Allowed Debit Types** (`Direction` = `Debit`):
     - `UPI / Online Transfer Out` -> UPI, IMPS, NEFT payments to merchants or people
     - `Bill / Utility Payment` -> Electricity, water, gas, broadband, mobile recharge, DTH, Fastag
     - `Subscription / Auto-Debit` -> OTT, Apple/Google, cloud services, recurring SaaS/utility auto-debit
     - `EMI / Loan Repayment` -> Loan EMI, ECS/NACH EMI debit
     - `Insurance Premium` -> LIC, term/health/motor insurance payment
     - `Tax / Advance Tax` -> Income tax, advance tax, GST, challan
     - `ATM / Branch Cash Withdrawal` -> ATM cash withdrawal (`ATM WDL`, `CASH WDL`)
     - `Bank Charges` -> SMS fee, debit card annual fee, IMPS/NEFT charges, minimum balance fee, GST on charges
     - `TDS Deduction` -> Standalone TDS debit entry
     - `Investment Outflow` -> Money transferred to stock broker or MF/SIP purchase (`ZERODHA`, `GROWW`, `INDMONEY`, `IBKR`, `NSE`, `BSE`, `ICCL`, `CAMS`, `KFINTECH`)
     - `Bank Transfer Out` -> Internal transfer clearly going to my own other bank account (`SELF`, own name transfer)
     - `Withdrawal` -> General debit when none of the more specific debit types clearly apply
     *(All allowed Debit strings: $debitTypesList)*
   - **Flexible**: `Adjustment` (only for rare manual reconciliation/rounding corrections).
6. **`Description`** *(CRITICAL — applies to BOTH Credits and Debits)*:
   - Write a **clean, concise, human-readable description** for EVERY row (especially **Credits** as well as Debits!).
   - Parse unreadable bank codes (`ACH-CR-TCS-DIV` -> `"TCS Dividend Credit"`, `NEFT-SALARY-ACME` -> `"Salary from Acme Corp"`, `SBINT 01OCT-31DEC` -> `"Quarterly Savings Interest"`, `UPI/98123/SWIGGY` -> `"Swiggy Order"`, `IMPS/SELF/HDFC` -> `"Transfer to HDFC Savings"`).
   - Include the payer/source for credits and payee/merchant/purpose for debits.
7. **`Reference`**: Extract the UTR, UPI Ref ID, IMPS Ref, NEFT Ref, or Cheque number from narration if present; leave blank if absent (helps the app guarantee zero duplicate imports).
8. **`Notes`**: Optional helpful context or trimmed original bank narration for manual verification. Leave blank if unnecessary.

## 3. Formatting & Duplicate Safety Rules
- Sort rows chronologically from oldest to newest (`Date` ascending).
- One row per real settlement event (if a pending hold never settled or has 0 amount, omit it).
- Output:
  1. A valid CSV inside a single ```csv code block (or downloadable `.csv` / `.xlsx` file).
  2. Below the CSV, give a brief summary of total Credits, total Debits, and any ambiguous narrations you flagged for review in `Notes`.

Here is my bank statement data for `$startStr` to `$endStr`:
[PASTE BANK STATEMENT TEXT / SCREENSHOT / PDF / CSV HERE]
        """.trimIndent()
    }

    fun sampleCSV(): String = """
Date,Type,Direction,Amount,TDS,Description,Reference,Notes
2026-12-01,Salary / Income Credit,Credit,145000.00,0,"Monthly Salary - Acme Tech","NEFT000918273","Payroll Credit"
2026-12-03,UPI / Online Transfer Out,Debit,845.50,0,"Swiggy Dinner Order","UPI6338901122","UPI payment"
2026-12-05,Bill / Utility Payment,Debit,2480.00,0,"BESCOM Electricity Bill","BBPS88210019","Monthly power bill"
2026-12-10,Dividend / Payout Credit,Credit,1250.00,0,"Infosys Interim Dividend","ACHCR4410092","Equity dividend credited to bank"
2026-12-15,Bank Transfer Out,Debit,25000.00,0,"Transfer to HDFC Savings","IMPS55220198","Self account transfer"
2026-12-20,Interest Credit,Credit,1850.00,0,"Q3 Savings Interest Credit","SBINT2026Q3","Quarterly bank interest"
    """.trimIndent()

    fun parseDecimal(input: String): BigDecimal? {
        val cleaned = input
            .replace("₹", "")
            .replace("$", "")
            .replace("INR", "", ignoreCase = true)
            .replace(",", "")
            .replace("\"", "")
            .trim()
        if (cleaned.isEmpty()) return null
        return cleaned.toBigDecimalOrNull()
    }

    fun inferDirection(
        rawType: String,
        rawDirection: String?,
        creditAmt: BigDecimal?,
        debitAmt: BigDecimal?
    ): LedgerEntrySide? {
        val dirStr = rawDirection?.trim()?.lowercase(Locale.US).orEmpty()
        if (dirStr.isNotEmpty()) {
            if (dirStr.contains("credit") || dirStr == "cr" || dirStr == "c" || dirStr == "+" || dirStr == "in" || dirStr == "deposit") {
                return LedgerEntrySide.CREDIT
            }
            if (dirStr.contains("debit") || dirStr == "dr" || dirStr == "d" || dirStr == "-" || dirStr == "out" || dirStr == "withdrawal") {
                return LedgerEntrySide.DEBIT
            }
        }
        if (creditAmt != null && creditAmt > BigDecimal.ZERO && (debitAmt == null || debitAmt <= BigDecimal.ZERO)) {
            return LedgerEntrySide.CREDIT
        }
        if (debitAmt != null && debitAmt > BigDecimal.ZERO && (creditAmt == null || creditAmt <= BigDecimal.ZERO)) {
            return LedgerEntrySide.DEBIT
        }
        if (rawType.trim().isNotEmpty()) {
            val inferred = inferTransactionType(rawType, "", null)
            return inferred.defaultSide
        }
        return null
    }

    fun inferTransactionType(
        rawType: String,
        description: String,
        directionHint: LedgerEntrySide?
    ): BankTransactionType {
        val trimmed = rawType.trim()
        BankTransactionType.values().firstOrNull { it.rawValue.equals(trimmed, ignoreCase = true) }?.let { return it }

        val combined = "$trimmed $description".lowercase(Locale.US)

        if (combined.contains("opening balance")) return BankTransactionType.OPENING_BALANCE
        if (combined.contains("fd interest") || combined.contains("td int")) return BankTransactionType.FD_INTEREST_PAYOUT
        if (combined.contains("fd closure") || combined.contains("fd maturity")) return BankTransactionType.FD_CLOSURE
        if (combined.contains("fd creation") || combined.contains("open fd")) return BankTransactionType.FD_CREATION
        if (combined.contains("salary") || combined.contains("payroll") || combined.contains("stipend")) return BankTransactionType.SALARY_CREDIT
        if (combined.contains("dividend") || combined.contains("ach cr") || combined.contains("ach-cr")) {
            return if (directionHint == LedgerEntrySide.DEBIT) BankTransactionType.WITHDRAWAL else BankTransactionType.DIVIDEND_CREDIT
        }
        if (combined.contains("refund") || combined.contains("cashback") || combined.contains("reversal") || combined.contains(" rev ")) {
            return if (directionHint == LedgerEntrySide.DEBIT) BankTransactionType.WITHDRAWAL else BankTransactionType.REFUND_CASHBACK
        }
        if (combined.contains("reimburse") || combined.contains("reimb")) return BankTransactionType.REIMBURSEMENT
        if (combined.contains("rent") && directionHint != LedgerEntrySide.DEBIT) return BankTransactionType.RENTAL_INCOME
        if (combined.contains("loan") && directionHint == LedgerEntrySide.CREDIT) return BankTransactionType.LOAN_PROCEEDS
        if (combined.contains("emi") || combined.contains("loan repay")) return BankTransactionType.EMI_LOAN_PAYMENT
        if (combined.contains("tds")) return BankTransactionType.TDS_DEDUCTION
        if (combined.contains("sbint") || combined.contains("interest credit") || combined.contains("int pd") || (combined.contains("interest") && directionHint != LedgerEntrySide.DEBIT)) {
            return BankTransactionType.INTEREST_CREDIT
        }
        if (combined.contains("redemption") || (combined.contains("invest") && directionHint == LedgerEntrySide.CREDIT)) {
            return BankTransactionType.INVESTMENT_REDEMPTION
        }
        if (combined.contains("investment") || combined.contains("zerodha") || combined.contains("groww") || combined.contains("ibkr") || combined.contains("indmoney") || combined.contains("sip")) {
            return if (directionHint == LedgerEntrySide.CREDIT) BankTransactionType.INVESTMENT_REDEMPTION else BankTransactionType.INVESTMENT_OUTFLOW
        }
        if (combined.contains("credit card") || combined.contains("cc bill") || combined.contains("card bill")) {
            return BankTransactionType.CREDIT_CARD_BILL_PAYMENT
        }
        if (combined.contains("bank transfer in") || (combined.contains("transfer") && directionHint == LedgerEntrySide.CREDIT && combined.contains("self"))) {
            return BankTransactionType.BANK_TRANSFER_IN
        }
        if (combined.contains("bank transfer out") || (combined.contains("transfer") && directionHint == LedgerEntrySide.DEBIT && combined.contains("self"))) {
            return BankTransactionType.BANK_TRANSFER_OUT
        }
        if (combined.contains("insurance") || combined.contains("lic") || combined.contains("premium")) {
            return BankTransactionType.INSURANCE_PREMIUM
        }
        if (combined.contains("advance tax") || combined.contains("income tax") || combined.contains("gst") || combined.contains("tax payment")) {
            return BankTransactionType.TAX_PAYMENT
        }
        if (combined.contains("subscription") || combined.contains("auto-debit") || combined.contains("autopay") || combined.contains("netflix") || combined.contains("spotify")) {
            return BankTransactionType.SUBSCRIPTION_PAYMENT
        }
        if (combined.contains("bill") || combined.contains("utility") || combined.contains("electric") || combined.contains("broadband") || combined.contains("recharge") || combined.contains("bbps")) {
            return BankTransactionType.BILL_UTILITY_PAYMENT
        }
        if (combined.contains("atm") || combined.contains("cash wdl") || combined.contains("cash withdrawal")) {
            return BankTransactionType.ATM_CASH_WITHDRAWAL
        }
        if (combined.contains("charge") || combined.contains("sms fee") || combined.contains("annual fee") || combined.contains("penalty")) {
            return BankTransactionType.BANK_CHARGES
        }
        if (combined.contains("cash spend")) return BankTransactionType.CASH_SPEND
        if (combined.contains("upi") && directionHint != LedgerEntrySide.CREDIT) return BankTransactionType.UPI_TRANSFER
        if (combined.contains("adjustment")) return BankTransactionType.ADJUSTMENT

        return if (directionHint == LedgerEntrySide.DEBIT) BankTransactionType.WITHDRAWAL else BankTransactionType.DEPOSIT
    }

    fun collectUniqueRawTypes(
        grid: List<List<String>>,
        headerOffset: Int,
        columnMapping: Map<Int, BankImportField>
    ): List<String> {
        val typeCol = columnMapping.entries.firstOrNull { it.value == BankImportField.TRANSACTION_TYPE }?.key ?: return emptyList()
        if (headerOffset + 1 >= grid.size) return emptyList()
        val seen = linkedSetOf<String>()
        for (idx in (headerOffset + 1) until grid.size) {
            val row = grid[idx]
            val raw = row.getOrNull(typeCol)?.trim().orEmpty()
            if (raw.isNotEmpty()) seen.add(raw)
        }
        return seen.toList()
    }

    fun buildParsedRows(
        grid: List<List<String>>,
        headerOffset: Int,
        columnMapping: Map<Int, BankImportField>,
        rawTypeOverrides: Map<String, BankTransactionType>,
        existingTransactions: List<BankTransactionEntity>
    ): List<ParsedBankImportRow> {
        if (headerOffset + 1 >= grid.size) return emptyList()

        fun colFor(field: BankImportField): Int? = columnMapping.entries.firstOrNull { it.value == field }?.key
        val dateCol = colFor(BankImportField.DATE)
        val typeCol = colFor(BankImportField.TRANSACTION_TYPE)
        val dirCol = colFor(BankImportField.DIRECTION)
        val amtCol = colFor(BankImportField.AMOUNT)
        val crCol = colFor(BankImportField.CREDIT_AMOUNT)
        val drCol = colFor(BankImportField.DEBIT_AMOUNT)
        val tdsCol = colFor(BankImportField.TDS)
        val descCol = colFor(BankImportField.DESCRIPTION)
        val refCol = colFor(BankImportField.REFERENCE)
        val notesCol = colFor(BankImportField.NOTES)

        val rows = mutableListOf<ParsedBankImportRow>()
        for (rIdx in (headerOffset + 1) until grid.size) {
            val raw = grid[rIdx]
            if (raw.all { it.isBlank() }) continue

            fun cell(c: Int?): String = if (c != null && c < raw.size) raw[c].trim() else ""

            val rawDate = cell(dateCol)
            val parsedDate = ImportEngine.parseDate(rawDate)
            val rawType = cell(typeCol)
            val rawDir = cell(dirCol)
            val rawAmt = parseDecimal(cell(amtCol))
            val crAmt = parseDecimal(cell(crCol))
            val drAmt = parseDecimal(cell(drCol))
            val tdsAmt = maxOf(BigDecimal.ZERO, parseDecimal(cell(tdsCol)) ?: BigDecimal.ZERO)
            val desc = cell(descCol)
            val ref = cell(refCol).takeIf { it.isNotEmpty() }
            val notes = cell(notesCol).takeIf { it.isNotEmpty() }

            val direction = inferDirection(rawType, rawDir, crAmt, drAmt) ?: LedgerEntrySide.CREDIT
            val txType = rawTypeOverrides[rawType] ?: inferTransactionType(rawType, desc, direction)
            val finalDirection = if (rawDir.isNotEmpty() || crAmt != null || drAmt != null) direction else txType.defaultSide

            val resolvedAmount: BigDecimal? = when {
                crAmt != null && crAmt > BigDecimal.ZERO -> crAmt.abs()
                drAmt != null && drAmt > BigDecimal.ZERO -> drAmt.abs()
                rawAmt != null && rawAmt != BigDecimal.ZERO -> rawAmt.abs()
                else -> null
            }

            val finalDesc = desc.ifEmpty { txType.rawValue }
            var err: String? = null
            if (parsedDate == null) {
                err = "Invalid or missing date"
            } else if (resolvedAmount == null || resolvedAmount <= BigDecimal.ZERO) {
                err = "Invalid or zero amount"
            }

            rows.add(
                ParsedBankImportRow(
                    rowIndex = rIdx + 1,
                    rawData = raw,
                    dateMillis = parsedDate,
                    rawTypeString = rawType,
                    transactionType = txType,
                    entrySide = finalDirection,
                    amount = resolvedAmount?.rounded(2),
                    tdsAmount = tdsAmt.rounded(2),
                    descriptionText = finalDesc,
                    referenceNumber = ref,
                    notes = notes,
                    isSelected = err == null,
                    validationError = err
                )
            )
        }
        return detectDuplicates(rows, existingTransactions)
    }

    fun detectDuplicates(
        rows: List<ParsedBankImportRow>,
        existingTransactions: List<BankTransactionEntity>
    ): List<ParsedBankImportRow> {
        val updated = rows.toMutableList()
        val usedDbTxIds = mutableSetOf<UUID>()
        val amtTolerance = BigDecimal("0.50")

        fun effectiveNetAmount(row: ParsedBankImportRow): BigDecimal {
            val gross = row.amount ?: BigDecimal.ZERO
            return if (row.transactionType == BankTransactionType.INTEREST_CREDIT ||
                row.transactionType == BankTransactionType.FD_INTEREST_PAYOUT
            ) {
                maxOf(BigDecimal.ZERO, gross.subtract(row.tdsAmount))
            } else {
                gross
            }
        }

        fun amountMatches(row: ParsedBankImportRow, dbTx: BankTransactionEntity): Boolean {
            val gross = row.amount ?: BigDecimal.ZERO
            val net = effectiveNetAmount(row)
            val diff1 = dbTx.amount.subtract(gross).abs()
            val diff2 = dbTx.amount.subtract(net).abs()
            return diff1 <= amtTolerance || diff2 <= amtTolerance
        }

        fun normalizedText(value: String?): String =
            (value ?: "")
                .lowercase(Locale.US)
                .split(Regex("[^a-z0-9]+"))
                .filter { it.isNotEmpty() }
                .joinToString("")

        fun normalizedRef(value: String?): String =
            (value ?: "").trim().lowercase(Locale.US)

        fun isSameCalendarDay(m1: Long, m2: Long): Boolean {
            val c1 = Calendar.getInstance().apply { timeInMillis = m1 }
            val c2 = Calendar.getInstance().apply { timeInMillis = m2 }
            return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
                c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
        }

        // Reset previous statuses before recomputation
        for (i in updated.indices) {
            updated[i] = updated[i].copy(duplicateStatus = BankDuplicateStatus.None)
        }

        // PASS 1: Reference / UTR exact match (same side & matching amount within +/- 7 days)
        for (i in updated.indices) {
            val row = updated[i]
            val rowDate = row.dateMillis
            if (!row.isValid || rowDate == null) continue
            val ref = normalizedRef(row.referenceNumber)
            if (ref.length < 4) continue

            val match = existingTransactions.firstOrNull { tx ->
                !usedDbTxIds.contains(tx.id) &&
                    tx.entrySide == row.entrySide &&
                    normalizedRef(tx.referenceNumber) == ref &&
                    abs(Formatters.calendarDaysBetween(tx.transactionDateMillis, rowDate)) <= 7 &&
                    amountMatches(row, tx)
            }
            if (match != null) {
                usedDbTxIds.add(match.id)
                updated[i] = row.copy(
                    duplicateStatus = BankDuplicateStatus.ReferenceMatch(match),
                    isSelected = false
                )
            }
        }

        // PASS 2: 1-to-1 Exact Match (Same Calendar Day + Same Direction + Matching Amount)
        for (i in updated.indices) {
            val row = updated[i]
            val rowDate = row.dateMillis
            if (row.duplicateStatus != BankDuplicateStatus.None || !row.isValid || rowDate == null) continue

            val exactMatch = existingTransactions.firstOrNull { tx ->
                !usedDbTxIds.contains(tx.id) &&
                    tx.entrySide == row.entrySide &&
                    isSameCalendarDay(tx.transactionDateMillis, rowDate) &&
                    amountMatches(row, tx)
            }
            if (exactMatch != null) {
                usedDbTxIds.add(exactMatch.id)
                updated[i] = row.copy(
                    duplicateStatus = BankDuplicateStatus.Exact(exactMatch),
                    isSelected = false
                )
            }
        }

        // PASS 3: Date-Shifted Match (+/- 2 days, same side, same amount, similar ref or description)
        for (i in updated.indices) {
            val row = updated[i]
            val rowDate = row.dateMillis
            if (row.duplicateStatus != BankDuplicateStatus.None || !row.isValid || rowDate == null) continue
            val rowDescNorm = normalizedText(row.descriptionText)
            val rowRef = normalizedRef(row.referenceNumber)

            val shiftedMatch = existingTransactions.firstOrNull { tx ->
                if (usedDbTxIds.contains(tx.id) || tx.entrySide != row.entrySide) return@firstOrNull false
                val dayDiff = abs(Formatters.calendarDaysBetween(tx.transactionDateMillis, rowDate))
                if (dayDiff !in 1..2 || !amountMatches(row, tx)) return@firstOrNull false

                val dbRef = normalizedRef(tx.referenceNumber)
                if (rowRef.isNotEmpty() && dbRef.isNotEmpty() && rowRef == dbRef) return@firstOrNull true
                val dbDescNorm = normalizedText(tx.txDescription)
                if (rowDescNorm.isNotEmpty() && dbDescNorm.isNotEmpty() &&
                    (rowDescNorm == dbDescNorm || rowDescNorm.contains(dbDescNorm) || dbDescNorm.contains(rowDescNorm))) {
                    return@firstOrNull true
                }

                // Match FD/TD initial payment statement debits against auto-generated FD Creation debits
                val rowTextLower = "${row.rawTypeString} ${row.descriptionText} ${row.notes ?: ""}".lowercase(Locale.US)
                if (tx.transactionType == BankTransactionType.FD_CREATION &&
                    (row.transactionType == BankTransactionType.FD_CREATION ||
                        rowTextLower.contains("fixed deposit") ||
                        rowTextLower.contains("term deposit") ||
                        rowTextLower.contains("td initial") ||
                        rowTextLower.contains("td payin"))) {
                    return@firstOrNull true
                }

                // Match inter-bank transfers across differing descriptions
                if (row.transactionType.isTransfer && tx.transactionType.isTransfer) {
                    val rowTokens = extractBankTokens("${row.descriptionText} ${row.notes ?: ""}")
                    val dbTokens = extractBankTokens("${tx.txDescription} ${tx.notes ?: ""}")
                    if (rowTokens.intersect(dbTokens).isNotEmpty()) {
                        return@firstOrNull true
                    }
                }

                false
            }
            if (shiftedMatch != null) {
                usedDbTxIds.add(shiftedMatch.id)
                updated[i] = row.copy(
                    duplicateStatus = BankDuplicateStatus.FuzzyDateShift(shiftedMatch, shiftedMatch.transactionDateMillis),
                    isSelected = false
                )
            }
        }

        // PASS 4: Intra-File Duplicate Check
        for (i in updated.indices) {
            val row = updated[i]
            val rowDate = row.dateMillis
            if (row.duplicateStatus != BankDuplicateStatus.None || !row.isValid || rowDate == null) continue
            val refI = normalizedRef(row.referenceNumber)
            val descI = normalizedText(row.descriptionText)
            val amtI = effectiveNetAmount(row)

            for (j in 0 until i) {
                val prev = updated[j]
                val prevDate = prev.dateMillis
                if (!prev.isValid || prevDate == null || prev.entrySide != row.entrySide || !isSameCalendarDay(prevDate, rowDate)) continue
                val amtJ = effectiveNetAmount(prev)
                if (amtI.subtract(amtJ).abs() > amtTolerance) continue

                val refJ = normalizedRef(prev.referenceNumber)
                val descJ = normalizedText(prev.descriptionText)
                val sameRef = refI.isNotEmpty() && refJ.isNotEmpty() && refI == refJ
                val sameDesc = descI.isNotEmpty() && descI == descJ
                if (sameRef || sameDesc) {
                    updated[i] = row.copy(
                        duplicateStatus = BankDuplicateStatus.InFileDuplicate(prev.rowIndex),
                        isSelected = false
                    )
                    break
                }
            }
        }

        return updated
    }

    fun findMatchingUnlinkedCounterpartyTransactions(
        row: ParsedBankImportRow,
        counterpartyTransactions: List<BankTransactionEntity>
    ): List<BankTransactionEntity> {
        val amt = row.amount ?: return emptyList()
        val rowDate = row.dateMillis ?: return emptyList()
        val isOut = row.transactionType == BankTransactionType.BANK_TRANSFER_OUT ||
            (row.transactionType != BankTransactionType.BANK_TRANSFER_IN && row.entrySide == LedgerEntrySide.DEBIT)
        return BankingService.matchingUnlinkedPeers(
            forDateMillis = rowDate,
            amount = amt,
            isTransferOut = isOut,
            counterpartyTransactions = counterpartyTransactions
        )
    }

    fun inferCounterpartyAccount(
        description: String,
        notes: String? = null,
        currentAccountId: UUID?,
        otherAccounts: List<BankAccountEntity>,
        institutionsByPk: Map<Long, BankInstitutionEntity> = emptyMap()
    ): BankAccountEntity? {
        val candidates = otherAccounts.filter { it.id != currentAccountId && it.status != BankAccountStatus.ARCHIVED }
        if (candidates.isEmpty()) return null
        val haystack = "$description ${notes ?: ""}".lowercase(Locale.US)
        if (haystack.isBlank()) return null

        // 1. Account last-4 digits match (highest confidence)
        val digitMatches = candidates.filter { acc ->
            val num = acc.accountNumber?.trim() ?: ""
            num.length >= 4 && haystack.contains(num.takeLast(4).lowercase(Locale.US))
        }
        if (digitMatches.size == 1) return digitMatches.first()

        // 2. Nickname word/substring match
        val nicknameMatches = candidates.filter { acc ->
            val nick = acc.nickname.trim().lowercase(Locale.US)
            nick.length >= 3 && haystack.contains(nick)
        }
        if (nicknameMatches.size == 1) return nicknameMatches.first()

        // 3. Bank name / common alias match
        val aliases = mapOf(
            "sbi" to listOf("sbi", "state bank"),
            "tmb" to listOf("tmb", "tamilnad mercantile"),
            "axis" to listOf("axis", "axis bank"),
            "hdfc" to listOf("hdfc", "hdfc bank"),
            "canara" to listOf("canara", "canara bank"),
            "icici" to listOf("icici", "icici bank"),
            "kotak" to listOf("kotak"),
            "pnb" to listOf("pnb", "punjab national")
        )
        val bankMatches = candidates.filter { acc ->
            val bankLower = acc.bankName(acc.institutionPk?.let { institutionsByPk[it] }).trim().lowercase(Locale.US)
            if (bankLower.isEmpty()) return@filter false
            if (containsWord(bankLower, haystack)) return@filter true
            aliases.any { (canonical, keys) ->
                bankLower.contains(canonical) && keys.any { containsWord(it, haystack) }
            }
        }
        if (bankMatches.size == 1) return bankMatches.first()

        return null
    }

    private fun containsWord(token: String, text: String): Boolean {
        if (token.isEmpty()) return false
        val pattern = "\\b${Regex.escape(token)}\\b"
        return Regex(pattern).containsMatchIn(text)
    }

    private fun extractBankTokens(text: String): Set<String> {
        val lower = text.lowercase(Locale.US)
        val known = listOf(
            "sbi" to listOf("sbi", "state bank"),
            "axis" to listOf("axis"),
            "hdfc" to listOf("hdfc"),
            "canara" to listOf("canara"),
            "tmb" to listOf("tmb", "tamilnad mercantile"),
            "icici" to listOf("icici"),
            "kotak" to listOf("kotak"),
            "pnb" to listOf("pnb", "punjab national"),
            "ippb" to listOf("india post", "ippb")
        )
        val found = mutableSetOf<String>()
        for ((canonical, terms) in known) {
            if (terms.any { containsWord(it, lower) }) {
                found.add(canonical)
            }
        }
        return found
    }
}

// MARK: - Bank Statement Export Models & Engine

enum class BankExportPeriodMode(val rawValue: String) {
    MONTHLY("Monthly"),
    YEARLY("Year"),
    CUSTOM("Custom Period")
}

enum class BankYearlyBasis(val rawValue: String) {
    FINANCIAL_YEAR("Financial Year (Apr–Mar)"),
    CALENDAR_YEAR("Calendar Year (Jan–Dec)")
}

data class BankStatementExportRow(
    val id: UUID,
    val transaction: BankTransactionEntity,
    val runningBalance: BigDecimal
)

data class BankExportTypeBreakdownRow(
    val type: BankTransactionType,
    val side: LedgerEntrySide,
    val count: Int,
    val total: BigDecimal
) {
    val id: String get() = "${type.rawValue}|${side.rawValue}"
}

data class BankStatementExportSnapshot(
    val account: BankAccountEntity,
    val bankName: String,
    val periodMode: BankExportPeriodMode,
    val periodLabel: String,
    val filenameSlug: String,
    val startMillis: Long,
    val endMillis: Long,
    val openingBalance: BigDecimal,
    val implicitOpeningInPeriod: BigDecimal,
    val closingBalance: BigDecimal,
    val currentTotalAccountBalance: BigDecimal,
    val totalCredits: BigDecimal,
    val totalDebits: BigDecimal,
    val creditCount: Int,
    val debitCount: Int,
    val rows: List<BankStatementExportRow>,
    val typeBreakdown: List<BankExportTypeBreakdownRow>
) {
    val netMovement: BigDecimal get() = totalCredits.subtract(totalDebits)
}

data class BankPeriodRange(
    val startMillis: Long,
    val endMillis: Long,
    val label: String,
    val slug: String
)

object BankStatementExportEngine {

    private fun isoDateFormatter() = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private fun timestampFormatter() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

    fun monthDateRange(year: Int, month1to12: Int): BankPeriodRange {
        val calStart = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, (month1to12 - 1).coerceIn(0, 11))
            set(Calendar.DAY_OF_MONTH, 1)
        }
        val start = Formatters.startOfDayMillis(calStart.timeInMillis)
        val lastDay = calStart.getActualMaximum(Calendar.DAY_OF_MONTH)
        val calEnd = (calStart.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, lastDay) }
        val end = Formatters.startOfDayMillis(calEnd.timeInMillis)

        val label = SimpleDateFormat("MMMM yyyy", Locale.US).format(Date(start))
        val slug = SimpleDateFormat("MMM_yyyy", Locale.US).format(Date(start))
        return BankPeriodRange(start, end, label, slug)
    }

    fun yearDateRange(year: Int, basis: BankYearlyBasis): BankPeriodRange {
        return when (basis) {
            BankYearlyBasis.FINANCIAL_YEAR -> {
                val calStart = Calendar.getInstance().apply {
                    set(year, Calendar.APRIL, 1)
                }
                val calEnd = Calendar.getInstance().apply {
                    set(year + 1, Calendar.MARCH, 31)
                }
                val endShort = (year + 1) % 100
                BankPeriodRange(
                    startMillis = Formatters.startOfDayMillis(calStart.timeInMillis),
                    endMillis = Formatters.startOfDayMillis(calEnd.timeInMillis),
                    label = String.format(Locale.US, "FY %d-%02d (Apr %d – Mar %d)", year, endShort, year, year + 1),
                    slug = String.format(Locale.US, "FY_%d-%02d", year, endShort)
                )
            }
            BankYearlyBasis.CALENDAR_YEAR -> {
                val calStart = Calendar.getInstance().apply { set(year, Calendar.JANUARY, 1) }
                val calEnd = Calendar.getInstance().apply { set(year, Calendar.DECEMBER, 31) }
                BankPeriodRange(
                    startMillis = Formatters.startOfDayMillis(calStart.timeInMillis),
                    endMillis = Formatters.startOfDayMillis(calEnd.timeInMillis),
                    label = "Calendar Year $year",
                    slug = "CY_$year"
                )
            }
        }
    }

    fun customDateRange(startMillis: Long, endMillis: Long): BankPeriodRange {
        val s = Formatters.startOfDayMillis(minOf(startMillis, endMillis))
        val e = Formatters.startOfDayMillis(maxOf(startMillis, endMillis))
        val fmt = isoDateFormatter()
        val sStr = fmt.format(Date(s))
        val eStr = fmt.format(Date(e))
        return BankPeriodRange(s, e, "$sStr to $eStr", "${sStr}_to_${eStr}")
    }

    fun buildSnapshot(
        account: BankAccountEntity,
        bankName: String,
        accountTransactions: List<BankTransactionEntity>,
        currentAccountBalance: BigDecimal,
        periodMode: BankExportPeriodMode,
        periodLabel: String,
        filenameSlug: String,
        startMillis: Long,
        endMillis: Long
    ): BankStatementExportSnapshot {
        val periodStart = Formatters.startOfDayMillis(minOf(startMillis, endMillis))
        val normalizedEnd = Formatters.startOfDayMillis(maxOf(startMillis, endMillis))
        val dayAfterEnd = Calendar.getInstance().apply {
            timeInMillis = normalizedEnd
            add(Calendar.DAY_OF_MONTH, 1)
        }.let { Formatters.startOfDayMillis(it.timeInMillis) }

        val sortedAll = accountTransactions.sortedWith(
            compareBy<BankTransactionEntity>({ it.transactionDateMillis }, { it.createdAtMillis }, { it.pk })
        )

        val hasOpeningTx = sortedAll.any { it.transactionType == BankTransactionType.OPENING_BALANCE }
        var openingBalance = BigDecimal.ZERO
        var implicitOpeningInPeriod = BigDecimal.ZERO

        if (!hasOpeningTx) {
            if (account.openingBalanceDateMillis < periodStart) {
                openingBalance = openingBalance.add(account.openingBalance)
            } else if (account.openingBalanceDateMillis < dayAfterEnd) {
                implicitOpeningInPeriod = account.openingBalance
            }
        }

        for (tx in sortedAll) {
            if (tx.transactionDateMillis < periodStart) {
                openingBalance = openingBalance.add(tx.signedAmount)
            }
        }
        openingBalance = openingBalance.rounded(2)

        val periodTxs = sortedAll.filter { it.transactionDateMillis in periodStart until dayAfterEnd }

        var running = openingBalance.add(implicitOpeningInPeriod).rounded(2)
        val exportRows = mutableListOf<BankStatementExportRow>()
        var totalCredits = BigDecimal.ZERO
        var totalDebits = BigDecimal.ZERO
        var creditCount = 0
        var debitCount = 0

        data class BreakdownAcc(
            val type: BankTransactionType,
            val side: LedgerEntrySide,
            var count: Int = 0,
            var total: BigDecimal = BigDecimal.ZERO
        )
        val breakdownMap = mutableMapOf<String, BreakdownAcc>()

        for (tx in periodTxs) {
            running = running.add(tx.signedAmount).rounded(2)
            exportRows.add(BankStatementExportRow(tx.id, tx, running))
            if (tx.entrySide == LedgerEntrySide.CREDIT) {
                totalCredits = totalCredits.add(tx.amount)
                creditCount++
            } else {
                totalDebits = totalDebits.add(tx.amount)
                debitCount++
            }
            val key = "${tx.transactionType.rawValue}|${tx.entrySide.rawValue}"
            val acc = breakdownMap.getOrPut(key) { BreakdownAcc(tx.transactionType, tx.entrySide) }
            acc.count++
            acc.total = acc.total.add(tx.amount)
        }

        val breakdown = breakdownMap.values
            .map { BankExportTypeBreakdownRow(it.type, it.side, it.count, it.total.rounded(2)) }
            .sortedWith(
                compareByDescending<BankExportTypeBreakdownRow> { it.side == LedgerEntrySide.CREDIT }
                    .thenByDescending { it.total }
            )

        return BankStatementExportSnapshot(
            account = account,
            bankName = bankName,
            periodMode = periodMode,
            periodLabel = periodLabel,
            filenameSlug = filenameSlug,
            startMillis = periodStart,
            endMillis = normalizedEnd,
            openingBalance = openingBalance,
            implicitOpeningInPeriod = implicitOpeningInPeriod.rounded(2),
            closingBalance = running,
            currentTotalAccountBalance = currentAccountBalance.rounded(2),
            totalCredits = totalCredits.rounded(2),
            totalDebits = totalDebits.rounded(2),
            creditCount = creditCount,
            debitCount = debitCount,
            rows = exportRows,
            typeBreakdown = breakdown
        )
    }

    fun defaultFilename(snapshot: BankStatementExportSnapshot): String {
        val rawBase = "${snapshot.bankName}_${snapshot.account.nickname}"
        val safeAccount = rawBase
            .split(Regex("[^A-Za-z0-9]+"))
            .filter { it.isNotEmpty() }
            .joinToString("_")
            .ifEmpty { "BankAccount" }
        val safeSlug = snapshot.filenameSlug
            .split(Regex("[/\\\\:?*|\"<> ]+"))
            .filter { it.isNotEmpty() }
            .joinToString("_")
        return "${safeAccount}_${safeSlug}.xlsx"
    }

    fun generateXLSXData(snapshot: BankStatementExportSnapshot): ByteArray {
        val dateFmt = isoDateFormatter()
        val txRows = mutableListOf<List<XLSXCellValue>>()
        txRows.add(
            listOf(
                XLSXCellValue.Text("Date"),
                XLSXCellValue.Text("Type"),
                XLSXCellValue.Text("Direction"),
                XLSXCellValue.Text("Amount"),
                XLSXCellValue.Text("Credit"),
                XLSXCellValue.Text("Debit"),
                XLSXCellValue.Text("Running Balance"),
                XLSXCellValue.Text("Description"),
                XLSXCellValue.Text("Reference"),
                XLSXCellValue.Text("Notes"),
                XLSXCellValue.Text("Transaction ID")
            )
        )

        for (row in snapshot.rows) {
            val tx = row.transaction
            val dateStr = dateFmt.format(Date(tx.transactionDateMillis))
            val isCredit = tx.entrySide == LedgerEntrySide.CREDIT
            val amtDouble = tx.amount.toDouble()
            txRows.add(
                listOf(
                    XLSXCellValue.Text(dateStr),
                    XLSXCellValue.Text(tx.transactionType.rawValue),
                    XLSXCellValue.Text(tx.entrySide.rawValue),
                    XLSXCellValue.Currency(amtDouble),
                    if (isCredit) XLSXCellValue.Currency(amtDouble) else XLSXCellValue.Empty,
                    if (!isCredit) XLSXCellValue.Currency(amtDouble) else XLSXCellValue.Empty,
                    XLSXCellValue.Currency(row.runningBalance.toDouble()),
                    XLSXCellValue.Text(tx.txDescription),
                    XLSXCellValue.Text(tx.referenceNumber ?: ""),
                    XLSXCellValue.Text(tx.notes ?: ""),
                    XLSXCellValue.Text(tx.id.toString())
                )
            )
        }

        val txSheet = XLSXWorksheetSpec(
            name = "Transactions",
            rows = txRows,
            columnWidths = listOf(13.0, 24.0, 11.0, 15.0, 15.0, 15.0, 17.0, 40.0, 22.0, 28.0, 38.0),
            hasHeaderRow = true
        )

        val summaryRows = mutableListOf<List<XLSXCellValue>>(
            listOf(XLSXCellValue.Text("Field"), XLSXCellValue.Text("Value")),
            listOf(XLSXCellValue.Text("Bank Name"), XLSXCellValue.Text(snapshot.bankName)),
            listOf(XLSXCellValue.Text("Account Nickname"), XLSXCellValue.Text(snapshot.account.nickname)),
            listOf(XLSXCellValue.Text("Account Number (Masked)"), XLSXCellValue.Text(snapshot.account.maskedAccountNumber)),
            listOf(XLSXCellValue.Text("Account Type"), XLSXCellValue.Text(snapshot.account.accountType.rawValue)),
            listOf(XLSXCellValue.Text("Export Period Mode"), XLSXCellValue.Text(snapshot.periodMode.rawValue)),
            listOf(XLSXCellValue.Text("Period Label"), XLSXCellValue.Text(snapshot.periodLabel)),
            listOf(XLSXCellValue.Text("Period Start Date"), XLSXCellValue.Text(dateFmt.format(Date(snapshot.startMillis)))),
            listOf(XLSXCellValue.Text("Period End Date"), XLSXCellValue.Text(dateFmt.format(Date(snapshot.endMillis)))),
            listOf(XLSXCellValue.Text("Period Opening Balance (INR)"), XLSXCellValue.Currency(snapshot.openingBalance.toDouble()))
        )

        if (snapshot.implicitOpeningInPeriod.compareTo(BigDecimal.ZERO) != 0) {
            summaryRows.add(
                listOf(
                    XLSXCellValue.Text("Account Opening Balance Entered Within Period (INR)"),
                    XLSXCellValue.Currency(snapshot.implicitOpeningInPeriod.toDouble())
                )
            )
        }

        summaryRows.addAll(
            listOf(
                listOf(XLSXCellValue.Text("Total Credits (INR)"), XLSXCellValue.Currency(snapshot.totalCredits.toDouble())),
                listOf(XLSXCellValue.Text("Total Debits (INR)"), XLSXCellValue.Currency(snapshot.totalDebits.toDouble())),
                listOf(XLSXCellValue.Text("Net Period Change (INR)"), XLSXCellValue.Currency(snapshot.netMovement.toDouble())),
                listOf(XLSXCellValue.Text("Period Closing Balance (INR)"), XLSXCellValue.Currency(snapshot.closingBalance.toDouble())),
                listOf(XLSXCellValue.Text("Transaction Count"), XLSXCellValue.Number(snapshot.rows.size.toDouble())),
                listOf(XLSXCellValue.Text("Credit Entry Count"), XLSXCellValue.Number(snapshot.creditCount.toDouble())),
                listOf(XLSXCellValue.Text("Debit Entry Count"), XLSXCellValue.Number(snapshot.debitCount.toDouble())),
                listOf(XLSXCellValue.Text("Current Total Account Balance (INR)"), XLSXCellValue.Currency(snapshot.currentTotalAccountBalance.toDouble())),
                listOf(XLSXCellValue.Text("Generated At"), XLSXCellValue.Text(timestampFormatter().format(Date())))
            )
        )

        if (snapshot.typeBreakdown.isNotEmpty()) {
            summaryRows.add(emptyList())
            summaryRows.add(
                listOf(
                    XLSXCellValue.Text("Transaction Type"),
                    XLSXCellValue.Text("Direction"),
                    XLSXCellValue.Text("Entry Count"),
                    XLSXCellValue.Text("Total Amount (INR)")
                )
            )
            for (item in snapshot.typeBreakdown) {
                summaryRows.add(
                    listOf(
                        XLSXCellValue.Text(item.type.rawValue),
                        XLSXCellValue.Text(item.side.rawValue),
                        XLSXCellValue.Number(item.count.toDouble()),
                        XLSXCellValue.Currency(item.total.toDouble())
                    )
                )
            }
        }

        val summarySheet = XLSXWorksheetSpec(
            name = "Summary & Totals",
            rows = summaryRows,
            columnWidths = listOf(34.0, 34.0, 15.0, 20.0),
            hasHeaderRow = true
        )

        return XLSXWriter.generateWorkbook(listOf(txSheet, summarySheet))
    }

    fun generateLLMReconciliationPrompt(snapshot: BankStatementExportSnapshot): String {
        val fmt = isoDateFormatter()
        val startStr = fmt.format(Date(snapshot.startMillis))
        val endStr = fmt.format(Date(snapshot.endMillis))
        val account = snapshot.account

        val allowedCredits = BankTransactionType.values()
            .filter {
                (it.defaultSide == LedgerEntrySide.CREDIT || it == BankTransactionType.ADJUSTMENT) &&
                    it != BankTransactionType.OPENING_BALANCE && it != BankTransactionType.FD_RENEWAL
            }
            .joinToString(", ") { it.rawValue }
        val allowedDebits = BankTransactionType.values()
            .filter {
                (it.defaultSide == LedgerEntrySide.DEBIT || it == BankTransactionType.ADJUSTMENT) &&
                    it != BankTransactionType.OPENING_BALANCE && it != BankTransactionType.FD_RENEWAL
            }
            .joinToString(", ") { it.rawValue }

        return """
I am attaching two files to reconcile and verify my bank ledger:
1. **PortfolioTracker App Export (.xlsx)** — My recorded transactions from my tracker app (attached `.xlsx` with `Transactions` and `Summary & Totals` tabs).
2. **Official Bank Statement (PDF / CSV / Excel)** — The actual bank statement from the bank.

### Account & Export Context
- Bank: ${snapshot.bankName}
- Account Nickname: ${account.nickname} (${account.maskedAccountNumber})
- Period: ${snapshot.periodLabel} ($startStr to $endStr)
- App Period Opening Balance: ${snapshot.openingBalance.formattedINR()}
- App Total Credits (${snapshot.creditCount}): ${snapshot.totalCredits.formattedINR()}
- App Total Debits (${snapshot.debitCount}): ${snapshot.totalDebits.formattedINR()}
- App Period Closing Balance: ${snapshot.closingBalance.formattedINR()}

### What I Need You To Do
Compare EVERY transaction between $startStr and $endStr across the attached PortfolioTracker `.xlsx` export and the official Bank Statement, and report mismatches under these headings:

1. **Balance Check**:
   - Compare Opening Balance, Total Credits, Total Debits, and Closing Balance between the bank statement and the app export.
   - Quantify the exact net discrepancy (if any).
2. **Missing in App** (Present in Official Bank Statement, Missing in App `.xlsx`):
   - List Date, Credit/Debit, Amount, Bank Narration, and Reference/UTR.
3. **Extra / Missing in Bank** (Present in App `.xlsx`, Not Found in Bank Statement):
   - List Date, Type, Credit/Debit, Amount, Description, and Transaction ID so I can inspect or delete duplicates/errors.
4. **Amount, Date, or Side Mismatches**:
   - Entries that appear on both sides (matching reference or close date/narration) but differ in amount, Credit vs Debit direction, or have a date shift (> 1 day).
5. **Ready-to-Import CSV for Missing Entries**:
   - If there are entries **Missing in App**, generate a downloadable CSV block with ONLY those missing entries using these exact columns:
     `Date,Type,Direction,Amount,TDS,Description,Reference,Notes`
   - Rules for the CSV:
     - `Date` as `YYYY-MM-DD`, `Amount` and `TDS` as plain numbers without currency symbols or commas, `Direction` as `Credit` or `Debit`.
     - Allowed `Type` for `Credit`: $allowedCredits
     - Allowed `Type` for `Debit`: $allowedDebits
     - Use `Interest Credit` ONLY for bank savings account interest credits; classify dividend/salary/rental/refund/redemption/transfer credits appropriately.
        """.trimIndent()
    }
}
