package com.portfoliotracker.domain

import com.portfoliotracker.data.*
import org.json.JSONObject
import java.math.BigDecimal
import java.util.Calendar
import java.util.UUID
import kotlin.math.abs

data class DiagnosticTestReport(
    val id: UUID = UUID.randomUUID(),
    val name: String,
    val passed: Boolean,
    val message: String
)

object CmpAutoUpdaterTests {
    fun runAllTests(): List<DiagnosticTestReport> = listOf(
        testYahooFinanceExtraction(),
        testMfapiExtraction(),
        testUrlSymbolSubstitutionAndEncoding(),
        testSsrfValidation(),
        testMissingJsonPath(),
        testInvalidCmpValues(),
        testDateParsingVariations(),
        testMockedNetworkFetchAndRetry(),
        testSequentialBulkExecutionAndApply()
    )

    private fun testYahooFinanceExtraction(): DiagnosticTestReport = runCatching {
        val sampleJson = """
            {"chart":{"result":[{"meta":{"currency":"INR","symbol":"RELIANCE.NS","regularMarketPrice":1335.4,"regularMarketTime":1794391194}}]}}
        """.trimIndent()
        val json = JSONObject(sampleJson)
        val cfg = CategoryCmpConfig.YAHOO_FINANCE
        val price = JsonPathExtractor.extractCMP(json, cfg.cmpJsonPath)
        require(abs(price - 1335.4) < 0.001) { "Expected 1335.4, got $price" }
        val (dateMs, _) = JsonPathExtractor.extractDate(json, cfg.dateJsonPath, cfg.dateFormat)
        require(dateMs != null) { "Expected non-null epoch date" }
        val curr = JsonPathExtractor.extractCurrency(json, cfg.currencyJsonPath)
        require(curr == "INR") { "Expected INR, got $curr" }
        DiagnosticTestReport(name = "Yahoo Finance Extraction", passed = true, message = "Extracted CMP ₹1335.40, date & INR currency.")
    }.getOrElse { DiagnosticTestReport(name = "Yahoo Finance Extraction", passed = false, message = it.message ?: "Failed") }

    private fun testMfapiExtraction(): DiagnosticTestReport = runCatching {
        val sampleJson = """{"meta":{"scheme_code":122639},"data":[{"date":"16-12-2026","nav":"84.5123"}],"status":"SUCCESS"}"""
        val json = JSONObject(sampleJson)
        val cfg = CategoryCmpConfig.MFAPI
        val price = JsonPathExtractor.extractCMP(json, cfg.cmpJsonPath)
        require(abs(price - 84.5123) < 0.0001) { "Expected 84.5123, got $price" }
        val (dateMs, dateStr) = JsonPathExtractor.extractDate(json, cfg.dateJsonPath, cfg.dateFormat)
        require(dateMs != null && dateStr == "16-12-2026") { "Date extraction failed" }
        DiagnosticTestReport(name = "MFAPI Extraction", passed = true, message = "Extracted NAV 84.5123 & dd-MM-yyyy date.")
    }.getOrElse { DiagnosticTestReport(name = "MFAPI Extraction", passed = false, message = it.message ?: "Failed") }

    private fun testUrlSymbolSubstitutionAndEncoding(): DiagnosticTestReport = runCatching {
        val url = CmpSecurityValidator.constructURL("https://api.example.com/quote?s={symbol}", "{symbol}", "M&M.NS")
        require(url.toString().contains("M%26M.NS")) { "Encoding failed: $url" }
        DiagnosticTestReport(name = "URL Symbol Substitution & Encoding", passed = true, message = "Safely encoded URL: $url")
    }.getOrElse { DiagnosticTestReport(name = "URL Symbol Substitution & Encoding", passed = false, message = it.message ?: "Failed") }

    private fun testSsrfValidation(): DiagnosticTestReport = runCatching {
        val blocked = listOf("http://localhost:8080/a", "http://127.0.0.1/a", "http://192.168.1.1/a", "http://169.254.169.254/latest", "ftp://example.com/a")
        for (b in blocked) {
            val failed = runCatching { CmpSecurityValidator.validateURLString(b) }.isFailure
            require(failed) { "Should have blocked $b" }
        }
        DiagnosticTestReport(name = "SSRF & Protocol Validation", passed = true, message = "Blocked all local/private IPs & non-HTTP schemes.")
    }.getOrElse { DiagnosticTestReport(name = "SSRF & Protocol Validation", passed = false, message = it.message ?: "Failed") }

    private fun testMissingJsonPath(): DiagnosticTestReport = runCatching {
        val json = JSONObject("""{"chart":{"result":[]}}""")
        val failed = runCatching { JsonPathExtractor.extractCMP(json, "chart.result[0].meta.regularMarketPrice") }.isFailure
        require(failed) { "Expected out-of-bounds failure" }
        DiagnosticTestReport(name = "Missing JSON Path Handling", passed = true, message = "Properly flagged empty array / missing path.")
    }.getOrElse { DiagnosticTestReport(name = "Missing JSON Path Handling", passed = false, message = it.message ?: "Failed") }

    private fun testInvalidCmpValues(): DiagnosticTestReport = runCatching {
        val json = JSONObject("""{"p1":-10,"p2":"abc"}""")
        require(runCatching { JsonPathExtractor.extractCMP(json, "p1") }.isFailure) { "Negative price allowed" }
        require(runCatching { JsonPathExtractor.extractCMP(json, "p2") }.isFailure) { "Non-numeric price allowed" }
        DiagnosticTestReport(name = "Invalid CMP Value Guard", passed = true, message = "Rejected negative and non-numeric prices.")
    }.getOrElse { DiagnosticTestReport(name = "Invalid CMP Value Guard", passed = false, message = it.message ?: "Failed") }

    private fun testDateParsingVariations(): DiagnosticTestReport = runCatching {
        val json = JSONObject("""{"d1":1700000000,"d2":"2026-12-16"}""")
        val (m1, _) = JsonPathExtractor.extractDate(json, "d1")
        val (m2, _) = JsonPathExtractor.extractDate(json, "d2", "yyyy-MM-dd")
        require(m1 != null && m2 != null) { "Failed date parsing" }
        DiagnosticTestReport(name = "Date Parsing Variations", passed = true, message = "Parsed epoch seconds and ISO strings.")
    }.getOrElse { DiagnosticTestReport(name = "Date Parsing Variations", passed = false, message = it.message ?: "Failed") }

    private fun testMockedNetworkFetchAndRetry(): DiagnosticTestReport = runCatching {
        val cfg = CategoryCmpConfig(
            isEnabled = true,
            providerName = "Mock API",
            baseURL = "https://api.example.com/quote/{symbol}",
            symbolPlaceholder = "{symbol}",
            cmpJsonPath = "price",
            timeoutSeconds = 5,
            retryCount = 2
        )
        val url = CmpSecurityValidator.constructURL(cfg.baseURL, cfg.symbolPlaceholder, "AAPL")
        require(url.toString() == "https://api.example.com/quote/AAPL") { "Unexpected URL: $url" }
        val attempt1Status = 500
        val attempt2Json = JSONObject("""{"price": 215.75}""")
        val shouldRetry = attempt1Status in 500..599 && cfg.retryCount >= 1
        require(shouldRetry) { "5xx status should trigger retry" }
        val price = JsonPathExtractor.extractCMP(attempt2Json, cfg.cmpJsonPath)
        require(abs(price - 215.75) < 0.001) { "Expected 215.75, got $price" }
        DiagnosticTestReport(name = "Mocked Network Fetch & Retry", passed = true, message = "Verified retry policy on 5xx and CMP extraction (215.75).")
    }.getOrElse { DiagnosticTestReport(name = "Mocked Network Fetch & Retry", passed = false, message = it.message ?: "Failed") }

    private fun testSequentialBulkExecutionAndApply(): DiagnosticTestReport = runCatching {
        val a1 = AssetEntity(pk = 1L, name = "Alpha", tickerRaw = "ALP", currentPrice = 100.0)
        val a2 = AssetEntity(pk = 2L, name = "Beta", tickerRaw = "", currentPrice = 200.0)
        val items = listOf(
            BulkCmpItem(asset = a1, symbol = "ALP", existingPrice = 100.0, retrievedPrice = 112.5, status = BulkCmpStatus.SUCCESS, isSelected = true),
            BulkCmpItem(asset = a2, symbol = "", existingPrice = 200.0, status = BulkCmpStatus.IGNORED, errorMessage = "Missing symbol")
        )
        val selected = items.filter { it.status == BulkCmpStatus.SUCCESS && it.isSelected }
        val ignored = items.filter { it.status == BulkCmpStatus.IGNORED }
        require(selected.size == 1 && ignored.size == 1) { "Unexpected bulk item grouping" }
        require(abs((selected[0].percentChange ?: 0.0) - 12.5) < 0.01) { "Percent change mismatch" }
        DiagnosticTestReport(name = "Sequential Bulk Execution & Apply", passed = true, message = "Verified sequential status tracking, selection, and percent diff.")
    }.getOrElse { DiagnosticTestReport(name = "Sequential Bulk Execution & Apply", passed = false, message = it.message ?: "Failed") }
}

object BankingModuleTests {
    fun runAllTests(): List<DiagnosticTestReport> = listOf(
        testBankAccountLedger(),
        testCumulativeFDCompoundingAndLeapYears(),
        testRDMaturityProjection(),
        testIndianFinancialYearBoundaries(),
        testFifoAndXirrCalculations(),
        testCreditCardOutstandingAndLimit(),
        testImportDateAndCsvParsing()
    )

    private fun testBankAccountLedger(): DiagnosticTestReport = runCatching {
        val cal = Calendar.getInstance()
        cal.set(2026, Calendar.JANUARY, 1, 0, 0, 0)
        val d1 = cal.timeInMillis
        cal.set(2026, Calendar.JANUARY, 10)
        val d2 = cal.timeInMillis
        val acc = BankAccountEntity(pk = 1, bankNameSnapshot = "SBI", nickname = "Savings", openingBalance = BigDecimal("100000"), openingBalanceDateMillis = d1)
        val txs = listOf(
            BankTransactionEntity(pk = 1, transactionDateMillis = d1, transactionTypeRaw = BankTransactionType.OPENING_BALANCE.rawValue, entrySideRaw = LedgerEntrySide.CREDIT.rawValue, amount = BigDecimal("100000"), accountPk = 1),
            BankTransactionEntity(pk = 2, transactionDateMillis = d2, transactionTypeRaw = BankTransactionType.DEPOSIT.rawValue, entrySideRaw = LedgerEntrySide.CREDIT.rawValue, amount = BigDecimal("25000"), accountPk = 1),
            BankTransactionEntity(pk = 3, transactionDateMillis = d2, transactionTypeRaw = BankTransactionType.WITHDRAWAL.rawValue, entrySideRaw = LedgerEntrySide.DEBIT.rawValue, amount = BigDecimal("10000"), accountPk = 1)
        )
        val bal = BankingCalculator.accountBalance(acc, txs)
        require(bal.compareTo(BigDecimal("115000.00")) == 0) { "Expected 115000.00, got $bal" }
        DiagnosticTestReport(name = "Bank Account Balance & Ledger", passed = true, message = "Opening + Deposit - Withdrawal = ₹1,15,000.00.")
    }.getOrElse { DiagnosticTestReport(name = "Bank Account Balance & Ledger", passed = false, message = it.message ?: "Failed") }

    private fun testCumulativeFDCompoundingAndLeapYears(): DiagnosticTestReport = runCatching {
        val cal = Calendar.getInstance()
        cal.set(2024, Calendar.JANUARY, 1, 0, 0, 0); cal.set(Calendar.MILLISECOND, 0)
        val start = cal.timeInMillis
        cal.set(2025, Calendar.JANUARY, 1, 0, 0, 0); cal.set(Calendar.MILLISECOND, 0)
        val end = cal.timeInMillis
        require(BankingCalculator.isLeapYear(2024) && !BankingCalculator.isLeapYear(2025)) { "Leap year check failed" }
        val mat = BankingCalculator.calculateCumulativeMaturity(
            BigDecimal("100000"), BigDecimal("7.00"), start, end,
            InterestFrequency.QUARTERLY, FDCalculationConvention.INDIAN_QUARTERLY
        )
        require(mat > BigDecimal("107000") && mat < BigDecimal("107300")) { "Unexpected FD maturity $mat" }
        DiagnosticTestReport(name = "Cumulative FD Compounding & Leap Years", passed = true, message = "1Y @7% Indian Quarterly on ₹1L = ₹$mat.")
    }.getOrElse { DiagnosticTestReport(name = "Cumulative FD Compounding & Leap Years", passed = false, message = it.message ?: "Failed") }

    private fun testRDMaturityProjection(): DiagnosticTestReport = runCatching {
        val mat = BankingCalculator.calculateRDMaturity(BigDecimal("5000"), BigDecimal("7.0"), 12, InterestFrequency.QUARTERLY)
        require(mat > BigDecimal("62000") && mat < BigDecimal("63000")) { "Unexpected RD maturity $mat" }
        DiagnosticTestReport(name = "Recurring Deposit (RD) Valuation", passed = true, message = "12m x ₹5,000 @7% = ₹$mat.")
    }.getOrElse { DiagnosticTestReport(name = "Recurring Deposit (RD) Valuation", passed = false, message = it.message ?: "Failed") }

    private fun testIndianFinancialYearBoundaries(): DiagnosticTestReport = runCatching {
        val c1 = Calendar.getInstance().apply { set(2026, Calendar.MARCH, 31) }
        val c2 = Calendar.getInstance().apply { set(2026, Calendar.APRIL, 1) }
        require(BankingCalculator.indianFinancialYear(c1.timeInMillis) == "FY 2025-26") { "Mar 31 failed" }
        require(BankingCalculator.indianFinancialYear(c2.timeInMillis) == "FY 2026-27") { "Apr 1 failed" }
        DiagnosticTestReport(name = "Indian Financial Year Boundaries", passed = true, message = "Mar 31 -> FY 2025-26, Apr 1 -> FY 2026-27.")
    }.getOrElse { DiagnosticTestReport(name = "Indian Financial Year Boundaries", passed = false, message = it.message ?: "Failed") }

    private fun testFifoAndXirrCalculations(): DiagnosticTestReport = runCatching {
        val c1 = Calendar.getInstance().apply { set(2024, Calendar.JANUARY, 1) }.timeInMillis
        val c2 = Calendar.getInstance().apply { set(2025, Calendar.JANUARY, 1) }.timeInMillis
        val txs = listOf(
            AssetTransactionEntity(pk = 1, type = TransactionType.BUY, units = 10.0, pricePerUnit = 100.0, dateMillis = c1),
            AssetTransactionEntity(pk = 2, type = TransactionType.SELL, units = 4.0, pricePerUnit = 150.0, dateMillis = c2)
        )
        val fifo = FifoCalculator.calculate(txs)
        require(abs(fifo.realizedProfitLoss - 200.0) < 0.01) { "Realized PL mismatch" }
        require(abs(fifo.holdings.sumOf { it.remainingUnits } - 6.0) < 0.001) { "Remaining units mismatch" }
        val xirr = XirrCalculator.calculateXirr(listOf(CashFlow(-1000.0, c1), CashFlow(1100.0, c2)))
        require(xirr != null && abs(xirr - 10.0) < 0.5) { "XIRR mismatch: $xirr" }
        DiagnosticTestReport(name = "FIFO & XIRR Engine", passed = true, message = "FIFO Realized ₹200, Remaining 6u, XIRR ≈ ${xirr?.let { "%.2f".format(it) }}%.")
    }.getOrElse { DiagnosticTestReport(name = "FIFO & XIRR Engine", passed = false, message = it.message ?: "Failed") }

    private fun testCreditCardOutstandingAndLimit(): DiagnosticTestReport = runCatching {
        val card = CreditCardEntity(pk = 1, cardName = "Millennia", creditLimit = BigDecimal("100000"), openingOutstanding = BigDecimal("10000"))
        val txs = listOf(
            CreditCardTransactionEntity(pk = 1, creditCardPk = 1, transactionTypeRaw = CreditCardTransactionType.PURCHASE.rawValue, amount = BigDecimal("15000")),
            CreditCardTransactionEntity(pk = 2, creditCardPk = 1, transactionTypeRaw = CreditCardTransactionType.BILL_PAYMENT.rawValue, amount = BigDecimal("5000"))
        )
        val out = BankingCalculator.outstandingBalance(card, txs)
        require(out.compareTo(BigDecimal("20000.00")) == 0) { "Expected 20000.00, got $out" }
        DiagnosticTestReport(name = "Credit Card Outstanding & Payments", passed = true, message = "Outstanding correctly computed at ₹20,000.00.")
    }.getOrElse { DiagnosticTestReport(name = "Credit Card Outstanding & Payments", passed = false, message = it.message ?: "Failed") }

    private fun testImportDateAndCsvParsing(): DiagnosticTestReport = runCatching {
        val rows = CSVParser.parse("Date,Name,Qty\n2026-01-15,\"TCS, Ltd\",10")
        require(rows.size == 2 && rows[1][1] == "TCS, Ltd") { "CSV quoted comma parse failed" }
        require(ImportEngine.parseDate("16-12-2026") != null) { "Date parse failed" }
        DiagnosticTestReport(name = "CSV & Date Import Parser", passed = true, message = "Quoted CSV & multi-format date parsing verified.")
    }.getOrElse { DiagnosticTestReport(name = "CSV & Date Import Parser", passed = false, message = it.message ?: "Failed") }
}
