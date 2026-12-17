package com.portfoliotracker.domain

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import com.portfoliotracker.data.*
import com.portfoliotracker.data.SwiftDataSqliteStore.Companion.putBool
import com.portfoliotracker.data.SwiftDataSqliteStore.Companion.putTimestamp
import com.portfoliotracker.data.SwiftDataSqliteStore.Companion.putUuid
import java.math.BigDecimal
import java.util.Locale
import java.util.UUID

class PortfolioService(
    private val store: SwiftDataSqliteStore,
    private val bankingService: BankingService
) {

    // MARK: - User / Tax Slab

    fun loginOrRegister(username: String, password: String) {
        val trimmed = username.trim()
        if (trimmed.isEmpty()) return
        val pass = password.ifEmpty { "dummy" }
        val existing = store.state.value.users.firstOrNull()
        store.inTransaction { db ->
            if (existing != null) {
                store.updateRow(db, "ZUSER", existing.pk, ContentValues().apply {
                    if (existing.username.isEmpty()) put("ZUSERNAME", trimmed)
                    if (existing.passwordHash.isEmpty()) put("ZPASSWORDHASH", pass)
                })
            } else {
                store.insertRow(db, "User", "ZUSER", ContentValues().apply {
                    put("ZUSERNAME", trimmed)
                    put("ZPASSWORDHASH", pass)
                    put("ZTAXSLABRATERAW", 0.30)
                })
            }
        }
    }

    fun updateUserTaxSlab(rate: Double) {
        val existing = store.state.value.users.firstOrNull()
        store.inTransaction { db ->
            if (existing != null) {
                store.updateRow(db, "ZUSER", existing.pk, ContentValues().apply { put("ZTAXSLABRATERAW", rate) })
            } else {
                store.insertRow(db, "User", "ZUSER", ContentValues().apply {
                    put("ZUSERNAME", "Investor")
                    put("ZPASSWORDHASH", "dummy")
                    put("ZTAXSLABRATERAW", rate)
                })
            }
        }
    }

    // MARK: - Currencies

    fun saveCurrency(existingPk: Long?, code: String, exchangeRate: Double, isDefault: Boolean) {
        val cleanCode = code.trim().uppercase(Locale.US)
        if (cleanCode.isEmpty() || exchangeRate <= 0.0) return
        store.inTransaction { db ->
            if (isDefault) {
                db.execSQL("UPDATE ZCURRENCY SET ZISDEFAULT = 0")
            }
            val cv = ContentValues().apply {
                put("ZCODE", cleanCode)
                put("ZEXCHANGERATE", exchangeRate)
                putBool("ZISDEFAULT", isDefault)
            }
            if (existingPk != null) {
                store.updateRow(db, "ZCURRENCY", existingPk, cv)
            } else {
                store.insertRow(db, "Currency", "ZCURRENCY", cv)
            }
            normalizeDefaultCurrenciesLocked(db)
        }
    }

    fun setDefaultCurrency(currencyPk: Long) {
        store.inTransaction { db ->
            db.execSQL("UPDATE ZCURRENCY SET ZISDEFAULT = 0")
            store.updateRow(db, "ZCURRENCY", currencyPk, ContentValues().apply { putBool("ZISDEFAULT", true) })
        }
    }

    fun deleteCurrency(currencyPk: Long) {
        store.inTransaction { db ->
            store.deleteRow(db, "ZCURRENCY", currencyPk)
            normalizeDefaultCurrenciesLocked(db)
        }
    }

    private fun normalizeDefaultCurrenciesLocked(db: SQLiteDatabase) {
        var hasDefault = false
        var firstPk: Long? = null
        db.rawQuery("SELECT Z_PK, ZISDEFAULT FROM ZCURRENCY ORDER BY ZCODE", null).use { c ->
            while (c.moveToNext()) {
                val pk = c.getLong(0)
                if (firstPk == null) firstPk = pk
                if (c.getInt(1) != 0) {
                    if (!hasDefault) hasDefault = true
                    else db.execSQL("UPDATE ZCURRENCY SET ZISDEFAULT = 0 WHERE Z_PK = ?", arrayOf<Any>(pk))
                }
            }
        }
        if (!hasDefault && firstPk != null) {
            db.execSQL("UPDATE ZCURRENCY SET ZISDEFAULT = 1 WHERE Z_PK = ?", arrayOf<Any>(firstPk!!))
        }
    }

    // MARK: - Brokers

    fun saveBroker(existingPk: Long?, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        store.inTransaction { db ->
            val cv = ContentValues().apply { put("ZNAME", clean) }
            if (existingPk != null) store.updateRow(db, "ZBROKER", existingPk, cv)
            else store.insertRow(db, "Broker", "ZBROKER", cv)
        }
    }

    fun deleteBroker(brokerPk: Long) {
        store.inTransaction { db ->
            db.execSQL("UPDATE ZASSETTRANSACTION SET ZBROKER = NULL WHERE ZBROKER = ?", arrayOf<Any>(brokerPk))
            store.deleteRow(db, "ZBROKER", brokerPk)
        }
    }

    // MARK: - Categories & SubCategories

    fun saveCategory(
        existingPk: Long?,
        name: String,
        currencyCode: String,
        isIndividualEquity: Boolean,
        isBank: Boolean,
        ltcgThresholdMonths: Int,
        passiveTransactionTypes: Set<String>
    ): Long {
        val clean = name.trim()
        val resolvedIsEquity = if (isBank) false else isIndividualEquity
        val pk = store.inTransaction { db ->
            val cv = ContentValues().apply {
                put("ZNAME", clean)
                put("ZCURRENCYCODE", currencyCode)
                putBool("ZISINDIVIDUALEQUITY", resolvedIsEquity)
                putBool("ZISBANK", isBank)
                put("ZLTCGTHRESHOLDMONTHS", ltcgThresholdMonths)
                put("ZPASSIVETRANSACTIONTYPESRAW", passiveTransactionTypes.joinToString("|||"))
                if (existingPk == null) {
                    putBool("ZCONVERTTOINR", true)
                    put("ZTARGETALLOCATION", 0.0)
                }
            }
            if (existingPk != null) {
                store.updateRow(db, "ZCATEGORY", existingPk, cv)
                existingPk
            } else {
                store.insertRow(db, "Category", "ZCATEGORY", cv)
            }
        }
        if (isBank) {
            bankingService.ensureDefaultCashInHandAccount(pk)
        }
        return pk
    }

    fun updateCategoryConversion(categoryPk: Long, convertToInr: Boolean, lastInrRate: Double?) {
        store.inTransaction { db ->
            store.updateRow(db, "ZCATEGORY", categoryPk, ContentValues().apply {
                putBool("ZCONVERTTOINR", convertToInr)
                if (lastInrRate != null) put("ZLASTINREXCHANGERATE", lastInrRate) else putNull("ZLASTINREXCHANGERATE")
            })
        }
    }

    fun updateCategoryPassiveTypes(categoryPk: Long, types: Set<String>) {
        store.inTransaction { db ->
            store.updateRow(db, "ZCATEGORY", categoryPk, ContentValues().apply {
                put("ZPASSIVETRANSACTIONTYPESRAW", types.joinToString("|||"))
            })
        }
    }

    fun updateCategoryCmpConfig(categoryPk: Long, config: CategoryCmpConfig) {
        store.inTransaction { db ->
            store.updateRow(db, "ZCATEGORY", categoryPk, ContentValues().apply {
                putBool("ZCMPAUTOUPDATEENABLEDRAW", config.isEnabled)
                put("ZCMPPROVIDERNAMERAW", config.providerName)
                put("ZCMPBASEURLRAW", config.baseURL)
                put("ZCMPHTTPMETHODRAW", config.httpMethod)
                put("ZCMPHEADERSJSONRAW", config.headersJSON)
                put("ZCMPQUERYPARAMSJSONRAW", config.queryParamsJSON)
                put("ZCMPSYMBOLPLACEHOLDERRAW", config.symbolPlaceholder)
                put("ZCMPJSONPATHRAW", config.cmpJsonPath)
                put("ZCMPDATEJSONPATHRAW", config.dateJsonPath)
                put("ZCMPCURRENCYJSONPATHRAW", config.currencyJsonPath)
                put("ZCMPDATEFORMATRAW", config.dateFormat)
                put("ZCMPTIMEOUTSECONDSRAW", config.timeoutSeconds)
                put("ZCMPRETRYCOUNTRAW", config.retryCount)
            })
        }
    }

    fun updateTargetAllocations(categoryTargets: Map<Long, Double>) {
        store.inTransaction { db ->
            categoryTargets.forEach { (pk, pct) ->
                store.updateRow(db, "ZCATEGORY", pk, ContentValues().apply { put("ZTARGETALLOCATION", pct) })
            }
        }
    }

    fun updateSubCategoryAndAssetTargets(subTargets: Map<Long, Double>, assetTargets: Map<Long, Double>) {
        store.inTransaction { db ->
            subTargets.forEach { (pk, pct) ->
                store.updateRow(db, "ZSUBCATEGORY", pk, ContentValues().apply { put("ZTARGETALLOCATIONRAW", pct) })
            }
            assetTargets.forEach { (pk, pct) ->
                store.updateRow(db, "ZASSET", pk, ContentValues().apply { put("ZTARGETALLOCATIONRAW", pct) })
            }
        }
    }

    fun deleteCategory(categoryPk: Long) {
        val state = store.state.value
        val assetsInCat = state.assetsForCategory(categoryPk)
        store.inTransaction { db ->
            for (asset in assetsInCat) deleteAssetCascadeLocked(db, asset.pk)
            db.execSQL("DELETE FROM ZSUBCATEGORY WHERE ZCATEGORY = ?", arrayOf<Any>(categoryPk))
            db.execSQL("UPDATE ZBANKACCOUNT SET ZCATEGORY = NULL WHERE ZCATEGORY = ?", arrayOf<Any>(categoryPk))
            store.deleteRow(db, "ZCATEGORY", categoryPk)
        }
    }

    fun addSubCategory(categoryPk: Long, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val dup = store.state.value.subCategoriesForCategory(categoryPk).any { it.name.equals(clean, ignoreCase = true) }
        if (dup) return
        store.inTransaction { db ->
            store.insertRow(db, "SubCategory", "ZSUBCATEGORY", ContentValues().apply {
                put("ZNAME", clean)
                put("ZCATEGORY", categoryPk)
                put("ZTARGETALLOCATIONRAW", 0.0)
            })
        }
    }

    fun renameSubCategory(subPk: Long, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        store.inTransaction { db ->
            store.updateRow(db, "ZSUBCATEGORY", subPk, ContentValues().apply { put("ZNAME", clean) })
        }
    }

    fun deleteSubCategory(subPk: Long) {
        store.inTransaction { db ->
            db.execSQL("UPDATE ZASSET SET ZSUBCATEGORY = NULL WHERE ZSUBCATEGORY = ?", arrayOf<Any>(subPk))
            store.deleteRow(db, "ZSUBCATEGORY", subPk)
        }
    }

    // MARK: - Assets

    fun saveAsset(
        existingPk: Long?,
        name: String,
        categoryPk: Long,
        subCategoryPk: Long?,
        holdingType: HoldingType,
        ticker: String,
        externalCmpSymbol: String,
        institutionName: String,
        currentPrice: Double,
        interestRate: Double?,
        principalAmount: Double?,
        maturityDateMillis: Long?,
        payoutFrequency: String?,
        premiumAmount: Double?,
        premiumTermYears: Int?,
        policyNumber: String?,
        isCompleted: Boolean,
        lastUpdatedDateMillis: Long?
    ): Long {
        val cleanName = name.trim()
        return store.inTransaction { db ->
            val cv = ContentValues().apply {
                put("ZNAME", cleanName)
                put("ZCATEGORY", categoryPk)
                if (holdingType == HoldingType.INVESTMENT && subCategoryPk != null) put("ZSUBCATEGORY", subCategoryPk) else putNull("ZSUBCATEGORY")
                put("ZHOLDINGTYPERAW", holdingType.rawValue)
                put("ZTICKERRAW", ticker.trim())
                put("ZEXTERNALCMPSYMBOLRAW", externalCmpSymbol.trim())
                put("ZINSTITUTIONNAMERAW", institutionName.trim())
                put("ZCURRENTPRICE", currentPrice)
                if (interestRate != null) put("ZINTERESTRATERAW", interestRate) else putNull("ZINTERESTRATERAW")
                if (principalAmount != null) put("ZPRINCIPALAMOUNTRAW", principalAmount) else putNull("ZPRINCIPALAMOUNTRAW")
                putTimestamp("ZMATURITYDATERAW", maturityDateMillis)
                put("ZPAYOUTFREQUENCYRAW", payoutFrequency)
                if (premiumAmount != null) put("ZPREMIUMAMOUNTRAW", premiumAmount) else putNull("ZPREMIUMAMOUNTRAW")
                if (premiumTermYears != null) put("ZPREMIUMTERMYEARSRAW", premiumTermYears) else putNull("ZPREMIUMTERMYEARSRAW")
                put("ZPOLICYNUMBERRAW", policyNumber?.trim())
                putBool("ZISCOMPLETEDRAW", isCompleted)
                putTimestamp("ZLASTUPDATEDDATERAW", lastUpdatedDateMillis)
                if (existingPk == null) {
                    put("ZTAXASSETTYPERAW", TaxAssetType.EQUITY.rawValue)
                    put("ZTARGETALLOCATIONRAW", 0.0)
                }
            }
            if (existingPk != null) {
                store.updateRow(db, "ZASSET", existingPk, cv)
                existingPk
            } else {
                store.insertRow(db, "Asset", "ZASSET", cv)
            }
        }
    }

    fun updateAssetPrice(assetPk: Long, newPrice: Double, externalCmpDateMillis: Long? = null, cmpRetrievedAtMillis: Long? = null) {
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            store.updateRow(db, "ZASSET", assetPk, ContentValues().apply {
                put("ZCURRENTPRICE", newPrice)
                putTimestamp("ZLASTUPDATEDDATERAW", cmpRetrievedAtMillis ?: now)
                if (externalCmpDateMillis != null) putTimestamp("ZEXTERNALCMPDATERAW", externalCmpDateMillis)
                if (cmpRetrievedAtMillis != null) putTimestamp("ZCMPLASTRETRIEVEDATRAW", cmpRetrievedAtMillis)
            })
        }
    }

    fun bulkUpdateAssetPrices(updates: Map<Long, Double>) {
        if (updates.isEmpty()) return
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            updates.forEach { (pk, price) ->
                store.updateRow(db, "ZASSET", pk, ContentValues().apply {
                    put("ZCURRENTPRICE", price)
                    putTimestamp("ZLASTUPDATEDDATERAW", now)
                })
            }
        }
    }

    fun updateAssetLastUpdatedDate(assetPk: Long, millis: Long?) {
        store.inTransaction { db ->
            store.updateRow(db, "ZASSET", assetPk, ContentValues().apply {
                putTimestamp("ZLASTUPDATEDDATERAW", millis)
            })
        }
    }

    fun setAssetCompleted(assetPk: Long, completed: Boolean) {
        store.inTransaction { db ->
            store.updateRow(db, "ZASSET", assetPk, ContentValues().apply {
                putBool("ZISCOMPLETEDRAW", completed)
            })
        }
    }

    fun updateAssetTaxOverride(assetPk: Long, country: TaxCountry, assetType: TaxAssetType) {
        store.inTransaction { db ->
            store.updateRow(db, "ZASSET", assetPk, ContentValues().apply {
                put("ZTAXCOUNTRYRAW", country.rawValue)
                put("ZTAXASSETTYPERAW", assetType.rawValue)
            })
        }
    }

    fun linkBankAccountsToCategory(accountPks: List<Long>, categoryPk: Long) {
        store.inTransaction { db ->
            accountPks.forEach { pk ->
                store.updateRow(db, "ZBANKACCOUNT", pk, ContentValues().apply { put("ZCATEGORY", categoryPk) })
            }
        }
    }

    fun deleteAsset(assetPk: Long) {
        store.inTransaction { db -> deleteAssetCascadeLocked(db, assetPk) }
    }

    private fun deleteAssetCascadeLocked(db: SQLiteDatabase, assetPk: Long) {
        db.execSQL("DELETE FROM ZASSETTRANSACTION WHERE ZASSET = ?", arrayOf<Any>(assetPk))
        db.execSQL("DELETE FROM ZASSETNOTE WHERE ZASSET = ?", arrayOf<Any>(assetPk))
        db.execSQL("DELETE FROM ZASSETREMINDER WHERE ZASSET = ?", arrayOf<Any>(assetPk))
        db.execSQL("DELETE FROM ZSTOCKVALUEANALYSIS WHERE ZASSET = ?", arrayOf<Any>(assetPk))
        db.execSQL("DELETE FROM ZSTOCKDCFANALYSIS WHERE ZASSET = ?", arrayOf<Any>(assetPk))
        db.execSQL("UPDATE ZBUYDECISIONHELPER SET ZASSET = NULL WHERE ZASSET = ?", arrayOf<Any>(assetPk))
        store.deleteRow(db, "ZASSET", assetPk)
    }

    // MARK: - Asset Transactions

    private fun resolveTransactionType(rawType: String): TransactionType {
        TransactionType.fromRaw(rawType)?.let { return it }
        val u = rawType.uppercase(Locale.US)
        return when {
            u.contains("SELL") || u.contains("WITHDRAWAL") || u.contains("MATURITY") -> TransactionType.SELL
            u.contains("DIVIDEND") || u.contains("INTEREST") || u.contains("BONUS") -> TransactionType.DIVIDEND
            else -> TransactionType.BUY
        }
    }

    fun addAssetTransactions(
        asset: AssetEntity,
        category: CategoryEntity?,
        entries: List<AssetTransactionInput>,
        updateCurrentPriceTo: Double? = null,
        markAssetCompleted: Boolean = false,
        updateCategoryInrRate: Double? = null
    ) {
        val hType = asset.holdingType(category)
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            for (item in entries) {
                val txType = resolveTransactionType(item.rawType)
                val cfg = TransactionTypeRegistry.config(item.rawType, hType)
                val resolvedUnits = if (txType == TransactionType.DIVIDEND || !cfg.isUnitBased) 0.0 else item.units
                store.insertRow(db, "AssetTransaction", "ZASSETTRANSACTION", ContentValues().apply {
                    put("ZTYPE", txType.rawValue)
                    put("ZRAWTYPERAW", item.rawType)
                    put("ZUNITS", resolvedUnits)
                    put("ZPRICEPERUNIT", item.pricePerUnit)
                    putTimestamp("ZDATE", item.dateMillis)
                    putTimestamp("ZCREATEDAT", now)
                    put("ZASSET", asset.pk)
                    if (item.brokerPk != null) put("ZBROKER", item.brokerPk) else putNull("ZBROKER")
                    if (item.inrExchangeRate != null) put("ZINREXCHANGERATE", item.inrExchangeRate) else putNull("ZINREXCHANGERATE")
                    put("ZNOTES", item.notes)
                    putBool("ZISREINVESTED", item.isReinvested)
                    put("ZREINVESTEDINTOASSETNAME", item.reinvestedIntoAssetName)
                })
            }
            if (updateCurrentPriceTo != null || markAssetCompleted) {
                store.updateRow(db, "ZASSET", asset.pk, ContentValues().apply {
                    if (updateCurrentPriceTo != null) {
                        put("ZCURRENTPRICE", updateCurrentPriceTo)
                        putTimestamp("ZLASTUPDATEDDATERAW", now)
                    }
                    if (markAssetCompleted) putBool("ZISCOMPLETEDRAW", true)
                })
            }
            if (category != null && updateCategoryInrRate != null) {
                store.updateRow(db, "ZCATEGORY", category.pk, ContentValues().apply {
                    put("ZLASTINREXCHANGERATE", updateCategoryInrRate)
                })
            }
        }
    }

    data class AssetTransactionInput(
        val rawType: String,
        val units: Double,
        val pricePerUnit: Double,
        val dateMillis: Long,
        val brokerPk: Long?,
        val inrExchangeRate: Double?,
        val notes: String?,
        val isReinvested: Boolean? = null,
        val reinvestedIntoAssetName: String? = null
    )

    fun updateAssetTransaction(
        txPk: Long,
        asset: AssetEntity?,
        category: CategoryEntity?,
        rawType: String,
        units: Double,
        pricePerUnit: Double,
        dateMillis: Long,
        brokerPk: Long?,
        inrExchangeRate: Double?,
        notes: String?,
        isReinvested: Boolean?
    ) {
        val hType = asset?.holdingType(category) ?: HoldingType.INVESTMENT
        val txType = resolveTransactionType(rawType)
        val cfg = TransactionTypeRegistry.config(rawType, hType)
        val resolvedUnits = if (txType == TransactionType.DIVIDEND || !cfg.isUnitBased) 0.0 else units
        store.inTransaction { db ->
            store.updateRow(db, "ZASSETTRANSACTION", txPk, ContentValues().apply {
                put("ZTYPE", txType.rawValue)
                put("ZRAWTYPERAW", rawType)
                put("ZUNITS", resolvedUnits)
                put("ZPRICEPERUNIT", pricePerUnit)
                putTimestamp("ZDATE", dateMillis)
                if (brokerPk != null) put("ZBROKER", brokerPk) else putNull("ZBROKER")
                if (inrExchangeRate != null) put("ZINREXCHANGERATE", inrExchangeRate) else putNull("ZINREXCHANGERATE")
                put("ZNOTES", notes)
                putBool("ZISREINVESTED", isReinvested)
            })
            if (category != null && inrExchangeRate != null) {
                store.updateRow(db, "ZCATEGORY", category.pk, ContentValues().apply {
                    put("ZLASTINREXCHANGERATE", inrExchangeRate)
                })
            }
        }
    }

    fun setTransactionReinvested(txPk: Long, reinvested: Boolean) {
        store.inTransaction { db ->
            store.updateRow(db, "ZASSETTRANSACTION", txPk, ContentValues().apply {
                putBool("ZISREINVESTED", reinvested)
            })
        }
    }

    fun bulkUpdateExchangeRates(txRates: Map<Long, Double?>, categoryUpdates: Map<Long, Double>) {
        store.inTransaction { db ->
            txRates.forEach { (pk, rate) ->
                store.updateRow(db, "ZASSETTRANSACTION", pk, ContentValues().apply {
                    if (rate != null) put("ZINREXCHANGERATE", rate) else putNull("ZINREXCHANGERATE")
                })
            }
            categoryUpdates.forEach { (catPk, rate) ->
                store.updateRow(db, "ZCATEGORY", catPk, ContentValues().apply {
                    put("ZLASTINREXCHANGERATE", rate)
                })
            }
        }
    }

    fun deleteAssetTransaction(txPk: Long) {
        store.inTransaction { db -> store.deleteRow(db, "ZASSETTRANSACTION", txPk) }
    }

    // MARK: - Notes & Reminders

    fun saveAssetNote(existingPk: Long?, assetPk: Long, title: String, description: String, dateMillis: Long) {
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val cv = ContentValues().apply {
                put("ZTITLE", title.trim())
                put("ZNOTEDESCRIPTION", description.trim())
                putTimestamp("ZDATE", dateMillis)
                put("ZASSET", assetPk)
                if (existingPk == null) putTimestamp("ZCREATEDAT", now)
            }
            if (existingPk != null) store.updateRow(db, "ZASSETNOTE", existingPk, cv)
            else store.insertRow(db, "AssetNote", "ZASSETNOTE", cv)
        }
    }

    fun deleteAssetNote(notePk: Long) {
        store.inTransaction { db -> store.deleteRow(db, "ZASSETNOTE", notePk) }
    }

    fun saveAssetReminder(existingPk: Long?, assetPk: Long, title: String, eventDateMillis: Long, notes: String, isCompleted: Boolean) {
        store.inTransaction { db ->
            val now = System.currentTimeMillis()
            val cv = ContentValues().apply {
                put("ZTITLE", title.trim())
                putTimestamp("ZEVENTDATE", eventDateMillis)
                put("ZNOTES", notes.trim())
                putBool("ZISCOMPLETED", isCompleted)
                put("ZASSET", assetPk)
                if (existingPk == null) putTimestamp("ZCREATEDAT", now)
            }
            if (existingPk != null) store.updateRow(db, "ZASSETREMINDER", existingPk, cv)
            else store.insertRow(db, "AssetReminder", "ZASSETREMINDER", cv)
        }
    }

    fun toggleReminderCompleted(reminderPk: Long, completed: Boolean) {
        store.inTransaction { db ->
            store.updateRow(db, "ZASSETREMINDER", reminderPk, ContentValues().apply { putBool("ZISCOMPLETED", completed) })
        }
    }

    fun deleteAssetReminder(reminderPk: Long) {
        store.inTransaction { db -> store.deleteRow(db, "ZASSETREMINDER", reminderPk) }
    }

    // MARK: - Stock Value Analysis & DCF & Buy Decision Helper

    fun saveStockValueAnalysis(
        existingPk: Long?,
        assetPk: Long,
        cmp: Double,
        industry: String,
        epsValuesString: String,
        dpsValuesString: String,
        industryPE: Double,
        intrinsicPE: Double,
        bestCasePE: Double,
        bookValue: Double,
        debtToEquity: Double,
        priceToSales: Double,
        freeCashFlow: Double,
        freeCashFlowRatio: Double,
        consensusGrowthRate: Double,
        consensusDivPayoutRatio: Double,
        investmentPeriod: Int
    ) {
        store.inTransaction { db ->
            val cv = ContentValues().apply {
                putTimestamp("ZANALYSISDATE", System.currentTimeMillis())
                put("ZCMP", cmp)
                put("ZINDUSTRY", industry.trim())
                put("ZEPSVALUESSTRING", epsValuesString)
                put("ZDPSVALUESSTRING", dpsValuesString)
                put("ZINDUSTRYPE", industryPE)
                put("ZINTRINSICPE", intrinsicPE)
                put("ZBESTCASEPE", bestCasePE)
                put("ZBOOKVALUE", bookValue)
                put("ZDEBTTOEQUITY", debtToEquity)
                put("ZPRICETOSALES", priceToSales)
                put("ZFREECASHFLOW", freeCashFlow)
                put("ZFREECASHFLOWRATIO", freeCashFlowRatio)
                put("ZCONSENSUSGROWTHRATE", consensusGrowthRate)
                put("ZCONSENSUSDIVPAYOUTRATIO", consensusDivPayoutRatio)
                put("ZINVESTMENTPERIOD", investmentPeriod)
                put("ZASSET", assetPk)
            }
            val pk = if (existingPk != null) {
                store.updateRow(db, "ZSTOCKVALUEANALYSIS", existingPk, cv)
                existingPk
            } else {
                store.insertRow(db, "StockValueAnalysis", "ZSTOCKVALUEANALYSIS", cv)
            }
            store.updateRow(db, "ZASSET", assetPk, ContentValues().apply { put("ZVALUEANALYSIS", pk) })
        }
    }

    fun deleteStockValueAnalysis(analysisPk: Long, assetPk: Long?) {
        store.inTransaction { db ->
            if (assetPk != null) {
                store.updateRow(db, "ZASSET", assetPk, ContentValues().apply { putNull("ZVALUEANALYSIS") })
            }
            store.deleteRow(db, "ZSTOCKVALUEANALYSIS", analysisPk)
        }
    }

    fun saveStockDCFAnalysis(
        existingPk: Long?,
        assetPk: Long,
        cmp: Double,
        startingFCF: Double,
        growthRate: Double,
        discountRate: Double,
        terminalGrowth: Double,
        shares: Double
    ) {
        store.inTransaction { db ->
            val cv = ContentValues().apply {
                putTimestamp("ZANALYSISDATE", System.currentTimeMillis())
                put("ZCMP", cmp)
                put("ZSTARTINGFCF", startingFCF)
                put("ZGROWTHRATE", growthRate)
                put("ZDISCOUNTRATE", discountRate)
                put("ZTERMINALGROWTH", terminalGrowth)
                put("ZSHARES", shares)
                put("ZASSET", assetPk)
            }
            val pk = if (existingPk != null) {
                store.updateRow(db, "ZSTOCKDCFANALYSIS", existingPk, cv)
                existingPk
            } else {
                store.insertRow(db, "StockDCFAnalysis", "ZSTOCKDCFANALYSIS", cv)
            }
            store.updateRow(db, "ZASSET", assetPk, ContentValues().apply { put("ZDCFANALYSIS", pk) })
        }
    }

    fun saveBuyDecisionHelper(
        existingPk: Long?,
        assetPk: Long?,
        name: String,
        ticker: String,
        currentPrice: Double,
        currencyCode: String,
        notes: String,
        strongBuyPrice: Double,
        buyPrice: Double,
        accumulatePrice: Double,
        holdPrice: Double,
        avoidPrice: Double
    ) {
        store.inTransaction { db ->
            val cv = ContentValues().apply {
                if (existingPk == null) putUuid("ZID", UUID.randomUUID())
                if (assetPk != null) put("ZASSET", assetPk) else putNull("ZASSET")
                put("ZNAME", name.trim())
                put("ZTICKER", ticker.trim().uppercase(Locale.US))
                put("ZCURRENTPRICE", currentPrice)
                put("ZCURRENCYCODE", currencyCode)
                put("ZNOTES", notes.trim())
                putTimestamp("ZUPDATEDAT", System.currentTimeMillis())
                put("ZSTRONGBUYPRICE", strongBuyPrice)
                put("ZBUYPRICE", buyPrice)
                put("ZACCUMULATEPRICE", accumulatePrice)
                put("ZHOLDPRICE", holdPrice)
                put("ZAVOIDPRICE", avoidPrice)
            }
            if (existingPk != null) store.updateRow(db, "ZBUYDECISIONHELPER", existingPk, cv)
            else store.insertRow(db, "BuyDecisionHelper", "ZBUYDECISIONHELPER", cv)
        }
    }

    fun deleteBuyDecisionHelper(pk: Long) {
        store.inTransaction { db -> store.deleteRow(db, "ZBUYDECISIONHELPER", pk) }
    }

    // MARK: - Stock Splits & Mergers

    fun executeStockSplit(assetPk: Long, splitDateMillis: Long, ratio: Double, adjustCurrentPrice: Boolean) {
        val state = store.state.value
        val asset = state.assetsByPk[assetPk] ?: return
        val cat = state.categoryFor(asset)
        val hType = asset.holdingType(cat)
        val txs = state.transactionsForAsset(assetPk).filter { it.dateMillis <= splitDateMillis && it.type != TransactionType.DIVIDEND && it.config(hType).isUnitBased }
        store.inTransaction { db ->
            for (tx in txs) {
                store.updateRow(db, "ZASSETTRANSACTION", tx.pk, ContentValues().apply {
                    put("ZUNITS", tx.units * ratio)
                    put("ZPRICEPERUNIT", tx.pricePerUnit / ratio)
                })
            }
            if (adjustCurrentPrice && asset.currentPrice > 0) {
                store.updateRow(db, "ZASSET", assetPk, ContentValues().apply {
                    put("ZCURRENTPRICE", asset.currentPrice / ratio)
                })
            }
        }
    }

    fun executeAssetMerger(sourcePk: Long, targetPk: Long, mergerDateMillis: Long, ratio: Double, deleteSourceIfEmpty: Boolean) {
        val state = store.state.value
        val source = state.assetsByPk[sourcePk] ?: return
        val cat = state.categoryFor(source)
        val hType = source.holdingType(cat)
        val allSourceTxs = state.transactionsForAsset(sourcePk)
        val toConvert = allSourceTxs.filter { it.dateMillis <= mergerDateMillis }
        val remainingAfter = allSourceTxs.filter { it.dateMillis > mergerDateMillis }
        store.inTransaction { db ->
            for (tx in toConvert) {
                val cv = ContentValues().apply {
                    put("ZASSET", targetPk)
                    if (tx.type != TransactionType.DIVIDEND && tx.config(hType).isUnitBased) {
                        put("ZUNITS", tx.units * ratio)
                        put("ZPRICEPERUNIT", tx.pricePerUnit / ratio)
                    }
                }
                store.updateRow(db, "ZASSETTRANSACTION", tx.pk, cv)
            }
            if (deleteSourceIfEmpty && remainingAfter.isEmpty()) {
                deleteAssetCascadeLocked(db, sourcePk)
            }
        }
    }

    // MARK: - Portfolio Snapshots

    fun takePortfolioSnapshot(dateMillis: Long, note: String?) {
        val state = store.state.value
        data class AssetSnapDraft(val name: String, val units: Double, val price: Double, val inv: Double, val curr: Double, val invInr: Double, val currInr: Double)
        data class CatSnapDraft(val name: String, val currencyCode: String, val inv: Double, val curr: Double, val rate: Double, val invInr: Double, val currInr: Double, val assets: List<AssetSnapDraft>)

        val catDrafts = mutableListOf<CatSnapDraft>()
        var totalValInr = 0.0
        var totalInvInr = 0.0

        for (cat in state.categories) {
            val rate = PortfolioMetrics.currentInrExchangeRate(cat, state.currencies)
            val assetsInCat = state.assetsForCategory(cat.pk)
            var cInv = 0.0; var cCurr = 0.0; var cInvInr = 0.0; var cCurrInr = 0.0
            val aDrafts = mutableListOf<AssetSnapDraft>()
            for (asset in assetsInCat) {
                val txs = state.transactionsForAsset(asset.pk)
                if (PortfolioMetrics.isSoldOff(asset, cat, txs)) continue
                val units = PortfolioMetrics.totalUnits(asset, cat, txs)
                if (units <= 0) continue
                val inv = PortfolioMetrics.investedValue(asset, cat, txs)
                val curr = PortfolioMetrics.currentValue(asset, cat, txs)
                val invInr = PortfolioMetrics.investedValueInINR(asset, cat, txs, rate)
                val currInr = PortfolioMetrics.currentValueInINR(asset, cat, txs, rate)
                cInv += inv; cCurr += curr; cInvInr += invInr; cCurrInr += currInr
                aDrafts.add(AssetSnapDraft(asset.name, units, asset.currentPrice, inv, curr, invInr, currInr))
            }
            if (cat.isBankCategory) {
                for (bank in state.bankAccountsForCategory(cat.pk).filter { it.status != BankAccountStatus.ARCHIVED }) {
                    val bal = BankingCalculator.accountBalance(bank, state.transactionsForBankAccount(bank.pk)).toDouble()
                    val fds = state.fixedDepositsForAccount(bank.pk).filter { it.status.isOpen }
                    val fdVal = fds.sumOf { BankingCalculator.currentFDValue(it, state.interestTransactionsForFD(it.pk)).toDouble() }
                    val fdPrin = fds.sumOf { it.principalAmount.toDouble() }
                    val ccOut = state.creditCardsForAccount(bank.pk).filter { it.status != CreditCardStatus.CLOSED }
                        .sumOf { BankingCalculator.outstandingBalance(it, state.transactionsForCreditCard(it.pk)).toDouble() }
                    val inv = bal + fdPrin - ccOut
                    val curr = bal + fdVal - ccOut
                    cInv += inv; cCurr += curr; cInvInr += inv; cCurrInr += curr
                    aDrafts.add(AssetSnapDraft(state.displayTitleFor(bank), 1.0, curr, inv, curr, inv, curr))
                }
            }
            if (aDrafts.isNotEmpty() || cCurrInr > 0) {
                totalValInr += cCurrInr; totalInvInr += cInvInr
                catDrafts.add(CatSnapDraft(cat.name, cat.currencyCode, cInv, cCurr, rate, cInvInr, cCurrInr, aDrafts))
            }
        }

        // Uncategorized assets
        val uncatAssets = state.assets.filter { it.categoryPk == null }
        val uncatDrafts = uncatAssets.mapNotNull { asset ->
            val txs = state.transactionsForAsset(asset.pk)
            if (PortfolioMetrics.isSoldOff(asset, null, txs)) return@mapNotNull null
            val units = PortfolioMetrics.totalUnits(asset, null, txs)
            if (units <= 0) return@mapNotNull null
            val inv = PortfolioMetrics.investedValue(asset, null, txs)
            val curr = PortfolioMetrics.currentValue(asset, null, txs)
            AssetSnapDraft(asset.name, units, asset.currentPrice, inv, curr, inv, curr)
        }
        if (uncatDrafts.isNotEmpty()) {
            val inv = uncatDrafts.sumOf { it.inv }
            val curr = uncatDrafts.sumOf { it.curr }
            totalValInr += curr; totalInvInr += inv
            catDrafts.add(CatSnapDraft("Uncategorized", "INR", inv, curr, 1.0, inv, curr, uncatDrafts))
        }

        // Standalone bank accounts not linked to a bank category
        val linkedBankCatPks = state.categories.filter { it.isBankCategory }.map { it.pk }.toSet()
        val standaloneBanks = state.bankAccounts.filter { it.status != BankAccountStatus.ARCHIVED && (it.categoryPk == null || !linkedBankCatPks.contains(it.categoryPk)) }
        if (standaloneBanks.isNotEmpty()) {
            val bankDrafts = standaloneBanks.map { bank ->
                val bal = BankingCalculator.accountBalance(bank, state.transactionsForBankAccount(bank.pk)).toDouble()
                val fds = state.fixedDepositsForAccount(bank.pk).filter { it.status.isOpen }
                val fdVal = fds.sumOf { BankingCalculator.currentFDValue(it, state.interestTransactionsForFD(it.pk)).toDouble() }
                val fdPrin = fds.sumOf { it.principalAmount.toDouble() }
                val ccOut = state.creditCardsForAccount(bank.pk).filter { it.status != CreditCardStatus.CLOSED }
                    .sumOf { BankingCalculator.outstandingBalance(it, state.transactionsForCreditCard(it.pk)).toDouble() }
                val inv = bal + fdPrin - ccOut
                val curr = bal + fdVal - ccOut
                AssetSnapDraft(state.displayTitleFor(bank), 1.0, curr, inv, curr, inv, curr)
            }
            val inv = bankDrafts.sumOf { it.inv }
            val curr = bankDrafts.sumOf { it.curr }
            totalValInr += curr; totalInvInr += inv
            catDrafts.add(CatSnapDraft("Banking & Deposits", "INR", inv, curr, 1.0, inv, curr, bankDrafts))
        }

        store.inTransaction { db ->
            val pPk = store.insertRow(db, "PortfolioSnapshot", "ZPORTFOLIOSNAPSHOT", ContentValues().apply {
                putTimestamp("ZDATE", dateMillis)
                put("ZNOTE", note?.trim()?.takeIf { it.isNotEmpty() })
                put("ZTOTALVALUEINR", totalValInr)
                put("ZTOTALINVESTEDINR", totalInvInr)
            })
            for (c in catDrafts) {
                val cPk = store.insertRow(db, "CategorySnapshot", "ZCATEGORYSNAPSHOT", ContentValues().apply {
                    put("ZCATEGORYNAME", c.name)
                    put("ZCURRENCYCODE", c.currencyCode)
                    put("ZINVESTEDVALUE", c.inv)
                    put("ZCURRENTVALUE", c.curr)
                    put("ZEXCHANGERATETOINR", c.rate)
                    put("ZINVESTEDVALUEINR", c.invInr)
                    put("ZCURRENTVALUEINR", c.currInr)
                    put("ZPORTFOLIOSNAPSHOT", pPk)
                })
                for (a in c.assets) {
                    store.insertRow(db, "AssetSnapshot", "ZASSETSNAPSHOT", ContentValues().apply {
                        put("ZASSETNAME", a.name)
                        put("ZUNITS", a.units)
                        put("ZCURRENTPRICE", a.price)
                        put("ZINVESTEDVALUE", a.inv)
                        put("ZCURRENTVALUE", a.curr)
                        put("ZINVESTEDVALUEINR", a.invInr)
                        put("ZCURRENTVALUEINR", a.currInr)
                        put("ZCATEGORYSNAPSHOT", cPk)
                    })
                }
            }
        }
    }

    fun deletePortfolioSnapshot(snapshotPk: Long) {
        val state = store.state.value
        val catSnaps = state.categorySnapshotsFor(snapshotPk)
        store.inTransaction { db ->
            for (cs in catSnaps) {
                db.execSQL("DELETE FROM ZASSETSNAPSHOT WHERE ZCATEGORYSNAPSHOT = ?", arrayOf<Any>(cs.pk))
                store.deleteRow(db, "ZCATEGORYSNAPSHOT", cs.pk)
            }
            store.deleteRow(db, "ZPORTFOLIOSNAPSHOT", snapshotPk)
        }
    }
}
