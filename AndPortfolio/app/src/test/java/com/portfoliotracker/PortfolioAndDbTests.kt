package com.portfoliotracker

import com.portfoliotracker.data.*
import com.portfoliotracker.domain.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.UUID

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
    fun schemaCoversAll27SwiftDataEntities() {
        assertEquals(27, SwiftDataSchema.entities.size)
        val names = SwiftDataSchema.entities.map { it.entityName }.toSet()
        assertTrue(names.contains("User"))
        assertTrue(names.contains("Asset"))
        assertTrue(names.contains("AssetTransaction"))
        assertTrue(names.contains("BankAccount"))
        assertTrue(names.contains("FixedDeposit"))
        assertTrue(names.contains("CreditCard"))
        assertTrue(names.contains("ExpenseEntry"))
        assertEquals(27, SwiftDataSchema.entities.map { it.entId }.distinct().size)
    }
}
