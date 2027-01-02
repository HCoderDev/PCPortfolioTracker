package com.portfoliotracker

import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import com.portfoliotracker.data.AppPreferences
import com.portfoliotracker.data.PortfolioState
import com.portfoliotracker.domain.ImportMode
import com.portfoliotracker.ui.PortfolioViewModel
import com.portfoliotracker.ui.screens.*
import com.portfoliotracker.ui.theme.PortfolioTrackerTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val vm: PortfolioViewModel = viewModel()
            val state by vm.state.collectAsState()
            val prefs by vm.prefs.collectAsState()

            var showSplash by remember { mutableStateOf(true) }
            LaunchedEffect(Unit) {
                delay(1200)
                showSplash = false
            }

            PortfolioTrackerTheme(colorSchemeOption = prefs.colorSchemeOption) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (!showSplash) {
                            if (state.users.isEmpty()) {
                                LoginView { username, password ->
                                    vm.portfolioService.loginOrRegister(username, password)
                                }
                            } else {
                                MainPortfolioScaffold(vm = vm, state = state, prefs = prefs)
                            }
                        }
                        AnimatedVisibility(
                            visible = showSplash,
                            enter = fadeIn(tween(150)),
                            exit = fadeOut(tween(500))
                        ) {
                            SplashScreenView()
                        }
                    }
                }
            }
        }
    }
}

private object Routes {
    const val DASHBOARD = "dashboard"
    const val BANKING = "banking"
    const val EXPENSES = "expenses"
    const val ASSETS = "assets"
    const val CATEGORIES = "categories"
    const val FLOWS = "flows"
    const val BUY_DECISION_HELPER = "buyDecisionHelper"
    const val PASSIVE_INCOME = "passiveIncome"
    const val REMINDERS = "reminders"
    const val IMPORT_WIZARD = "importWizard?catPk={catPk}&mode={mode}"
    const val REBALANCER = "rebalancer"
    const val TAX_PLANNER = "taxPlanner"
    const val FI_TRACKER = "fiTracker"
    const val APP_IDEAS = "appIdeas"
    const val BROKERS = "brokers"
    const val CURRENCIES = "currencies"
    const val MORE_TOOLS = "moreTools"
    const val BULK_PRICE_UPDATE = "bulkPriceUpdate"
    const val BULK_EXCHANGE_RATE = "bulkExchangeRate"
    const val STOCK_SPLIT_MERGE = "stockSplitMerge"
    const val COMPANY_MERGER = "companyMerger"
    const val SNAPSHOTS = "snapshots"
    const val EXPORT_CSV = "exportCsv"
    const val ALL_NOTES = "allNotes"
    const val CMP_DIAGNOSTICS = "cmpDiagnostics"
    const val CATEGORY_DETAIL = "categoryDetail/{pk}"
    const val ASSET_DETAIL = "assetDetail/{pk}"
    const val BANK_ACCOUNT_DETAIL = "bankAccountDetail/{pk}"
    const val BANK_STATEMENT_IMPORT = "bankStatementImport/{pk}"
    const val BANK_STATEMENT_EXPORT = "bankStatementExport/{pk}"
    const val FIXED_DEPOSIT_DETAIL = "fixedDepositDetail/{pk}"
    const val CREDIT_CARD_DETAIL = "creditCardDetail/{pk}"
    const val SNAPSHOT_DETAIL = "snapshotDetail/{pk}"

    fun importWizard(catPk: Long? = null, mode: ImportMode = ImportMode.TRANSACTIONS): String =
        "importWizard?catPk=${catPk ?: -1L}&mode=${mode.name}"
}

private fun NavigationItem.toRoute(): String = when (this) {
    NavigationItem.DASHBOARD -> Routes.DASHBOARD
    NavigationItem.BANKING -> Routes.BANKING
    NavigationItem.EXPENSES -> Routes.EXPENSES
    NavigationItem.ASSETS -> Routes.ASSETS
    NavigationItem.CATEGORIES -> Routes.CATEGORIES
    NavigationItem.FLOWS -> Routes.FLOWS
    NavigationItem.BUY_DECISION_HELPER -> Routes.BUY_DECISION_HELPER
    NavigationItem.PASSIVE_INCOME -> Routes.PASSIVE_INCOME
    NavigationItem.REMINDERS -> Routes.REMINDERS
    NavigationItem.IMPORT_WIZARD -> Routes.importWizard()
    NavigationItem.REBALANCER -> Routes.REBALANCER
    NavigationItem.TAX_PLANNER -> Routes.TAX_PLANNER
    NavigationItem.FI_TRACKER -> Routes.FI_TRACKER
    NavigationItem.APP_IDEAS -> Routes.APP_IDEAS
    NavigationItem.BROKERS -> Routes.BROKERS
    NavigationItem.CURRENCIES -> Routes.CURRENCIES
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainPortfolioScaffold(
    vm: PortfolioViewModel,
    state: PortfolioState,
    prefs: AppPreferences
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: Routes.DASHBOARD

    var showLayoutSettings by remember { mutableStateOf(false) }
    var showTargetAllocation by remember { mutableStateOf(false) }
    var showSubCategoryAllocation by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var pendingRestoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingReplaceUri by remember { mutableStateOf<Uri?>(null) }

    val exportDbLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            val bytes = vm.exportDatabaseBytes()
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: error("Could not open destination stream")
            Toast.makeText(context, "Database backup exported successfully.", Toast.LENGTH_LONG).show()
        }.onFailure {
            Toast.makeText(context, "Export failed: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    val importDbLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Could not read selected file")
            if (bytes.size < 100 || !bytes.copyOfRange(0, 15).toString(Charsets.UTF_8).startsWith("SQLite format 3")) {
                error("Selected file is not a valid SQLite database backup.")
            }
            pendingRestoreBytes = bytes
        }.onFailure {
            Toast.makeText(context, "Import error: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    val replaceDbLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) pendingReplaceUri = uri
    }

    val selectedNavItem = remember(currentRoute) {
        when {
            currentRoute.startsWith(Routes.BANKING) || currentRoute.startsWith("bankAccountDetail") ||
                currentRoute.startsWith("bankStatementImport") || currentRoute.startsWith("bankStatementExport") ||
                currentRoute.startsWith("fixedDepositDetail") || currentRoute.startsWith("creditCardDetail") -> NavigationItem.BANKING
            currentRoute.startsWith(Routes.EXPENSES) -> NavigationItem.EXPENSES
            currentRoute.startsWith(Routes.ASSETS) || currentRoute.startsWith("assetDetail") -> NavigationItem.ASSETS
            currentRoute.startsWith(Routes.CATEGORIES) || currentRoute.startsWith("categoryDetail") -> NavigationItem.CATEGORIES
            currentRoute.startsWith(Routes.FLOWS) -> NavigationItem.FLOWS
            currentRoute.startsWith(Routes.BUY_DECISION_HELPER) -> NavigationItem.BUY_DECISION_HELPER
            currentRoute.startsWith(Routes.PASSIVE_INCOME) -> NavigationItem.PASSIVE_INCOME
            currentRoute.startsWith(Routes.REMINDERS) -> NavigationItem.REMINDERS
            currentRoute.startsWith("importWizard") -> NavigationItem.IMPORT_WIZARD
            currentRoute.startsWith(Routes.REBALANCER) -> NavigationItem.REBALANCER
            currentRoute.startsWith(Routes.TAX_PLANNER) -> NavigationItem.TAX_PLANNER
            currentRoute.startsWith(Routes.FI_TRACKER) -> NavigationItem.FI_TRACKER
            currentRoute.startsWith(Routes.APP_IDEAS) -> NavigationItem.APP_IDEAS
            currentRoute.startsWith(Routes.BROKERS) -> NavigationItem.BROKERS
            currentRoute.startsWith(Routes.CURRENCIES) -> NavigationItem.CURRENCIES
            else -> NavigationItem.DASHBOARD
        }
    }

    val topLevelRoutes = setOf(
        Routes.DASHBOARD, Routes.BANKING, Routes.EXPENSES, Routes.ASSETS, Routes.CATEGORIES,
        Routes.FLOWS, Routes.BUY_DECISION_HELPER, Routes.PASSIVE_INCOME, Routes.REMINDERS,
        Routes.REBALANCER, Routes.TAX_PLANNER, Routes.FI_TRACKER, Routes.APP_IDEAS, Routes.BROKERS, Routes.CURRENCIES
    )
    val isDetailScreen = currentRoute !in topLevelRoutes && !currentRoute.startsWith("importWizard")

    val topTitle = when {
        currentRoute.startsWith("categoryDetail") -> {
            val pk = backStackEntry?.arguments?.getLong("pk") ?: -1L
            state.categoriesByPk[pk]?.name ?: "Category"
        }
        currentRoute.startsWith("assetDetail") -> {
            val pk = backStackEntry?.arguments?.getLong("pk") ?: -1L
            state.assetsByPk[pk]?.name ?: "Asset"
        }
        currentRoute.startsWith("bankAccountDetail") -> {
            val pk = backStackEntry?.arguments?.getLong("pk") ?: -1L
            state.bankAccountsByPk[pk]?.let { state.displayTitleFor(it) } ?: "Bank Account"
        }
        currentRoute.startsWith("bankStatementImport") -> "Import Bank Statement"
        currentRoute.startsWith("bankStatementExport") -> "Export Bank Statement"
        currentRoute.startsWith("fixedDepositDetail") -> {
            val pk = backStackEntry?.arguments?.getLong("pk") ?: -1L
            state.fixedDepositsByPk[pk]?.displayName() ?: "Fixed Deposit"
        }
        currentRoute.startsWith("creditCardDetail") -> {
            val pk = backStackEntry?.arguments?.getLong("pk") ?: -1L
            state.creditCardsByPk[pk]?.displayTitle() ?: "Credit Card"
        }
        currentRoute.startsWith("snapshotDetail") -> "Snapshot Detail"
        currentRoute == Routes.MORE_TOOLS -> "Portfolio Tools"
        currentRoute == Routes.BULK_PRICE_UPDATE -> "Bulk Price Update"
        currentRoute == Routes.BULK_EXCHANGE_RATE -> "Bulk Exchange Rates"
        currentRoute == Routes.STOCK_SPLIT_MERGE -> "Stock Splits & Mergers"
        currentRoute == Routes.COMPANY_MERGER -> "Company Merger"
        currentRoute == Routes.SNAPSHOTS -> "Portfolio Snapshots"
        currentRoute == Routes.EXPORT_CSV -> "Export CSVs"
        currentRoute == Routes.ALL_NOTES -> "All Investment Notes"
        currentRoute == Routes.CMP_DIAGNOSTICS -> "CMP Diagnostics"
        else -> selectedNavItem.title
    }

    fun navigateTop(route: String) {
        navController.navigate(route) {
            popUpTo(Routes.DASHBOARD) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val classicTabs = listOf(
        Triple("Home", Icons.Default.PieChart, Routes.DASHBOARD),
        Triple("Cats", Icons.Default.GridView, Routes.CATEGORIES),
        Triple("Flows", Icons.Default.SwapVert, Routes.FLOWS),
        Triple("Income", Icons.Default.Payments, Routes.PASSIVE_INCOME),
        Triple("Assets", Icons.Default.ShowChart, Routes.ASSETS),
        Triple("Banking", Icons.Default.AccountBalance, Routes.BANKING)
    )

    val scaffoldContent: @Composable () -> Unit = {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(topTitle, fontWeight = FontWeight.Bold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    navigationIcon = {
                        if (isDetailScreen) {
                            IconButton(onClick = { navController.popBackStack() }) {
                                Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                            }
                        } else if (!prefs.useClassicTabBarLayout) {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(Icons.Default.Menu, contentDescription = "Menu")
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Options")
                        }
                        DropdownMenu(expanded = showOverflowMenu, onDismissRequest = { showOverflowMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Layout & Appearance") },
                                leadingIcon = { Icon(Icons.Default.Palette, null) },
                                onClick = { showOverflowMenu = false; showLayoutSettings = true }
                            )
                            DropdownMenuItem(
                                text = { Text("Portfolio Tools & Utilities") },
                                leadingIcon = { Icon(Icons.Default.Apps, null) },
                                onClick = { showOverflowMenu = false; navController.navigate(Routes.MORE_TOOLS) }
                            )
                            DropdownMenuItem(
                                text = { Text("Expenses") },
                                leadingIcon = { Icon(Icons.Default.ReceiptLong, null) },
                                onClick = { showOverflowMenu = false; navigateTop(Routes.EXPENSES) }
                            )
                            DropdownMenuItem(
                                text = { Text("Buy Decision Helper") },
                                leadingIcon = { Icon(Icons.Default.ShoppingCart, null) },
                                onClick = { showOverflowMenu = false; navigateTop(Routes.BUY_DECISION_HELPER) }
                            )
                            DropdownMenuItem(
                                text = { Text("Import Wizard") },
                                leadingIcon = { Icon(Icons.Default.Download, null) },
                                onClick = { showOverflowMenu = false; navigateTop(Routes.importWizard()) }
                            )
                            Divider()
                            DropdownMenuItem(
                                text = { Text("Export Database (.sqlite)") },
                                leadingIcon = { Icon(Icons.Default.UploadFile, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    exportDbLauncher.launch("PortfolioTrackerBackup-${com.portfoliotracker.domain.Formatters.formatIsoDate(System.currentTimeMillis())}.sqlite")
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Replace Existing Backup...") },
                                leadingIcon = { Icon(Icons.Default.Sync, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    replaceDbLauncher.launch(arrayOf("*/*"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Import Database (.sqlite)") },
                                leadingIcon = { Icon(Icons.Default.DownloadForOffline, null) },
                                onClick = {
                                    showOverflowMenu = false
                                    importDbLauncher.launch(arrayOf("*/*"))
                                }
                            )
                            Divider()
                            DropdownMenuItem(
                                text = { Text("Brokers") },
                                onClick = { showOverflowMenu = false; navigateTop(Routes.BROKERS) }
                            )
                            DropdownMenuItem(
                                text = { Text("Currencies & FX Rates") },
                                onClick = { showOverflowMenu = false; navigateTop(Routes.CURRENCIES) }
                            )
                        }
                    }
                )
            },
            bottomBar = {
                if (prefs.useClassicTabBarLayout && !isDetailScreen) {
                    NavigationBar(tonalElevation = 4.dp) {
                        classicTabs.forEach { (label, icon, route) ->
                            val isSelected = when (route) {
                                Routes.DASHBOARD -> currentRoute == Routes.DASHBOARD
                                Routes.CATEGORIES -> currentRoute == Routes.CATEGORIES || currentRoute.startsWith("categoryDetail")
                                Routes.FLOWS -> currentRoute == Routes.FLOWS
                                Routes.PASSIVE_INCOME -> currentRoute == Routes.PASSIVE_INCOME
                                Routes.ASSETS -> currentRoute == Routes.ASSETS || currentRoute.startsWith("assetDetail")
                                Routes.BANKING -> currentRoute == Routes.BANKING || currentRoute.startsWith("bankAccountDetail") ||
                                    currentRoute.startsWith("fixedDepositDetail") || currentRoute.startsWith("creditCardDetail")
                                else -> currentRoute == route
                            }
                            NavigationBarItem(
                                selected = isSelected,
                                onClick = {
                                    if (route == Routes.MORE_TOOLS) navController.navigate(Routes.MORE_TOOLS) { launchSingleTop = true }
                                    else navigateTop(route)
                                },
                                icon = { Icon(icon, contentDescription = label, modifier = Modifier.size(20.dp)) },
                                label = { Text(label, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Clip) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                NavHost(navController = navController, startDestination = Routes.DASHBOARD) {
                    composable(Routes.DASHBOARD) {
                        DashboardScreen(
                            state = state,
                            prefs = prefs,
                            onSaveFISettings = { goal, birth, sip, ret, inf ->
                                vm.saveFISettings(goal, birth, sip, ret, inf)
                            },
                            onNavigateCategory = { pk -> navController.navigate("categoryDetail/$pk") },
                            onNavigateAsset = { pk -> navController.navigate("assetDetail/$pk") },
                            onNavigateBankAccount = { pk -> navController.navigate("bankAccountDetail/$pk") },
                            onNavigateBanking = { navigateTop(Routes.BANKING) },
                            onNavigateRebalancer = { navigateTop(Routes.REBALANCER) }
                        )
                    }
                    composable(Routes.BANKING) {
                        BankingModuleScreen(
                            state = state,
                            prefs = prefs,
                            bankingService = vm.bankingService,
                            onSetFdAlertDays = { vm.prefsStore.setFdAlertWindowDays(it) },
                            onOpenBankAccount = { pk -> navController.navigate("bankAccountDetail/$pk") },
                            onOpenFixedDeposit = { pk -> navController.navigate("fixedDepositDetail/$pk") },
                            onOpenCreditCard = { pk -> navController.navigate("creditCardDetail/$pk") }
                        )
                    }
                    composable(Routes.EXPENSES) {
                        ExpensesDashboardScreen(state = state, bankingService = vm.bankingService)
                    }
                    composable(Routes.ASSETS) {
                        AssetListScreen(
                            state = state,
                            portfolioService = vm.portfolioService,
                            onOpenAsset = { pk -> navController.navigate("assetDetail/$pk") },
                            onOpenMoreTools = { navController.navigate(Routes.MORE_TOOLS) },
                            onOpenImportWizard = { navController.navigate(Routes.importWizard()) }
                        )
                    }
                    composable(Routes.CATEGORIES) {
                        CategoryListScreen(
                            state = state,
                            portfolioService = vm.portfolioService,
                            onOpenCategory = { pk -> navController.navigate("categoryDetail/$pk") },
                            onOpenTargetAllocation = { showTargetAllocation = true },
                            onOpenSubCategoryAllocation = { showSubCategoryAllocation = true }
                        )
                    }
                    composable(
                        route = Routes.CATEGORY_DETAIL,
                        arguments = listOf(navArgument("pk") { type = NavType.LongType })
                    ) { entry ->
                        val pk = entry.arguments?.getLong("pk") ?: -1L
                        CategoryDetailScreen(
                            categoryPk = pk,
                            state = state,
                            portfolioService = vm.portfolioService,
                            bankingService = vm.bankingService,
                            bulkCmpProcessor = remember { vm.newBulkCmpProcessor() },
                            onOpenAsset = { aPk -> navController.navigate("assetDetail/$aPk") },
                            onOpenBankAccount = { bPk -> navController.navigate("bankAccountDetail/$bPk") },
                            onOpenFixedDeposit = { fdPk -> navController.navigate("fixedDepositDetail/$fdPk") },
                            onOpenCreditCard = { ccPk -> navController.navigate("creditCardDetail/$ccPk") },
                            onOpenImportWizard = { cPk, mode -> navController.navigate(Routes.importWizard(cPk, mode)) },
                            onDeleted = { navController.popBackStack() }
                        )
                    }
                    composable(
                        route = Routes.ASSET_DETAIL,
                        arguments = listOf(navArgument("pk") { type = NavType.LongType })
                    ) { entry ->
                        val pk = entry.arguments?.getLong("pk") ?: -1L
                        AssetDetailScreen(
                            assetPk = pk,
                            state = state,
                            portfolioService = vm.portfolioService,
                            onDeleted = { navController.popBackStack() }
                        )
                    }
                    composable(
                        route = Routes.BANK_ACCOUNT_DETAIL,
                        arguments = listOf(navArgument("pk") { type = NavType.LongType })
                    ) { entry ->
                        val pk = entry.arguments?.getLong("pk") ?: -1L
                        BankAccountDetailScreen(
                            accountPk = pk,
                            state = state,
                            bankingService = vm.bankingService,
                            onOpenFixedDeposit = { fdPk -> navController.navigate("fixedDepositDetail/$fdPk") },
                            onOpenCreditCard = { ccPk -> navController.navigate("creditCardDetail/$ccPk") },
                            onOpenImportStatement = { navController.navigate("bankStatementImport/$pk") },
                            onOpenExportStatement = { navController.navigate("bankStatementExport/$pk") }
                        )
                    }
                    composable(
                        route = Routes.BANK_STATEMENT_IMPORT,
                        arguments = listOf(navArgument("pk") { type = NavType.LongType })
                    ) { entry ->
                        val pk = entry.arguments?.getLong("pk") ?: -1L
                        BankStatementImportScreen(
                            initialAccountPk = pk.takeIf { it > 0L },
                            state = state,
                            bankingService = vm.bankingService,
                            onDone = { navController.popBackStack() }
                        )
                    }
                    composable(
                        route = Routes.BANK_STATEMENT_EXPORT,
                        arguments = listOf(navArgument("pk") { type = NavType.LongType })
                    ) { entry ->
                        val pk = entry.arguments?.getLong("pk") ?: -1L
                        BankStatementExportScreen(
                            initialAccountPk = pk.takeIf { it > 0L },
                            state = state
                        )
                    }
                    composable(
                        route = Routes.FIXED_DEPOSIT_DETAIL,
                        arguments = listOf(navArgument("pk") { type = NavType.LongType })
                    ) { entry ->
                        val pk = entry.arguments?.getLong("pk") ?: -1L
                        FixedDepositDetailScreen(
                            fdPk = pk,
                            state = state,
                            bankingService = vm.bankingService,
                            onOpenFixedDeposit = { nextPk -> navController.navigate("fixedDepositDetail/$nextPk") }
                        )
                    }
                    composable(
                        route = Routes.CREDIT_CARD_DETAIL,
                        arguments = listOf(navArgument("pk") { type = NavType.LongType })
                    ) { entry ->
                        val pk = entry.arguments?.getLong("pk") ?: -1L
                        CreditCardDetailScreen(cardPk = pk, state = state, bankingService = vm.bankingService)
                    }
                    composable(
                        route = Routes.SNAPSHOT_DETAIL,
                        arguments = listOf(navArgument("pk") { type = NavType.LongType })
                    ) { entry ->
                        val pk = entry.arguments?.getLong("pk") ?: -1L
                        SnapshotDetailScreen(
                            snapshotPk = pk,
                            state = state,
                            portfolioService = vm.portfolioService,
                            onDeleted = { navController.popBackStack() }
                        )
                    }
                    composable(Routes.FLOWS) { PortfolioFlowsScreen(state, vm.portfolioService, vm.bankingService) }
                    composable(Routes.BUY_DECISION_HELPER) { BuyDecisionHelperListScreen(state, vm.portfolioService) }
                    composable(Routes.PASSIVE_INCOME) { PassiveIncomeScreen(state, prefs, vm.prefsStore, vm.portfolioService) }
                    composable(Routes.REMINDERS) { RemindersListScreen(state, vm.portfolioService) }
                    composable(
                        route = Routes.IMPORT_WIZARD,
                        arguments = listOf(
                            navArgument("catPk") { type = NavType.LongType; defaultValue = -1L },
                            navArgument("mode") { type = NavType.StringType; defaultValue = ImportMode.TRANSACTIONS.name }
                        )
                    ) { entry ->
                        val rawCat = entry.arguments?.getLong("catPk") ?: -1L
                        val rawMode = entry.arguments?.getString("mode") ?: ImportMode.TRANSACTIONS.name
                        val mode = runCatching { ImportMode.valueOf(rawMode) }.getOrDefault(ImportMode.TRANSACTIONS)
                        FileImportWizardScreen(
                            state = state,
                            store = vm.store,
                            initialCategoryPk = rawCat.takeIf { it > 0L },
                            initialMode = mode,
                            onDone = { navigateTop(Routes.CATEGORIES) }
                        )
                    }
                    composable(Routes.REBALANCER) { PortfolioRebalancerScreen(state, vm.portfolioService) }
                    composable(Routes.TAX_PLANNER) { TaxLiabilityScreen(state, vm.portfolioService) }
                    composable(Routes.FI_TRACKER) {
                        FITrackerDetailScreen(state, prefs) { goal, birth, sip, ret, inf ->
                            vm.saveFISettings(goal, birth, sip, ret, inf)
                        }
                    }
                    composable(Routes.APP_IDEAS) { AppIdeasScreen(state, vm.portfolioService) }
                    composable(Routes.BROKERS) { BrokerListScreen(state, vm.portfolioService) }
                    composable(Routes.CURRENCIES) { CurrencyListScreen(state, vm.portfolioService) }
                    composable(Routes.MORE_TOOLS) {
                        AssetMoreToolsScreen { route ->
                            when (route) {
                                MoreToolRoute.FI_TRACKER -> navController.navigate(Routes.FI_TRACKER)
                                MoreToolRoute.BULK_PRICE_UPDATE -> navController.navigate(Routes.BULK_PRICE_UPDATE)
                                MoreToolRoute.BULK_EXCHANGE_RATE -> navController.navigate(Routes.BULK_EXCHANGE_RATE)
                                MoreToolRoute.TAX_PLANNER -> navController.navigate(Routes.TAX_PLANNER)
                                MoreToolRoute.STOCK_SPLIT_MERGE -> navController.navigate(Routes.STOCK_SPLIT_MERGE)
                                MoreToolRoute.COMPANY_MERGER -> navController.navigate(Routes.COMPANY_MERGER)
                                MoreToolRoute.REBALANCER -> navController.navigate(Routes.REBALANCER)
                                MoreToolRoute.SNAPSHOTS -> navController.navigate(Routes.SNAPSHOTS)
                                MoreToolRoute.EXPORT_CSV -> navController.navigate(Routes.EXPORT_CSV)
                                MoreToolRoute.ALL_NOTES -> navController.navigate(Routes.ALL_NOTES)
                                MoreToolRoute.APP_IDEAS -> navController.navigate(Routes.APP_IDEAS)
                                MoreToolRoute.REMINDERS -> navController.navigate(Routes.REMINDERS)
                                MoreToolRoute.CMP_DIAGNOSTICS -> navController.navigate(Routes.CMP_DIAGNOSTICS)
                                MoreToolRoute.FLOWS -> navController.navigate(Routes.FLOWS)
                                MoreToolRoute.PASSIVE_INCOME -> navController.navigate(Routes.PASSIVE_INCOME)
                                MoreToolRoute.EXPENSES -> navController.navigate(Routes.EXPENSES)
                                MoreToolRoute.BUY_DECISION_HELPER -> navController.navigate(Routes.BUY_DECISION_HELPER)
                                MoreToolRoute.IMPORT_WIZARD -> navController.navigate(Routes.importWizard())
                            }
                        }
                    }
                    composable(Routes.BULK_PRICE_UPDATE) { BulkAssetUpdateScreen(state, vm.portfolioService) }
                    composable(Routes.BULK_EXCHANGE_RATE) { BulkExchangeRateUpdateScreen(state, vm.portfolioService) }
                    composable(Routes.STOCK_SPLIT_MERGE) { StockSplitMergeScreen(state, vm.portfolioService) }
                    composable(Routes.COMPANY_MERGER) { CompanyMergerScreen(state, vm.portfolioService) }
                    composable(Routes.SNAPSHOTS) {
                        PortfolioSnapshotsScreen(state, vm.portfolioService) { pk ->
                            navController.navigate("snapshotDetail/$pk")
                        }
                    }
                    composable(Routes.EXPORT_CSV) { ExportCSVScreen(state) }
                    composable(Routes.ALL_NOTES) { AllAssetNotesScreen(state, vm.portfolioService) }
                    composable(Routes.CMP_DIAGNOSTICS) { CmpDiagnosticsScreen() }
                }
            }
        }
    }

    if (prefs.useClassicTabBarLayout) {
        scaffoldContent()
    } else {
        ModalNavigationDrawer(
            drawerState = drawerState,
            drawerContent = {
                ModalDrawerSheet(modifier = Modifier.widthIn(max = 310.dp)) {
                    SidebarDrawerContent(
                        state = state,
                        prefs = prefs,
                        selectedItem = selectedNavItem,
                        onSelectItem = { item ->
                            scope.launch { drawerState.close() }
                            navigateTop(item.toRoute())
                        },
                        onOpenLayoutSettings = {
                            scope.launch { drawerState.close() }
                            showLayoutSettings = true
                        }
                    )
                }
            },
            content = scaffoldContent
        )
    }

    if (showLayoutSettings) {
        LayoutAndThemeSettingsDialog(
            prefs = prefs,
            onSetClassicTabBar = { vm.prefsStore.setUseClassicTabBarLayout(it) },
            onSetColorScheme = { vm.prefsStore.setColorSchemeOption(it) },
            onDismiss = { showLayoutSettings = false }
        )
    }

    if (showTargetAllocation) {
        TargetAllocationConfigDialog(state, vm.portfolioService) { showTargetAllocation = false }
    }

    if (showSubCategoryAllocation) {
        SubCategoryAllocationDialog(null, state, vm.portfolioService) { showSubCategoryAllocation = false }
    }

    pendingRestoreBytes?.let { bytes ->
        AlertDialog(
            onDismissRequest = { pendingRestoreBytes = null },
            title = { Text("Restore SQLite Database?") },
            text = { Text("This will replace your current portfolio database with the selected SQLite backup (compatible with iPhone SwiftData backups).") },
            confirmButton = {
                Button(onClick = {
                    runCatching {
                        vm.importDatabaseBytes(bytes)
                        Toast.makeText(context, "Database restored! Loaded ${vm.state.value.assets.size} assets.", Toast.LENGTH_LONG).show()
                    }.onFailure {
                        Toast.makeText(context, "Restore failed: ${it.message}", Toast.LENGTH_LONG).show()
                    }
                    pendingRestoreBytes = null
                }) { Text("Restore Now") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreBytes = null }) { Text("Cancel") }
            }
        )
    }

    pendingReplaceUri?.let { targetUri ->
        AlertDialog(
            onDismissRequest = { pendingReplaceUri = null },
            title = { Text("Replace Existing Backup?") },
            text = { Text("This will overwrite the selected external backup file with a fresh standalone snapshot of your current portfolio database.") },
            confirmButton = {
                Button(onClick = {
                    runCatching {
                        val bytes = vm.exportDatabaseBytes()
                        context.contentResolver.openOutputStream(targetUri, "wt")?.use { it.write(bytes) }
                            ?: context.contentResolver.openOutputStream(targetUri)?.use { it.write(bytes) }
                            ?: error("Unable to open selected file for writing.")
                        Toast.makeText(context, "Replaced existing backup successfully.", Toast.LENGTH_LONG).show()
                    }.onFailure {
                        Toast.makeText(context, "Replace backup failed: ${it.message}", Toast.LENGTH_LONG).show()
                    }
                    pendingReplaceUri = null
                }) { Text("Replace Backup") }
            },
            dismissButton = {
                TextButton(onClick = { pendingReplaceUri = null }) { Text("Cancel") }
            }
        )
    }
}
