package com.portfoliotracker

import com.portfoliotracker.data.*
import com.portfoliotracker.domain.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.math.BigDecimal
import java.util.Calendar
import java.util.UUID
import java.util.zip.ZipInputStream

class PortfolioAndDbTests {

    @Test
    fun cmpSelfTestsPass() {
        val reports = CmpAutoUpdaterTests.runAllTests()
        assertTrue("Expected CMP tests", reports.isNotEmpty())
        reports.forEach { rep ->
            assertTrue("${rep.name}: ${rep.message}", rep.passed)
        }
    }

    @Test
    fun bankingSelfTestsPass() {
        val reports = BankingModuleTests.runAllTests()
        assertTrue("Expected Banking tests", reports.isNotEmpty())
        reports.forEach { rep ->
            assertTrue("${rep.name}: ${rep.message}", rep.passed)
        }
    }

    @Test
    fun xirrCalculatesExpectedReturn() {
        val start = Calendar.getInstance().apply { set(2023, Calendar.JANUARY, 1, 0, 0, 0) }.timeInMillis
        val end = Calendar.getInstance().apply { set(2024, Calendar.JANUARY, 1, 0, 0, 0) }.timeInMillis
        val rate = XirrCalculator.calculateXirr(listOf(CashFlow(-10000.0, start), CashFlow(11200.0, end)))
        assertNotNull(rate)
        assertEquals(12.0, rate!!, 0.5)
    }

    @Test
    fun fifoTaxSeparatesShortAndLongTermLots() {
        val cat = CategoryEntity(pk = 1L, name = "Indian Equity", currencyCode = "INR", ltcgThresholdMonths = 12)
        val asset = AssetEntity(pk = 10L, name = "TCS", currentPrice = 4000.0, categoryPk = 1L, taxAssetTypeRaw = "equity")
        val now = Calendar.getInstance()
        val twoYearsAgo = (now.clone() as Calendar).apply { add(Calendar.YEAR, -2) }.timeInMillis
        val twoMonthsAgo = (now.clone() as Calendar).apply { add(Calendar.MONTH, -2) }.timeInMillis
        val txs = listOf(
            AssetTransactionEntity(pk = 1L, type = TransactionType.BUY, units = 10.0, pricePerUnit = 3000.0, dateMillis = twoYearsAgo, assetPk = 10L),
            AssetTransactionEntity(pk = 2L, type = TransactionType.BUY, units = 5.0, pricePerUnit = 3500.0, dateMillis = twoMonthsAgo, assetPk = 10L)
        )
        val res = FifoCalculator.calculateTax(asset, cat, txs, emptyList(), slabRate = 0.30)
        assertEquals(12500.0, res.totalUnrealizedLTCGGains + res.totalUnrealizedSTCGGains, 1.0)
        assertEquals(10000.0, res.totalUnrealizedLTCGGains, 1.0)
        assertEquals(2500.0, res.totalUnrealizedSTCGGains, 1.0)
        assertTrue(res.totalUnrealizedTaxLTCG >= 0.0)
        assertEquals(500.0, res.totalUnrealizedTaxSTCG, 1.0) // 20% India equity STCG
    }

    @Test
    fun fiProjectionHandlesAchievedAndFutureDates() {
        val achieved = FICalculator.projectFI(
            currentNetWorth = 80_000_000.0,
            targetGoal = 70_000_000.0,
            birthDateMillis = AppPreferences.defaultBirthDateMillis(),
            monthlySIP = 50_000.0,
            returnRate = 12.0,
            inflationRate = 6.0,
            safeWithdrawalRate = 4.0
        )
        assertEquals(0, achieved.monthsNeeded)

        val growing = FICalculator.projectFI(
            currentNetWorth = 1_000_000.0,
            targetGoal = 20_000_000.0,
            birthDateMillis = AppPreferences.defaultBirthDateMillis(),
            monthlySIP = 50_000.0,
            returnRate = 12.0,
            inflationRate = 6.0,
            safeWithdrawalRate = 4.0
        )
        assertTrue(growing.monthsNeeded > 0)
        assertTrue(growing.monthlyPassiveIncomeAtFI > 0.0)
    }

    @Test
    fun csvParserAndDuplicateEngineWorkAccurately() {
        val csv = """
            Date,Asset,Type,Units,Price
            2025-01-15,"Infosys Ltd",BUY,10,1850.50
            2025-02-20,"HDFC Bank",DIVIDEND,1,500
        """.trimIndent()
        val parsed = CSVParser.parse(csv)
        assertEquals(3, parsed.size)
        assertEquals("Infosys Ltd", parsed[1][1])

        val infy = AssetEntity(pk = 5L, name = "Infosys Limited", categoryPk = 1L)
        assertTrue(ImportEngine.isAssetNameMatch(infy, "Infosys Ltd"))

        val dt = ImportEngine.parseDate("2025-01-15")!!
        val existing = listOf(
            AssetTransactionEntity(pk = 100L, type = TransactionType.BUY, units = 10.0, pricePerUnit = 1850.50, dateMillis = dt, assetPk = 5L)
        )
        val rows = listOf(
            ParsedImportRow(rowIndex = 2, rawData = parsed[1], dateMillis = dt, rawAssetName = "Infosys Ltd", mappedAsset = infy, units = 10.0, pricePerUnit = 1850.50, txType = TransactionType.BUY)
        )
        val dupChecked = ImportEngine.detectDuplicates(rows, existing, mapOf(5L to infy))
        assertTrue(dupChecked[0].duplicateStatus is DuplicateStatus.Exact)
        assertFalse(dupChecked[0].isSelected)
    }

    @Test
    fun coreDataTimestampAndUuidRoundTripMatchesIosEpoch() {
        val unixMillis = 1_748_563_200_000L // 2025-05-30T00:00:00Z
        val cdSeconds = SwiftDataSqliteStore.millisToCoreDataTimestamp(unixMillis)
        assertEquals(770_256_000.0, cdSeconds, 0.001)
        val roundTripMillis = SwiftDataSqliteStore.coreDataTimestampToMillis(cdSeconds)
        assertEquals(unixMillis, roundTripMillis)

        val uuid = UUID.fromString("12345678-90AB-CDEF-1234-567890ABCDEF")
        val blob = SwiftDataSqliteStore.uuidToBytes(uuid)
        assertEquals(16, blob.size)
        assertEquals(uuid, SwiftDataSqliteStore.bytesToUuid(blob))
    }

    @Test
    fun schemaCoversAll28SwiftDataEntities() {
        assertEquals(28, SwiftDataSchema.entities.size)
        val names = SwiftDataSchema.entities.map { it.entityName }.toSet()
        assertTrue(names.contains("User"))
        assertTrue(names.contains("Asset"))
        assertTrue(names.contains("AssetTransaction"))
        assertTrue(names.contains("BankAccount"))
        assertTrue(names.contains("FixedDeposit"))
        assertTrue(names.contains("CreditCard"))
        assertTrue(names.contains("ExpenseEntry"))
        assertTrue(names.contains("AppIdeaNote"))
        assertEquals(28, SwiftDataSchema.entities.map { it.entId }.distinct().size)
    }

    @Test
    fun xlsxWriterGeneratesValidMultiSheetOpenXmlZip() {
        val bytes = XLSXWriter.generateWorkbook(
            listOf(
                XLSXWorksheetSpec(
                    name = "Transactions",
                    rows = listOf(
                        listOf(XLSXCellValue.Text("Date"), XLSXCellValue.Text("Amount")),
                        listOf(XLSXCellValue.Text("2026-12-10"), XLSXCellValue.Currency(15420.50))
                    ),
                    columnWidths = listOf(14.0, 16.0),
                    hasHeaderRow = true
                ),
                XLSXWorksheetSpec(
                    name = "Summary & Totals",
                    rows = listOf(
                        listOf(XLSXCellValue.Text("Field"), XLSXCellValue.Text("Value")),
                        listOf(XLSXCellValue.Text("Total"), XLSXCellValue.Number(15420.50))
                    )
                )
            )
        )
        assertTrue(bytes.size > 200)
        assertEquals('P'.code.toByte(), bytes[0])
        assertEquals('K'.code.toByte(), bytes[1])

        val entryNames = mutableSetOf<String>()
        var sheet1Xml = ""
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryNames.add(entry.name)
                if (entry.name == "xl/worksheets/sheet1.xml") {
                    sheet1Xml = zis.readBytes().toString(Charsets.UTF_8)
                }
            }
        }
        assertTrue(entryNames.contains("[Content_Types].xml"))
        assertTrue(entryNames.contains("xl/workbook.xml"))
        assertTrue(entryNames.contains("xl/sharedStrings.xml"))
        assertTrue(entryNames.contains("xl/worksheets/sheet1.xml"))
        assertTrue(entryNames.contains("xl/worksheets/sheet2.xml"))
        assertTrue(sheet1Xml.contains("15420.50"))
    }

    @Test
    fun bankStatement4PassDedupDetectsAllDuplicateKinds() {
        fun dateAt(y: Int, m: Int, d: Int): Long =
            Calendar.getInstance().apply { set(y, m - 1, d, 0, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

        val existing = listOf(
            BankTransactionEntity(
                pk = 1L,
                id = UUID.randomUUID(),
                transactionDateMillis = dateAt(2026, 12, 1),
                transactionTypeRaw = BankTransactionType.SALARY_CREDIT.rawValue,
                entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
                amount = BigDecimal("145000.00"),
                referenceNumber = "NEFT000918273",
                txDescription = "Salary Acme"
            ),
            BankTransactionEntity(
                pk = 2L,
                id = UUID.randomUUID(),
                transactionDateMillis = dateAt(2026, 12, 5),
                transactionTypeRaw = BankTransactionType.BILL_UTILITY_PAYMENT.rawValue,
                entrySideRaw = LedgerEntrySide.DEBIT.rawValue,
                amount = BigDecimal("2480.00"),
                txDescription = "BESCOM Bill"
            ),
            BankTransactionEntity(
                pk = 3L,
                id = UUID.randomUUID(),
                transactionDateMillis = dateAt(2026, 12, 10),
                transactionTypeRaw = BankTransactionType.UPI_TRANSFER.rawValue,
                entrySideRaw = LedgerEntrySide.DEBIT.rawValue,
                amount = BigDecimal("500.00"),
                txDescription = "Swiggy Dinner Order"
            )
        )

        val rows = listOf(
            // Pass 1: Ref match (date +2 days, matching ref NEFT000918273)
            ParsedBankImportRow(
                rowIndex = 2, rawData = emptyList(),
                dateMillis = dateAt(2026, 12, 3),
                transactionType = BankTransactionType.SALARY_CREDIT,
                entrySide = LedgerEntrySide.CREDIT,
                amount = BigDecimal("145000.00"),
                descriptionText = "Payroll Credit",
                referenceNumber = "neft000918273"
            ),
            // Pass 2: Exact same day/side/amount match
            ParsedBankImportRow(
                rowIndex = 3, rawData = emptyList(),
                dateMillis = dateAt(2026, 12, 5),
                transactionType = BankTransactionType.BILL_UTILITY_PAYMENT,
                entrySide = LedgerEntrySide.DEBIT,
                amount = BigDecimal("2480.00"),
                descriptionText = "Electricity"
            ),
            // Pass 3: Fuzzy shifted +1 day with matching description substring
            ParsedBankImportRow(
                rowIndex = 4, rawData = emptyList(),
                dateMillis = dateAt(2026, 12, 11),
                transactionType = BankTransactionType.UPI_TRANSFER,
                entrySide = LedgerEntrySide.DEBIT,
                amount = BigDecimal("500.00"),
                descriptionText = "Swiggy Dinner Order"
            ),
            // Clean new transaction
            ParsedBankImportRow(
                rowIndex = 5, rawData = emptyList(),
                dateMillis = dateAt(2026, 12, 15),
                transactionType = BankTransactionType.UPI_TRANSFER,
                entrySide = LedgerEntrySide.DEBIT,
                amount = BigDecimal("320.00"),
                descriptionText = "Metro Recharge",
                referenceNumber = "UPI999111"
            ),
            // Pass 4: Intra-file duplicate of rowIndex 5
            ParsedBankImportRow(
                rowIndex = 6, rawData = emptyList(),
                dateMillis = dateAt(2026, 12, 15),
                transactionType = BankTransactionType.UPI_TRANSFER,
                entrySide = LedgerEntrySide.DEBIT,
                amount = BigDecimal("320.00"),
                descriptionText = "Metro Recharge",
                referenceNumber = "UPI999111"
            )
        )

        val checked = BankStatementImportEngine.detectDuplicates(rows, existing)
        assertTrue(checked[0].duplicateStatus is BankDuplicateStatus.ReferenceMatch)
        assertFalse(checked[0].isSelected)
        assertTrue(checked[1].duplicateStatus is BankDuplicateStatus.Exact)
        assertFalse(checked[1].isSelected)
        assertTrue(checked[2].duplicateStatus is BankDuplicateStatus.FuzzyDateShift)
        assertFalse(checked[2].isSelected)
        assertEquals(BankDuplicateStatus.None, checked[3].duplicateStatus)
        assertTrue(checked[3].isSelected)
        assertTrue(checked[4].duplicateStatus is BankDuplicateStatus.InFileDuplicate)
        assertFalse(checked[4].isSelected)
    }

    @Test
    fun bankStatementExportComputesOpeningRunningAndClosingBalances() {
        fun dateAt(y: Int, m: Int, d: Int): Long =
            Calendar.getInstance().apply { set(y, m - 1, d, 0, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

        val acc = BankAccountEntity(
            pk = 10L,
            bankNameSnapshot = "HDFC Bank",
            nickname = "Salary",
            openingBalance = BigDecimal("10000.00"),
            openingBalanceDateMillis = dateAt(2026, 11, 1)
        )
        val txs = listOf(
            BankTransactionEntity(
                pk = 1L,
                transactionDateMillis = dateAt(2026, 11, 20),
                transactionTypeRaw = BankTransactionType.DEPOSIT.rawValue,
                entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
                amount = BigDecimal("5000.00"),
                accountPk = 10L,
                txDescription = "Prior Credit"
            ),
            BankTransactionEntity(
                pk = 2L,
                transactionDateMillis = dateAt(2026, 12, 5),
                transactionTypeRaw = BankTransactionType.SALARY_CREDIT.rawValue,
                entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
                amount = BigDecimal("50000.00"),
                accountPk = 10L,
                txDescription = "Dec Salary"
            ),
            BankTransactionEntity(
                pk = 3L,
                transactionDateMillis = dateAt(2026, 12, 12),
                transactionTypeRaw = BankTransactionType.UPI_TRANSFER.rawValue,
                entrySideRaw = LedgerEntrySide.DEBIT.rawValue,
                amount = BigDecimal("1200.00"),
                accountPk = 10L,
                txDescription = "Groceries"
            )
        )
        val range = BankStatementExportEngine.monthDateRange(2026, 12)
        val snap = BankStatementExportEngine.buildSnapshot(
            account = acc,
            bankName = "HDFC Bank",
            accountTransactions = txs,
            currentAccountBalance = BankingCalculator.accountBalance(acc, txs),
            periodMode = BankExportPeriodMode.MONTHLY,
            periodLabel = range.label,
            filenameSlug = range.slug,
            startMillis = range.startMillis,
            endMillis = range.endMillis
        )
        assertEquals(0, BigDecimal("15000.00").compareTo(snap.openingBalance))
        assertEquals(0, BigDecimal("50000.00").compareTo(snap.totalCredits))
        assertEquals(0, BigDecimal("1200.00").compareTo(snap.totalDebits))
        assertEquals(0, BigDecimal("63800.00").compareTo(snap.closingBalance))
        assertEquals(2, snap.rows.size)
        assertEquals(0, BigDecimal("65000.00").compareTo(snap.rows[0].runningBalance))
        assertEquals(0, BigDecimal("63800.00").compareTo(snap.rows[1].runningBalance))

        val xlsx = BankStatementExportEngine.generateXLSXData(snap)
        assertEquals('P'.code.toByte(), xlsx[0])
        assertEquals('K'.code.toByte(), xlsx[1])
    }

    @Test
    fun passiveIncomeExcludesCashInHandAccounts() {
        val bankAcc = BankAccountEntity(pk = 1L, bankNameSnapshot = "HDFC", nickname = "Savings", isCashInHand = false, accountTypeRaw = BankAccountType.SAVINGS.rawValue)
        val cashAcc = BankAccountEntity(pk = 2L, bankNameSnapshot = "Wallet", nickname = "Cash", isCashInHand = true, accountTypeRaw = BankAccountType.CASH.rawValue)
        val validEntry = PassiveIncomeEntryEntity(pk = 10L, incomeSourceRaw = "Bank Interest Income", bankAccountPk = 1L, grossAmount = BigDecimal("500"), netAmount = BigDecimal("500"))
        val cashEntry = PassiveIncomeEntryEntity(pk = 11L, incomeSourceRaw = "Bank Interest Income", bankAccountPk = 2L, grossAmount = BigDecimal("300"), netAmount = BigDecimal("300"))
        val fdEntry = PassiveIncomeEntryEntity(pk = 12L, incomeSourceRaw = "FD Interest", linkedFDId = UUID.randomUUID(), grossAmount = BigDecimal("1000"), netAmount = BigDecimal("900"))
        val state = PortfolioState(bankAccounts = listOf(bankAcc, cashAcc))
        assertTrue(BankingPortfolioIntegration.isValidBankPassiveIncome(validEntry, state))
        assertFalse(BankingPortfolioIntegration.isValidBankPassiveIncome(cashEntry, state))
        assertTrue(BankingPortfolioIntegration.isValidBankPassiveIncome(fdEntry, state))
    }

    private fun dateAt(y: Int, m: Int, d: Int): Long =
        Calendar.getInstance().apply { set(y, m - 1, d, 0, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

    @Test
    fun salaryTaggingAndSavingsRateAnalyticsWorkAcrossPeriods() {
        val salaryTx = BankTransactionEntity(
            pk = 1L,
            transactionDateMillis = dateAt(2026, 12, 1),
            transactionTypeRaw = BankTransactionType.SALARY_CREDIT.rawValue,
            entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
            amount = BigDecimal("100000.00")
        )
        val depositTx = BankTransactionEntity(
            pk = 2L,
            transactionDateMillis = dateAt(2026, 12, 5),
            transactionTypeRaw = BankTransactionType.DEPOSIT.rawValue,
            entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
            amount = BigDecimal("5000.00")
        )
        val interestTx = BankTransactionEntity(
            pk = 3L,
            transactionDateMillis = dateAt(2026, 12, 10),
            transactionTypeRaw = BankTransactionType.INTEREST_CREDIT.rawValue,
            entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
            amount = BigDecimal("500.00")
        )
        val transferTx = BankTransactionEntity(
            pk = 4L,
            transactionDateMillis = dateAt(2026, 12, 12),
            transactionTypeRaw = BankTransactionType.BANK_TRANSFER_IN.rawValue,
            entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
            amount = BigDecimal("10000.00"),
            transferGroupId = UUID.randomUUID()
        )
        assertTrue(salaryTx.isSalaryCredit)
        assertTrue(salaryTx.canToggleSalaryStatus)
        assertFalse(depositTx.isSalaryCredit)
        assertTrue(depositTx.canToggleSalaryStatus)
        assertFalse(interestTx.canToggleSalaryStatus)
        assertFalse(transferTx.canToggleSalaryStatus)

        val expenses = listOf(
            ExpenseEntryEntity(pk = 10L, title = "Rent", amount = BigDecimal("35000.00"), expenseDateMillis = dateAt(2026, 12, 2)),
            ExpenseEntryEntity(pk = 11L, title = "Food", amount = BigDecimal("5000.00"), expenseDateMillis = dateAt(2026, 12, 14)),
            ExpenseEntryEntity(pk = 12L, title = "Prior", amount = BigDecimal("2000.00"), expenseDateMillis = dateAt(2026, 11, 20))
        )
        val btxs = listOf(salaryTx, depositTx, interestTx, transferTx)

        val mDec = BankingPortfolioIntegration.monthlySavingsMetric(2026, 12, btxs, expenses)
        assertTrue(mDec.hasValidComparisonData)
        assertEquals(100000.0, mDec.salaryIncome, 0.01)
        assertEquals(40000.0, mDec.expensesTotal, 0.01)
        assertEquals(60000.0, mDec.netSavings!!, 0.01)
        assertEquals(60.0, mDec.savingsPercentage!!, 0.01)

        // November has expenses but no salary -> not comparable
        val mNov = BankingPortfolioIntegration.monthlySavingsMetric(2026, 11, btxs, expenses)
        assertFalse(mNov.hasValidComparisonData)
        assertNull(mNov.savingsPercentage)

        val yr2026 = BankingPortfolioIntegration.yearlySavingsMetric(2026, btxs, expenses)
        assertEquals(1, yr2026.coveredMonthCount)
        assertEquals(60.0, yr2026.savingsPercentage!!, 0.01)

        val life = BankingPortfolioIntegration.lifetimeSavingsSummary(listOf(2026), btxs, expenses)
        assertEquals(1, life.coveredMonths)
        assertEquals(60.0, life.overallPercentage!!, 0.01)

        val custom = BankingPortfolioIntegration.customRangeSavingsMetric(dateAt(2026, 11, 1), dateAt(2026, 12, 31), btxs, expenses)
        assertEquals(1, custom.coveredMonths)
        assertEquals(60.0, custom.savingsPercentage!!, 0.01)
    }

    @Test
    fun pairedTransferCandidateMatching() {
        val importRow = ParsedBankImportRow(
            rowIndex = 2,
            rawData = emptyList(),
            dateMillis = dateAt(2026, 12, 10),
            transactionType = BankTransactionType.BANK_TRANSFER_OUT,
            entrySide = LedgerEntrySide.DEBIT,
            amount = BigDecimal("15000.00"),
            descriptionText = "NEFT TO HDFC",
            counterpartyAccountId = UUID.randomUUID()
        )
        assertTrue(importRow.isPairedTransfer)

        val closeMatch = BankTransactionEntity(
            pk = 101L,
            transactionDateMillis = dateAt(2026, 12, 11),
            transactionTypeRaw = BankTransactionType.DEPOSIT.rawValue,
            entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
            amount = BigDecimal("15000.25"),
            txDescription = "NEFT CR",
            createdAtMillis = 2000L
        )
        val exactDayMatch = BankTransactionEntity(
            pk = 102L,
            transactionDateMillis = dateAt(2026, 12, 10),
            transactionTypeRaw = BankTransactionType.DEPOSIT.rawValue,
            entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
            amount = BigDecimal("15000.00"),
            txDescription = "EXACT DAY CR",
            createdAtMillis = 1000L
        )
        val alreadyLinked = BankTransactionEntity(
            pk = 103L,
            transactionDateMillis = dateAt(2026, 12, 10),
            transactionTypeRaw = BankTransactionType.BANK_TRANSFER_IN.rawValue,
            entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
            amount = BigDecimal("15000.00"),
            transferGroupId = UUID.randomUUID()
        )
        val wrongSide = BankTransactionEntity(
            pk = 104L,
            transactionDateMillis = dateAt(2026, 12, 10),
            transactionTypeRaw = BankTransactionType.WITHDRAWAL.rawValue,
            entrySideRaw = LedgerEntrySide.DEBIT.rawValue,
            amount = BigDecimal("15000.00")
        )
        val farDate = BankTransactionEntity(
            pk = 105L,
            transactionDateMillis = dateAt(2026, 12, 20),
            transactionTypeRaw = BankTransactionType.DEPOSIT.rawValue,
            entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
            amount = BigDecimal("15000.00")
        )

        val candidates = BankStatementImportEngine.findMatchingUnlinkedCounterpartyTransactions(
            importRow,
            listOf(closeMatch, alreadyLinked, wrongSide, farDate, exactDayMatch)
        )
        assertEquals(2, candidates.size)
        assertEquals(102L, candidates[0].pk)
        assertEquals(101L, candidates[1].pk)
    }

    @Test
    fun fdDuplicateDetectionAndTransferInferenceAndBalanceHistory() {
        val dStmt = dateAt(2026, 12, 5)
        val dFd = dateAt(2026, 12, 6)
        val canara = BankAccountEntity(
            pk = 1L,
            id = UUID.randomUUID(),
            bankNameSnapshot = "Canara",
            nickname = "Savings",
            openingBalance = BigDecimal("100000.00"),
            openingBalanceDateMillis = dStmt
        )
        val axis = BankAccountEntity(
            pk = 2L,
            id = UUID.randomUUID(),
            bankNameSnapshot = "Axis",
            nickname = "Salary",
            openingBalance = BigDecimal("100000.00"),
            openingBalanceDateMillis = dStmt
        )
        val sbi = BankAccountEntity(
            pk = 3L,
            id = UUID.randomUUID(),
            bankNameSnapshot = "SBI",
            nickname = "Shopping",
            openingBalance = BigDecimal.ZERO,
            openingBalanceDateMillis = dFd
        )

        val stmtDebit = BankTransactionEntity(
            pk = 10L,
            transactionDateMillis = dStmt,
            transactionTypeRaw = BankTransactionType.INVESTMENT_OUTFLOW.rawValue,
            entrySideRaw = LedgerEntrySide.DEBIT.rawValue,
            amount = BigDecimal("25000.00"),
            accountPk = canara.pk,
            txDescription = "Initial payment into fixed deposit"
        )
        val fdMatches = BankingService.matchingUnlinkedFDCreationDebits(
            accountTransactions = listOf(stmtDebit),
            amount = BigDecimal("25000.00"),
            aroundDateMillis = dFd
        )
        assertEquals(1, fdMatches.size)

        // Reverse order: FD Creation debit exists -> statement row detected as shifted duplicate
        val fdCreateTx = BankTransactionEntity(
            pk = 11L,
            transactionDateMillis = dFd,
            transactionTypeRaw = BankTransactionType.FD_CREATION.rawValue,
            entrySideRaw = LedgerEntrySide.DEBIT.rawValue,
            amount = BigDecimal("10000.00"),
            accountPk = canara.pk,
            txDescription = "Created Fixed Deposit (FD): Canara FD #2"
        )
        val fdImportRow = ParsedBankImportRow(
            rowIndex = 2,
            rawData = emptyList(),
            dateMillis = dStmt,
            transactionType = BankTransactionType.INVESTMENT_OUTFLOW,
            entrySide = LedgerEntrySide.DEBIT,
            amount = BigDecimal("10000.00"),
            descriptionText = "TD INITIAL PAYIN fixed deposit"
        )
        val fdDupChecked = BankStatementImportEngine.detectDuplicates(listOf(fdImportRow), listOf(fdCreateTx))
        assertTrue(fdDupChecked.first().duplicateStatus.isDuplicate)

        // Counterparty inference matches Axis and excludes unknown external IPPB
        val inferredAxis = BankStatementImportEngine.inferCounterpartyAccount(
            description = "Transfer from own Axis Bank account",
            currentAccountId = canara.id,
            otherAccounts = listOf(axis, canara, sbi)
        )
        val inferredExt = BankStatementImportEngine.inferCounterpartyAccount(
            description = "Transfer from Hewitt (India Post Payments Bank)",
            currentAccountId = canara.id,
            otherAccounts = listOf(axis, canara, sbi)
        )
        assertEquals(axis.id, inferredAxis?.id)
        assertNull(inferredExt)

        // Shifted transfer duplicate across differing SBI descriptions
        val sbiTransferOut = BankTransactionEntity(
            pk = 12L,
            transactionDateMillis = dateAt(2026, 12, 27),
            transactionTypeRaw = BankTransactionType.BANK_TRANSFER_OUT.rawValue,
            entrySideRaw = LedgerEntrySide.DEBIT.rawValue,
            amount = BigDecimal("6500.00"),
            accountPk = canara.pk,
            txDescription = "Transfer to SBI – Shopping"
        )
        val sbiCsvRow = ParsedBankImportRow(
            rowIndex = 2,
            rawData = emptyList(),
            dateMillis = dateAt(2026, 12, 26),
            transactionType = BankTransactionType.BANK_TRANSFER_OUT,
            entrySide = LedgerEntrySide.DEBIT,
            amount = BigDecimal("6500.00"),
            descriptionText = "Transfer to own SBI account"
        )
        val transferDupChecked = BankStatementImportEngine.detectDuplicates(listOf(sbiCsvRow), listOf(sbiTransferOut))
        assertTrue(transferDupChecked.first().duplicateStatus.isDuplicate)

        // Monotonic daily balance history series with backdated & same-day entries
        val hist = BankingCalculator.balanceHistory(
            sbi,
            listOf(
                BankTransactionEntity(
                    pk = 21L,
                    transactionDateMillis = dateAt(2026, 11, 30) + 16 * 3600_000L,
                    transactionTypeRaw = BankTransactionType.ADJUSTMENT.rawValue,
                    entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
                    amount = BigDecimal("5000.00"),
                    accountPk = sbi.pk
                ),
                BankTransactionEntity(
                    pk = 22L,
                    transactionDateMillis = dateAt(2026, 12, 12),
                    transactionTypeRaw = BankTransactionType.UPI_TRANSFER.rawValue,
                    entrySideRaw = LedgerEntrySide.DEBIT.rawValue,
                    amount = BigDecimal("20000.00"),
                    accountPk = sbi.pk
                ),
                BankTransactionEntity(
                    pk = 23L,
                    transactionDateMillis = dateAt(2026, 12, 12) + 7 * 3600_000L,
                    transactionTypeRaw = BankTransactionType.BANK_TRANSFER_IN.rawValue,
                    entrySideRaw = LedgerEntrySide.CREDIT.rawValue,
                    amount = BigDecimal("25000.00"),
                    accountPk = sbi.pk
                )
            )
        )
        assertEquals(2, hist.size)
        assertTrue(hist[0].first < hist[1].first)
        assertEquals(0, hist[0].second.compareTo(BigDecimal("5000.00")))
        assertEquals(0, hist[1].second.compareTo(BigDecimal("10000.00")))
    }
}
