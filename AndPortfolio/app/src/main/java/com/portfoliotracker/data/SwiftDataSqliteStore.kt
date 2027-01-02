package com.portfoliotracker.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.math.BigDecimal
import java.nio.ByteBuffer
import java.util.UUID

class SwiftDataSqliteStore(private val context: Context) {

    private val dbDir = File(context.filesDir, "PortfolioTracker").apply { mkdirs() }
    val storeFile = File(dbDir, "portfolio_database.sqlite")

    private val lock = Any()
    private var db: SQLiteDatabase

    private val _state = MutableStateFlow(PortfolioState())
    val state: StateFlow<PortfolioState> = _state.asStateFlow()

    init {
        db = openOrCreateDatabase()
        _state.value = loadStateLocked()
    }

    private fun openOrCreateDatabase(): SQLiteDatabase {
        val database = SQLiteDatabase.openOrCreateDatabase(storeFile, null)
        SwiftDataSchema.ensureSchemaAndMigrate(database)
        return database
    }

    fun reload() {
        synchronized(lock) {
            _state.value = loadStateLocked()
        }
    }

    fun <T> inTransaction(block: (SQLiteDatabase) -> T): T {
        synchronized(lock) {
            db.beginTransaction()
            try {
                val res = block(db)
                db.setTransactionSuccessful()
                db.endTransaction()
                _state.value = loadStateLocked()
                return res
            } catch (t: Throwable) {
                if (db.inTransaction()) db.endTransaction()
                throw t
            }
        }
    }

    // MARK: - Backup Export / Import (iOS Compatible)

    fun exportDatabaseBytes(): ByteArray {
        synchronized(lock) {
            db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE);", null).use { it.moveToFirst() }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                val snapFile = File(dbDir, "export_snapshot_tmp.sqlite")
                if (snapFile.exists()) snapFile.delete()
                val ok = runCatching {
                    val escaped = snapFile.absolutePath.replace("'", "''")
                    db.execSQL("VACUUM INTO '$escaped'")
                    true
                }.getOrDefault(false)
                if (ok && snapFile.exists()) {
                    val bytes = snapFile.readBytes()
                    snapFile.delete()
                    return bytes
                }
                if (snapFile.exists()) snapFile.delete()
            }
            db.close()
            val bytes = storeFile.readBytes()
            db = openOrCreateDatabase()
            return bytes
        }
    }

    fun importDatabaseBytes(data: ByteArray) {
        require(data.size >= 16) { "Invalid SQLite database file." }
        val header = String(data, 0, 15, Charsets.US_ASCII)
        require(header == "SQLite format 3") { "Selected file is not a valid SQLite database." }

        synchronized(lock) {
            db.close()
            listOf(
                storeFile,
                File(storeFile.parentFile, "${storeFile.name}-wal"),
                File(storeFile.parentFile, "${storeFile.name}-shm")
            ).forEach { if (it.exists()) it.delete() }

            val tmpFile = File(dbDir, "import_tmp.sqlite")
            tmpFile.writeBytes(data)
            if (!tmpFile.renameTo(storeFile)) {
                storeFile.writeBytes(data)
                tmpFile.delete()
            }
            db = openOrCreateDatabase()
            _state.value = loadStateLocked()
        }
    }

    // MARK: - CoreData Primary Key & Entity Resolution

    fun entityIdFor(database: SQLiteDatabase, entityName: String): Int {
        database.rawQuery(
            "SELECT Z_ENT FROM Z_PRIMARYKEY WHERE Z_NAME = ?",
            arrayOf(entityName)
        ).use { c ->
            if (c.moveToFirst()) return c.getInt(0)
        }
        return SwiftDataSchema.entitiesByName[entityName]?.entId ?: 1
    }

    fun allocatePk(database: SQLiteDatabase, entityName: String, tableName: String): Pair<Long, Int> {
        var ent = SwiftDataSchema.entitiesByName[entityName]?.entId ?: 1
        var zMax = 0L
        database.rawQuery(
            "SELECT Z_ENT, COALESCE(Z_MAX, 0) FROM Z_PRIMARYKEY WHERE Z_NAME = ?",
            arrayOf(entityName)
        ).use { c ->
            if (c.moveToFirst()) {
                ent = c.getInt(0)
                zMax = c.getLong(1)
            }
        }
        var tableMax = 0L
        database.rawQuery("SELECT COALESCE(MAX(Z_PK), 0) FROM $tableName", null).use { c ->
            if (c.moveToFirst()) tableMax = c.getLong(0)
        }
        val nextPk = maxOf(zMax, tableMax) + 1L
        database.execSQL(
            "UPDATE Z_PRIMARYKEY SET Z_MAX = ? WHERE Z_NAME = ?",
            arrayOf<Any>(nextPk, entityName)
        )
        return nextPk to ent
    }

    fun insertRow(database: SQLiteDatabase, entityName: String, tableName: String, values: ContentValues): Long {
        val (pk, ent) = allocatePk(database, entityName, tableName)
        val cv = ContentValues(values).apply {
            put("Z_PK", pk)
            put("Z_ENT", ent)
            put("Z_OPT", 1)
        }
        database.insertOrThrow(tableName, null, cv)
        return pk
    }

    fun updateRow(database: SQLiteDatabase, tableName: String, pk: Long, values: ContentValues) {
        val cv = ContentValues(values)
        var currentOpt = 1
        database.rawQuery("SELECT COALESCE(Z_OPT, 1) FROM $tableName WHERE Z_PK = ?", arrayOf(pk.toString())).use { c ->
            if (c.moveToFirst()) currentOpt = c.getInt(0)
        }
        cv.put("Z_OPT", currentOpt + 1)
        database.update(tableName, cv, "Z_PK = ?", arrayOf(pk.toString()))
    }

    fun deleteRow(database: SQLiteDatabase, tableName: String, pk: Long) {
        database.delete(tableName, "Z_PK = ?", arrayOf(pk.toString()))
    }

    // MARK: - Full Snapshot Loader

    private fun loadStateLocked(): PortfolioState {
        return PortfolioState(
            users = loadUsers(db),
            currencies = loadCurrencies(db),
            categories = loadCategories(db),
            subCategories = loadSubCategories(db),
            assets = loadAssets(db),
            brokers = loadBrokers(db),
            transactions = loadTransactions(db),
            notes = loadNotes(db),
            appIdeaNotes = loadAppIdeaNotes(db),
            reminders = loadReminders(db),
            stockValueAnalyses = loadValueAnalyses(db),
            stockDcfAnalyses = loadDcfAnalyses(db),
            buyDecisionHelpers = loadBuyHelpers(db),
            portfolioSnapshots = loadPortfolioSnapshots(db),
            categorySnapshots = loadCategorySnapshots(db),
            assetSnapshots = loadAssetSnapshots(db),
            bankInstitutions = loadBankInstitutions(db),
            bankAccounts = loadBankAccounts(db),
            bankTransactions = loadBankTransactions(db),
            fixedDeposits = loadFixedDeposits(db),
            fdInterestTransactions = loadFDInterestTransactions(db),
            fdMaturityInstructions = loadFDMaturityInstructions(db),
            fdRenewalHistories = loadFDRenewalHistories(db),
            passiveIncomeEntries = loadPassiveIncomeEntries(db),
            expenseCategories = loadExpenseCategories(db),
            expenseEntries = loadExpenseEntries(db),
            creditCards = loadCreditCards(db),
            creditCardTransactions = loadCreditCardTransactions(db),
            isLoaded = true
        )
    }

    private fun loadUsers(db: SQLiteDatabase): List<UserEntity> = buildList {
        db.rawQuery("SELECT * FROM ZUSER ORDER BY Z_PK ASC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    UserEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 14),
                        opt = c.reqInt("Z_OPT", 1),
                        username = c.optString("ZUSERNAME") ?: "",
                        passwordHash = c.optString("ZPASSWORDHASH") ?: "dummy",
                        taxSlabRateRaw = c.optDouble("ZTAXSLABRATERAW"),
                        birthDateRaw = c.optString("ZBIRTHDATERAW")?.takeIf { it.isNotBlank() },
                        fiGoalRaw = c.optDouble("ZFIGOALRAW"),
                        fiMonthlySIPRaw = c.optDouble("ZFIMONTHLYSIPRAW"),
                        fiReturnRateRaw = c.optDouble("ZFIRETURNRATERAW"),
                        fiInflationRateRaw = c.optDouble("ZFIINFLATIONRATERAW"),
                        fiSwrRaw = c.optDouble("ZFISWRRAW")
                    )
                )
            }
        }
    }

    private fun loadCurrencies(db: SQLiteDatabase): List<CurrencyEntity> = buildList {
        db.rawQuery("SELECT * FROM ZCURRENCY ORDER BY ZCODE", null).use { c ->
            while (c.moveToNext()) {
                add(
                    CurrencyEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 9),
                        opt = c.reqInt("Z_OPT", 1),
                        code = c.optString("ZCODE") ?: "",
                        exchangeRate = c.optDouble("ZEXCHANGERATE") ?: 1.0,
                        isDefault = (c.optInt("ZISDEFAULT") ?: 0) != 0
                    )
                )
            }
        }
    }

    private fun loadCategories(db: SQLiteDatabase): List<CategoryEntity> = buildList {
        db.rawQuery("SELECT * FROM ZCATEGORY ORDER BY ZNAME", null).use { c ->
            while (c.moveToNext()) {
                add(
                    CategoryEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 7),
                        opt = c.reqInt("Z_OPT", 1),
                        name = c.optString("ZNAME") ?: "",
                        currencyCode = c.optString("ZCURRENCYCODE") ?: "INR",
                        lastInrExchangeRate = c.optDouble("ZLASTINREXCHANGERATE"),
                        convertToInr = c.optBool("ZCONVERTTOINR"),
                        isIndividualEquity = c.optBool("ZISINDIVIDUALEQUITY"),
                        isBank = c.optBool("ZISBANK"),
                        targetAllocation = c.optDouble("ZTARGETALLOCATION"),
                        ltcgThresholdMonths = c.optInt("ZLTCGTHRESHOLDMONTHS"),
                        passiveTransactionTypesRaw = c.optString("ZPASSIVETRANSACTIONTYPESRAW"),
                        cmpAutoUpdateEnabledRaw = c.optBool("ZCMPAUTOUPDATEENABLEDRAW"),
                        cmpProviderNameRaw = c.optString("ZCMPPROVIDERNAMERAW"),
                        cmpBaseUrlRaw = c.optString("ZCMPBASEURLRAW"),
                        cmpHttpMethodRaw = c.optString("ZCMPHTTPMETHODRAW"),
                        cmpHeadersJsonRaw = c.optString("ZCMPHEADERSJSONRAW"),
                        cmpQueryParamsJsonRaw = c.optString("ZCMPQUERYPARAMSJSONRAW"),
                        cmpSymbolPlaceholderRaw = c.optString("ZCMPSYMBOLPLACEHOLDERRAW"),
                        cmpJsonPathRaw = c.optString("ZCMPJSONPATHRAW"),
                        cmpDateJsonPathRaw = c.optString("ZCMPDATEJSONPATHRAW"),
                        cmpCurrencyJsonPathRaw = c.optString("ZCMPCURRENCYJSONPATHRAW"),
                        cmpDateFormatRaw = c.optString("ZCMPDATEFORMATRAW"),
                        cmpTimeoutSecondsRaw = c.optInt("ZCMPTIMEOUTSECONDSRAW"),
                        cmpRetryCountRaw = c.optInt("ZCMPRETRYCOUNTRAW")
                    )
                )
            }
        }
    }

    private fun loadSubCategories(db: SQLiteDatabase): List<SubCategoryEntity> = buildList {
        db.rawQuery("SELECT * FROM ZSUBCATEGORY ORDER BY ZNAME", null).use { c ->
            while (c.moveToNext()) {
                add(
                    SubCategoryEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 13),
                        opt = c.reqInt("Z_OPT", 1),
                        name = c.optString("ZNAME") ?: "",
                        categoryPk = c.optLong("ZCATEGORY"),
                        targetAllocationRaw = c.optDouble("ZTARGETALLOCATIONRAW")
                    )
                )
            }
        }
    }

    private fun loadAssets(db: SQLiteDatabase): List<AssetEntity> = buildList {
        db.rawQuery("SELECT * FROM ZASSET ORDER BY ZNAME", null).use { c ->
            while (c.moveToNext()) {
                add(
                    AssetEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 1),
                        opt = c.reqInt("Z_OPT", 1),
                        name = c.optString("ZNAME") ?: "",
                        currentPrice = c.optDouble("ZCURRENTPRICE") ?: 0.0,
                        categoryPk = c.optLong("ZCATEGORY"),
                        subCategoryPk = c.optLong("ZSUBCATEGORY"),
                        brokerPk = c.optLong("ZBROKER"),
                        valueAnalysisPk = c.optLong("ZVALUEANALYSIS"),
                        dcfAnalysisPk = c.optLong("ZDCFANALYSIS"),
                        taxAssetTypeRaw = c.optString("ZTAXASSETTYPERAW"),
                        taxCountryRaw = c.optString("ZTAXCOUNTRYRAW"),
                        holdingTypeRaw = c.optString("ZHOLDINGTYPERAW"),
                        isCompletedRaw = c.optBool("ZISCOMPLETEDRAW"),
                        interestRateRaw = c.optDouble("ZINTERESTRATERAW"),
                        principalAmountRaw = c.optDouble("ZPRINCIPALAMOUNTRAW"),
                        maturityDateRawMillis = c.optTimestampMillis("ZMATURITYDATERAW"),
                        payoutFrequencyRaw = c.optString("ZPAYOUTFREQUENCYRAW"),
                        premiumAmountRaw = c.optDouble("ZPREMIUMAMOUNTRAW"),
                        premiumTermYearsRaw = c.optInt("ZPREMIUMTERMYEARSRAW"),
                        policyNumberRaw = c.optString("ZPOLICYNUMBERRAW"),
                        institutionNameRaw = c.optString("ZINSTITUTIONNAMERAW"),
                        targetAllocationRaw = c.optDouble("ZTARGETALLOCATIONRAW"),
                        tickerRaw = c.optString("ZTICKERRAW"),
                        externalCmpSymbolRaw = c.optString("ZEXTERNALCMPSYMBOLRAW"),
                        externalCmpDateRawMillis = c.optTimestampMillis("ZEXTERNALCMPDATERAW"),
                        cmpLastRetrievedAtRawMillis = c.optTimestampMillis("ZCMPLASTRETRIEVEDATRAW"),
                        lastUpdatedDateRawMillis = c.optTimestampMillis("ZLASTUPDATEDDATERAW"),
                        aliasesRaw = c.optString("ZALIASESRAW")
                    )
                )
            }
        }
    }

    private fun loadBrokers(db: SQLiteDatabase): List<BrokerEntity> = buildList {
        db.rawQuery("SELECT * FROM ZBROKER ORDER BY ZNAME", null).use { c ->
            while (c.moveToNext()) {
                add(
                    BrokerEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 6),
                        opt = c.reqInt("Z_OPT", 1),
                        name = c.optString("ZNAME") ?: ""
                    )
                )
            }
        }
    }

    private fun loadTransactions(db: SQLiteDatabase): List<AssetTransactionEntity> = buildList {
        db.rawQuery("SELECT * FROM ZASSETTRANSACTION ORDER BY ZDATE DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    AssetTransactionEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 5),
                        opt = c.reqInt("Z_OPT", 1),
                        type = TransactionType.fromRaw(c.optString("ZTYPE")) ?: TransactionType.BUY,
                        units = c.optDouble("ZUNITS") ?: 0.0,
                        pricePerUnit = c.optDouble("ZPRICEPERUNIT") ?: 0.0,
                        dateMillis = c.optTimestampMillis("ZDATE") ?: System.currentTimeMillis(),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis(),
                        assetPk = c.optLong("ZASSET"),
                        brokerPk = c.optLong("ZBROKER"),
                        inrExchangeRate = c.optDouble("ZINREXCHANGERATE"),
                        rawTypeRaw = c.optString("ZRAWTYPERAW"),
                        notes = c.optString("ZNOTES"),
                        isReinvested = c.optBool("ZISREINVESTED"),
                        reinvestedIntoAssetName = c.optString("ZREINVESTEDINTOASSETNAME")
                    )
                )
            }
        }
    }

    private fun loadNotes(db: SQLiteDatabase): List<AssetNoteEntity> = buildList {
        db.rawQuery("SELECT * FROM ZASSETNOTE ORDER BY ZDATE DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    AssetNoteEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 2),
                        opt = c.reqInt("Z_OPT", 1),
                        title = c.optString("ZTITLE") ?: "",
                        noteDescription = c.optString("ZNOTEDESCRIPTION") ?: "",
                        dateMillis = c.optTimestampMillis("ZDATE") ?: System.currentTimeMillis(),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis(),
                        assetPk = c.optLong("ZASSET")
                    )
                )
            }
        }
    }

    private fun loadAppIdeaNotes(db: SQLiteDatabase): List<AppIdeaNoteEntity> = buildList {
        db.rawQuery("SELECT * FROM ZAPPIDEANOTE ORDER BY ZUPDATEDAT DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    AppIdeaNoteEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 28),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        title = c.optString("ZTITLE") ?: "",
                        details = c.optString("ZDETAILS") ?: "",
                        area = c.optString("ZAREA")?.takeIf { it.isNotBlank() } ?: "General",
                        statusRaw = c.optString("ZSTATUSRAW") ?: AppIdeaStatus.IDEA.rawValue,
                        priorityRaw = c.optString("ZPRIORITYRAW") ?: AppIdeaPriority.MEDIUM.rawValue,
                        isPinned = (c.optInt("ZISPINNED") ?: 0) != 0,
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis(),
                        updatedAtMillis = c.optTimestampMillis("ZUPDATEDAT") ?: System.currentTimeMillis(),
                        implementedAtMillis = c.optTimestampMillis("ZIMPLEMENTEDAT")
                    )
                )
            }
        }
    }

    private fun loadReminders(db: SQLiteDatabase): List<AssetReminderEntity> = buildList {
        db.rawQuery("SELECT * FROM ZASSETREMINDER ORDER BY ZEVENTDATE ASC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    AssetReminderEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 3),
                        opt = c.reqInt("Z_OPT", 1),
                        title = c.optString("ZTITLE") ?: "",
                        eventDateMillis = c.optTimestampMillis("ZEVENTDATE") ?: System.currentTimeMillis(),
                        notes = c.optString("ZNOTES") ?: "",
                        isCompleted = (c.optInt("ZISCOMPLETED") ?: 0) != 0,
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis(),
                        assetPk = c.optLong("ZASSET")
                    )
                )
            }
        }
    }

    private fun loadValueAnalyses(db: SQLiteDatabase): List<StockValueAnalysisEntity> = buildList {
        db.rawQuery("SELECT * FROM ZSTOCKVALUEANALYSIS", null).use { c ->
            while (c.moveToNext()) {
                add(
                    StockValueAnalysisEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 12),
                        opt = c.reqInt("Z_OPT", 1),
                        analysisDateMillis = c.optTimestampMillis("ZANALYSISDATE") ?: System.currentTimeMillis(),
                        cmp = c.optDouble("ZCMP") ?: 0.0,
                        industry = c.optString("ZINDUSTRY") ?: "",
                        epsValuesString = c.optString("ZEPSVALUESSTRING") ?: "",
                        dpsValuesString = c.optString("ZDPSVALUESSTRING") ?: "",
                        industryPE = c.optDouble("ZINDUSTRYPE") ?: 0.0,
                        intrinsicPE = c.optDouble("ZINTRINSICPE") ?: 0.0,
                        bestCasePE = c.optDouble("ZBESTCASEPE") ?: 0.0,
                        bookValue = c.optDouble("ZBOOKVALUE") ?: 0.0,
                        debtToEquity = c.optDouble("ZDEBTTOEQUITY") ?: 0.0,
                        priceToSales = c.optDouble("ZPRICETOSALES") ?: 0.0,
                        freeCashFlow = c.optDouble("ZFREECASHFLOW") ?: 0.0,
                        freeCashFlowRatio = c.optDouble("ZFREECASHFLOWRATIO") ?: 0.0,
                        consensusGrowthRate = c.optDouble("ZCONSENSUSGROWTHRATE") ?: 0.0,
                        consensusDivPayoutRatio = c.optDouble("ZCONSENSUSDIVPAYOUTRATIO") ?: 0.0,
                        investmentPeriod = c.optInt("ZINVESTMENTPERIOD") ?: 3,
                        assetPk = c.optLong("ZASSET")
                    )
                )
            }
        }
    }

    private fun loadDcfAnalyses(db: SQLiteDatabase): List<StockDCFAnalysisEntity> = buildList {
        db.rawQuery("SELECT * FROM ZSTOCKDCFANALYSIS", null).use { c ->
            while (c.moveToNext()) {
                add(
                    StockDCFAnalysisEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 11),
                        opt = c.reqInt("Z_OPT", 1),
                        analysisDateMillis = c.optTimestampMillis("ZANALYSISDATE") ?: System.currentTimeMillis(),
                        cmp = c.optDouble("ZCMP") ?: 0.0,
                        startingFCF = c.optDouble("ZSTARTINGFCF") ?: 0.0,
                        growthRate = c.optDouble("ZGROWTHRATE") ?: 0.0,
                        discountRate = c.optDouble("ZDISCOUNTRATE") ?: 0.0,
                        terminalGrowth = c.optDouble("ZTERMINALGROWTH") ?: 0.0,
                        shares = c.optDouble("ZSHARES") ?: 0.0,
                        assetPk = c.optLong("ZASSET")
                    )
                )
            }
        }
    }

    private fun loadBuyHelpers(db: SQLiteDatabase): List<BuyDecisionHelperEntity> = buildList {
        db.rawQuery("SELECT * FROM ZBUYDECISIONHELPER ORDER BY ZUPDATEDAT DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    BuyDecisionHelperEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 15),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        name = c.optString("ZNAME") ?: "",
                        ticker = c.optString("ZTICKER") ?: "",
                        currentPrice = c.optDouble("ZCURRENTPRICE") ?: 0.0,
                        currencyCode = c.optString("ZCURRENCYCODE") ?: "USD",
                        notes = c.optString("ZNOTES") ?: "",
                        updatedAtMillis = c.optTimestampMillis("ZUPDATEDAT") ?: System.currentTimeMillis(),
                        strongBuyPrice = c.optDouble("ZSTRONGBUYPRICE") ?: 0.0,
                        buyPrice = c.optDouble("ZBUYPRICE") ?: 0.0,
                        accumulatePrice = c.optDouble("ZACCUMULATEPRICE") ?: 0.0,
                        holdPrice = c.optDouble("ZHOLDPRICE") ?: 0.0,
                        avoidPrice = c.optDouble("ZAVOIDPRICE") ?: 0.0,
                        assetPk = c.optLong("ZASSET")
                    )
                )
            }
        }
    }

    private fun loadPortfolioSnapshots(db: SQLiteDatabase): List<PortfolioSnapshotEntity> = buildList {
        db.rawQuery("SELECT * FROM ZPORTFOLIOSNAPSHOT ORDER BY ZDATE DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    PortfolioSnapshotEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 10),
                        opt = c.reqInt("Z_OPT", 1),
                        dateMillis = c.optTimestampMillis("ZDATE") ?: System.currentTimeMillis(),
                        note = c.optString("ZNOTE"),
                        totalValueINR = c.optDouble("ZTOTALVALUEINR") ?: 0.0,
                        totalInvestedINR = c.optDouble("ZTOTALINVESTEDINR") ?: 0.0
                    )
                )
            }
        }
    }

    private fun loadCategorySnapshots(db: SQLiteDatabase): List<CategorySnapshotEntity> = buildList {
        db.rawQuery("SELECT * FROM ZCATEGORYSNAPSHOT", null).use { c ->
            while (c.moveToNext()) {
                add(
                    CategorySnapshotEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 8),
                        opt = c.reqInt("Z_OPT", 1),
                        categoryName = c.optString("ZCATEGORYNAME") ?: "",
                        currencyCode = c.optString("ZCURRENCYCODE") ?: "INR",
                        investedValue = c.optDouble("ZINVESTEDVALUE") ?: 0.0,
                        currentValue = c.optDouble("ZCURRENTVALUE") ?: 0.0,
                        exchangeRateToINR = c.optDouble("ZEXCHANGERATETOINR") ?: 1.0,
                        investedValueINR = c.optDouble("ZINVESTEDVALUEINR") ?: 0.0,
                        currentValueINR = c.optDouble("ZCURRENTVALUEINR") ?: 0.0,
                        portfolioSnapshotPk = c.optLong("ZPORTFOLIOSNAPSHOT")
                    )
                )
            }
        }
    }

    private fun loadAssetSnapshots(db: SQLiteDatabase): List<AssetSnapshotEntity> = buildList {
        db.rawQuery("SELECT * FROM ZASSETSNAPSHOT", null).use { c ->
            while (c.moveToNext()) {
                add(
                    AssetSnapshotEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 4),
                        opt = c.reqInt("Z_OPT", 1),
                        assetName = c.optString("ZASSETNAME") ?: "",
                        units = c.optDouble("ZUNITS") ?: 0.0,
                        currentPrice = c.optDouble("ZCURRENTPRICE") ?: 0.0,
                        investedValue = c.optDouble("ZINVESTEDVALUE") ?: 0.0,
                        currentValue = c.optDouble("ZCURRENTVALUE") ?: 0.0,
                        investedValueINR = c.optDouble("ZINVESTEDVALUEINR") ?: 0.0,
                        currentValueINR = c.optDouble("ZCURRENTVALUEINR") ?: 0.0,
                        categorySnapshotPk = c.optLong("ZCATEGORYSNAPSHOT")
                    )
                )
            }
        }
    }

    private fun loadBankInstitutions(db: SQLiteDatabase): List<BankInstitutionEntity> = buildList {
        db.rawQuery("SELECT * FROM ZBANKINSTITUTION ORDER BY ZNAME", null).use { c ->
            while (c.moveToNext()) {
                add(
                    BankInstitutionEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 16),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        name = c.optString("ZNAME") ?: "",
                        shortCode = c.optString("ZSHORTCODE") ?: "",
                        defaultCompoundingFrequencyRaw = c.optString("ZDEFAULTCOMPOUNDINGFREQUENCYRAW") ?: InterestFrequency.QUARTERLY.rawValue,
                        defaultDayCountConventionRaw = c.optString("ZDEFAULTDAYCOUNTCONVENTIONRAW") ?: FDCalculationConvention.INDIAN_QUARTERLY.rawValue,
                        notes = c.optString("ZNOTES"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadBankAccounts(db: SQLiteDatabase): List<BankAccountEntity> = buildList {
        db.rawQuery("SELECT * FROM ZBANKACCOUNT ORDER BY ZNICKNAME", null).use { c ->
            while (c.moveToNext()) {
                add(
                    BankAccountEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 17),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        institutionPk = c.optLong("ZINSTITUTION"),
                        categoryPk = c.optLong("ZCATEGORY"),
                        bankNameSnapshot = c.optString("ZBANKNAMESNAPSHOT") ?: "",
                        nickname = c.optString("ZNICKNAME") ?: "",
                        accountNumber = c.optString("ZACCOUNTNUMBER"),
                        accountTypeRaw = c.optString("ZACCOUNTTYPERAW") ?: BankAccountType.SAVINGS.rawValue,
                        ifsc = c.optString("ZIFSC"),
                        branch = c.optString("ZBRANCH"),
                        accountHolder = c.optString("ZACCOUNTHOLDER"),
                        openingBalance = c.optDecimal("ZOPENINGBALANCE") ?: BigDecimal.ZERO,
                        openingBalanceDateMillis = c.optTimestampMillis("ZOPENINGBALANCEDATE") ?: System.currentTimeMillis(),
                        interestRate = c.optDecimal("ZINTERESTRATE") ?: BigDecimal.ZERO,
                        interestCalculationFrequencyRaw = c.optString("ZINTERESTCALCULATIONFREQUENCYRAW") ?: InterestFrequency.QUARTERLY.rawValue,
                        interestCreditFrequencyRaw = c.optString("ZINTERESTCREDITFREQUENCYRAW") ?: InterestFrequency.QUARTERLY.rawValue,
                        statusRaw = c.optString("ZSTATUSRAW") ?: BankAccountStatus.ACTIVE.rawValue,
                        isCashInHand = (c.optInt("ZISCASHINHAND") ?: 0) != 0,
                        notes = c.optString("ZNOTES"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis(),
                        updatedAtMillis = c.optTimestampMillis("ZUPDATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadBankTransactions(db: SQLiteDatabase): List<BankTransactionEntity> = buildList {
        db.rawQuery("SELECT * FROM ZBANKTRANSACTION ORDER BY ZTRANSACTIONDATE DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    BankTransactionEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 18),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        transactionDateMillis = c.optTimestampMillis("ZTRANSACTIONDATE") ?: System.currentTimeMillis(),
                        transactionTypeRaw = c.optString("ZTRANSACTIONTYPERAW") ?: BankTransactionType.DEPOSIT.rawValue,
                        entrySideRaw = c.optString("ZENTRYSIDERAW") ?: LedgerEntrySide.CREDIT.rawValue,
                        amount = c.optDecimal("ZAMOUNT") ?: BigDecimal.ZERO,
                        accountPk = c.optLong("ZACCOUNT"),
                        counterpartyAccountId = c.optUuid("ZCOUNTERPARTYACCOUNTID"),
                        transferGroupId = c.optUuid("ZTRANSFERGROUPID"),
                        linkedFDId = c.optUuid("ZLINKEDFDID"),
                        linkedFDNameSnapshot = c.optString("ZLINKEDFDNAMESNAPSHOT"),
                        linkedExpenseId = c.optUuid("ZLINKEDEXPENSEID"),
                        linkedCreditCardId = c.optUuid("ZLINKEDCREDITCARDID"),
                        linkedCreditCardTransactionId = c.optUuid("ZLINKEDCREDITCARDTRANSACTIONID"),
                        referenceNumber = c.optString("ZREFERENCENUMBER"),
                        txDescription = c.optString("ZTXDESCRIPTION") ?: "",
                        notes = c.optString("ZNOTES"),
                        idempotencyKey = c.optString("ZIDEMPOTENCYKEY"),
                        auditLog = c.optString("ZAUDITLOG"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadFixedDeposits(db: SQLiteDatabase): List<FixedDepositEntity> = buildList {
        db.rawQuery("SELECT * FROM ZFIXEDDEPOSIT ORDER BY ZMATURITYDATE ASC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    FixedDepositEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 19),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        fdName = c.optString("ZFDNAME") ?: "",
                        fdNumber = c.optString("ZFDNUMBER"),
                        depositKindRaw = c.optString("ZDEPOSITKINDRAW") ?: DepositKind.FIXED_DEPOSIT.rawValue,
                        monthlyInstallment = c.optDecimal("ZMONTHLYINSTALLMENT"),
                        totalInstallmentsCount = c.optInt("ZTOTALINSTALLMENTSCOUNT"),
                        installmentsPaidCount = c.optInt("ZINSTALLMENTSPAIDCOUNT"),
                        bankAccountPk = c.optLong("ZBANKACCOUNT"),
                        principalAmount = c.optDecimal("ZPRINCIPALAMOUNT") ?: BigDecimal.ZERO,
                        bookingDateMillis = c.optTimestampMillis("ZBOOKINGDATE") ?: System.currentTimeMillis(),
                        tenureYears = c.optInt("ZTENUREYEARS") ?: 1,
                        tenureMonths = c.optInt("ZTENUREMONTHS") ?: 0,
                        tenureDays = c.optInt("ZTENUREDAYS") ?: 0,
                        maturityDateMillis = c.optTimestampMillis("ZMATURITYDATE") ?: System.currentTimeMillis(),
                        interestRate = c.optDecimal("ZINTERESTRATE") ?: BigDecimal.ZERO,
                        interestTypeRaw = c.optString("ZINTERESTTYPERAW") ?: FDInterestType.CUMULATIVE.rawValue,
                        compoundingFrequencyRaw = c.optString("ZCOMPOUNDINGFREQUENCYRAW") ?: InterestFrequency.QUARTERLY.rawValue,
                        payoutFrequencyRaw = c.optString("ZPAYOUTFREQUENCYRAW") ?: FDPayoutFrequency.AT_MATURITY.rawValue,
                        calculationConventionRaw = c.optString("ZCALCULATIONCONVENTIONRAW") ?: FDCalculationConvention.INDIAN_QUARTERLY.rawValue,
                        projectedMaturityAmount = c.optDecimal("ZPROJECTEDMATURITYAMOUNT") ?: BigDecimal.ZERO,
                        bankConfirmedMaturityAmount = c.optDecimal("ZBANKCONFIRMEDMATURITYAMOUNT"),
                        actualMaturityAmount = c.optDecimal("ZACTUALMATURITYAMOUNT"),
                        actualInterestEarned = c.optDecimal("ZACTUALINTERESTEARNED"),
                        prematurePenaltyRate = c.optDecimal("ZPREMATUREPENALTYRATE"),
                        tdsDeductedTotal = c.optDecimal("ZTDSDEDUCTEDTOTAL") ?: BigDecimal.ZERO,
                        nominee = c.optString("ZNOMINEE"),
                        notes = c.optString("ZNOTES"),
                        statusRaw = c.optString("ZSTATUSRAW") ?: FDStatus.ACTIVE.rawValue,
                        parentFDId = c.optUuid("ZPARENTFDID"),
                        renewedToFDId = c.optUuid("ZRENEWEDTOFDID"),
                        deductFromBankBalance = (c.optInt("ZDEDUCTFROMBANKBALANCE") ?: 1) != 0,
                        closedAtMillis = c.optTimestampMillis("ZCLOSEDAT"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis(),
                        updatedAtMillis = c.optTimestampMillis("ZUPDATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadFDInterestTransactions(db: SQLiteDatabase): List<FDInterestTransactionEntity> = buildList {
        db.rawQuery("SELECT * FROM ZFDINTERESTTRANSACTION ORDER BY ZCREDITDATE DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    FDInterestTransactionEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 20),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        fixedDepositPk = c.optLong("ZFIXEDDEPOSIT"),
                        creditDateMillis = c.optTimestampMillis("ZCREDITDATE") ?: System.currentTimeMillis(),
                        grossInterest = c.optDecimal("ZGROSSINTEREST") ?: BigDecimal.ZERO,
                        tdsAmount = c.optDecimal("ZTDSAMOUNT") ?: BigDecimal.ZERO,
                        netInterest = c.optDecimal("ZNETINTEREST") ?: BigDecimal.ZERO,
                        interestKindRaw = c.optString("ZINTERESTKINDRAW") ?: FDInterestKind.PERIODIC_PAYOUT.rawValue,
                        financialYear = c.optString("ZFINANCIALYEAR") ?: "",
                        creditedToBankAccount = (c.optInt("ZCREDITEDTOBANKACCOUNT") ?: 1) != 0,
                        linkedBankTransactionId = c.optUuid("ZLINKEDBANKTRANSACTIONID"),
                        schedulePeriodKey = c.optString("ZSCHEDULEPERIODKEY"),
                        isAutoGenerated = (c.optInt("ZISAUTOGENERATED") ?: 0) != 0,
                        notes = c.optString("ZNOTES"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadFDMaturityInstructions(db: SQLiteDatabase): List<FDMaturityInstructionEntity> = buildList {
        db.rawQuery("SELECT * FROM ZFDMATURITYINSTRUCTION ORDER BY ZCREATEDAT DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    FDMaturityInstructionEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 21),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        fixedDepositPk = c.optLong("ZFIXEDDEPOSIT"),
                        instructionTypeRaw = c.optString("ZINSTRUCTIONTYPERAW") ?: FDMaturityInstructionType.CLOSE_FD.rawValue,
                        executionStatusRaw = c.optString("ZEXECUTIONSTATUSRAW") ?: FDMaturityExecutionStatus.PENDING.rawValue,
                        executionDateMillis = c.optTimestampMillis("ZEXECUTIONDATE"),
                        principalAmount = c.optDecimal("ZPRINCIPALAMOUNT") ?: BigDecimal.ZERO,
                        interestAmount = c.optDecimal("ZINTERESTAMOUNT") ?: BigDecimal.ZERO,
                        tdsAmount = c.optDecimal("ZTDSAMOUNT") ?: BigDecimal.ZERO,
                        totalMaturityAmount = c.optDecimal("ZTOTALMATURITYAMOUNT") ?: BigDecimal.ZERO,
                        amountCreditedToBank = c.optDecimal("ZAMOUNTCREDITEDTOBANK") ?: BigDecimal.ZERO,
                        amountReinvested = c.optDecimal("ZAMOUNTREINVESTED") ?: BigDecimal.ZERO,
                        targetNewFDId = c.optUuid("ZTARGETNEWFDID"),
                        isPremature = (c.optInt("ZISPREMATURE") ?: 0) != 0,
                        penaltyApplied = c.optDecimal("ZPENALTYAPPLIED") ?: BigDecimal.ZERO,
                        idempotencyKey = c.optString("ZIDEMPOTENCYKEY") ?: "",
                        notes = c.optString("ZNOTES"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadFDRenewalHistories(db: SQLiteDatabase): List<FDRenewalHistoryEntity> = buildList {
        db.rawQuery("SELECT * FROM ZFDRENEWALHISTORY ORDER BY ZRENEWALDATE DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    FDRenewalHistoryEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 22),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        sourceFDPk = c.optLong("ZSOURCEFD"),
                        sourceFDId = c.optUuid("ZSOURCEFDID") ?: UUID.randomUUID(),
                        renewedFDId = c.optUuid("ZRENEWEDFDID") ?: UUID.randomUUID(),
                        rootFDId = c.optUuid("ZROOTFDID") ?: UUID.randomUUID(),
                        renewalDateMillis = c.optTimestampMillis("ZRENEWALDATE") ?: System.currentTimeMillis(),
                        renewalTypeRaw = c.optString("ZRENEWALTYPERAW") ?: FDRenewalType.RENEW_PRINCIPAL_ONLY.rawValue,
                        previousPrincipal = c.optDecimal("ZPREVIOUSPRINCIPAL") ?: BigDecimal.ZERO,
                        interestEarned = c.optDecimal("ZINTERESTEARNED") ?: BigDecimal.ZERO,
                        interestPaidOut = c.optDecimal("ZINTERESTPAIDOUT") ?: BigDecimal.ZERO,
                        tdsDeducted = c.optDecimal("ZTDSDEDUCTED") ?: BigDecimal.ZERO,
                        newPrincipal = c.optDecimal("ZNEWPRINCIPAL") ?: BigDecimal.ZERO,
                        newInterestRate = c.optDecimal("ZNEWINTERESTRATE") ?: BigDecimal.ZERO,
                        newTenureSummary = c.optString("ZNEWTENURESUMMARY") ?: "",
                        notes = c.optString("ZNOTES"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadPassiveIncomeEntries(db: SQLiteDatabase): List<PassiveIncomeEntryEntity> = buildList {
        db.rawQuery("SELECT * FROM ZPASSIVEINCOMEENTRY ORDER BY ZCREDITDATE DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    PassiveIncomeEntryEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 23),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        incomeSourceRaw = c.optString("ZINCOMESOURCERAW") ?: "Bank Interest Income",
                        incomeTypeRaw = c.optString("ZINCOMETYPERAW") ?: BankIncomeType.SAVINGS_INTEREST.rawValue,
                        bankName = c.optString("ZBANKNAME") ?: "",
                        bankAccountPk = c.optLong("ZBANKACCOUNT"),
                        linkedFDId = c.optUuid("ZLINKEDFDID"),
                        linkedFDNameSnapshot = c.optString("ZLINKEDFDNAMESNAPSHOT"),
                        linkedBankTransactionId = c.optUuid("ZLINKEDBANKTRANSACTIONID"),
                        linkedFDInterestId = c.optUuid("ZLINKEDFDINTERESTID"),
                        grossAmount = c.optDecimal("ZGROSSAMOUNT") ?: BigDecimal.ZERO,
                        tdsAmount = c.optDecimal("ZTDSAMOUNT") ?: BigDecimal.ZERO,
                        netAmount = c.optDecimal("ZNETAMOUNT") ?: BigDecimal.ZERO,
                        creditDateMillis = c.optTimestampMillis("ZCREDITDATE") ?: System.currentTimeMillis(),
                        financialYear = c.optString("ZFINANCIALYEAR") ?: "",
                        idempotencyKey = c.optString("ZIDEMPOTENCYKEY"),
                        notes = c.optString("ZNOTES"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadExpenseCategories(db: SQLiteDatabase): List<ExpenseCategoryEntity> = buildList {
        db.rawQuery("SELECT * FROM ZEXPENSECATEGORY ORDER BY ZNAME", null).use { c ->
            while (c.moveToNext()) {
                add(
                    ExpenseCategoryEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 24),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        name = c.optString("ZNAME") ?: "",
                        iconName = c.optString("ZICONNAME") ?: "tag.fill",
                        colorHex = c.optString("ZCOLORHEX") ?: "0A84FF",
                        monthlyBudget = c.optDecimal("ZMONTHLYBUDGET"),
                        isArchived = (c.optInt("ZISARCHIVED") ?: 0) != 0,
                        notes = c.optString("ZNOTES"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadExpenseEntries(db: SQLiteDatabase): List<ExpenseEntryEntity> = buildList {
        db.rawQuery("SELECT * FROM ZEXPENSEENTRY ORDER BY ZEXPENSEDATE DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    ExpenseEntryEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 25),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        title = c.optString("ZTITLE") ?: "",
                        amount = c.optDecimal("ZAMOUNT") ?: BigDecimal.ZERO,
                        expenseDateMillis = c.optTimestampMillis("ZEXPENSEDATE") ?: System.currentTimeMillis(),
                        expenseCategoryPk = c.optLong("ZEXPENSECATEGORY"),
                        paymentSourceRaw = c.optString("ZPAYMENTSOURCERAW") ?: ExpensePaymentSource.CASH_IN_HAND.rawValue,
                        sourceLabelSnapshot = c.optString("ZSOURCELABELSNAPSHOT") ?: "",
                        linkedBankAccountId = c.optUuid("ZLINKEDBANKACCOUNTID"),
                        linkedBankTransactionId = c.optUuid("ZLINKEDBANKTRANSACTIONID"),
                        linkedCreditCardId = c.optUuid("ZLINKEDCREDITCARDID"),
                        linkedCreditCardTransactionId = c.optUuid("ZLINKEDCREDITCARDTRANSACTIONID"),
                        merchant = c.optString("ZMERCHANT"),
                        notes = c.optString("ZNOTES"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadCreditCards(db: SQLiteDatabase): List<CreditCardEntity> = buildList {
        db.rawQuery("SELECT * FROM ZCREDITCARD ORDER BY ZCARDNAME", null).use { c ->
            while (c.moveToNext()) {
                add(
                    CreditCardEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 26),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        cardName = c.optString("ZCARDNAME") ?: "",
                        lastFourDigits = c.optString("ZLASTFOURDIGITS"),
                        bankAccountPk = c.optLong("ZBANKACCOUNT"),
                        creditLimit = c.optDecimal("ZCREDITLIMIT") ?: BigDecimal.ZERO,
                        openingOutstanding = c.optDecimal("ZOPENINGOUTSTANDING") ?: BigDecimal.ZERO,
                        openingDateMillis = c.optTimestampMillis("ZOPENINGDATE") ?: System.currentTimeMillis(),
                        billingCycleDay = c.optInt("ZBILLINGCYCLEDAY") ?: 15,
                        paymentDueDay = c.optInt("ZPAYMENTDUEDAY") ?: 5,
                        statusRaw = c.optString("ZSTATUSRAW") ?: CreditCardStatus.ACTIVE.rawValue,
                        notes = c.optString("ZNOTES"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis(),
                        updatedAtMillis = c.optTimestampMillis("ZUPDATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun loadCreditCardTransactions(db: SQLiteDatabase): List<CreditCardTransactionEntity> = buildList {
        db.rawQuery("SELECT * FROM ZCREDITCARDTRANSACTION ORDER BY ZTRANSACTIONDATE DESC", null).use { c ->
            while (c.moveToNext()) {
                add(
                    CreditCardTransactionEntity(
                        pk = c.reqLong("Z_PK"),
                        ent = c.reqInt("Z_ENT", 27),
                        opt = c.reqInt("Z_OPT", 1),
                        id = c.optUuid("ZID") ?: UUID.randomUUID(),
                        creditCardPk = c.optLong("ZCREDITCARD"),
                        transactionDateMillis = c.optTimestampMillis("ZTRANSACTIONDATE") ?: System.currentTimeMillis(),
                        transactionTypeRaw = c.optString("ZTRANSACTIONTYPERAW") ?: CreditCardTransactionType.PURCHASE.rawValue,
                        amount = c.optDecimal("ZAMOUNT") ?: BigDecimal.ZERO,
                        merchant = c.optString("ZMERCHANT"),
                        txDescription = c.optString("ZTXDESCRIPTION") ?: "",
                        isMarkedAsExpense = (c.optInt("ZISMARKEDASEXPENSE") ?: 0) != 0,
                        linkedExpenseId = c.optUuid("ZLINKEDEXPENSEID"),
                        linkedBankAccountId = c.optUuid("ZLINKEDBANKACCOUNTID"),
                        linkedBankTransactionId = c.optUuid("ZLINKEDBANKTRANSACTIONID"),
                        referenceNumber = c.optString("ZREFERENCENUMBER"),
                        notes = c.optString("ZNOTES"),
                        createdAtMillis = c.optTimestampMillis("ZCREATEDAT") ?: System.currentTimeMillis()
                    )
                )
            }
        }
    }

    companion object {
        private const val COREDATA_EPOCH_OFFSET_SECONDS = 978307200.0

        fun millisToCoreDataTimestamp(millis: Long): Double =
            (millis / 1000.0) - COREDATA_EPOCH_OFFSET_SECONDS

        fun coreDataTimestampToMillis(ts: Double): Long =
            ((ts + COREDATA_EPOCH_OFFSET_SECONDS) * 1000.0).toLong()

        fun uuidToBytes(uuid: UUID): ByteArray {
            val bb = ByteBuffer.allocate(16)
            bb.putLong(uuid.mostSignificantBits)
            bb.putLong(uuid.leastSignificantBits)
            return bb.array()
        }

        fun bytesToUuid(bytes: ByteArray?): UUID? {
            if (bytes == null || bytes.size != 16) return null
            val bb = ByteBuffer.wrap(bytes)
            return UUID(bb.long, bb.long)
        }

        fun ContentValues.putTimestamp(col: String, millis: Long?) {
            if (millis == null) putNull(col) else put(col, millisToCoreDataTimestamp(millis))
        }

        fun ContentValues.putUuid(col: String, uuid: UUID?) {
            if (uuid == null) putNull(col) else put(col, uuidToBytes(uuid))
        }

        fun ContentValues.putDecimal(col: String, decimal: BigDecimal?) {
            if (decimal == null) putNull(col) else put(col, decimal.toPlainString())
        }

        fun ContentValues.putBool(col: String, value: Boolean?) {
            if (value == null) putNull(col) else put(col, if (value) 1 else 0)
        }
    }
}

private fun Cursor.idx(col: String): Int = getColumnIndex(col)
private fun Cursor.reqLong(col: String, default: Long = 0L): Long {
    val i = idx(col)
    return if (i >= 0 && !isNull(i)) getLong(i) else default
}
private fun Cursor.reqInt(col: String, default: Int = 0): Int {
    val i = idx(col)
    return if (i >= 0 && !isNull(i)) getInt(i) else default
}
private fun Cursor.optString(col: String): String? {
    val i = idx(col)
    return if (i >= 0 && !isNull(i)) getString(i) else null
}
private fun Cursor.optLong(col: String): Long? {
    val i = idx(col)
    return if (i >= 0 && !isNull(i)) getLong(i) else null
}
private fun Cursor.optInt(col: String): Int? {
    val i = idx(col)
    return if (i >= 0 && !isNull(i)) getInt(i) else null
}
private fun Cursor.optDouble(col: String): Double? {
    val i = idx(col)
    return if (i >= 0 && !isNull(i)) getDouble(i) else null
}
private fun Cursor.optBool(col: String): Boolean? {
    val i = idx(col)
    return if (i >= 0 && !isNull(i)) getInt(i) != 0 else null
}
private fun Cursor.optTimestampMillis(col: String): Long? {
    val i = idx(col)
    if (i < 0 || isNull(i)) return null
    return SwiftDataSqliteStore.coreDataTimestampToMillis(getDouble(i))
}
private fun Cursor.optUuid(col: String): UUID? {
    val i = idx(col)
    if (i < 0 || isNull(i)) return null
    return if (getType(i) == Cursor.FIELD_TYPE_BLOB) {
        SwiftDataSqliteStore.bytesToUuid(getBlob(i))
    } else {
        runCatching { UUID.fromString(getString(i)) }.getOrNull()
    }
}
private fun Cursor.optDecimal(col: String): BigDecimal? {
    val i = idx(col)
    if (i < 0 || isNull(i)) return null
    return when (getType(i)) {
        Cursor.FIELD_TYPE_STRING -> runCatching { BigDecimal(getString(i)) }.getOrNull()
        Cursor.FIELD_TYPE_INTEGER -> BigDecimal(getLong(i))
        Cursor.FIELD_TYPE_FLOAT -> BigDecimal.valueOf(getDouble(i))
        else -> runCatching { BigDecimal(getString(i)) }.getOrNull()
    }
}
