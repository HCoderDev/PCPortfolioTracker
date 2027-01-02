package com.portfoliotracker.data

import android.database.sqlite.SQLiteDatabase

/**
 * Exact CoreData / SwiftData SQLite table definitions, entity numbers,
 * column migrations, and indexes for 1:1 DB compatibility with iOS PortfolioTracker.
 */
object SwiftDataSchema {
    data class EntitySpec(
        val entId: Int,
        val entityName: String,
        val tableName: String,
        val createSql: String,
        val requiredColumns: List<Pair<String, String>>,
        val indexSqls: List<String> = emptyList()
    )

    val entities: List<EntitySpec> = listOf(
        EntitySpec(
            entId = 1,
            entityName = "Asset",
            tableName = "ZASSET",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZASSET (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZCATEGORY INTEGER, ZCURRENTPRICE FLOAT, ZNAME VARCHAR,
                    ZSUBCATEGORY INTEGER, ZBROKER INTEGER, ZTAXCOUNTRYRAW VARCHAR, ZTAXASSETTYPERAW VARCHAR,
                    ZHOLDINGTYPERAW VARCHAR, ZVALUEANALYSIS INTEGER, ZDCFANALYSIS INTEGER,
                    ZISCOMPLETEDRAW INTEGER, ZINTERESTRATERAW FLOAT, ZPRINCIPALAMOUNTRAW FLOAT,
                    ZMATURITYDATERAW TIMESTAMP, ZPAYOUTFREQUENCYRAW VARCHAR, ZPREMIUMAMOUNTRAW FLOAT,
                    ZPREMIUMTERMYEARSRAW INTEGER, ZPOLICYNUMBERRAW VARCHAR, ZINSTITUTIONNAMERAW VARCHAR,
                    ZTARGETALLOCATIONRAW FLOAT, ZTICKERRAW VARCHAR, ZEXTERNALCMPSYMBOLRAW VARCHAR,
                    ZEXTERNALCMPDATERAW TIMESTAMP, ZCMPLASTRETRIEVEDATRAW TIMESTAMP,
                    ZLASTUPDATEDDATERAW TIMESTAMP, ZALIASESRAW VARCHAR
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZCATEGORY" to "INTEGER", "ZCURRENTPRICE" to "FLOAT", "ZNAME" to "VARCHAR",
                "ZSUBCATEGORY" to "INTEGER", "ZBROKER" to "INTEGER", "ZTAXCOUNTRYRAW" to "VARCHAR",
                "ZTAXASSETTYPERAW" to "VARCHAR", "ZHOLDINGTYPERAW" to "VARCHAR",
                "ZVALUEANALYSIS" to "INTEGER", "ZDCFANALYSIS" to "INTEGER",
                "ZISCOMPLETEDRAW" to "INTEGER", "ZINTERESTRATERAW" to "FLOAT",
                "ZPRINCIPALAMOUNTRAW" to "FLOAT", "ZMATURITYDATERAW" to "TIMESTAMP",
                "ZPAYOUTFREQUENCYRAW" to "VARCHAR", "ZPREMIUMAMOUNTRAW" to "FLOAT",
                "ZPREMIUMTERMYEARSRAW" to "INTEGER", "ZPOLICYNUMBERRAW" to "VARCHAR",
                "ZINSTITUTIONNAMERAW" to "VARCHAR", "ZTARGETALLOCATIONRAW" to "FLOAT",
                "ZTICKERRAW" to "VARCHAR", "ZEXTERNALCMPSYMBOLRAW" to "VARCHAR",
                "ZEXTERNALCMPDATERAW" to "TIMESTAMP", "ZCMPLASTRETRIEVEDATRAW" to "TIMESTAMP",
                "ZLASTUPDATEDDATERAW" to "TIMESTAMP", "ZALIASESRAW" to "VARCHAR"
            ),
            indexSqls = listOf(
                "CREATE INDEX IF NOT EXISTS ZASSET_ZCATEGORY_INDEX ON ZASSET (ZCATEGORY)",
                "CREATE INDEX IF NOT EXISTS ZASSET_ZSUBCATEGORY_INDEX ON ZASSET (ZSUBCATEGORY)",
                "CREATE INDEX IF NOT EXISTS ZASSET_ZBROKER_INDEX ON ZASSET (ZBROKER)",
                "CREATE INDEX IF NOT EXISTS ZASSET_ZVALUEANALYSIS_INDEX ON ZASSET (ZVALUEANALYSIS)",
                "CREATE INDEX IF NOT EXISTS ZASSET_ZDCFANALYSIS_INDEX ON ZASSET (ZDCFANALYSIS)"
            )
        ),
        EntitySpec(
            entId = 2,
            entityName = "AssetNote",
            tableName = "ZASSETNOTE",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZASSETNOTE (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZASSET INTEGER, ZCREATEDAT TIMESTAMP, ZDATE TIMESTAMP,
                    ZNOTEDESCRIPTION VARCHAR, ZTITLE VARCHAR
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZASSET" to "INTEGER", "ZCREATEDAT" to "TIMESTAMP", "ZDATE" to "TIMESTAMP",
                "ZNOTEDESCRIPTION" to "VARCHAR", "ZTITLE" to "VARCHAR"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZASSETNOTE_ZASSET_INDEX ON ZASSETNOTE (ZASSET)")
        ),
        EntitySpec(
            entId = 3,
            entityName = "AssetReminder",
            tableName = "ZASSETREMINDER",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZASSETREMINDER (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZISCOMPLETED INTEGER, ZASSET INTEGER, ZCREATEDAT TIMESTAMP,
                    ZEVENTDATE TIMESTAMP, ZNOTES VARCHAR, ZTITLE VARCHAR
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZISCOMPLETED" to "INTEGER", "ZASSET" to "INTEGER", "ZCREATEDAT" to "TIMESTAMP",
                "ZEVENTDATE" to "TIMESTAMP", "ZNOTES" to "VARCHAR", "ZTITLE" to "VARCHAR"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZASSETREMINDER_ZASSET_INDEX ON ZASSETREMINDER (ZASSET)")
        ),
        EntitySpec(
            entId = 4,
            entityName = "AssetSnapshot",
            tableName = "ZASSETSNAPSHOT",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZASSETSNAPSHOT (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZCATEGORYSNAPSHOT INTEGER, ZCURRENTPRICE FLOAT, ZCURRENTVALUE FLOAT,
                    ZCURRENTVALUEINR FLOAT, ZINVESTEDVALUE FLOAT, ZINVESTEDVALUEINR FLOAT,
                    ZUNITS FLOAT, ZASSETNAME VARCHAR
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZCATEGORYSNAPSHOT" to "INTEGER", "ZCURRENTPRICE" to "FLOAT",
                "ZCURRENTVALUE" to "FLOAT", "ZCURRENTVALUEINR" to "FLOAT",
                "ZINVESTEDVALUE" to "FLOAT", "ZINVESTEDVALUEINR" to "FLOAT",
                "ZUNITS" to "FLOAT", "ZASSETNAME" to "VARCHAR"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZASSETSNAPSHOT_ZCATEGORYSNAPSHOT_INDEX ON ZASSETSNAPSHOT (ZCATEGORYSNAPSHOT)")
        ),
        EntitySpec(
            entId = 5,
            entityName = "AssetTransaction",
            tableName = "ZASSETTRANSACTION",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZASSETTRANSACTION (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZASSET INTEGER, ZBROKER INTEGER, ZCREATEDAT TIMESTAMP, ZDATE TIMESTAMP,
                    ZINREXCHANGERATE FLOAT, ZPRICEPERUNIT FLOAT, ZUNITS FLOAT, ZTYPE VARCHAR,
                    ZRAWTYPERAW VARCHAR, ZNOTES VARCHAR, ZISREINVESTED INTEGER,
                    ZREINVESTEDINTOASSETNAME VARCHAR
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZASSET" to "INTEGER", "ZBROKER" to "INTEGER", "ZCREATEDAT" to "TIMESTAMP",
                "ZDATE" to "TIMESTAMP", "ZINREXCHANGERATE" to "FLOAT", "ZPRICEPERUNIT" to "FLOAT",
                "ZUNITS" to "FLOAT", "ZTYPE" to "VARCHAR", "ZRAWTYPERAW" to "VARCHAR",
                "ZNOTES" to "VARCHAR", "ZISREINVESTED" to "INTEGER",
                "ZREINVESTEDINTOASSETNAME" to "VARCHAR"
            ),
            indexSqls = listOf(
                "CREATE INDEX IF NOT EXISTS ZASSETTRANSACTION_ZASSET_INDEX ON ZASSETTRANSACTION (ZASSET)",
                "CREATE INDEX IF NOT EXISTS ZASSETTRANSACTION_ZBROKER_INDEX ON ZASSETTRANSACTION (ZBROKER)"
            )
        ),
        EntitySpec(
            entId = 6,
            entityName = "Broker",
            tableName = "ZBROKER",
            createSql = "CREATE TABLE IF NOT EXISTS ZBROKER ( Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER, ZNAME VARCHAR )",
            requiredColumns = listOf("ZNAME" to "VARCHAR")
        ),
        EntitySpec(
            entId = 7,
            entityName = "Category",
            tableName = "ZCATEGORY",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZCATEGORY (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZCURRENCYCODE VARCHAR, ZNAME VARCHAR, ZLASTINREXCHANGERATE FLOAT,
                    ZCONVERTTOINR INTEGER, ZISINDIVIDUALEQUITY INTEGER, ZTARGETALLOCATION FLOAT,
                    ZISBANK INTEGER, ZLTCGTHRESHOLDMONTHS INTEGER, ZPASSIVETRANSACTIONTYPESRAW VARCHAR,
                    ZCMPAUTOUPDATEENABLEDRAW INTEGER, ZCMPPROVIDERNAMERAW VARCHAR,
                    ZCMPBASEURLRAW VARCHAR, ZCMPHTTPMETHODRAW VARCHAR, ZCMPHEADERSJSONRAW VARCHAR,
                    ZCMPQUERYPARAMSJSONRAW VARCHAR, ZCMPSYMBOLPLACEHOLDERRAW VARCHAR,
                    ZCMPJSONPATHRAW VARCHAR, ZCMPDATEJSONPATHRAW VARCHAR,
                    ZCMPCURRENCYJSONPATHRAW VARCHAR, ZCMPDATEFORMATRAW VARCHAR,
                    ZCMPTIMEOUTSECONDSRAW INTEGER, ZCMPRETRYCOUNTRAW INTEGER
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZCURRENCYCODE" to "VARCHAR", "ZNAME" to "VARCHAR",
                "ZLASTINREXCHANGERATE" to "FLOAT", "ZCONVERTTOINR" to "INTEGER",
                "ZISINDIVIDUALEQUITY" to "INTEGER", "ZTARGETALLOCATION" to "FLOAT",
                "ZISBANK" to "INTEGER", "ZLTCGTHRESHOLDMONTHS" to "INTEGER",
                "ZPASSIVETRANSACTIONTYPESRAW" to "VARCHAR",
                "ZCMPAUTOUPDATEENABLEDRAW" to "INTEGER", "ZCMPPROVIDERNAMERAW" to "VARCHAR",
                "ZCMPBASEURLRAW" to "VARCHAR", "ZCMPHTTPMETHODRAW" to "VARCHAR",
                "ZCMPHEADERSJSONRAW" to "VARCHAR", "ZCMPQUERYPARAMSJSONRAW" to "VARCHAR",
                "ZCMPSYMBOLPLACEHOLDERRAW" to "VARCHAR", "ZCMPJSONPATHRAW" to "VARCHAR",
                "ZCMPDATEJSONPATHRAW" to "VARCHAR", "ZCMPCURRENCYJSONPATHRAW" to "VARCHAR",
                "ZCMPDATEFORMATRAW" to "VARCHAR", "ZCMPTIMEOUTSECONDSRAW" to "INTEGER",
                "ZCMPRETRYCOUNTRAW" to "INTEGER"
            )
        ),
        EntitySpec(
            entId = 8,
            entityName = "CategorySnapshot",
            tableName = "ZCATEGORYSNAPSHOT",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZCATEGORYSNAPSHOT (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZPORTFOLIOSNAPSHOT INTEGER, ZCURRENTVALUE FLOAT, ZCURRENTVALUEINR FLOAT,
                    ZEXCHANGERATETOINR FLOAT, ZINVESTEDVALUE FLOAT, ZINVESTEDVALUEINR FLOAT,
                    ZCATEGORYNAME VARCHAR, ZCURRENCYCODE VARCHAR
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZPORTFOLIOSNAPSHOT" to "INTEGER", "ZCURRENTVALUE" to "FLOAT",
                "ZCURRENTVALUEINR" to "FLOAT", "ZEXCHANGERATETOINR" to "FLOAT",
                "ZINVESTEDVALUE" to "FLOAT", "ZINVESTEDVALUEINR" to "FLOAT",
                "ZCATEGORYNAME" to "VARCHAR", "ZCURRENCYCODE" to "VARCHAR"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZCATEGORYSNAPSHOT_ZPORTFOLIOSNAPSHOT_INDEX ON ZCATEGORYSNAPSHOT (ZPORTFOLIOSNAPSHOT)")
        ),
        EntitySpec(
            entId = 9,
            entityName = "Currency",
            tableName = "ZCURRENCY",
            createSql = "CREATE TABLE IF NOT EXISTS ZCURRENCY ( Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER, ZISDEFAULT INTEGER, ZEXCHANGERATE FLOAT, ZCODE VARCHAR )",
            requiredColumns = listOf("ZISDEFAULT" to "INTEGER", "ZEXCHANGERATE" to "FLOAT", "ZCODE" to "VARCHAR")
        ),
        EntitySpec(
            entId = 10,
            entityName = "PortfolioSnapshot",
            tableName = "ZPORTFOLIOSNAPSHOT",
            createSql = "CREATE TABLE IF NOT EXISTS ZPORTFOLIOSNAPSHOT ( Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER, ZDATE TIMESTAMP, ZTOTALINVESTEDINR FLOAT, ZTOTALVALUEINR FLOAT, ZNOTE VARCHAR )",
            requiredColumns = listOf("ZDATE" to "TIMESTAMP", "ZTOTALINVESTEDINR" to "FLOAT", "ZTOTALVALUEINR" to "FLOAT", "ZNOTE" to "VARCHAR")
        ),
        EntitySpec(
            entId = 11,
            entityName = "StockDCFAnalysis",
            tableName = "ZSTOCKDCFANALYSIS",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZSTOCKDCFANALYSIS (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZASSET INTEGER, ZANALYSISDATE TIMESTAMP, ZCMP FLOAT,
                    ZDISCOUNTRATE FLOAT, ZGROWTHRATE FLOAT, ZSHARES FLOAT,
                    ZSTARTINGFCF FLOAT, ZTERMINALGROWTH FLOAT
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZASSET" to "INTEGER", "ZANALYSISDATE" to "TIMESTAMP", "ZCMP" to "FLOAT",
                "ZDISCOUNTRATE" to "FLOAT", "ZGROWTHRATE" to "FLOAT", "ZSHARES" to "FLOAT",
                "ZSTARTINGFCF" to "FLOAT", "ZTERMINALGROWTH" to "FLOAT"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZSTOCKDCFANALYSIS_ZASSET_INDEX ON ZSTOCKDCFANALYSIS (ZASSET)")
        ),
        EntitySpec(
            entId = 12,
            entityName = "StockValueAnalysis",
            tableName = "ZSTOCKVALUEANALYSIS",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZSTOCKVALUEANALYSIS (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZINVESTMENTPERIOD INTEGER, ZASSET INTEGER, ZANALYSISDATE TIMESTAMP,
                    ZBESTCASEPE FLOAT, ZBOOKVALUE FLOAT, ZCMP FLOAT,
                    ZCONSENSUSDIVPAYOUTRATIO FLOAT, ZCONSENSUSGROWTHRATE FLOAT,
                    ZDEBTTOEQUITY FLOAT, ZFREECASHFLOW FLOAT, ZFREECASHFLOWRATIO FLOAT,
                    ZINDUSTRYPE FLOAT, ZINTRINSICPE FLOAT, ZPRICETOSALES FLOAT,
                    ZDPSVALUESSTRING VARCHAR, ZEPSVALUESSTRING VARCHAR, ZINDUSTRY VARCHAR
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZINVESTMENTPERIOD" to "INTEGER", "ZASSET" to "INTEGER", "ZANALYSISDATE" to "TIMESTAMP",
                "ZBESTCASEPE" to "FLOAT", "ZBOOKVALUE" to "FLOAT", "ZCMP" to "FLOAT",
                "ZCONSENSUSDIVPAYOUTRATIO" to "FLOAT", "ZCONSENSUSGROWTHRATE" to "FLOAT",
                "ZDEBTTOEQUITY" to "FLOAT", "ZFREECASHFLOW" to "FLOAT", "ZFREECASHFLOWRATIO" to "FLOAT",
                "ZINDUSTRYPE" to "FLOAT", "ZINTRINSICPE" to "FLOAT", "ZPRICETOSALES" to "FLOAT",
                "ZDPSVALUESSTRING" to "VARCHAR", "ZEPSVALUESSTRING" to "VARCHAR", "ZINDUSTRY" to "VARCHAR"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZSTOCKVALUEANALYSIS_ZASSET_INDEX ON ZSTOCKVALUEANALYSIS (ZASSET)")
        ),
        EntitySpec(
            entId = 13,
            entityName = "SubCategory",
            tableName = "ZSUBCATEGORY",
            createSql = "CREATE TABLE IF NOT EXISTS ZSUBCATEGORY ( Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER, ZCATEGORY INTEGER, ZNAME VARCHAR, ZTARGETALLOCATIONRAW FLOAT )",
            requiredColumns = listOf("ZCATEGORY" to "INTEGER", "ZNAME" to "VARCHAR", "ZTARGETALLOCATIONRAW" to "FLOAT"),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZSUBCATEGORY_ZCATEGORY_INDEX ON ZSUBCATEGORY (ZCATEGORY)")
        ),
        EntitySpec(
            entId = 14,
            entityName = "User",
            tableName = "ZUSER",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZUSER (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZPASSWORDHASH VARCHAR, ZUSERNAME VARCHAR, ZTAXSLABRATERAW FLOAT,
                    ZBIRTHDATERAW VARCHAR, ZFIGOALRAW FLOAT, ZFIMONTHLYSIPRAW FLOAT,
                    ZFIRETURNRATERAW FLOAT, ZFIINFLATIONRATERAW FLOAT, ZFISWRRAW FLOAT
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZPASSWORDHASH" to "VARCHAR",
                "ZUSERNAME" to "VARCHAR",
                "ZTAXSLABRATERAW" to "FLOAT",
                "ZBIRTHDATERAW" to "VARCHAR",
                "ZFIGOALRAW" to "FLOAT",
                "ZFIMONTHLYSIPRAW" to "FLOAT",
                "ZFIRETURNRATERAW" to "FLOAT",
                "ZFIINFLATIONRATERAW" to "FLOAT",
                "ZFISWRRAW" to "FLOAT"
            )
        ),
        EntitySpec(
            entId = 15,
            entityName = "BuyDecisionHelper",
            tableName = "ZBUYDECISIONHELPER",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZBUYDECISIONHELPER (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZASSET INTEGER, ZACCUMULATEPRICE FLOAT, ZAVOIDPRICE FLOAT,
                    ZBUYPRICE FLOAT, ZCURRENTPRICE FLOAT, ZHOLDPRICE FLOAT,
                    ZSTRONGBUYPRICE FLOAT, ZUPDATEDAT TIMESTAMP, ZCURRENCYCODE VARCHAR,
                    ZNAME VARCHAR, ZNOTES VARCHAR, ZTICKER VARCHAR, ZID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZASSET" to "INTEGER", "ZACCUMULATEPRICE" to "FLOAT", "ZAVOIDPRICE" to "FLOAT",
                "ZBUYPRICE" to "FLOAT", "ZCURRENTPRICE" to "FLOAT", "ZHOLDPRICE" to "FLOAT",
                "ZSTRONGBUYPRICE" to "FLOAT", "ZUPDATEDAT" to "TIMESTAMP", "ZCURRENCYCODE" to "VARCHAR",
                "ZNAME" to "VARCHAR", "ZNOTES" to "VARCHAR", "ZTICKER" to "VARCHAR", "ZID" to "BLOB"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZBUYDECISIONHELPER_ZASSET_INDEX ON ZBUYDECISIONHELPER (ZASSET)")
        ),
        EntitySpec(
            entId = 16,
            entityName = "BankInstitution",
            tableName = "ZBANKINSTITUTION",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZBANKINSTITUTION (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZCREATEDAT TIMESTAMP, ZDEFAULTCOMPOUNDINGFREQUENCYRAW VARCHAR,
                    ZDEFAULTDAYCOUNTCONVENTIONRAW VARCHAR, ZNAME VARCHAR, ZNOTES VARCHAR,
                    ZSHORTCODE VARCHAR, ZID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZCREATEDAT" to "TIMESTAMP", "ZDEFAULTCOMPOUNDINGFREQUENCYRAW" to "VARCHAR",
                "ZDEFAULTDAYCOUNTCONVENTIONRAW" to "VARCHAR", "ZNAME" to "VARCHAR",
                "ZNOTES" to "VARCHAR", "ZSHORTCODE" to "VARCHAR", "ZID" to "BLOB"
            )
        ),
        EntitySpec(
            entId = 17,
            entityName = "BankAccount",
            tableName = "ZBANKACCOUNT",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZBANKACCOUNT (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZCATEGORY INTEGER, ZINSTITUTION INTEGER, ZISCASHINHAND INTEGER,
                    ZCREATEDAT TIMESTAMP, ZOPENINGBALANCEDATE TIMESTAMP, ZUPDATEDAT TIMESTAMP,
                    ZINTERESTRATE DECIMAL, ZOPENINGBALANCE DECIMAL,
                    ZACCOUNTHOLDER VARCHAR, ZACCOUNTNUMBER VARCHAR, ZACCOUNTTYPERAW VARCHAR,
                    ZBANKNAMESNAPSHOT VARCHAR, ZBRANCH VARCHAR, ZIFSC VARCHAR,
                    ZINTERESTCALCULATIONFREQUENCYRAW VARCHAR, ZINTERESTCREDITFREQUENCYRAW VARCHAR,
                    ZNICKNAME VARCHAR, ZNOTES VARCHAR, ZSTATUSRAW VARCHAR, ZID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZCATEGORY" to "INTEGER", "ZINSTITUTION" to "INTEGER", "ZISCASHINHAND" to "INTEGER",
                "ZCREATEDAT" to "TIMESTAMP", "ZOPENINGBALANCEDATE" to "TIMESTAMP", "ZUPDATEDAT" to "TIMESTAMP",
                "ZINTERESTRATE" to "DECIMAL", "ZOPENINGBALANCE" to "DECIMAL",
                "ZACCOUNTHOLDER" to "VARCHAR", "ZACCOUNTNUMBER" to "VARCHAR", "ZACCOUNTTYPERAW" to "VARCHAR",
                "ZBANKNAMESNAPSHOT" to "VARCHAR", "ZBRANCH" to "VARCHAR", "ZIFSC" to "VARCHAR",
                "ZINTERESTCALCULATIONFREQUENCYRAW" to "VARCHAR", "ZINTERESTCREDITFREQUENCYRAW" to "VARCHAR",
                "ZNICKNAME" to "VARCHAR", "ZNOTES" to "VARCHAR", "ZSTATUSRAW" to "VARCHAR", "ZID" to "BLOB"
            ),
            indexSqls = listOf(
                "CREATE INDEX IF NOT EXISTS ZBANKACCOUNT_ZCATEGORY_INDEX ON ZBANKACCOUNT (ZCATEGORY)",
                "CREATE INDEX IF NOT EXISTS ZBANKACCOUNT_ZINSTITUTION_INDEX ON ZBANKACCOUNT (ZINSTITUTION)"
            )
        ),
        EntitySpec(
            entId = 18,
            entityName = "BankTransaction",
            tableName = "ZBANKTRANSACTION",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZBANKTRANSACTION (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZACCOUNT INTEGER, ZCREATEDAT TIMESTAMP, ZTRANSACTIONDATE TIMESTAMP,
                    ZAMOUNT DECIMAL, ZAUDITLOG VARCHAR, ZENTRYSIDERAW VARCHAR,
                    ZIDEMPOTENCYKEY VARCHAR, ZLINKEDFDNAMESNAPSHOT VARCHAR, ZNOTES VARCHAR,
                    ZREFERENCENUMBER VARCHAR, ZTRANSACTIONTYPERAW VARCHAR, ZTXDESCRIPTION VARCHAR,
                    ZCOUNTERPARTYACCOUNTID BLOB, ZID BLOB, ZLINKEDCREDITCARDID BLOB,
                    ZLINKEDCREDITCARDTRANSACTIONID BLOB, ZLINKEDEXPENSEID BLOB,
                    ZLINKEDFDID BLOB, ZTRANSFERGROUPID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZACCOUNT" to "INTEGER", "ZCREATEDAT" to "TIMESTAMP", "ZTRANSACTIONDATE" to "TIMESTAMP",
                "ZAMOUNT" to "DECIMAL", "ZAUDITLOG" to "VARCHAR", "ZENTRYSIDERAW" to "VARCHAR",
                "ZIDEMPOTENCYKEY" to "VARCHAR", "ZLINKEDFDNAMESNAPSHOT" to "VARCHAR", "ZNOTES" to "VARCHAR",
                "ZREFERENCENUMBER" to "VARCHAR", "ZTRANSACTIONTYPERAW" to "VARCHAR", "ZTXDESCRIPTION" to "VARCHAR",
                "ZCOUNTERPARTYACCOUNTID" to "BLOB", "ZID" to "BLOB", "ZLINKEDCREDITCARDID" to "BLOB",
                "ZLINKEDCREDITCARDTRANSACTIONID" to "BLOB", "ZLINKEDEXPENSEID" to "BLOB",
                "ZLINKEDFDID" to "BLOB", "ZTRANSFERGROUPID" to "BLOB"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZBANKTRANSACTION_ZACCOUNT_INDEX ON ZBANKTRANSACTION (ZACCOUNT)")
        ),
        EntitySpec(
            entId = 19,
            entityName = "FixedDeposit",
            tableName = "ZFIXEDDEPOSIT",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZFIXEDDEPOSIT (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZDEDUCTFROMBANKBALANCE INTEGER, ZINSTALLMENTSPAIDCOUNT INTEGER,
                    ZTENUREDAYS INTEGER, ZTENUREMONTHS INTEGER, ZTENUREYEARS INTEGER,
                    ZTOTALINSTALLMENTSCOUNT INTEGER, ZBANKACCOUNT INTEGER,
                    ZBOOKINGDATE TIMESTAMP, ZCLOSEDAT TIMESTAMP, ZCREATEDAT TIMESTAMP,
                    ZMATURITYDATE TIMESTAMP, ZUPDATEDAT TIMESTAMP,
                    ZACTUALINTERESTEARNED DECIMAL, ZACTUALMATURITYAMOUNT DECIMAL,
                    ZBANKCONFIRMEDMATURITYAMOUNT DECIMAL, ZINTERESTRATE DECIMAL,
                    ZMONTHLYINSTALLMENT DECIMAL, ZPREMATUREPENALTYRATE DECIMAL,
                    ZPRINCIPALAMOUNT DECIMAL, ZPROJECTEDMATURITYAMOUNT DECIMAL,
                    ZTDSDEDUCTEDTOTAL DECIMAL, ZCALCULATIONCONVENTIONRAW VARCHAR,
                    ZCOMPOUNDINGFREQUENCYRAW VARCHAR, ZDEPOSITKINDRAW VARCHAR,
                    ZFDNAME VARCHAR, ZFDNUMBER VARCHAR, ZINTERESTTYPERAW VARCHAR,
                    ZNOMINEE VARCHAR, ZNOTES VARCHAR, ZPAYOUTFREQUENCYRAW VARCHAR,
                    ZSTATUSRAW VARCHAR, ZID BLOB, ZPARENTFDID BLOB, ZRENEWEDTOFDID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZDEDUCTFROMBANKBALANCE" to "INTEGER", "ZINSTALLMENTSPAIDCOUNT" to "INTEGER",
                "ZTENUREDAYS" to "INTEGER", "ZTENUREMONTHS" to "INTEGER", "ZTENUREYEARS" to "INTEGER",
                "ZTOTALINSTALLMENTSCOUNT" to "INTEGER", "ZBANKACCOUNT" to "INTEGER",
                "ZBOOKINGDATE" to "TIMESTAMP", "ZCLOSEDAT" to "TIMESTAMP", "ZCREATEDAT" to "TIMESTAMP",
                "ZMATURITYDATE" to "TIMESTAMP", "ZUPDATEDAT" to "TIMESTAMP",
                "ZACTUALINTERESTEARNED" to "DECIMAL", "ZACTUALMATURITYAMOUNT" to "DECIMAL",
                "ZBANKCONFIRMEDMATURITYAMOUNT" to "DECIMAL", "ZINTERESTRATE" to "DECIMAL",
                "ZMONTHLYINSTALLMENT" to "DECIMAL", "ZPREMATUREPENALTYRATE" to "DECIMAL",
                "ZPRINCIPALAMOUNT" to "DECIMAL", "ZPROJECTEDMATURITYAMOUNT" to "DECIMAL",
                "ZTDSDEDUCTEDTOTAL" to "DECIMAL", "ZCALCULATIONCONVENTIONRAW" to "VARCHAR",
                "ZCOMPOUNDINGFREQUENCYRAW" to "VARCHAR", "ZDEPOSITKINDRAW" to "VARCHAR",
                "ZFDNAME" to "VARCHAR", "ZFDNUMBER" to "VARCHAR", "ZINTERESTTYPERAW" to "VARCHAR",
                "ZNOMINEE" to "VARCHAR", "ZNOTES" to "VARCHAR", "ZPAYOUTFREQUENCYRAW" to "VARCHAR",
                "ZSTATUSRAW" to "VARCHAR", "ZID" to "BLOB", "ZPARENTFDID" to "BLOB", "ZRENEWEDTOFDID" to "BLOB"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZFIXEDDEPOSIT_ZBANKACCOUNT_INDEX ON ZFIXEDDEPOSIT (ZBANKACCOUNT)")
        ),
        EntitySpec(
            entId = 20,
            entityName = "FDInterestTransaction",
            tableName = "ZFDINTERESTTRANSACTION",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZFDINTERESTTRANSACTION (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZCREDITEDTOBANKACCOUNT INTEGER, ZISAUTOGENERATED INTEGER,
                    ZFIXEDDEPOSIT INTEGER, ZCREATEDAT TIMESTAMP, ZCREDITDATE TIMESTAMP,
                    ZGROSSINTEREST DECIMAL, ZNETINTEREST DECIMAL, ZTDSAMOUNT DECIMAL,
                    ZFINANCIALYEAR VARCHAR, ZINTERESTKINDRAW VARCHAR, ZNOTES VARCHAR,
                    ZSCHEDULEPERIODKEY VARCHAR, ZID BLOB, ZLINKEDBANKTRANSACTIONID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZCREDITEDTOBANKACCOUNT" to "INTEGER", "ZISAUTOGENERATED" to "INTEGER",
                "ZFIXEDDEPOSIT" to "INTEGER", "ZCREATEDAT" to "TIMESTAMP", "ZCREDITDATE" to "TIMESTAMP",
                "ZGROSSINTEREST" to "DECIMAL", "ZNETINTEREST" to "DECIMAL", "ZTDSAMOUNT" to "DECIMAL",
                "ZFINANCIALYEAR" to "VARCHAR", "ZINTERESTKINDRAW" to "VARCHAR", "ZNOTES" to "VARCHAR",
                "ZSCHEDULEPERIODKEY" to "VARCHAR", "ZID" to "BLOB", "ZLINKEDBANKTRANSACTIONID" to "BLOB"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZFDINTERESTTRANSACTION_ZFIXEDDEPOSIT_INDEX ON ZFDINTERESTTRANSACTION (ZFIXEDDEPOSIT)")
        ),
        EntitySpec(
            entId = 21,
            entityName = "FDMaturityInstruction",
            tableName = "ZFDMATURITYINSTRUCTION",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZFDMATURITYINSTRUCTION (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZISPREMATURE INTEGER, ZFIXEDDEPOSIT INTEGER,
                    ZCREATEDAT TIMESTAMP, ZEXECUTIONDATE TIMESTAMP,
                    ZAMOUNTCREDITEDTOBANK DECIMAL, ZAMOUNTREINVESTED DECIMAL,
                    ZINTERESTAMOUNT DECIMAL, ZPENALTYAPPLIED DECIMAL,
                    ZPRINCIPALAMOUNT DECIMAL, ZTDSAMOUNT DECIMAL, ZTOTALMATURITYAMOUNT DECIMAL,
                    ZEXECUTIONSTATUSRAW VARCHAR, ZIDEMPOTENCYKEY VARCHAR,
                    ZINSTRUCTIONTYPERAW VARCHAR, ZNOTES VARCHAR,
                    ZID BLOB, ZTARGETNEWFDID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZISPREMATURE" to "INTEGER", "ZFIXEDDEPOSIT" to "INTEGER",
                "ZCREATEDAT" to "TIMESTAMP", "ZEXECUTIONDATE" to "TIMESTAMP",
                "ZAMOUNTCREDITEDTOBANK" to "DECIMAL", "ZAMOUNTREINVESTED" to "DECIMAL",
                "ZINTERESTAMOUNT" to "DECIMAL", "ZPENALTYAPPLIED" to "DECIMAL",
                "ZPRINCIPALAMOUNT" to "DECIMAL", "ZTDSAMOUNT" to "DECIMAL",
                "ZTOTALMATURITYAMOUNT" to "DECIMAL", "ZEXECUTIONSTATUSRAW" to "VARCHAR",
                "ZIDEMPOTENCYKEY" to "VARCHAR", "ZINSTRUCTIONTYPERAW" to "VARCHAR",
                "ZNOTES" to "VARCHAR", "ZID" to "BLOB", "ZTARGETNEWFDID" to "BLOB"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZFDMATURITYINSTRUCTION_ZFIXEDDEPOSIT_INDEX ON ZFDMATURITYINSTRUCTION (ZFIXEDDEPOSIT)")
        ),
        EntitySpec(
            entId = 22,
            entityName = "FDRenewalHistory",
            tableName = "ZFDRENEWALHISTORY",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZFDRENEWALHISTORY (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZSOURCEFD INTEGER, ZCREATEDAT TIMESTAMP, ZRENEWALDATE TIMESTAMP,
                    ZINTERESTEARNED DECIMAL, ZINTERESTPAIDOUT DECIMAL,
                    ZNEWINTERESTRATE DECIMAL, ZNEWPRINCIPAL DECIMAL,
                    ZPREVIOUSPRINCIPAL DECIMAL, ZTDSDEDUCTED DECIMAL,
                    ZNEWTENURESUMMARY VARCHAR, ZNOTES VARCHAR, ZRENEWALTYPERAW VARCHAR,
                    ZID BLOB, ZRENEWEDFDID BLOB, ZROOTFDID BLOB, ZSOURCEFDID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZSOURCEFD" to "INTEGER", "ZCREATEDAT" to "TIMESTAMP", "ZRENEWALDATE" to "TIMESTAMP",
                "ZINTERESTEARNED" to "DECIMAL", "ZINTERESTPAIDOUT" to "DECIMAL",
                "ZNEWINTERESTRATE" to "DECIMAL", "ZNEWPRINCIPAL" to "DECIMAL",
                "ZPREVIOUSPRINCIPAL" to "DECIMAL", "ZTDSDEDUCTED" to "DECIMAL",
                "ZNEWTENURESUMMARY" to "VARCHAR", "ZNOTES" to "VARCHAR",
                "ZRENEWALTYPERAW" to "VARCHAR", "ZID" to "BLOB", "ZRENEWEDFDID" to "BLOB",
                "ZROOTFDID" to "BLOB", "ZSOURCEFDID" to "BLOB"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZFDRENEWALHISTORY_ZSOURCEFD_INDEX ON ZFDRENEWALHISTORY (ZSOURCEFD)")
        ),
        EntitySpec(
            entId = 23,
            entityName = "PassiveIncomeEntry",
            tableName = "ZPASSIVEINCOMEENTRY",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZPASSIVEINCOMEENTRY (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZBANKACCOUNT INTEGER, ZCREATEDAT TIMESTAMP, ZCREDITDATE TIMESTAMP,
                    ZGROSSAMOUNT DECIMAL, ZNETAMOUNT DECIMAL, ZTDSAMOUNT DECIMAL,
                    ZBANKNAME VARCHAR, ZFINANCIALYEAR VARCHAR, ZIDEMPOTENCYKEY VARCHAR,
                    ZINCOMESOURCERAW VARCHAR, ZINCOMETYPERAW VARCHAR,
                    ZLINKEDFDNAMESNAPSHOT VARCHAR, ZNOTES VARCHAR,
                    ZID BLOB, ZLINKEDBANKTRANSACTIONID BLOB, ZLINKEDFDID BLOB, ZLINKEDFDINTERESTID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZBANKACCOUNT" to "INTEGER", "ZCREATEDAT" to "TIMESTAMP", "ZCREDITDATE" to "TIMESTAMP",
                "ZGROSSAMOUNT" to "DECIMAL", "ZNETAMOUNT" to "DECIMAL", "ZTDSAMOUNT" to "DECIMAL",
                "ZBANKNAME" to "VARCHAR", "ZFINANCIALYEAR" to "VARCHAR", "ZIDEMPOTENCYKEY" to "VARCHAR",
                "ZINCOMESOURCERAW" to "VARCHAR", "ZINCOMETYPERAW" to "VARCHAR",
                "ZLINKEDFDNAMESNAPSHOT" to "VARCHAR", "ZNOTES" to "VARCHAR",
                "ZID" to "BLOB", "ZLINKEDBANKTRANSACTIONID" to "BLOB",
                "ZLINKEDFDID" to "BLOB", "ZLINKEDFDINTERESTID" to "BLOB"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZPASSIVEINCOMEENTRY_ZBANKACCOUNT_INDEX ON ZPASSIVEINCOMEENTRY (ZBANKACCOUNT)")
        ),
        EntitySpec(
            entId = 24,
            entityName = "ExpenseCategory",
            tableName = "ZEXPENSECATEGORY",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZEXPENSECATEGORY (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZISARCHIVED INTEGER, ZCREATEDAT TIMESTAMP, ZMONTHLYBUDGET DECIMAL,
                    ZCOLORHEX VARCHAR, ZICONNAME VARCHAR, ZNAME VARCHAR, ZNOTES VARCHAR, ZID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZISARCHIVED" to "INTEGER", "ZCREATEDAT" to "TIMESTAMP", "ZMONTHLYBUDGET" to "DECIMAL",
                "ZCOLORHEX" to "VARCHAR", "ZICONNAME" to "VARCHAR", "ZNAME" to "VARCHAR",
                "ZNOTES" to "VARCHAR", "ZID" to "BLOB"
            )
        ),
        EntitySpec(
            entId = 25,
            entityName = "ExpenseEntry",
            tableName = "ZEXPENSEENTRY",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZEXPENSEENTRY (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZEXPENSECATEGORY INTEGER, ZCREATEDAT TIMESTAMP, ZEXPENSEDATE TIMESTAMP,
                    ZAMOUNT DECIMAL, ZMERCHANT VARCHAR, ZNOTES VARCHAR,
                    ZPAYMENTSOURCERAW VARCHAR, ZSOURCELABELSNAPSHOT VARCHAR, ZTITLE VARCHAR,
                    ZID BLOB, ZLINKEDBANKACCOUNTID BLOB, ZLINKEDBANKTRANSACTIONID BLOB,
                    ZLINKEDCREDITCARDID BLOB, ZLINKEDCREDITCARDTRANSACTIONID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZEXPENSECATEGORY" to "INTEGER", "ZCREATEDAT" to "TIMESTAMP", "ZEXPENSEDATE" to "TIMESTAMP",
                "ZAMOUNT" to "DECIMAL", "ZMERCHANT" to "VARCHAR", "ZNOTES" to "VARCHAR",
                "ZPAYMENTSOURCERAW" to "VARCHAR", "ZSOURCELABELSNAPSHOT" to "VARCHAR", "ZTITLE" to "VARCHAR",
                "ZID" to "BLOB", "ZLINKEDBANKACCOUNTID" to "BLOB", "ZLINKEDBANKTRANSACTIONID" to "BLOB",
                "ZLINKEDCREDITCARDID" to "BLOB", "ZLINKEDCREDITCARDTRANSACTIONID" to "BLOB"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZEXPENSEENTRY_ZEXPENSECATEGORY_INDEX ON ZEXPENSEENTRY (ZEXPENSECATEGORY)")
        ),
        EntitySpec(
            entId = 26,
            entityName = "CreditCard",
            tableName = "ZCREDITCARD",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZCREDITCARD (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZBILLINGCYCLEDAY INTEGER, ZPAYMENTDUEDAY INTEGER, ZBANKACCOUNT INTEGER,
                    ZCREATEDAT TIMESTAMP, ZOPENINGDATE TIMESTAMP, ZUPDATEDAT TIMESTAMP,
                    ZCREDITLIMIT DECIMAL, ZOPENINGOUTSTANDING DECIMAL,
                    ZCARDNAME VARCHAR, ZLASTFOURDIGITS VARCHAR, ZNOTES VARCHAR, ZSTATUSRAW VARCHAR, ZID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZBILLINGCYCLEDAY" to "INTEGER", "ZPAYMENTDUEDAY" to "INTEGER", "ZBANKACCOUNT" to "INTEGER",
                "ZCREATEDAT" to "TIMESTAMP", "ZOPENINGDATE" to "TIMESTAMP", "ZUPDATEDAT" to "TIMESTAMP",
                "ZCREDITLIMIT" to "DECIMAL", "ZOPENINGOUTSTANDING" to "DECIMAL",
                "ZCARDNAME" to "VARCHAR", "ZLASTFOURDIGITS" to "VARCHAR",
                "ZNOTES" to "VARCHAR", "ZSTATUSRAW" to "VARCHAR", "ZID" to "BLOB"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZCREDITCARD_ZBANKACCOUNT_INDEX ON ZCREDITCARD (ZBANKACCOUNT)")
        ),
        EntitySpec(
            entId = 27,
            entityName = "CreditCardTransaction",
            tableName = "ZCREDITCARDTRANSACTION",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZCREDITCARDTRANSACTION (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZISMARKEDASEXPENSE INTEGER, ZCREDITCARD INTEGER,
                    ZCREATEDAT TIMESTAMP, ZTRANSACTIONDATE TIMESTAMP,
                    ZAMOUNT DECIMAL, ZMERCHANT VARCHAR, ZNOTES VARCHAR,
                    ZREFERENCENUMBER VARCHAR, ZTRANSACTIONTYPERAW VARCHAR, ZTXDESCRIPTION VARCHAR,
                    ZID BLOB, ZLINKEDBANKACCOUNTID BLOB, ZLINKEDBANKTRANSACTIONID BLOB, ZLINKEDEXPENSEID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZISMARKEDASEXPENSE" to "INTEGER", "ZCREDITCARD" to "INTEGER",
                "ZCREATEDAT" to "TIMESTAMP", "ZTRANSACTIONDATE" to "TIMESTAMP",
                "ZAMOUNT" to "DECIMAL", "ZMERCHANT" to "VARCHAR", "ZNOTES" to "VARCHAR",
                "ZREFERENCENUMBER" to "VARCHAR", "ZTRANSACTIONTYPERAW" to "VARCHAR",
                "ZTXDESCRIPTION" to "VARCHAR", "ZID" to "BLOB",
                "ZLINKEDBANKACCOUNTID" to "BLOB", "ZLINKEDBANKTRANSACTIONID" to "BLOB", "ZLINKEDEXPENSEID" to "BLOB"
            ),
            indexSqls = listOf("CREATE INDEX IF NOT EXISTS ZCREDITCARDTRANSACTION_ZCREDITCARD_INDEX ON ZCREDITCARDTRANSACTION (ZCREDITCARD)")
        ),
        EntitySpec(
            entId = 28,
            entityName = "AppIdeaNote",
            tableName = "ZAPPIDEANOTE",
            createSql = """
                CREATE TABLE IF NOT EXISTS ZAPPIDEANOTE (
                    Z_PK INTEGER PRIMARY KEY, Z_ENT INTEGER, Z_OPT INTEGER,
                    ZISPINNED INTEGER,
                    ZCREATEDAT TIMESTAMP, ZIMPLEMENTEDAT TIMESTAMP, ZUPDATEDAT TIMESTAMP,
                    ZAREA VARCHAR, ZDETAILS VARCHAR, ZPRIORITYRAW VARCHAR, ZSTATUSRAW VARCHAR, ZTITLE VARCHAR,
                    ZID BLOB
                )
            """.trimIndent(),
            requiredColumns = listOf(
                "ZISPINNED" to "INTEGER",
                "ZCREATEDAT" to "TIMESTAMP", "ZIMPLEMENTEDAT" to "TIMESTAMP", "ZUPDATEDAT" to "TIMESTAMP",
                "ZAREA" to "VARCHAR", "ZDETAILS" to "VARCHAR", "ZPRIORITYRAW" to "VARCHAR",
                "ZSTATUSRAW" to "VARCHAR", "ZTITLE" to "VARCHAR", "ZID" to "BLOB"
            ),
            indexSqls = listOf(
                "CREATE INDEX IF NOT EXISTS ZAPPIDEANOTE_ZUPDATEDAT_INDEX ON ZAPPIDEANOTE (ZUPDATEDAT)",
                "CREATE INDEX IF NOT EXISTS ZAPPIDEANOTE_ZSTATUSRAW_INDEX ON ZAPPIDEANOTE (ZSTATUSRAW)"
            )
        )
    )

    val entitiesByName: Map<String, EntitySpec> = entities.associateBy { it.entityName }

    fun ensureSchemaAndMigrate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS Z_PRIMARYKEY (Z_ENT INTEGER PRIMARY KEY, Z_NAME VARCHAR, Z_SUPER INTEGER, Z_MAX INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS Z_METADATA (Z_VERSION INTEGER PRIMARY KEY, Z_UUID VARCHAR(255), Z_PLIST BLOB)")
        db.execSQL("CREATE TABLE IF NOT EXISTS Z_MODELCACHE (Z_CONTENT BLOB)")

        val existingEnts = mutableMapOf<String, Int>()
        db.rawQuery("SELECT Z_ENT, Z_NAME FROM Z_PRIMARYKEY", null).use { c ->
            while (c.moveToNext()) {
                val ent = c.getInt(0)
                val name = c.getString(1) ?: continue
                existingEnts[name] = ent
            }
        }
        var maxAssignedEnt = existingEnts.values.maxOrNull() ?: 0

        for (spec in entities) {
            db.execSQL(spec.createSql)
            val existingCols = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(${spec.tableName})", null).use { c ->
                val nameIdx = c.getColumnIndex("name")
                while (c.moveToNext()) {
                    if (nameIdx >= 0) existingCols.add(c.getString(nameIdx).uppercase())
                }
            }
            for ((colName, colType) in spec.requiredColumns) {
                if (!existingCols.contains(colName.uppercase())) {
                    db.execSQL("ALTER TABLE ${spec.tableName} ADD COLUMN $colName $colType")
                }
            }
            for (idxSql in spec.indexSqls) {
                db.execSQL(idxSql)
            }

            if (!existingEnts.containsKey(spec.entityName)) {
                val candidateEnt = if (!existingEnts.values.contains(spec.entId)) spec.entId else ++maxAssignedEnt
                if (candidateEnt > maxAssignedEnt) maxAssignedEnt = candidateEnt
                var tableMaxPk = 0L
                db.rawQuery("SELECT COALESCE(MAX(Z_PK), 0) FROM ${spec.tableName}", null).use { mc ->
                    if (mc.moveToFirst()) tableMaxPk = mc.getLong(0)
                }
                db.execSQL(
                    "INSERT INTO Z_PRIMARYKEY (Z_ENT, Z_NAME, Z_SUPER, Z_MAX) VALUES (?, ?, 0, ?)",
                    arrayOf<Any>(candidateEnt, spec.entityName, tableMaxPk)
                )
                existingEnts[spec.entityName] = candidateEnt
            } else {
                // Ensure Z_MAX >= MAX(Z_PK)
                var tableMaxPk = 0L
                db.rawQuery("SELECT COALESCE(MAX(Z_PK), 0) FROM ${spec.tableName}", null).use { mc ->
                    if (mc.moveToFirst()) tableMaxPk = mc.getLong(0)
                }
                db.execSQL(
                    "UPDATE Z_PRIMARYKEY SET Z_MAX = MAX(COALESCE(Z_MAX, 0), ?) WHERE Z_NAME = ?",
                    arrayOf<Any>(tableMaxPk, spec.entityName)
                )
            }
        }
    }
}
