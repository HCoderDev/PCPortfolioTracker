package com.portfoliotracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.portfoliotracker.data.*
import com.portfoliotracker.domain.*
import com.portfoliotracker.domain.Formatters.formatted0
import com.portfoliotracker.domain.Formatters.formatted1
import com.portfoliotracker.domain.Formatters.formatted2
import com.portfoliotracker.domain.Formatters.formattedComma
import com.portfoliotracker.domain.Formatters.formattedCompact
import com.portfoliotracker.domain.Formatters.formattedINR
import com.portfoliotracker.domain.Formatters.formattedPlain
import com.portfoliotracker.ui.components.*
import com.portfoliotracker.ui.theme.*
import java.math.BigDecimal
import java.util.Locale
import kotlin.math.abs

// MARK: - Category List Screen

@Composable
fun CategoryListScreen(
    state: PortfolioState,
    portfolioService: PortfolioService,
    onOpenCategory: (Long) -> Unit,
    onOpenTargetAllocation: () -> Unit,
    onOpenSubCategoryAllocation: () -> Unit
) {
    var searchText by remember { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }
    var categoryToEdit by remember { mutableStateOf<CategoryEntity?>(null) }

    val filtered = remember(state.categories, searchText) {
        if (searchText.trim().isEmpty()) state.categories
        else state.categories.filter {
            it.name.contains(searchText, ignoreCase = true) ||
                it.currencyCode.contains(searchText, ignoreCase = true)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = searchText,
                onValueChange = { searchText = it },
                placeholder = { Text("Search Categories", fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchText.isNotEmpty()) {
                        IconButton(onClick = { searchText = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onOpenSubCategoryAllocation) {
                Icon(Icons.Default.PieChart, contentDescription = "Subcategory Allocation", tint = AppTheme.Accent)
            }
            IconButton(onClick = onOpenTargetAllocation) {
                Icon(Icons.Default.Tune, contentDescription = "Target Allocations", tint = AppTheme.Accent)
            }
            IconButton(
                onClick = { showAddDialog = true },
                enabled = state.currencies.isNotEmpty()
            ) {
                Icon(Icons.Default.AddCircle, contentDescription = "Add Category", tint = if (state.currencies.isNotEmpty()) AppTheme.Accent else Color.Gray)
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(if (searchText.isEmpty()) "No Categories" else "No Matching Categories", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        if (state.currencies.isEmpty()) "Add a Currency in Settings first." else "Tap + to add your first asset category.",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.pk }) { cat ->
                    val assetsInCat = state.assetsForCategory(cat.pk)
                    val activeAssets = assetsInCat.filter { !PortfolioMetrics.isSoldOff(it, cat, state.transactionsForAsset(it.pk)) }
                    val scope = activeAssets.ifEmpty { assetsInCat }
                    val updatedDates = scope.mapNotNull { it.lastUpdatedDateRawMillis }
                    val newestMillis = updatedDates.maxOrNull()
                    AppCard(modifier = Modifier.clickable { onOpenCategory(cat.pk) }) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(AppTheme.Accent.copy(alpha = 0.12f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Folder, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(22.dp))
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(cat.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    if (cat.isBankCategory) PillBadge("BANK", AppTheme.Profit)
                                    else if (cat.isEquityCategory) PillBadge("EQUITY", AppTheme.Accent)
                                }
                                Text(
                                    "Currency: ${cat.currencyCode} · Target Alloc: ${cat.targetAllocationPercent.formatted2()}%",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (assetsInCat.isNotEmpty()) {
                                    val summaryText = if (newestMillis != null) {
                                        "Assets updated: ${updatedDates.size}/${scope.size} · Latest: ${Formatters.minimalFreshnessText(newestMillis)}"
                                    } else {
                                        "Assets updated: 0/${scope.size}"
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Icon(Icons.Default.History, contentDescription = null, tint = if (updatedDates.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else AppTheme.Accent, modifier = Modifier.size(11.dp))
                                        Text(
                                            summaryText,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = if (updatedDates.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else AppTheme.Accent
                                        )
                                    }
                                }
                            }
                            IconButton(onClick = { categoryToEdit = cat }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit", tint = AppTheme.Accent, modifier = Modifier.size(20.dp))
                            }
                            IconButton(onClick = { portfolioService.deleteCategory(cat.pk) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AppTheme.Loss, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        CategoryFormDialog(
            state = state,
            categoryToEdit = null,
            portfolioService = portfolioService,
            onDismiss = { showAddDialog = false },
            onOpenCmpConfig = {}
        )
    }
    categoryToEdit?.let { cat ->
        var showCmpSheet by remember { mutableStateOf(false) }
        CategoryFormDialog(
            state = state,
            categoryToEdit = cat,
            portfolioService = portfolioService,
            onDismiss = { categoryToEdit = null },
            onOpenCmpConfig = { showCmpSheet = true }
        )
        if (showCmpSheet) {
            CategoryCmpConfigDialog(
                category = cat,
                assetsInCategory = state.assetsForCategory(cat.pk),
                portfolioService = portfolioService,
                onDismiss = { showCmpSheet = false }
            )
        }
    }
}

@Composable
fun CategoryFormDialog(
    state: PortfolioState,
    categoryToEdit: CategoryEntity?,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit,
    onOpenCmpConfig: () -> Unit
) {
    val defaultCode = PortfolioMetrics.defaultCurrency(state.currencies)?.code ?: "INR"
    var name by remember(categoryToEdit?.pk) { mutableStateOf(categoryToEdit?.name ?: "") }
    var currencyCode by remember(categoryToEdit?.pk) { mutableStateOf(categoryToEdit?.currencyCode ?: defaultCode) }
    var isIndividualEquity by remember(categoryToEdit?.pk) { mutableStateOf(categoryToEdit?.isEquityCategory ?: false) }
    var isBank by remember(categoryToEdit?.pk) { mutableStateOf(categoryToEdit?.isBankCategory ?: false) }
    var ltcgMonths by remember(categoryToEdit?.pk) { mutableStateOf(categoryToEdit?.ltcgThresholdMonths ?: 12) }

    val dummyCat = remember(name, currencyCode, categoryToEdit) {
        categoryToEdit ?: CategoryEntity(name = name, currencyCode = currencyCode)
    }
    val existingAssets = remember(categoryToEdit, state.assets) {
        categoryToEdit?.let { state.assetsForCategory(it.pk) }.orEmpty()
    }
    val existingTxs = remember(existingAssets, state.transactions) {
        existingAssets.flatMap { state.transactionsForAsset(it.pk) }
    }
    val allowedPassive = remember(dummyCat, existingAssets, existingTxs) {
        PortfolioMetrics.allowedPassiveTransactionTypes(dummyCat, existingAssets, existingTxs)
    }
    var selectedPassiveTypes by remember(categoryToEdit?.pk) {
        mutableStateOf(
            if (categoryToEdit != null) PortfolioMetrics.passiveTransactionTypes(categoryToEdit, existingAssets, existingTxs)
            else allowedPassive.map { it.first }.toSet()
        )
    }

    val ltcgChoices = listOf(
        12 to "1 Year (12 months) – Indian Equity",
        24 to "2 Years (24 months) – US / Foreign",
        36 to "3 Years (36 months) – Debt / Gold",
        6 to "6 Months"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (categoryToEdit == null) "Add Category" else "Edit Category") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Category Name (e.g. Indian Stocks)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                DropdownSelector(
                    label = "Currency",
                    selectedLabel = currencyCode,
                    options = state.currencies.map { it.code to it.code },
                    onSelect = { currencyCode = it }
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Is Individual Equity Category", fontSize = 13.sp)
                    Switch(checked = isIndividualEquity, onCheckedChange = {
                        isIndividualEquity = it
                        if (it) isBank = false
                    })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Is Bank Category", fontSize = 13.sp)
                    Switch(checked = isBank, onCheckedChange = {
                        isBank = it
                        if (it) isIndividualEquity = false
                    })
                }
                Text(
                    "Bank and Individual Equity flags are mutually exclusive. Bank categories let you add bank accounts with balances and FDs/RDs under each bank.",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                DropdownSelector(
                    label = "LTCG Holding Duration",
                    selectedLabel = ltcgChoices.firstOrNull { it.first == ltcgMonths }?.second ?: "$ltcgMonths months",
                    options = ltcgChoices.map { it.second to it.first },
                    onSelect = { ltcgMonths = it }
                )
                Text(
                    "Assets held longer than $ltcgMonths months qualify for LTCG; $ltcgMonths months or less qualify as STCG.",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text("Passive Income Rules", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Select which transaction types qualify as Passive Income for assets in '${if (name.isBlank()) "this Category" else name}':",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                allowedPassive.forEach { (id, title, _) ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Payments, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(14.dp))
                            Text(title, fontSize = 12.sp)
                        }
                        Switch(
                            checked = selectedPassiveTypes.contains(id),
                            onCheckedChange = { checked ->
                                selectedPassiveTypes = if (checked) selectedPassiveTypes + id else selectedPassiveTypes - id
                            }
                        )
                    }
                }

                if (categoryToEdit != null) {
                    HorizontalDivider()
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("CMP Auto Update", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            Text(if (categoryToEdit.cmpConfig.isEnabled) categoryToEdit.cmpConfig.providerName.ifEmpty { "Enabled" } else "Not Configured", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = onOpenCmpConfig) { Text("Configure...") }
                    }
                    TextButton(
                        onClick = { portfolioService.deleteCategory(categoryToEdit.pk); onDismiss() },
                        colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss)
                    ) { Text("Delete Category") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().isNotEmpty() && currencyCode.isNotEmpty(),
                onClick = {
                    portfolioService.saveCategory(
                        existingPk = categoryToEdit?.pk,
                        name = name,
                        currencyCode = currencyCode,
                        isIndividualEquity = isIndividualEquity,
                        isBank = isBank,
                        ltcgThresholdMonths = ltcgMonths,
                        passiveTransactionTypes = selectedPassiveTypes
                    )
                    onDismiss()
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// MARK: - Category Detail Screen

enum class AssetSortOption(val label: String) {
    INVESTED_HIGH("Invested (High to Low)"),
    INVESTED_LOW("Invested (Low to High)"),
    NAME_ASC("Name (A to Z)"),
    NAME_DESC("Name (Z to A)"),
    CURRENT_HIGH("Current Value (High to Low)"),
    GAIN_HIGH("Gain / Loss (High to Low)"),
    XIRR_HIGH("Lifetime XIRR (High to Low)")
}

@Composable
fun CategoryDetailScreen(
    categoryPk: Long,
    state: PortfolioState,
    portfolioService: PortfolioService,
    bankingService: BankingService,
    bulkCmpProcessor: BulkCmpProcessor,
    onOpenAsset: (Long) -> Unit,
    onOpenBankAccount: (Long) -> Unit,
    onOpenFixedDeposit: (Long) -> Unit,
    onOpenCreditCard: (Long) -> Unit,
    onOpenImportWizard: (Long, ImportMode) -> Unit,
    onDeleted: () -> Unit
) {
    val category = state.categoriesByPk[categoryPk] ?: return
    val allAssets = remember(state.assets, categoryPk) { state.assetsForCategory(categoryPk) }
    val subCategories = remember(state.subCategories, categoryPk) { state.subCategoriesForCategory(categoryPk).sortedBy { it.name.lowercase() } }

    var xirrMode by remember { mutableStateOf(XirrMode.LIFETIME) }
    var sortOption by remember { mutableStateOf(AssetSortOption.INVESTED_HIGH) }
    var bySubCategory by remember { mutableStateOf(true) }
    var showSoldOff by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var convertToInr by remember(category.pk, category.convertToInr) { mutableStateOf(category.isConvertToInr) }
    var rateInput by remember(category.pk, category.lastInrExchangeRate) {
        mutableStateOf(
            (category.lastInrExchangeRate ?: PortfolioMetrics.currentInrExchangeRate(category, state.currencies)).formatted2()
        )
    }

    var showManageSubCategories by remember { mutableStateOf(false) }
    var showSubCategoryAlloc by remember { mutableStateOf(false) }
    var showAddAsset by remember { mutableStateOf(false) }
    var assetToEdit by remember { mutableStateOf<AssetEntity?>(null) }
    var assetToDelete by remember { mutableStateOf<AssetEntity?>(null) }
    var selectedSubCatDrilldown by remember { mutableStateOf<String?>(null) }
    var selectedBrokerDrilldown by remember { mutableStateOf<PortfolioMetrics.BrokerAllocationItem?>(null) }
    var showAddBank by remember { mutableStateOf(false) }
    var showCmpConfig by remember { mutableStateOf(false) }
    var showBulkCmp by remember { mutableStateOf(false) }
    var showConfigureCmpAlert by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showTopMenu by remember { mutableStateOf(false) }

    val activeAssets = remember(allAssets, state.transactions, category) {
        allAssets.filter { !PortfolioMetrics.isSoldOff(it, category, state.transactionsForAsset(it.pk)) }
    }
    val soldOffAssets = remember(allAssets, state.transactions, category) {
        allAssets.filter { PortfolioMetrics.isSoldOff(it, category, state.transactionsForAsset(it.pk)) }
    }

    val useInr = category.currencyCode != "INR" && convertToInr
    val inrRate = PortfolioMetrics.currentInrExchangeRate(category, state.currencies)
    val activeCurrencyCode = if (useInr || category.currencyCode == "INR") "INR" else category.currencyCode
    val sym = Formatters.currencySymbol(activeCurrencyCode)

    val summary = remember(allAssets, activeAssets, state.transactions, state.currencies, state.bankAccounts, state.bankTransactions, state.fixedDeposits, state.fdInterestTransactions, state.passiveIncomeEntries, useInr, inrRate, xirrMode) {
        var invested = 0.0
        var current = 0.0
        var realizedPL = 0.0
        var lifeInv = 0.0
        var lifeRet = 0.0
        var lifeDiv = 0.0
        val allCfs = mutableListOf<CashFlow>()
        val allTxs = mutableListOf<AssetTransactionEntity>()
        val allocs = mutableListOf<PieSlice>()

        for (asset in allAssets) {
            val txs = state.transactionsForAsset(asset.pk)
            allTxs.addAll(txs)
            val hType = asset.holdingType(category)
            val inv = if (useInr) PortfolioMetrics.investedValueInINR(asset, category, txs, inrRate) else PortfolioMetrics.investedValue(asset, category, txs)
            val cur = if (useInr) PortfolioMetrics.currentValueInINR(asset, category, txs, inrRate) else PortfolioMetrics.currentValue(asset, category, txs)
            invested += inv
            current += cur
            if (!hType.isCashPosition) {
                if (useInr) {
                    val fifo = FifoCalculator.calculateInINR(txs, inrRate, hType)
                    realizedPL += fifo.realizedProfitLoss
                    lifeInv += fifo.lifetimeInvested
                    lifeRet += fifo.lifetimeRetrieved
                    lifeDiv += PortfolioMetrics.lifetimeDividendInINR(asset, category, txs, inrRate)
                    allCfs.addAll(PortfolioMetrics.cashFlowsInINR(asset, category, txs, inrRate, xirrMode))
                } else {
                    val fifo = FifoCalculator.calculate(txs, hType)
                    realizedPL += fifo.realizedProfitLoss
                    lifeInv += fifo.lifetimeInvested
                    lifeRet += fifo.lifetimeRetrieved
                    lifeDiv += PortfolioMetrics.lifetimeDividend(asset, category, txs)
                    allCfs.addAll(PortfolioMetrics.cashFlows(asset, category, txs, xirrMode))
                }
            }
        }
        for (asset in activeAssets) {
            val txs = state.transactionsForAsset(asset.pk)
            val cur = if (useInr) PortfolioMetrics.currentValueInINR(asset, category, txs, inrRate) else PortfolioMetrics.currentValue(asset, category, txs)
            if (cur > 0) allocs.add(PieSlice(asset.name, cur))
        }
        if (category.isBankCategory) {
            val activeBanks = state.bankAccountsForCategory(category.pk).filter { it.status != BankAccountStatus.ARCHIVED }
            for (bank in activeBanks) {
                val bal = BankingCalculator.accountBalance(bank, state.transactionsForBankAccount(bank.pk)).toDouble()
                val activeFds = state.fixedDepositsForAccount(bank.pk).filter { it.status.isOpen }
                val fdVal = activeFds.sumOf { BankingCalculator.currentFDValue(it, state.interestTransactionsForFD(it.pk)).toDouble() }
                val fdPrin = activeFds.sumOf { it.principalAmount.toDouble() }
                val bankInt = state.passiveIncomeEntries.filter { it.bankAccountPk == bank.pk && BankingPortfolioIntegration.isValidBankPassiveIncome(it, state) }.sumOf { it.grossAmount.toDouble() }
                invested += bal + fdPrin
                current += bal + fdVal
                lifeDiv += bankInt
                val bankTot = bal + fdVal
                if (bankTot > 0) allocs.add(PieSlice(state.displayTitleFor(bank), bankTot))
            }
        }
        allocs.sortByDescending { it.value }
        val unr = current - invested
        val totalPL = unr + realizedPL
        val xirr = XirrCalculator.calculateXirr(allCfs)
        val counts = PortfolioMetrics.transactionCounts(allTxs, state)
        object {
            val inv = invested; val cur = current; val unr = unr
            val real = realizedPL; val totPL = totalPL; val xirrVal = xirr
            val lInv = lifeInv; val lRet = lifeRet; val lDiv = lifeDiv
            val txCounts = counts; val pieSlices = allocs
        }
    }

    fun sortAssets(list: List<AssetEntity>): List<AssetEntity> = list.sortedWith { a, b ->
        val txsA = state.transactionsForAsset(a.pk)
        val txsB = state.transactionsForAsset(b.pk)
        val invA = if (useInr) PortfolioMetrics.investedValueInINR(a, category, txsA, inrRate) else PortfolioMetrics.investedValue(a, category, txsA)
        val invB = if (useInr) PortfolioMetrics.investedValueInINR(b, category, txsB, inrRate) else PortfolioMetrics.investedValue(b, category, txsB)
        val curA = if (useInr) PortfolioMetrics.currentValueInINR(a, category, txsA, inrRate) else PortfolioMetrics.currentValue(a, category, txsA)
        val curB = if (useInr) PortfolioMetrics.currentValueInINR(b, category, txsB, inrRate) else PortfolioMetrics.currentValue(b, category, txsB)
        val cmpRes = when (sortOption) {
            AssetSortOption.INVESTED_HIGH -> invB.compareTo(invA)
            AssetSortOption.INVESTED_LOW -> invA.compareTo(invB)
            AssetSortOption.NAME_ASC -> a.name.lowercase().compareTo(b.name.lowercase())
            AssetSortOption.NAME_DESC -> b.name.lowercase().compareTo(a.name.lowercase())
            AssetSortOption.CURRENT_HIGH -> curB.compareTo(curA)
            AssetSortOption.GAIN_HIGH -> (curB - invB).compareTo(curA - invA)
            AssetSortOption.XIRR_HIGH -> {
                val xA = (if (useInr) PortfolioMetrics.xirrInINR(a, category, txsA, inrRate) else PortfolioMetrics.xirr(a, category, txsA)) ?: Double.NEGATIVE_INFINITY
                val xB = (if (useInr) PortfolioMetrics.xirrInINR(b, category, txsB, inrRate) else PortfolioMetrics.xirr(b, category, txsB)) ?: Double.NEGATIVE_INFINITY
                xB.compareTo(xA)
            }
        }
        if (cmpRes != 0) cmpRes else a.name.lowercase().compareTo(b.name.lowercase())
    }

    val filteredActive = remember(activeAssets, searchText, sortOption, state.transactions, inrRate, useInr) {
        val base = if (searchText.trim().isEmpty()) activeAssets
        else activeAssets.filter { it.name.contains(searchText, ignoreCase = true) || it.ticker.contains(searchText, ignoreCase = true) }
        sortAssets(base)
    }

    val filteredSoldOff = remember(soldOffAssets, searchText, sortOption, state.transactions, inrRate, useInr) {
        val base = if (searchText.trim().isEmpty()) soldOffAssets
        else soldOffAssets.filter { it.name.contains(searchText, ignoreCase = true) || it.ticker.contains(searchText, ignoreCase = true) }
        sortAssets(base)
    }

    val allowedPassive = remember(category, allAssets, state.transactions) {
        PortfolioMetrics.allowedPassiveTransactionTypes(category, allAssets, allAssets.flatMap { state.transactionsForAsset(it.pk) })
    }
    val activePassive = remember(category, allAssets, state.transactions) {
        PortfolioMetrics.passiveTransactionTypes(category, allAssets, allAssets.flatMap { state.transactionsForAsset(it.pk) })
    }
    val brokerAllocItems = remember(activeAssets, state, useInr, inrRate, category.isBankCategory) {
        if (category.isBankCategory) emptyList()
        else PortfolioMetrics.brokerAllocation(state, activeAssets, useInr, inrRate)
    }
    val subDrillMap = remember(activeAssets, subCategories, state, useInr, inrRate, category) {
        val grouped = linkedMapOf<String, MutableList<Pair<AssetEntity, Double>>>()
        activeAssets.forEach { a ->
            val txs = state.transactionsForAsset(a.pk)
            val v = if (useInr) PortfolioMetrics.currentValueInINR(a, category, txs, inrRate) else PortfolioMetrics.currentValue(a, category, txs)
            if (v > 0) {
                val label = a.subCategoryPk?.let { state.subCategoriesByPk[it]?.name } ?: "Unassigned"
                grouped.getOrPut(label) { mutableListOf() }.add(a to v)
            }
        }
        grouped
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Action Toolbar Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(category.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box {
                        IconButton(onClick = { showTopMenu = true }) {
                            Icon(Icons.Default.Download, contentDescription = "Import & CMP", tint = AppTheme.Accent)
                        }
                        DropdownMenu(expanded = showTopMenu, onDismissRequest = { showTopMenu = false }) {
                            DropdownMenuItem(text = { Text("Bulk CMP Auto Update") }, onClick = {
                                showTopMenu = false
                                if (category.cmpConfig.isEnabled) showBulkCmp = true else showConfigureCmpAlert = true
                            })
                            DropdownMenuItem(text = { Text("CMP Provider Settings") }, onClick = { showTopMenu = false; showCmpConfig = true })
                            DropdownMenuItem(text = { Text("Import Transactions (Excel/CSV)") }, onClick = { showTopMenu = false; onOpenImportWizard(category.pk, ImportMode.TRANSACTIONS) })
                            DropdownMenuItem(text = { Text("Import Dividends (Excel/CSV)") }, onClick = { showTopMenu = false; onOpenImportWizard(category.pk, ImportMode.DIVIDENDS) })
                        }
                    }
                    IconButton(onClick = { showSubCategoryAlloc = true }) { Icon(Icons.Default.PieChart, contentDescription = "Allocation", tint = AppTheme.Accent) }
                    IconButton(onClick = { if (category.isBankCategory) showAddBank = true else showAddAsset = true }) {
                        Icon(Icons.Default.AddCircle, contentDescription = "Add", tint = AppTheme.Accent)
                    }
                    IconButton(onClick = { showManageSubCategories = true }) { Icon(Icons.Default.LocalOffer, contentDescription = "Subcategories", tint = AppTheme.Accent) }
                    IconButton(onClick = { showDeleteConfirm = true }) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AppTheme.Loss) }
                }
            }
        }

        // Summary Hero Card
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppTheme.HeroGradient)
                    .padding(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(category.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
                            Text("Currency: $activeCurrencyCode", fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f))
                        }
                        Box {
                            var xirrMenu by remember { mutableStateOf(false) }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.White.copy(alpha = 0.16f),
                                modifier = Modifier.clickable { xirrMenu = true }
                            ) {
                                Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("${xirrMode.shortTitle} XIRR", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                                }
                            }
                            DropdownMenu(expanded = xirrMenu, onDismissRequest = { xirrMenu = false }) {
                                XirrMode.values().forEach { m ->
                                    DropdownMenuItem(text = { Text(m.title) }, onClick = { xirrMode = m; xirrMenu = false })
                                }
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Invested", fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f))
                            Text("$sym${summary.inv.formattedCompact(activeCurrencyCode)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Current Value", fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f))
                            Text("$sym${summary.cur.formattedCompact(activeCurrencyCode)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Unrealized G/L", fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f))
                            Text(
                                "$sym${summary.unr.formattedCompact(activeCurrencyCode)}",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (summary.unr >= 0) Color(0xFF8EF5A6) else Color(0xFFFF8F8A)
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Realized P/L", fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f))
                            Text(
                                "$sym${summary.real.formattedCompact(activeCurrencyCode)}",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (summary.real >= 0) Color(0xFF8EF5A6) else Color(0xFFFF8F8A)
                            )
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Total P/L", fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f))
                            Text(
                                "$sym${summary.totPL.formattedCompact(activeCurrencyCode)}",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (summary.totPL >= 0) Color(0xFF8EF5A6) else Color(0xFFFF8F8A)
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("${xirrMode.shortTitle} XIRR", fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f))
                            Text(
                                summary.xirrVal?.let { "${it.formatted2()}%" } ?: "N/A",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Lifetime Invested", fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f))
                            Text("$sym${summary.lInv.formattedCompact(activeCurrencyCode)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Lifetime Retrieved", fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f))
                            Text("$sym${summary.lRet.formattedCompact(activeCurrencyCode)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color.White)
                        }
                    }

                    Column {
                        Text("Lifetime Dividends", fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f))
                        Text("$sym${summary.lDiv.formattedCompact(activeCurrencyCode)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFFB340))
                    }

                    HorizontalDivider(color = Color.White.copy(alpha = 0.25f))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        val rebalTxt = if (summary.txCounts.rebalancedSellCount > 0) " (${summary.txCounts.rebalancedSellCount} Rebal)" else ""
                        Text(
                            "Trade Activity: ${summary.txCounts.buyCount} Buy · ${summary.txCounts.sellCount} Sell$rebalTxt",
                            fontSize = 11.sp,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                        val discText = if (summary.txCounts.sellCount == 0) "100% BUY (0 Sales)" else "${summary.txCounts.buyPercentage.formatted0()}% BUY"
                        Surface(shape = CircleShape, color = Color.White.copy(alpha = 0.18f)) {
                            Text(discText, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }
            }
        }

        // CMP Auto Update Card
        if (!category.isBankCategory) {
            item {
                AppCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("CMP AUTO UPDATE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                if (category.cmpConfig.isEnabled) "ENABLED (${category.cmpConfig.providerName.ifEmpty { "Custom" }})" else "NOT CONFIGURED",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (category.cmpConfig.isEnabled) AppTheme.Profit else AppTheme.Warning
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showCmpConfig = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                Text("Configure API", fontSize = 11.sp)
                            }
                            Button(
                                onClick = { if (category.cmpConfig.isEnabled) showBulkCmp = true else showConfigureCmpAlert = true },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("Bulk CMP Auto Update", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // Passive Income Rules Card
        item {
            AppCard {
                Text("PASSIVE INCOME RULES", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    allowedPassive.chunked(2).forEach { pair ->
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            pair.forEach { (id, title, _) ->
                                val enabled = activePassive.contains(id)
                                FilterChip(
                                    selected = enabled,
                                    onClick = {
                                        val next = if (enabled) activePassive - id else activePassive + id
                                        portfolioService.updateCategoryPassiveTypes(category.pk, next)
                                    },
                                    label = { Text(title, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }

        // Convert to INR Card
        if (category.currencyCode != "INR") {
            item {
                AppCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Convert to INR", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Switch(checked = convertToInr, onCheckedChange = {
                            convertToInr = it
                            portfolioService.updateCategoryConversion(category.pk, it, rateInput.toDoubleOrNull())
                        })
                    }
                    if (convertToInr) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = rateInput,
                                onValueChange = { rateInput = it },
                                label = { Text("1 ${category.currencyCode} = ? INR") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(onClick = {
                                rateInput.toDoubleOrNull()?.takeIf { it > 0 }?.let { r ->
                                    portfolioService.updateCategoryConversion(category.pk, convertToInr, r)
                                }
                            }) { Text("Save") }
                        }
                    }
                }
            }
        }

        // Allocation Charts & Tables, Broker Allocation, Timeline & Holding Age
        if (summary.pieSlices.isNotEmpty()) {
            item {
                AllocationChartOrTableCard(
                    title = "Asset Allocation",
                    subtitle = "Individual asset distribution in ${category.name}",
                    slices = summary.pieSlices,
                    currencyCode = activeCurrencyCode
                )
            }
        }
        if (subCategories.isNotEmpty() && subDrillMap.isNotEmpty()) {
            val subSlices = subDrillMap.entries.map { PieSlice(it.key, it.value.sumOf { p -> p.second }) }.sortedByDescending { it.value }
            if (subSlices.isNotEmpty()) {
                item {
                    AllocationChartOrTableCard(
                        title = "Subcategory Allocation",
                        subtitle = "Tap a slice or row to view assets",
                        slices = subSlices,
                        currencyCode = activeCurrencyCode,
                        onSelectSlice = { slice -> selectedSubCatDrilldown = slice.label }
                    )
                }
            }
        }
        if (!category.isBankCategory && brokerAllocItems.isNotEmpty()) {
            item {
                AllocationChartOrTableCard(
                    title = "Broker Allocation",
                    subtitle = "Distribution by broker & cash custodian",
                    slices = brokerAllocItems.map { PieSlice(it.brokerName, it.totalValue) },
                    currencyCode = activeCurrencyCode,
                    onSelectSlice = { slice ->
                        selectedBrokerDrilldown = brokerAllocItems.firstOrNull { it.brokerName == slice.label }
                    }
                )
            }
        }
        if (allAssets.any { state.transactionsForAsset(it.pk).isNotEmpty() }) {
            item { TimelineChartView(assets = allAssets, state = state, currencyCode = activeCurrencyCode) }
        }
        if (!category.isBankCategory) {
            item {
                HoldingAgeDistributionCard(
                    assets = activeAssets,
                    state = state,
                    title = "${category.name} Holding Age Distribution",
                    displayInINR = useInr || category.currencyCode == "INR",
                    currencyCode = category.currencyCode
                )
            }
        }

        // Bank Category Section
        if (category.isBankCategory) {
            item {
                BankCategoryDetailSection(
                    category = category,
                    state = state,
                    bankingService = bankingService,
                    portfolioService = portfolioService,
                    onOpenBankAccount = onOpenBankAccount,
                    onOpenFixedDeposit = onOpenFixedDeposit,
                    onOpenCreditCard = onOpenCreditCard
                )
            }
        }

        // Assets Header & Controls
        if (!category.isBankCategory || allAssets.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        val titleTxt = if (soldOffAssets.isEmpty()) "Assets (${activeAssets.size} active)"
                        else "Assets (${activeAssets.size} active, ${soldOffAssets.size} sold)"
                        Text(titleTxt, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        DropdownSelector(
                            label = "Sort",
                            selectedLabel = sortOption.label,
                            options = AssetSortOption.values().map { it.label to it },
                            onSelect = { sortOption = it },
                            modifier = Modifier.width(175.dp)
                        )
                    }
                    if (subCategories.isNotEmpty()) {
                        SegmentedControl(
                            options = listOf("By Subcategory", "All Assets (${filteredActive.size})"),
                            selectedIndex = if (bySubCategory) 0 else 1,
                            onSelect = { bySubCategory = it == 0 }
                        )
                    }
                    OutlinedTextField(
                        value = searchText,
                        onValueChange = { searchText = it },
                        placeholder = { Text("Search Assets", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (soldOffAssets.isNotEmpty()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Show Sold-Off Assets (${soldOffAssets.size})", fontSize = 13.sp)
                            Switch(checked = showSoldOff, onCheckedChange = { showSoldOff = it })
                        }
                    }
                }
            }

            if (filteredActive.isEmpty() && (!showSoldOff || filteredSoldOff.isEmpty())) {
                item {
                    AppCard {
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(if (searchText.isNotEmpty()) Icons.Default.SearchOff else Icons.Default.BarChart, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(36.dp))
                            Text(if (searchText.isNotEmpty()) "No Matching Assets" else "No Active Assets", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text(
                                when {
                                    searchText.isNotEmpty() -> "No assets match \"$searchText\"."
                                    soldOffAssets.isEmpty() -> "No assets in this category yet."
                                    else -> "All assets have been sold off. Toggle above to view."
                                },
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else if (subCategories.isNotEmpty() && bySubCategory) {
                val groups = buildList {
                    subCategories.forEach { sub ->
                        val subAssets = filteredActive.filter { it.subCategoryPk == sub.pk }
                        if (subAssets.isNotEmpty()) add((sub.name as String?) to subAssets)
                    }
                    val unassigned = filteredActive.filter { it.subCategoryPk == null }
                    if (unassigned.isNotEmpty()) add(null to unassigned)
                }.let { list ->
                    if (sortOption == AssetSortOption.INVESTED_HIGH || sortOption == AssetSortOption.CURRENT_HIGH) {
                        list.sortedByDescending { (_, gAssets) ->
                            gAssets.sumOf { a ->
                                val txs = state.transactionsForAsset(a.pk)
                                if (useInr) PortfolioMetrics.currentValueInINR(a, category, txs, inrRate) else PortfolioMetrics.currentValue(a, category, txs)
                            }
                        }
                    } else list
                }
                groups.forEach { (subName, subAssets) ->
                    val grpVal = subAssets.sumOf { a ->
                        val txs = state.transactionsForAsset(a.pk)
                        if (useInr) PortfolioMetrics.currentValueInINR(a, category, txs, inrRate) else PortfolioMetrics.currentValue(a, category, txs)
                    }
                    item {
                        Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${subName ?: "Unassigned"} (${subAssets.size})",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (subName != null) AppTheme.Accent else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "$sym${grpVal.formattedCompact(activeCurrencyCode)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    items(subAssets, key = { it.pk }) { asset ->
                        CategoryAssetRowCard(asset, category, state, useInr, inrRate, sym, activeCurrencyCode, { onOpenAsset(asset.pk) }, { assetToEdit = asset }, { assetToDelete = asset })
                    }
                }
            } else {
                items(filteredActive, key = { it.pk }) { asset ->
                    CategoryAssetRowCard(asset, category, state, useInr, inrRate, sym, activeCurrencyCode, { onOpenAsset(asset.pk) }, { assetToEdit = asset }, { assetToDelete = asset })
                }
            }

            if (showSoldOff && filteredSoldOff.isNotEmpty()) {
                item { Text("Sold-Off / Completed Assets (${filteredSoldOff.size})", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(filteredSoldOff, key = { "sold-${it.pk}" }) { asset ->
                    SoldOffCategoryAssetRowCard(
                        asset = asset,
                        category = category,
                        state = state,
                        useInr = useInr,
                        inrRate = inrRate,
                        sym = sym,
                        currencyCode = activeCurrencyCode,
                        onClick = { onOpenAsset(asset.pk) },
                        onEdit = { assetToEdit = asset },
                        onDelete = { assetToDelete = asset }
                    )
                }
            }
        }
    }

    if (showManageSubCategories) {
        ManageSubCategoriesDialog(category, state, portfolioService) { showManageSubCategories = false }
    }
    if (showSubCategoryAlloc) {
        SubCategoryAllocationDialog(initialCategory = category, state = state, portfolioService = portfolioService) { showSubCategoryAlloc = false }
    }
    if (showAddAsset) {
        AssetFormDialog(state = state, assetToEdit = null, initialCategory = category, portfolioService = portfolioService) { showAddAsset = false }
    }
    assetToEdit?.let { a ->
        AssetFormDialog(state = state, assetToEdit = a, initialCategory = category, portfolioService = portfolioService) { assetToEdit = null }
    }
    if (showAddBank) {
        BankAccountFormDialog(state = state, accountToEdit = null, defaultCategoryPk = category.pk, bankingService = bankingService) { showAddBank = false }
    }
    if (showCmpConfig) {
        CategoryCmpConfigDialog(category, allAssets, portfolioService) { showCmpConfig = false }
    }
    if (showBulkCmp) {
        BulkCmpUpdateDialog(category, allAssets, bulkCmpProcessor) { showBulkCmp = false }
    }
    if (showConfigureCmpAlert) {
        AlertDialog(
            onDismissRequest = { showConfigureCmpAlert = false },
            title = { Text("CMP Auto Update") },
            text = { Text("CMP Auto Update is not configured or enabled for '${category.name}'. Configure it now?") },
            confirmButton = { TextButton(onClick = { showConfigureCmpAlert = false; showCmpConfig = true }) { Text("Configure Now") } },
            dismissButton = { TextButton(onClick = { showConfigureCmpAlert = false }) { Text("Cancel") } }
        )
    }
    assetToDelete?.let { a ->
        AlertDialog(
            onDismissRequest = { assetToDelete = null },
            title = { Text("Delete ${a.name}?") },
            text = { Text("This will permanently remove '${a.name}' and its transactions, notes, and reminders.") },
            confirmButton = {
                TextButton(
                    colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss),
                    onClick = { portfolioService.deleteAsset(a.pk); assetToDelete = null }
                ) { Text("Delete Asset") }
            },
            dismissButton = { TextButton(onClick = { assetToDelete = null }) { Text("Cancel") } }
        )
    }
    selectedSubCatDrilldown?.let { scName ->
        val itemsForSub = remember(scName, activeAssets, state.transactions, useInr, inrRate) {
            activeAssets.mapNotNull { a ->
                val label = a.subCategoryPk?.let { state.subCategoriesByPk[it]?.name } ?: "Unassigned"
                if (label != scName) return@mapNotNull null
                val txs = state.transactionsForAsset(a.pk)
                val v = if (useInr) PortfolioMetrics.currentValueInINR(a, category, txs, inrRate) else PortfolioMetrics.currentValue(a, category, txs)
                if (v > 0) PortfolioMetrics.BrokerAllocationAssetItem(a, v) else null
            }.sortedByDescending { it.value }
        }
        DrillDownAllocationDialog(
            eyebrow = "${category.name.uppercase()} · SUBCATEGORY",
            title = scName,
            heading = "ASSETS (${itemsForSub.size})",
            totalValue = itemsForSub.sumOf { it.value },
            categoryTotalValue = summary.cur,
            categoryName = category.name,
            currencyCode = activeCurrencyCode,
            items = itemsForSub,
            state = state,
            onOpenAsset = { pk -> selectedSubCatDrilldown = null; onOpenAsset(pk) },
            onDismiss = { selectedSubCatDrilldown = null }
        )
    }
    selectedBrokerDrilldown?.let { bi ->
        DrillDownAllocationDialog(
            eyebrow = "${category.name.uppercase()} · BROKER",
            title = bi.brokerName,
            heading = "HOLDINGS & CASH (${bi.assets.size})",
            totalValue = bi.totalValue,
            categoryTotalValue = summary.cur,
            categoryName = category.name,
            currencyCode = activeCurrencyCode,
            items = bi.assets,
            state = state,
            onOpenAsset = { pk -> selectedBrokerDrilldown = null; onOpenAsset(pk) },
            onDismiss = { selectedBrokerDrilldown = null }
        )
    }
    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Category?") },
            text = { Text("This will permanently delete '${category.name}' and its assets.") },
            confirmButton = {
                TextButton(
                    colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss),
                    onClick = { portfolioService.deleteCategory(category.pk); showDeleteConfirm = false; onDeleted() }
                ) { Text("Delete Category") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun RecencyStatusBadge(status: PortfolioMetrics.InvestmentRecencyStatus, labelOverride: String? = null) {
    val color = when (status) {
        PortfolioMetrics.InvestmentRecencyStatus.ACTIVE -> AppTheme.Profit
        PortfolioMetrics.InvestmentRecencyStatus.MODERATE -> AppTheme.Warning
        PortfolioMetrics.InvestmentRecencyStatus.DORMANT -> AppTheme.Loss
        PortfolioMetrics.InvestmentRecencyStatus.NEVER -> Color.Gray
    }
    Surface(shape = CircleShape, color = color.copy(alpha = 0.12f)) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Box(modifier = Modifier.size(5.dp).clip(CircleShape).background(color))
            Text(labelOverride ?: status.title, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = color)
        }
    }
}

@Composable
private fun CategoryAssetRowCard(
    asset: AssetEntity,
    category: CategoryEntity,
    state: PortfolioState,
    useInr: Boolean,
    inrRate: Double,
    sym: String,
    currencyCode: String,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val txs = state.transactionsForAsset(asset.pk)
    val hType = asset.holdingType(category)
    val inv = if (useInr) PortfolioMetrics.investedValueInINR(asset, category, txs, inrRate) else PortfolioMetrics.investedValue(asset, category, txs)
    val cur = if (useInr) PortfolioMetrics.currentValueInINR(asset, category, txs, inrRate) else PortfolioMetrics.currentValue(asset, category, txs)
    val units = PortfolioMetrics.totalUnits(asset, category, txs)
    val cmp = if (useInr) asset.currentPrice * inrRate else asset.currentPrice
    val gl = cur - inv
    val retPct = if (inv > 0) (gl / inv) * 100.0 else 0.0
    val avgBuy = if (units > 0) inv / units else 0.0
    val xirr = if (useInr) PortfolioMetrics.xirrInINR(asset, category, txs, inrRate) else PortfolioMetrics.xirr(asset, category, txs)
    val status = PortfolioMetrics.recencyStatus(asset, category, txs)
    val subCatName = asset.subCategoryPk?.let { state.subCategoriesByPk[it]?.name }
    val txCounts = PortfolioMetrics.transactionCounts(txs, state)
    var menuOpen by remember { mutableStateOf(false) }

    AppCard(modifier = Modifier.clickable(onClick = onClick)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(asset.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit", tint = AppTheme.Accent, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AppTheme.Loss, modifier = Modifier.size(16.dp))
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More", modifier = Modifier.size(16.dp))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Edit Asset") }, onClick = { menuOpen = false; onEdit() })
                            DropdownMenuItem(text = { Text("Delete Asset", color = AppTheme.Loss) }, onClick = { menuOpen = false; onDelete() })
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (asset.institutionName.isNotEmpty()) {
                    Text(asset.institutionName, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!subCatName.isNullOrEmpty()) {
                    PillBadge(subCatName, AppTheme.AccentSecondary)
                }
                RecencyStatusBadge(status)
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))

            if (hType.isNonUnitized) {
                when (hType) {
                    HoldingType.BANK_BALANCE, HoldingType.BROKER_CASH -> {
                        val brokerName = state.brokerFor(asset)?.name
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    if (hType == HoldingType.BROKER_CASH) "BROKER CASH BALANCE" else "CURRENT BALANCE",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text("$sym${cur.formattedCompact(currencyCode)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                                if (!brokerName.isNullOrBlank()) {
                                    Text("Broker: $brokerName", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            PillBadge("Cash (Net Worth Only)", AppTheme.Profit)
                        }
                    }
                    HoldingType.FIXED_DEPOSIT -> {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("CURRENT VALUE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("$sym${cur.formattedCompact(currencyCode)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                            }
                            if (asset.principalAmount > 0) {
                                val prinDisplay = if (useInr) asset.principalAmount * inrRate else asset.principalAmount
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("PRINCIPAL", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("$sym${prinDisplay.formattedCompact(currencyCode)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val matText = asset.maturityDateRawMillis?.let { "Matures: ${Formatters.formatDateAbbreviated(it)}" }
                                ?: "Payout: ${asset.payoutFrequency.replaceFirstChar { it.uppercase() }}"
                            Text(matText, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (asset.interestRate > 0) {
                                Text("Rate: ${asset.interestRate.formatted2()}% p.a.", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent)
                            }
                        }
                        if (asset.payoutFrequency != "cumulative") {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                PillBadge("${asset.payoutFrequency.replaceFirstChar { it.uppercase() }} Payout", AppTheme.Accent)
                            }
                        }
                    }
                    HoldingType.POST_OFFICE -> {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text("CURRENT VALUE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("$sym${cur.formattedCompact(currencyCode)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                            }
                            if (asset.interestRate > 0) {
                                Text("Rate: ${asset.interestRate.formatted2()}%", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent)
                            }
                        }
                        asset.maturityDateRawMillis?.let { mMillis ->
                            Text("Maturity: ${Formatters.formatDateAbbreviated(mMillis)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HoldingType.EPF -> {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column {
                                Text("ACCUMULATED BALANCE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("$sym${cur.formattedCompact(currencyCode)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                            }
                            if (asset.interestRate > 0) {
                                Text("Interest: ${asset.interestRate.formatted2()}% p.a.", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent)
                            }
                        }
                    }
                    HoldingType.INSURANCE_ANNUITY -> {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("CURRENT VALUE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("$sym${cur.formattedCompact(currencyCode)}", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                            }
                            if (asset.premiumAmount > 0) {
                                val premDisp = if (useInr) asset.premiumAmount * inrRate else asset.premiumAmount
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("PREMIUM", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("$sym${premDisp.formattedCompact(currencyCode)}/yr", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent)
                                }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            if (asset.policyNumber.isNotEmpty()) Text("Policy #: ${asset.policyNumber}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (asset.premiumTermYears > 0) Text("Term: ${asset.premiumTermYears} Yrs", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    HoldingType.INVESTMENT -> Unit
                }
            } else {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("CURRENT VALUE", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$sym${cur.formattedCompact(currencyCode)}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                        Text("Invested: $sym${inv.formattedCompact(currencyCode)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("TOTAL GAIN / LOSS", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            "${if (gl >= 0) "+" else ""}$sym${gl.formattedCompact(currencyCode)}",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (gl >= 0) AppTheme.Profit else AppTheme.Loss
                        )
                        Text(
                            "${if (gl >= 0) "+" else ""}${retPct.formatted2()}%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (gl >= 0) AppTheme.Profit else AppTheme.Loss
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Units: ${units.formatted2()} · CMP: $sym${cmp.formatted2()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (units > 0 && inv > 0) {
                            Text("Avg: $sym${avgBuy.formatted2()}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("LIFETIME XIRR", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (xirr != null) {
                            val xColor = if (xirr >= 0) AppTheme.Profit else AppTheme.Loss
                            Surface(shape = RoundedCornerShape(6.dp), color = xColor.copy(alpha = 0.12f)) {
                                Text(
                                    "${if (xirr >= 0) "+" else ""}${xirr.formatted2()}%",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = xColor,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        } else {
                            PillBadge("N/A", Color.Gray)
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                val rebalStr = if (txCounts.rebalancedSellCount > 0) " (${txCounts.rebalancedSellCount} Rebal)" else ""
                Text("Trades: ${txCounts.buyCount} Buy · ${txCounts.sellCount} Sell$rebalStr", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                PillBadge(
                    text = if (txCounts.sellCount == 0) "100% Held" else "${txCounts.buyPercentage.formatted0()}% Buy",
                    color = if (txCounts.sellCount == 0) AppTheme.Profit else AppTheme.Warning
                )
            }

            if (category.isEquityCategory) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                val va = state.valueAnalysisForAsset(asset.pk)
                if (va != null) {
                    val ivDisp = if (useInr) va.intrinsicValue * inrRate else va.intrinsicValue
                    val margin = va.valuationMarginPercent * 100.0
                    val cagr = va.overallProjectedCAGR * 100.0
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text("INTRINSIC VALUE", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("$sym${ivDisp.formatted2()}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("PROJ. CAGR", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${cagr.formatted2()}%", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = if (va.overallProjectedCAGR >= 0.15) AppTheme.Profit else AppTheme.Accent)
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            PillBadge(if (va.isUndervalued) "UNDERVALUED" else "OVERVALUED", if (va.isUndervalued) AppTheme.Profit else AppTheme.Loss)
                            Text("${if (margin >= 0) "+" else ""}${margin.formatted1()}% Margin", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = if (margin >= 0) AppTheme.Profit else AppTheme.Loss)
                        }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Default.Insights, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
                            Text("No Stock Analysis", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        PillBadge("Tap to add", AppTheme.Accent)
                    }
                }
            }

            AssetLastUpdatedBadge(asset, prefix = "Updated:")
        }
    }
}

@Composable
private fun SoldOffCategoryAssetRowCard(
    asset: AssetEntity,
    category: CategoryEntity,
    state: PortfolioState,
    useInr: Boolean,
    inrRate: Double,
    sym: String,
    currencyCode: String,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val txs = state.transactionsForAsset(asset.pk)
    val hType = asset.holdingType(category)
    val realizedPL = if (useInr) FifoCalculator.calculateInINR(txs, inrRate, hType).realizedProfitLoss
    else FifoCalculator.calculate(txs, hType).realizedProfitLoss
    val inv = if (useInr) PortfolioMetrics.lifetimeInvestedInINR(asset, category, txs, inrRate) else PortfolioMetrics.lifetimeInvested(asset, category, txs)
    val ret = if (useInr) PortfolioMetrics.lifetimeRetrievedInINR(asset, category, txs, inrRate) else PortfolioMetrics.lifetimeRetrieved(asset, category, txs)
    val boughtUnits = txs.filter { it.type == TransactionType.BUY }.sumOf { it.units }
    val soldUnits = txs.filter { it.type == TransactionType.SELL }.sumOf { it.units }
    val xirr = if (useInr) PortfolioMetrics.xirrInINR(asset, category, txs, inrRate, XirrMode.LIFETIME)
    else PortfolioMetrics.xirr(asset, category, txs, XirrMode.LIFETIME)
    var menuOpen by remember { mutableStateOf(false) }

    AppCard(modifier = Modifier.clickable(onClick = onClick)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(asset.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(shape = CircleShape, color = AppTheme.Warning) {
                        Text("SOLD", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit", tint = AppTheme.Accent, modifier = Modifier.size(16.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AppTheme.Loss, modifier = Modifier.size(16.dp))
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More", modifier = Modifier.size(16.dp))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("Edit Asset") }, onClick = { menuOpen = false; onEdit() })
                            DropdownMenuItem(text = { Text("Delete Asset", color = AppTheme.Loss) }, onClick = { menuOpen = false; onDelete() })
                        }
                    }
                }
            }
            if (asset.institutionName.isNotEmpty()) {
                Text(asset.institutionName, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("REALIZED P/L", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "$sym${realizedPL.formattedCompact(currencyCode)}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (realizedPL >= 0) AppTheme.Profit else AppTheme.Loss
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("LIFETIME XIRR", fontSize = 8.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (xirr != null) {
                        val xColor = if (xirr >= 0) AppTheme.Profit else AppTheme.Loss
                        Surface(shape = RoundedCornerShape(6.dp), color = xColor.copy(alpha = 0.12f)) {
                            Text("${if (xirr >= 0) "+" else ""}${xirr.formatted2()}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = xColor, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                        }
                    } else {
                        Text("N/A", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Invested: $sym${inv.formattedCompact(currencyCode)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Retrieved: $sym${ret.formattedCompact(currencyCode)}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!hType.isNonUnitized) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Bought: ${boughtUnits.formatted2()} units", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Sold: ${soldUnits.formatted2()} units", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            AssetLastUpdatedBadge(asset, prefix = "Updated:")
        }
    }
}

// MARK: - Manage Subcategories, Target Allocation, Subcategory Allocation

@Composable
fun ManageSubCategoriesDialog(
    category: CategoryEntity,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    var newName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<SubCategoryEntity?>(null) }
    var editName by remember { mutableStateOf("") }
    val subs = state.subCategoriesForCategory(category.pk).sortedBy { it.name.lowercase() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Manage Subcategories") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Add New Subcategory", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("e.g. Banking, Energy", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { portfolioService.addSubCategory(category.pk, newName); newName = "" },
                        enabled = newName.trim().isNotEmpty()
                    ) { Icon(Icons.Default.AddCircle, contentDescription = "Add", tint = AppTheme.Accent) }
                }
                HorizontalDivider()
                Text("Existing Subcategories (${subs.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                if (subs.isEmpty()) {
                    Text("No subcategories defined. Unmarked assets in this category will be grouped under 'Unassigned'.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    subs.forEach { sub ->
                        val count = state.assets.count { it.subCategoryPk == sub.pk }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(sub.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("$count assets", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { renameTarget = sub; editName = sub.name }) {
                                Icon(Icons.Default.Edit, contentDescription = "Rename", tint = AppTheme.Accent, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { portfolioService.deleteSubCategory(sub.pk) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AppTheme.Loss, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )

    renameTarget?.let { sub ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Subcategory") },
            text = {
                OutlinedTextField(value = editName, onValueChange = { editName = it }, label = { Text("Subcategory Name") }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    if (editName.trim().isNotEmpty()) portfolioService.renameSubCategory(sub.pk, editName)
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }
}

@Composable
fun TargetAllocationConfigDialog(
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    val allocations = remember(state.categories) {
        mutableStateMapOf<Long, Double>().apply {
            state.categories.forEach { put(it.pk, it.targetAllocationPercent) }
        }
    }
    val totalSum = allocations.values.sum()
    val isSumValid = state.categories.isNotEmpty() && abs(totalSum - 100.0) < 0.01

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Target Allocations") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.categories.isEmpty()) {
                    Text("Please add some categories first to configure target allocations.", fontSize = 13.sp)
                } else {
                    state.categories.forEach { cat ->
                        val valPct = allocations[cat.pk] ?: 0.0
                        Column {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(cat.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("${valPct.toInt()}%", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                            }
                            Slider(
                                value = valPct.toFloat(),
                                onValueChange = { allocations[cat.pk] = kotlin.math.round(it).toDouble() },
                                valueRange = 0f..100f
                            )
                        }
                    }
                    HorizontalDivider()
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Total Target Sum", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text("${totalSum.formatted1()}%", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (isSumValid) AppTheme.Profit else AppTheme.Loss)
                    }
                    if (!isSumValid) {
                        Text("The target allocations must sum up to exactly 100%.", fontSize = 11.sp, color = AppTheme.Loss)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = isSumValid, onClick = {
                portfolioService.updateTargetAllocations(allocations.toMap())
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun SubCategoryAllocationDialog(
    initialCategory: CategoryEntity?,
    state: PortfolioState,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    var selectedCatPk by remember { mutableStateOf(initialCategory?.pk ?: state.categories.firstOrNull()?.pk) }
    var showTargetConfig by remember { mutableStateOf(false) }
    var showManageSubs by remember { mutableStateOf(false) }
    val cat = selectedCatPk?.let { state.categoriesByPk[it] } ?: state.categories.firstOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Asset Allocation & Drift") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.categories.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(state.categories, key = { it.pk }) { c ->
                            FilterChip(
                                selected = cat?.pk == c.pk,
                                onClick = { selectedCatPk = c.pk },
                                label = { Text(c.name, fontSize = 11.sp) }
                            )
                        }
                    }
                }
                if (cat != null) {
                    val rate = PortfolioMetrics.currentInrExchangeRate(cat, state.currencies)
                    val assetsInCat = state.assetsForCategory(cat.pk).filter { !PortfolioMetrics.isSoldOff(it, cat, state.transactionsForAsset(it.pk)) }
                    val subs = state.subCategoriesForCategory(cat.pk).sortedBy { it.name.lowercase() }
                    val catTotal = assetsInCat.sumOf { PortfolioMetrics.currentValueInINR(it, cat, state.transactionsForAsset(it.pk), rate) }
                    val expandedSubs = remember(cat.pk) { mutableStateMapOf<Long, Boolean>() }

                    fun driftColor(drift: Double): Color = when {
                        abs(drift) <= 1.5 -> AppTheme.Profit
                        abs(drift) <= 5.0 -> AppTheme.Warning
                        else -> AppTheme.Loss
                    }

                    Text("Total: ₹${catTotal.formattedComma()} · ${assetsInCat.size} assets · ${subs.size} subcategories", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    if (cat.currencyCode != "INR") {
                        Text("Category Currency: ${cat.currencyCode} (Rate: ₹${rate.formatted2()})", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showTargetConfig = true }) { Text("Set Targets", fontSize = 11.sp) }
                        OutlinedButton(onClick = { showManageSubs = true }) { Text("Manage Subcategories", fontSize = 11.sp) }
                    }
                    val subTargetSum = subs.sumOf { it.targetAllocationPercent }
                    if (subs.isNotEmpty() && abs(subTargetSum - 100.0) >= 0.01) {
                        Text("Warning: Subcategory Target Sum is ${subTargetSum.formatted0()}% (must sum up to 100%)", fontSize = 11.sp, color = AppTheme.Warning)
                    }

                    data class SubGroupData(val pkKey: Long, val name: String, val targetPct: Double, val assets: List<AssetEntity>)
                    val groupList = buildList {
                        subs.forEach { s -> add(SubGroupData(s.pk, s.name, s.targetAllocationPercent, assetsInCat.filter { it.subCategoryPk == s.pk })) }
                        val unassigned = assetsInCat.filter { it.subCategoryPk == null }
                        if (unassigned.isNotEmpty()) add(SubGroupData(-1L, "Unassigned", 0.0, unassigned))
                    }

                    groupList.forEach { grp ->
                        val subVal = grp.assets.sumOf { PortfolioMetrics.currentValueInINR(it, cat, state.transactionsForAsset(it.pk), rate) }
                        val actPct = if (catTotal > 0) (subVal / catTotal) * 100.0 else 0.0
                        val drift = actPct - grp.targetPct
                        val dColor = driftColor(drift)
                        val isExpanded = expandedSubs[grp.pkKey] == true
                        Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable { expandedSubs[grp.pkKey] = !isExpanded },
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                        Icon(
                                            if (isExpanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                                            contentDescription = null,
                                            tint = AppTheme.Accent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text("${grp.name} (${grp.assets.size})", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text("₹${subVal.formattedComma()}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        Text("${actPct.formatted1()}% Act vs ${grp.targetPct.formatted0()}% Tgt", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(modifier = Modifier.weight(1f).height(14.dp), contentAlignment = Alignment.CenterStart) {
                                        Box(modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Color.Gray.copy(alpha = 0.18f)))
                                        val actFrac = (actPct / 100.0).coerceIn(0.005, 1.0).toFloat()
                                        Box(modifier = Modifier.fillMaxWidth(actFrac).height(8.dp).clip(RoundedCornerShape(4.dp)).background(dColor))
                                    }
                                    PillBadge("${if (drift >= 0) "+" else ""}${drift.formatted1()}% Drift", dColor)
                                }
                                if (isExpanded && grp.assets.isNotEmpty()) {
                                    HorizontalDivider()
                                    grp.assets.forEach { a ->
                                        val aVal = PortfolioMetrics.currentValueInINR(a, cat, state.transactionsForAsset(a.pk), rate)
                                        val aCatPct = if (catTotal > 0) (aVal / catTotal) * 100.0 else 0.0
                                        val aTgtPct = a.targetAllocationPercent
                                        val aDrift = aCatPct - aTgtPct
                                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(a.name, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("${aCatPct.formatted1()}% of Cat${if (aTgtPct > 0) " · Tgt ${aTgtPct.formatted1()}%" else ""}", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text("₹${aVal.formattedComma()}", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                                if (aTgtPct > 0) {
                                                    Text("${if (aDrift >= 0) "+" else ""}${aDrift.formatted1()}%", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = driftColor(aDrift))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )

    if (showManageSubs && cat != null) {
        ManageSubCategoriesDialog(cat, state, portfolioService) { showManageSubs = false }
    }
    if (showTargetConfig && cat != null) {
        val subs = state.subCategoriesForCategory(cat.pk).sortedBy { it.name.lowercase() }
        val activeAssets = state.assetsForCategory(cat.pk).filter { !PortfolioMetrics.isSoldOff(it, cat, state.transactionsForAsset(it.pk)) }
        val subMap = remember(subs) { mutableStateMapOf<Long, Double>().apply { subs.forEach { put(it.pk, it.targetAllocationPercent) } } }
        val assetMap = remember(activeAssets) { mutableStateMapOf<Long, Double>().apply { activeAssets.forEach { put(it.pk, it.targetAllocationPercent) } } }
        var configureAssets by remember { mutableStateOf(activeAssets.any { it.targetAllocationPercent > 0 }) }
        val subSum = subMap.values.sum()
        val isSubValid = subs.isEmpty() || abs(subSum - 100.0) < 0.01

        AlertDialog(
            onDismissRequest = { showTargetConfig = false },
            title = { Text("Configure Targets (${cat.name})") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Category Target Allocation: ${cat.targetAllocationPercent.formatted1()}%", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    subs.forEach { s ->
                        val v = subMap[s.pk] ?: 0.0
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(s.name, fontSize = 12.sp); Text("${v.toInt()}%", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Slider(value = v.toFloat(), onValueChange = { subMap[s.pk] = kotlin.math.round(it).toDouble() }, valueRange = 0f..100f)
                    }
                    if (subs.isNotEmpty()) {
                        Text("Subcategories Target Sum: ${subSum.formatted1()}%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = if (isSubValid) AppTheme.Profit else AppTheme.Loss)
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Configure Individual Asset Targets", fontSize = 12.sp)
                        Switch(checked = configureAssets, onCheckedChange = { configureAssets = it })
                    }
                    if (configureAssets) {
                        activeAssets.forEach { a ->
                            val v = assetMap[a.pk] ?: 0.0
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(a.name, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${v.formatted1()}%", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                            Slider(value = v.toFloat(), onValueChange = { assetMap[a.pk] = ((it * 2).toInt() / 2.0) }, valueRange = 0f..100f)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = isSubValid, onClick = {
                    portfolioService.updateSubCategoryAndAssetTargets(subMap.toMap(), if (configureAssets) assetMap.toMap() else emptyMap())
                    showTargetConfig = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showTargetConfig = false }) { Text("Cancel") } }
        )
    }
}

// MARK: - Asset List, All Assets, Asset Form, More Tools

enum class RecencySortMode(val label: String) {
    OLDEST_FIRST("Oldest Investment (Dormant)"),
    NEWEST_FIRST("Newest Investment"),
    NAME_ASC("Asset Name")
}

@Composable
fun AssetListScreen(
    state: PortfolioState,
    portfolioService: PortfolioService,
    onOpenAsset: (Long) -> Unit,
    onOpenMoreTools: () -> Unit,
    onOpenImportWizard: () -> Unit
) {
    var viewMode by remember { mutableStateOf(0) } // 0 = Summary, 1 = Manage
    var searchText by remember { mutableStateOf("") }
    var showAddSheet by remember { mutableStateOf(false) }
    var assetToEdit by remember { mutableStateOf<AssetEntity?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onOpenMoreTools) {
                Icon(Icons.Default.MoreHoriz, contentDescription = "More Options", tint = AppTheme.Accent)
            }
            SegmentedControl(
                options = listOf("Summary", "Manage"),
                selectedIndex = viewMode,
                onSelect = { viewMode = it },
                modifier = Modifier.weight(1f)
            )
            if (viewMode == 1) {
                IconButton(onClick = { showAddSheet = true }, enabled = state.categories.isNotEmpty()) {
                    Icon(Icons.Default.AddCircle, contentDescription = "Add Asset", tint = if (state.categories.isNotEmpty()) AppTheme.Accent else Color.Gray)
                }
            }
        }

        if (viewMode == 0) {
            AllAssetsSummaryView(
                state = state,
                onOpenAsset = onOpenAsset,
                onOpenImportWizard = onOpenImportWizard
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    placeholder = { Text("Search Assets", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                )
                Spacer(Modifier.height(8.dp))
                val filteredAssets = remember(state.assets, searchText) {
                    if (searchText.trim().isEmpty()) state.assets
                    else state.assets.filter { it.name.contains(searchText, ignoreCase = true) || it.ticker.contains(searchText, ignoreCase = true) }
                }
                if (filteredAssets.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(if (searchText.isEmpty()) "No Assets" else "No Matching Assets", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.categories.forEach { cat ->
                            val assetsInCat = filteredAssets.filter { it.categoryPk == cat.pk }
                            if (assetsInCat.isNotEmpty()) {
                                item { Text(cat.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent) }
                                items(assetsInCat, key = { it.pk }) { asset ->
                                    ManageAssetRowCard(asset, cat, state, { onOpenAsset(asset.pk) }, { assetToEdit = asset }, { portfolioService.deleteAsset(asset.pk) })
                                }
                            }
                        }
                        val uncat = filteredAssets.filter { it.categoryPk == null }
                        if (uncat.isNotEmpty()) {
                            item { Text("Uncategorized", fontSize = 13.sp, fontWeight = FontWeight.Bold) }
                            items(uncat, key = { "uncat-${it.pk}" }) { asset ->
                                ManageAssetRowCard(asset, null, state, { onOpenAsset(asset.pk) }, { assetToEdit = asset }, { portfolioService.deleteAsset(asset.pk) })
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        AssetFormDialog(state, null, null, portfolioService) { showAddSheet = false }
    }
    assetToEdit?.let { a ->
        AssetFormDialog(state, a, state.categoryFor(a), portfolioService) { assetToEdit = null }
    }
}

@Composable
private fun ManageAssetRowCard(
    asset: AssetEntity,
    category: CategoryEntity?,
    state: PortfolioState,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val txs = state.transactionsForAsset(asset.pk)
    val hType = asset.holdingType(category)
    val recencyText = PortfolioMetrics.lastInvestedFormattedText(asset, category, txs)
    val recencyStatus = PortfolioMetrics.recencyStatus(asset, category, txs)
    val units = PortfolioMetrics.totalUnits(asset, category, txs)
    val curVal = PortfolioMetrics.currentValue(asset, category, txs)
    val subtitleText = when (hType) {
        HoldingType.INVESTMENT -> "Units: ${units.formatted2()} · Cur Price: ${asset.currentPrice.formattedComma()}"
        HoldingType.BROKER_CASH -> {
            val bName = state.brokerFor(asset)?.name
            if (!bName.isNullOrBlank()) "$bName · Cash Balance: ${curVal.formattedComma()}"
            else "Broker Cash Balance: ${curVal.formattedComma()}"
        }
        HoldingType.BANK_BALANCE -> "Account Balance: ${curVal.formattedComma()}"
        HoldingType.FIXED_DEPOSIT -> buildString {
            append("Current Value: ${curVal.formattedComma()}")
            if (asset.interestRate > 0) append(" · ${asset.interestRate.formatted2()}% p.a.")
        }
        HoldingType.POST_OFFICE -> buildString {
            append("Balance: ${curVal.formattedComma()}")
            if (asset.interestRate > 0) append(" · ${asset.interestRate.formatted2()}%")
        }
        HoldingType.EPF -> buildString {
            append("Accumulated Balance: ${curVal.formattedComma()}")
            if (asset.interestRate > 0) append(" · ${asset.interestRate.formatted2()}%")
        }
        HoldingType.INSURANCE_ANNUITY -> buildString {
            append("Policy Value: ${curVal.formattedComma()}")
            if (asset.premiumAmount > 0) append(" · Premium: ${asset.premiumAmount.formattedComma()}/yr")
        }
    }
    AppCard(modifier = Modifier.clickable(onClick = onClick)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(asset.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (asset.ticker.isNotEmpty()) PillBadge(asset.ticker, AppTheme.Accent)
                    PillBadge(hType.displayName, AppTheme.AccentSecondary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Category: ${category?.name ?: "Uncategorized"}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    RecencyStatusBadge(recencyStatus, labelOverride = "Last Buy: $recencyText")
                }
                Text(subtitleText, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                AssetLastUpdatedBadge(asset, prefix = "Updated:")
            }
            Row {
                IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, contentDescription = "Edit", tint = AppTheme.Accent, modifier = Modifier.size(18.dp)) }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Delete", tint = AppTheme.Loss, modifier = Modifier.size(18.dp)) }
            }
        }
    }
}

@Composable
fun AllAssetsSummaryView(
    state: PortfolioState,
    onOpenAsset: (Long) -> Unit,
    onOpenImportWizard: () -> Unit
) {
    var selectedTab by remember { mutableStateOf(0) } // 0 = Financial Summary, 1 = Recency Matrix
    var sortMode by remember { mutableStateOf(RecencySortMode.OLDEST_FIRST) }
    var selectedRecencyStatus by remember { mutableStateOf<PortfolioMetrics.InvestmentRecencyStatus?>(null) }
    var searchText by remember { mutableStateOf("") }
    var showPromptDialog by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    val summaryData = remember(state) {
        data class Row(val asset: AssetEntity, val cat: CategoryEntity?, val invInr: Double, val curInr: Double, val glInr: Double, val glPct: Double?, val recencyText: String, val recencyStatus: PortfolioMetrics.InvestmentRecencyStatus)
        data class Group(val catName: String, val rows: List<Row>, val totInv: Double, val totCur: Double)

        var totalVal = 0.0
        var totalInv = 0.0
        val groups = mutableListOf<Group>()
        for (cat in state.categories) {
            val rate = PortfolioMetrics.currentInrExchangeRate(cat, state.currencies)
            val rows = state.assetsForCategory(cat.pk).mapNotNull { asset ->
                val txs = state.transactionsForAsset(asset.pk)
                if (PortfolioMetrics.isSoldOff(asset, cat, txs)) return@mapNotNull null
                val units = PortfolioMetrics.totalUnits(asset, cat, txs)
                if (units <= 0) return@mapNotNull null
                val inv = PortfolioMetrics.investedValueInINR(asset, cat, txs, rate)
                val cur = PortfolioMetrics.currentValueInINR(asset, cat, txs, rate)
                val gl = cur - inv
                val pct = if (inv > 0) (gl / inv) * 100.0 else null
                Row(asset, cat, inv, cur, gl, pct, PortfolioMetrics.lastInvestedFormattedText(asset, cat, txs), PortfolioMetrics.recencyStatus(asset, cat, txs))
            }.sortedByDescending { it.curInr }
            if (rows.isNotEmpty()) {
                val gInv = rows.sumOf { it.invInr }
                val gCur = rows.sumOf { it.curInr }
                totalInv += gInv; totalVal += gCur
                groups.add(Group(cat.name, rows, gInv, gCur))
            }
        }
        groups.sortByDescending { it.totCur }
        Triple(totalVal, totalInv, groups)
    }

    val (totalValueINR, totalInvestedINR, categoryGroups) = summaryData

    fun buildLlmPrompt(): String = buildString {
        val totalGL = totalValueINR - totalInvestedINR
        val totalGLPct = if (totalInvestedINR > 0) (totalGL / totalInvestedINR) * 100.0 else 0.0
        val totalActiveCount = categoryGroups.sumOf { it.rows.size }
        val dateStr = Formatters.formatDateTimeAbbreviated(System.currentTimeMillis())

        appendLine("# All Portfolio Assets & Holdings Analysis Request")
        appendLine()
        appendLine("**Export Timestamp**: $dateStr")
        appendLine("**Total Portfolio Value (Net Worth)**: ₹${totalValueINR.formattedComma()}")
        appendLine("**Total Capital Invested (Given)**: ₹${totalInvestedINR.formattedComma()}")
        appendLine("**Overall Unrealized Gain / Loss**: ${if (totalGL >= 0) "+" else ""}₹${totalGL.formattedComma()} (${if (totalGLPct >= 0) "+" else ""}${totalGLPct.formatted2()}%)")
        appendLine("**Active Portfolio Holdings**: $totalActiveCount asset(s) across ${categoryGroups.size} category/categories")
        appendLine()
        appendLine("---")
        appendLine()
        appendLine("## 📊 1. Portfolio Breakdown by Category")
        appendLine()
        for (g in categoryGroups) {
            val catPct = if (totalValueINR > 0) (g.totCur / totalValueINR) * 100.0 else 0.0
            val catGL = g.totCur - g.totInv
            val catGLPct = if (g.totInv > 0) (catGL / g.totInv) * 100.0 else 0.0
            appendLine("### Category: ${g.catName}")
            appendLine("- **Current Value**: ₹${g.totCur.formattedComma()} (${catPct.formatted2()}% of Portfolio)")
            appendLine("- **Invested Capital (Given)**: ₹${g.totInv.formattedComma()}")
            appendLine("- **Unrealized Gain / Loss**: ${if (catGL >= 0) "+" else ""}₹${catGL.formattedComma()} (${if (catGLPct >= 0) "+" else ""}${catGLPct.formatted2()}%)")
            appendLine("- **Active Assets**: ${g.rows.size} asset(s)")
            appendLine()
        }
        appendLine("---")
        appendLine()
        appendLine("## 📈 2. Detailed Asset-by-Asset Holdings")
        appendLine()
        for (g in categoryGroups) {
            appendLine("### Category: ${g.catName}")
            appendLine()
            g.rows.forEachIndexed { idx, r ->
                val asset = r.asset
                val cat = r.cat
                val txs = state.transactionsForAsset(asset.pk)
                val hType = asset.holdingType(cat)
                val units = PortfolioMetrics.totalUnits(asset, cat, txs)
                val assetGL = r.curInr - r.invInr
                val assetGLPct = if (r.invInr > 0) (assetGL / r.invInr) * 100.0 else 0.0
                val alloc = if (totalValueINR > 0) (r.curInr / totalValueINR) * 100.0 else 0.0

                append("${idx + 1}. **${asset.name}**")
                if (asset.ticker.isNotEmpty()) append(" (${asset.ticker})")
                appendLine()
                appendLine("   - **Holding Type**: ${hType.displayName}")
                asset.subCategoryPk?.let { state.subCategoriesByPk[it]?.name }?.takeIf { it.isNotEmpty() }?.let {
                    appendLine("   - **Sub-Category**: $it")
                }
                appendLine("   - **Invested Amount (Capital Given)**: ₹${r.invInr.formattedComma()}")
                appendLine("   - **Current Market Value**: ₹${r.curInr.formattedComma()}")
                appendLine("   - **Unrealized Profit / Loss**: ${if (assetGL >= 0) "+" else ""}₹${assetGL.formattedComma()} (${if (assetGLPct >= 0) "+" else ""}${assetGLPct.formatted2()}%)")
                appendLine("   - **Portfolio Net Worth Share**: ${alloc.formatted2()}%")
                if (!hType.isNonUnitized) {
                    val avgBuy = if (units > 0) r.invInr / units else 0.0
                    appendLine("   - **Units / Quantity**: ${units.formatted2()} units")
                    appendLine("   - **Current Unit Price / NAV**: ₹${asset.currentPrice.formattedComma()}")
                    appendLine("   - **Average Buy Cost / Unit**: ₹${avgBuy.formattedComma()}")
                    val taxRes = FifoCalculator.calculateTax(asset, cat, txs, state.currencies)
                    val ltcgCnt = taxRes.activeLots.count { it.taxCategory == TaxClassification.LTCG }
                    val stcgCnt = taxRes.activeLots.count { it.taxCategory == TaxClassification.STCG || it.taxCategory == TaxClassification.SLAB }
                    if (ltcgCnt > 0 || stcgCnt > 0) {
                        appendLine("   - **Tax Lots**: $ltcgCnt LTCG lot(s), $stcgCnt STCG lot(s)")
                    }
                } else {
                    if (asset.interestRate > 0) appendLine("   - **Interest Rate**: ${asset.interestRate.formatted2()}%")
                    if (asset.principalAmount > 0) appendLine("   - **Principal Amount**: ₹${asset.principalAmount.formattedComma()}")
                    if (asset.premiumAmount > 0) appendLine("   - **Annual Premium**: ₹${asset.premiumAmount.formattedComma()}/yr")
                    if (asset.institutionName.isNotEmpty()) appendLine("   - **Institution**: ${asset.institutionName}")
                    asset.maturityDateRawMillis?.let { appendLine("   - **Maturity Date**: ${Formatters.formatDateAbbreviated(it)}") }
                }
                appendLine("   - **Last Investment Recency**: ${r.recencyText} [Status: ${r.recencyStatus.rawValue}]")
                appendLine()
            }
        }
        val closedAssets = state.assets.filter { a ->
            val cat = state.categoryFor(a)
            PortfolioMetrics.isSoldOff(a, cat, state.transactionsForAsset(a.pk))
        }
        if (closedAssets.isNotEmpty()) {
            appendLine("---")
            appendLine()
            appendLine("## 🏁 3. Closed / Fully Exited Assets (${closedAssets.size} Assets)")
            appendLine()
            closedAssets.forEachIndexed { idx, a ->
                val catName = state.categoryFor(a)?.name ?: "General"
                appendLine("${idx + 1}. **${a.name}** ($catName) - Fully Exited / Completed")
            }
            appendLine()
        }
        appendLine("---")
        appendLine()
        appendLine("## 🤖 LLM Prompt Instructions & Guidance")
        appendLine("Please analyze my portfolio holdings, capital deployed, allocation distribution, and investment recency detailed above:")
        appendLine("1. Evaluate my overall asset allocation and concentration across categories and individual assets.")
        appendLine("2. Identify any underperforming or dormant holdings (where last investment is dormant/idle) that may require topping up or re-allocation.")
        appendLine("3. Provide tailored, actionable recommendations for portfolio rebalancing and risk mitigation.")
    }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (toastMsg != null) {
            Surface(color = AppTheme.Profit.copy(alpha = 0.16f), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Text(toastMsg!!, color = AppTheme.Profit, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(10.dp))
            }
        }

        // Top KPI + Actions
        AppCard {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text("CONSOLIDATED NETWORTH", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("₹${totalValueINR.formattedComma()}", fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                    Text("INVESTED: ₹${totalInvestedINR.formattedComma()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    GainLossBadge(value = totalValueINR - totalInvestedINR, percentage = if (totalInvestedINR > 0) ((totalValueINR - totalInvestedINR) / totalInvestedINR) * 100.0 else null)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = {
                            val prompt = buildLlmPrompt()
                            clipboard.setText(AnnotatedString(prompt))
                            toastMsg = "Copied All Assets Prompt to Clipboard!"
                        }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) {
                            Text("Copy LLM", fontSize = 10.sp)
                        }
                        OutlinedButton(onClick = { showPromptDialog = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) {
                            Text("Preview", fontSize = 10.sp)
                        }
                        Button(onClick = onOpenImportWizard, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp), modifier = Modifier.height(28.dp)) {
                            Text("Import", fontSize = 10.sp)
                        }
                    }
                }
            }
        }

        SegmentedControl(
            options = listOf("Financial Summary", "Investment Recency Matrix"),
            selectedIndex = selectedTab,
            onSelect = { selectedTab = it }
        )

        if (selectedTab == 0) {
            if (categoryGroups.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No Active Assets", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                val hScroll = rememberScrollState()
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    item {
                        Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(8.dp)) {
                            Text("ASSET NAME", fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(135.dp))
                            Row(modifier = Modifier.horizontalScroll(hScroll), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("INVESTED", fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(80.dp))
                                Text("CURRENT", fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(80.dp))
                                Text("G/L RETURN", fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(95.dp))
                                Text("LAST INVESTED", fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(115.dp))
                                Text("UPDATED", fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(85.dp))
                                Text("ALLOC", fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(55.dp))
                            }
                        }
                    }
                    categoryGroups.forEach { group ->
                        val grpPct = if (totalValueINR > 0) (group.totCur / totalValueINR) * 100.0 else 0.0
                        item {
                            Row(modifier = Modifier.fillMaxWidth().background(AppTheme.Accent.copy(alpha = 0.07f)).padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(group.catName, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                                Text("₹${group.totCur.formattedComma()} (${grpPct.formatted2()}%)", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        items(group.rows, key = { it.asset.pk }) { row ->
                            val alloc = if (totalValueINR > 0) (row.curInr / totalValueINR) * 100.0 else 0.0
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .clickable { onOpenAsset(row.asset.pk) }
                                    .padding(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(row.asset.name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(135.dp))
                                Row(modifier = Modifier.horizontalScroll(hScroll), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("₹${row.invInr.formattedComma()}", fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(85.dp))
                                    Text("₹${row.curInr.formattedComma()}", fontSize = 11.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, modifier = Modifier.width(85.dp))
                                    Box(modifier = Modifier.width(95.dp)) { GainLossBadge(row.glInr, row.glPct, isCompact = true) }
                                    Text(row.recencyText, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(115.dp))
                                    Box(modifier = Modifier.width(85.dp)) { AssetLastUpdatedBadge(row.asset, prefix = "") }
                                    Text("${alloc.formatted2()}%", fontSize = 11.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.width(55.dp))
                                }
                            }
                        }
                    }
                }
            }
        } else {
            // Recency Matrix
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
                Text("INVESTMENT RECENCY & DISCIPLINE MATRIX", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                DropdownSelector(
                    label = "Sort By",
                    selectedLabel = sortMode.label,
                    options = RecencySortMode.values().map { it.label to it },
                    onSelect = { sortMode = it }
                )
                OutlinedTextField(
                    value = searchText,
                    onValueChange = { searchText = it },
                    placeholder = { Text("Filter asset by name or category...", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                val allActiveAssets = remember(state) {
                    state.assets.filter { asset ->
                        val cat = state.categoryFor(asset)
                        !PortfolioMetrics.isSoldOff(asset, cat, state.transactionsForAsset(asset.pk))
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(selected = selectedRecencyStatus == null, onClick = { selectedRecencyStatus = null }, label = { Text("All (${allActiveAssets.size})", fontSize = 11.sp) })
                    }
                    items(PortfolioMetrics.InvestmentRecencyStatus.values()) { st ->
                        val cnt = allActiveAssets.count { PortfolioMetrics.recencyStatus(it, state.categoryFor(it), state.transactionsForAsset(it.pk)) == st }
                        FilterChip(selected = selectedRecencyStatus == st, onClick = { selectedRecencyStatus = st }, label = { Text("${st.shortLabel} ($cnt)", fontSize = 11.sp) })
                    }
                }

                val matrixList = remember(allActiveAssets, searchText, selectedRecencyStatus, sortMode, state.transactions) {
                    allActiveAssets.filter { asset ->
                        val cat = state.categoryFor(asset)
                        val txs = state.transactionsForAsset(asset.pk)
                        val matchSearch = searchText.trim().isEmpty() || asset.name.contains(searchText, true) || (cat?.name?.contains(searchText, true) == true)
                        val matchStatus = selectedRecencyStatus == null || PortfolioMetrics.recencyStatus(asset, cat, txs) == selectedRecencyStatus
                        matchSearch && matchStatus
                    }.sortedWith { a, b ->
                        val dA = PortfolioMetrics.daysSinceLastInvestment(a, state.categoryFor(a), state.transactionsForAsset(a.pk)) ?: Int.MAX_VALUE
                        val dB = PortfolioMetrics.daysSinceLastInvestment(b, state.categoryFor(b), state.transactionsForAsset(b.pk)) ?: Int.MAX_VALUE
                        when (sortMode) {
                            RecencySortMode.OLDEST_FIRST -> dB.compareTo(dA)
                            RecencySortMode.NEWEST_FIRST -> dA.compareTo(dB)
                            RecencySortMode.NAME_ASC -> a.name.lowercase().compareTo(b.name.lowercase())
                        }
                    }
                }

                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(matrixList, key = { it.pk }) { asset ->
                        val cat = state.categoryFor(asset)
                        val txs = state.transactionsForAsset(asset.pk)
                        val status = PortfolioMetrics.recencyStatus(asset, cat, txs)
                        AppCard(modifier = Modifier.clickable { onOpenAsset(asset.pk) }) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text(asset.name, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                        Text("(${cat?.name ?: "General"})", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text("Last Buy: ${PortfolioMetrics.lastInvestedFormattedText(asset, cat, txs)}", fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                    AssetLastUpdatedBadge(asset, prefix = "Updated:")
                                }
                                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    RecencyStatusBadge(status, labelOverride = status.rawValue)
                                    if (!asset.holdingType(cat).isNonUnitized) {
                                        val taxRes = FifoCalculator.calculateTax(asset, cat, txs, state.currencies)
                                        val ltcgLots = taxRes.activeLots.count { it.taxCategory == TaxClassification.LTCG }
                                        val stcgLots = taxRes.activeLots.count { it.taxCategory == TaxClassification.STCG || it.taxCategory == TaxClassification.SLAB }
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            if (ltcgLots > 0) PillBadge("LTCG: $ltcgLots lots", AppTheme.Profit)
                                            if (stcgLots > 0) PillBadge("STCG: $stcgLots lots", AppTheme.Warning)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPromptDialog) {
        val promptText = remember(categoryGroups) { buildLlmPrompt() }
        AlertDialog(
            onDismissRequest = { showPromptDialog = false },
            title = { Text("LLM Portfolio Prompt") },
            text = {
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(promptText, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(promptText))
                    toastMsg = "Copied Prompt to Clipboard!"
                    showPromptDialog = false
                }) { Text("Copy Prompt") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { AndroidFileShare.sharePlainText(context, "Portfolio Summary", promptText) }) { Text("Share") }
                    TextButton(onClick = { showPromptDialog = false }) { Text("Done") }
                }
            }
        )
    }
}

// MARK: - Asset Form Dialog (All 6 HoldingType dynamic sections)

@Composable
fun AssetFormDialog(
    state: PortfolioState,
    assetToEdit: AssetEntity?,
    initialCategory: CategoryEntity?,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    val initCat = assetToEdit?.let { state.categoryFor(it) } ?: initialCategory
    var selectedHoldingType by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.holdingType(initCat) ?: HoldingType.INVESTMENT) }
    var selectedCategoryPk by remember(assetToEdit?.pk) { mutableStateOf(initCat?.pk) }
    var selectedSubCatPk by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.subCategoryPk) }
    var selectedBrokerPk by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.brokerPk) }
    var name by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.name ?: "") }
    var ticker by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.ticker ?: "") }
    var externalCmpSymbol by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.externalCmpSymbol ?: "") }
    var institutionName by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.institutionName ?: "") }
    var currentBalanceStr by remember(assetToEdit?.pk) { mutableStateOf(if (assetToEdit != null && assetToEdit.currentPrice > 0) assetToEdit.currentPrice.formattedPlain() else "") }
    var principalStr by remember(assetToEdit?.pk) { mutableStateOf(if (assetToEdit != null && assetToEdit.principalAmount > 0) assetToEdit.principalAmount.formattedPlain() else "") }
    var interestRateStr by remember(assetToEdit?.pk) { mutableStateOf(if (assetToEdit != null && assetToEdit.interestRate > 0) assetToEdit.interestRate.formattedPlain() else "") }
    var payoutFrequency by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.payoutFrequency ?: "cumulative") }
    var hasMaturityDate by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.maturityDateRawMillis != null) }
    var maturityDateMillis by remember(assetToEdit?.pk) {
        mutableStateOf(assetToEdit?.maturityDateRawMillis ?: java.util.Calendar.getInstance().apply { add(java.util.Calendar.YEAR, 5) }.timeInMillis)
    }
    var policyNumber by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.policyNumber ?: "") }
    var premiumAmountStr by remember(assetToEdit?.pk) { mutableStateOf(if (assetToEdit != null && assetToEdit.premiumAmount > 0) assetToEdit.premiumAmount.formattedPlain() else "") }
    var premiumTermStr by remember(assetToEdit?.pk) { mutableStateOf(if (assetToEdit != null && assetToEdit.premiumTermYears > 0) assetToEdit.premiumTermYears.toString() else "") }
    var isCompleted by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.isCompleted ?: false) }
    var trackLastUpdated by remember(assetToEdit?.pk) { mutableStateOf(if (assetToEdit == null) true else assetToEdit.lastUpdatedDateRawMillis != null) }
    var lastUpdatedMillis by remember(assetToEdit?.pk) { mutableStateOf(assetToEdit?.lastUpdatedDateRawMillis ?: System.currentTimeMillis()) }

    val selectedCat = selectedCategoryPk?.let { state.categoriesByPk[it] }
    val subCats = remember(selectedCategoryPk, state.subCategories) {
        selectedCategoryPk?.let { state.subCategoriesForCategory(it).sortedBy { s -> s.name.lowercase() } }.orEmpty()
    }
    val namePlaceholder = when (selectedHoldingType) {
        HoldingType.INVESTMENT -> "Asset Name (e.g. Reliance, Apple Inc)"
        HoldingType.BROKER_CASH -> "Broker Cash Name (e.g. Zerodha Cash Balance)"
        HoldingType.BANK_BALANCE -> "Account Name (e.g. HDFC Savings)"
        HoldingType.FIXED_DEPOSIT -> "FD Name (e.g. SBI 1-Yr FD)"
        HoldingType.POST_OFFICE -> "Scheme Name (e.g. PPF Account, NSC V)"
        HoldingType.EPF -> "EPF Account Name / UAN"
        HoldingType.INSURANCE_ANNUITY -> "Policy Name (e.g. LIC Jeevan Umang)"
    }
    val cmpPlaceholder = when {
        selectedCat != null && selectedCat.cmpConfig.baseURL.contains("mfapi", true) -> "External CMP Symbol (e.g. 122639)"
        selectedCat != null && selectedCat.cmpConfig.baseURL.contains("yahoo", true) -> {
            if (selectedCat.currencyCode == "USD" || selectedCat.name.contains("US", true)) "External CMP Symbol (e.g. NVDA, MSFT, VOO)"
            else "External CMP Symbol (e.g. RELIANCE.NS, TCS.NS)"
        }
        else -> "External CMP Symbol / Identifier (Optional)"
    }
    val payoutChoices = listOf("cumulative" to "Cumulative (Maturity Compounded)", "monthly" to "Monthly", "quarterly" to "Quarterly", "annual" to "Annual")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (assetToEdit == null) "Add Asset" else "Edit Asset") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DropdownSelector(
                    label = "Investment Type",
                    selectedLabel = selectedHoldingType.displayName,
                    options = HoldingType.values().map { it.displayName to it },
                    onSelect = { selectedHoldingType = it }
                )
                DropdownSelector(
                    label = "Category",
                    selectedLabel = selectedCat?.let { "${it.name} (${it.currencyCode})" } ?: "Select Category",
                    options = state.categories.map { "${it.name} (${it.currencyCode})" to it.pk },
                    onSelect = { pk ->
                        selectedCategoryPk = pk
                        if (selectedSubCatPk != null && state.subCategoriesByPk[selectedSubCatPk]?.categoryPk != pk) {
                            selectedSubCatPk = null
                        }
                    }
                )
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text(namePlaceholder) }, singleLine = true, modifier = Modifier.fillMaxWidth())

                if (selectedHoldingType == HoldingType.INVESTMENT) {
                    OutlinedTextField(value = ticker, onValueChange = { ticker = it.uppercase() }, label = { Text("Ticker / Symbol (e.g. RELIANCE, AAPL)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = externalCmpSymbol, onValueChange = { externalCmpSymbol = it.uppercase() }, label = { Text(cmpPlaceholder) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (selectedCat != null && subCats.isNotEmpty()) {
                        val subLabel = selectedSubCatPk?.let { state.subCategoriesByPk[it]?.name } ?: "Unassigned"
                        DropdownSelector(
                            label = "Subcategory",
                            selectedLabel = subLabel,
                            options = listOf("Unassigned" to null) + subCats.map { it.name to it.pk },
                            onSelect = { selectedSubCatPk = it }
                        )
                    }
                } else {
                    if (selectedHoldingType in setOf(HoldingType.BANK_BALANCE, HoldingType.FIXED_DEPOSIT, HoldingType.INSURANCE_ANNUITY)) {
                        OutlinedTextField(value = institutionName, onValueChange = { institutionName = it }, label = { Text("Institution / Bank Name (Optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    when (selectedHoldingType) {
                        HoldingType.BROKER_CASH -> {
                            val selectedBroker = selectedBrokerPk?.let { state.brokersByPk[it] }
                            DropdownSelector(
                                label = "Broker",
                                selectedLabel = selectedBroker?.name ?: "Unassigned",
                                options = listOf("Unassigned" to null) + state.brokers.map { it.name to it.pk },
                                onSelect = { selectedBrokerPk = it }
                            )
                            OutlinedTextField(
                                value = currentBalanceStr,
                                onValueChange = { currentBalanceStr = it },
                                label = { Text("Current Cash Balance") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "Balance can be updated directly or via cash deposits and withdrawals.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HoldingType.BANK_BALANCE -> {
                            OutlinedTextField(value = currentBalanceStr, onValueChange = { currentBalanceStr = it }, label = { Text("Current Account Balance") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        HoldingType.FIXED_DEPOSIT -> {
                            OutlinedTextField(value = principalStr, onValueChange = { principalStr = it }, label = { Text("Principal Deposited Amount") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = interestRateStr, onValueChange = { interestRateStr = it }, label = { Text("Interest Rate (% p.a.)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            DropdownSelector(
                                label = "Interest Payout Mode",
                                selectedLabel = payoutChoices.firstOrNull { it.first == payoutFrequency }?.second ?: payoutFrequency,
                                options = payoutChoices.map { it.second to it.first },
                                onSelect = { payoutFrequency = it }
                            )
                            OutlinedTextField(value = currentBalanceStr, onValueChange = { currentBalanceStr = it }, label = { Text("Current Total Balance / Value") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Set Maturity Date", fontSize = 13.sp)
                                Switch(checked = hasMaturityDate, onCheckedChange = { hasMaturityDate = it })
                            }
                            if (hasMaturityDate) DatePickerRow("Maturity Date", maturityDateMillis, { maturityDateMillis = it })
                        }
                        HoldingType.POST_OFFICE -> {
                            OutlinedTextField(value = currentBalanceStr, onValueChange = { currentBalanceStr = it }, label = { Text("Deposit / Current Balance Amount") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = interestRateStr, onValueChange = { interestRateStr = it }, label = { Text("Interest Rate (% p.a., e.g. 7.1)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            DropdownSelector(
                                label = "Interest Payout Mode",
                                selectedLabel = payoutChoices.firstOrNull { it.first == payoutFrequency }?.second ?: payoutFrequency,
                                options = payoutChoices.map { it.second to it.first },
                                onSelect = { payoutFrequency = it }
                            )
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Set Maturity Date", fontSize = 13.sp)
                                Switch(checked = hasMaturityDate, onCheckedChange = { hasMaturityDate = it })
                            }
                            if (hasMaturityDate) DatePickerRow("Maturity Date", maturityDateMillis, { maturityDateMillis = it })
                        }
                        HoldingType.EPF -> {
                            OutlinedTextField(value = currentBalanceStr, onValueChange = { currentBalanceStr = it }, label = { Text("Total Accumulated Balance") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = interestRateStr, onValueChange = { interestRateStr = it }, label = { Text("Interest Rate (% p.a., e.g. 8.25)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        HoldingType.INSURANCE_ANNUITY -> {
                            OutlinedTextField(value = policyNumber, onValueChange = { policyNumber = it }, label = { Text("Policy / Account Number (Optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = premiumAmountStr, onValueChange = { premiumAmountStr = it }, label = { Text("Annual Premium Amount") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = premiumTermStr, onValueChange = { premiumTermStr = it }, label = { Text("Payment Term (Years)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = currentBalanceStr, onValueChange = { currentBalanceStr = it }, label = { Text("Current Cash / Surrender Value") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Policy Completed / Matured", fontSize = 13.sp)
                                Switch(checked = isCompleted, onCheckedChange = { isCompleted = it })
                            }
                        }
                        HoldingType.INVESTMENT -> Unit
                    }
                }

                HorizontalDivider()
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Track Last Updated Date", fontSize = 13.sp)
                    Switch(checked = trackLastUpdated, onCheckedChange = { trackLastUpdated = it })
                }
                if (trackLastUpdated) {
                    DateTimePickerRow("Data Updated Up To", lastUpdatedMillis, { lastUpdatedMillis = it })
                    TextButton(onClick = { lastUpdatedMillis = System.currentTimeMillis() }) { Text("Set to Current Date & Time Today") }
                }

                if (assetToEdit != null) {
                    TextButton(
                        onClick = { portfolioService.deleteAsset(assetToEdit.pk); onDismiss() },
                        colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss)
                    ) { Text("Delete Asset") }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().isNotEmpty() && selectedCategoryPk != null,
                onClick = {
                    val curBal = currentBalanceStr.toDoubleOrNull() ?: 0.0
                    val prin = principalStr.toDoubleOrNull()
                    val resolvedPrice = if (selectedHoldingType.isNonUnitized) {
                        when {
                            curBal > 0 -> curBal
                            (prin ?: 0.0) > 0 -> prin!!
                            else -> assetToEdit?.currentPrice ?: 0.0
                        }
                    } else assetToEdit?.currentPrice ?: 0.0

                    portfolioService.saveAsset(
                        existingPk = assetToEdit?.pk,
                        name = name,
                        categoryPk = selectedCategoryPk!!,
                        subCategoryPk = selectedSubCatPk,
                        brokerPk = if (selectedHoldingType == HoldingType.BROKER_CASH) selectedBrokerPk else null,
                        holdingType = selectedHoldingType,
                        ticker = ticker,
                        externalCmpSymbol = externalCmpSymbol,
                        institutionName = institutionName,
                        currentPrice = resolvedPrice,
                        interestRate = interestRateStr.toDoubleOrNull(),
                        principalAmount = prin,
                        maturityDateMillis = if (hasMaturityDate) maturityDateMillis else null,
                        payoutFrequency = payoutFrequency,
                        premiumAmount = premiumAmountStr.toDoubleOrNull(),
                        premiumTermYears = premiumTermStr.toIntOrNull(),
                        policyNumber = policyNumber.takeIf { it.isNotBlank() },
                        isCompleted = isCompleted,
                        lastUpdatedDateMillis = if (trackLastUpdated) lastUpdatedMillis else null
                    )
                    onDismiss()
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// MARK: - Asset More Tools Screen (Navigation Cards)

enum class MoreToolRoute {
    FI_TRACKER, BULK_PRICE_UPDATE, BULK_EXCHANGE_RATE, TAX_PLANNER,
    STOCK_SPLIT_MERGE, COMPANY_MERGER, REBALANCER, SNAPSHOTS, EXPORT_CSV,
    ALL_NOTES, APP_IDEAS, REMINDERS, CMP_DIAGNOSTICS,
    FLOWS, PASSIVE_INCOME, EXPENSES, BUY_DECISION_HELPER, IMPORT_WIZARD
}

@Composable
fun AssetMoreToolsScreen(onNavigateTool: (MoreToolRoute) -> Unit) {
    val tools = listOf(
        Triple("Time to FI (Financial Independence)", "Project freedom date & milestone goals", Icons.Default.LocalFireDepartment) to MoreToolRoute.FI_TRACKER,
        Triple("Portfolio Flows & Cash", "Track inflows, outflows, rebalances & net flows", Icons.Default.SwapVert) to MoreToolRoute.FLOWS,
        Triple("Passive Income", "Analyze dividends, bank interest & payouts", Icons.Default.Payments) to MoreToolRoute.PASSIVE_INCOME,
        Triple("Expenses", "Track daily spend, budgets & categories", Icons.Default.ShoppingBag) to MoreToolRoute.EXPENSES,
        Triple("Buy Decision Helper", "Fundamental valuation & purchase discipline", Icons.Default.ShoppingCart) to MoreToolRoute.BUY_DECISION_HELPER,
        Triple("Data Import Wizard", "Import CSV/TSV transactions & balances", Icons.Default.FileDownload) to MoreToolRoute.IMPORT_WIZARD,
        Triple("Bulk Price Update", "Edit or CSV-import CMP across assets", Icons.Default.EditNote) to MoreToolRoute.BULK_PRICE_UPDATE,
        Triple("Exchange Rates Update", "Update or import TT Buy / TT Sell INR rates", Icons.Default.CurrencyExchange) to MoreToolRoute.BULK_EXCHANGE_RATE,
        Triple("Tax Liability Planner", "FIFO STCG/LTCG & slab tax breakdown", Icons.Default.Percent) to MoreToolRoute.TAX_PLANNER,
        Triple("Stock Splits & Mergers", "Adjust historical lots & merge holdings", Icons.Default.CallSplit) to MoreToolRoute.STOCK_SPLIT_MERGE,
        Triple("Company Merger", "Merge one company into another (e.g. REC → PFC) with swap ratio, notes, & cash-in-lieu", Icons.Default.Merge) to MoreToolRoute.COMPANY_MERGER,
        Triple("Portfolio Rebalancer", "Category drift & buy/sell trade suggestions", Icons.Default.Balance) to MoreToolRoute.REBALANCER,
        Triple("Portfolio Snapshots", "Capture & chart net worth over time", Icons.Default.CameraAlt) to MoreToolRoute.SNAPSHOTS,
        Triple("Export & Share CSVs", "Master CSV, per-asset CSV & templates", Icons.Default.Share) to MoreToolRoute.EXPORT_CSV,
        Triple("Investment Rationale Notes", "Browse all asset thesis & journal notes", Icons.Default.Description) to MoreToolRoute.ALL_NOTES,
        Triple("App Ideas & Feature Notes", "Keep a separate backlog of features, improvements, and tweaks to build in this app", Icons.Default.Lightbulb) to MoreToolRoute.APP_IDEAS,
        Triple("Reminders & Watch Events", "Upcoming earnings, dividends & tasks", Icons.Default.EventNote) to MoreToolRoute.REMINDERS,
        Triple("CMP Auto Updater Diagnostics", "Run automated CMP extraction & SSRF tests", Icons.Default.BugReport) to MoreToolRoute.CMP_DIAGNOSTICS
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(tools) { (meta, route) ->
            val (title, subtitle, icon) = meta
            AppCard(modifier = Modifier.clickable { onNavigateTool(route) }) {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(icon, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(26.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun DrillDownAllocationDialog(
    eyebrow: String,
    title: String,
    heading: String,
    totalValue: Double,
    categoryTotalValue: Double,
    categoryName: String,
    currencyCode: String,
    items: List<PortfolioMetrics.BrokerAllocationAssetItem>,
    state: PortfolioState,
    onOpenAsset: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val sym = Formatters.currencySymbol(currencyCode)
    val catPct = if (categoryTotalValue > 0.0) (totalValue / categoryTotalValue) * 100.0 else 0.0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(eyebrow, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("$sym${totalValue.formattedCompact(currencyCode)}", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                    PillBadge("${catPct.formatted1()}% of $categoryName", AppTheme.Accent)
                }

                AllocationChartOrTableCard(
                    title = "$title Breakdown",
                    subtitle = "Share within $title",
                    slices = items.map { PieSlice(it.asset.name, it.value) },
                    currencyCode = currencyCode,
                    pieSize = 90.dp
                )

                Text(heading, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                items.forEach { item ->
                    val sharePct = if (totalValue > 0.0) (item.value / totalValue) * 100.0 else 0.0
                    val hType = state.holdingTypeFor(item.asset)
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth().clickable { onOpenAsset(item.asset.pk) }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.asset.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(hType.displayName, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("$sym${item.value.formattedCompact(currencyCode)}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text("${sharePct.formatted1()}% of $title", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}
