package com.portfoliotracker.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.portfoliotracker.data.*
import com.portfoliotracker.domain.*
import com.portfoliotracker.domain.Formatters.formatted2
import com.portfoliotracker.domain.Formatters.formattedINR
import com.portfoliotracker.domain.Formatters.formattedINRCompact
import com.portfoliotracker.domain.Formatters.rounded
import com.portfoliotracker.ui.components.*
import com.portfoliotracker.ui.theme.AppCard
import com.portfoliotracker.ui.theme.AppTheme
import com.portfoliotracker.ui.theme.PillBadge
import java.math.BigDecimal
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale

// MARK: - Helper Formatters & Safe Parsers

private fun parseBigDec(s: String): BigDecimal? = s.trim().replace(",", "").toBigDecimalOrNull()

// MARK: - Bank Category Detail Section (Embedded in CategoryDetailScreen for isBankCategory == true)

@Composable
fun BankCategoryDetailSection(
    category: CategoryEntity,
    state: PortfolioState,
    bankingService: BankingService,
    portfolioService: PortfolioService,
    onOpenBankAccount: (Long) -> Unit,
    onOpenFixedDeposit: (Long) -> Unit,
    onOpenCreditCard: (Long) -> Unit
) {
    val linkedAccounts = remember(state.bankAccounts, category.pk) {
        state.bankAccounts.filter { it.categoryPk == category.pk }
    }
    val linkedPks = remember(linkedAccounts) { linkedAccounts.map { it.pk }.toSet() }
    val linkedFDs = remember(state.fixedDeposits, linkedPks) {
        state.fixedDeposits.filter { it.bankAccountPk in linkedPks }
    }
    val linkedCards = remember(state.creditCards, linkedPks) {
        state.creditCards.filter { it.bankAccountPk in linkedPks }
    }
    val totalBankBal = remember(state, linkedAccounts) {
        BankingPortfolioIntegration.totalBankBalance(state, linkedAccounts)
    }
    val totalFDVal = remember(state, linkedFDs) {
        BankingPortfolioIntegration.totalFDCurrentValue(state, linkedFDs)
    }
    val totalCardDebt = remember(state, linkedCards) {
        BankingPortfolioIntegration.totalCreditCardOutstanding(state, linkedCards)
    }
    val netTotal = totalBankBal.add(totalFDVal).subtract(totalCardDebt)

    var showCreateAccount by remember { mutableStateOf(false) }
    var showCreateFD by remember { mutableStateOf(false) }
    var showLinkAccounts by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard(containerColor = Color.Transparent, contentPadding = PaddingValues(0.dp)) {
            Box(
                modifier = Modifier.fillMaxWidth().background(AppTheme.HeroGradient, RoundedCornerShape(14.dp)).padding(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${category.name} – Banking Net Value", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                    Text(netTotal.formattedINR(), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Liquid: ${totalBankBal.formattedINRCompact()}", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
                        Text("FDs: ${totalFDVal.formattedINRCompact()}", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
                        Text("Card Due: ${totalCardDebt.formattedINRCompact()}", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { showCreateAccount = true }, modifier = Modifier.weight(1f)) {
                Text("+ Account", fontSize = 12.sp, maxLines = 1)
            }
            OutlinedButton(
                onClick = { showCreateFD = true },
                enabled = linkedAccounts.any { !it.isCashInHand },
                modifier = Modifier.weight(1f)
            ) {
                Text("+ FD/RD", fontSize = 12.sp, maxLines = 1)
            }
            OutlinedButton(onClick = { showLinkAccounts = true }, modifier = Modifier.weight(1f)) {
                Text("Link", fontSize = 12.sp, maxLines = 1)
            }
        }

        AppCard {
            Text("Linked Bank Accounts (${linkedAccounts.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            if (linkedAccounts.isEmpty()) {
                Text("No bank accounts linked to this category yet.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                linkedAccounts.forEach { acct ->
                    val bal = BankingCalculator.accountBalance(acct, state.transactionsForBankAccount(acct.pk))
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenBankAccount(acct.pk) }.padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(state.displayTitleFor(acct), fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${acct.accountType.rawValue} • ${acct.maskedAccountNumber}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(bal.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Divider()
                }
            }
        }

        if (linkedFDs.isNotEmpty()) {
            AppCard {
                Text("Fixed & Recurring Deposits (${linkedFDs.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                linkedFDs.forEach { fd ->
                    val curVal = BankingCalculator.currentFDValue(fd, state.interestTransactionsForFD(fd.pk))
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenFixedDeposit(fd.pk) }.padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(fd.displayName(), fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${fd.interestRate}% • Mat: ${Formatters.formatDateAbbreviated(fd.maturityDateMillis)} • ${fd.status.rawValue}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(curVal.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Divider()
                }
            }
        }

        if (linkedCards.isNotEmpty()) {
            AppCard {
                Text("Credit Cards (${linkedCards.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                linkedCards.forEach { cc ->
                    val out = BankingCalculator.outstandingBalance(cc, state.transactionsForCreditCard(cc.pk))
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenCreditCard(cc.pk) }.padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(cc.displayTitle(), fontWeight = FontWeight.Medium, fontSize = 14.sp)
                            Text("Limit ${cc.creditLimit.formattedINRCompact()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(out.formattedINR(), color = if (out > BigDecimal.ZERO) AppTheme.Loss else AppTheme.Profit, fontWeight = FontWeight.Bold)
                    }
                    Divider()
                }
            }
        }
    }

    if (showCreateAccount) {
        BankAccountFormDialog(state, null, category.pk, bankingService) { showCreateAccount = false }
    }
    if (showCreateFD) {
        CreateFixedDepositDialog(state, bankingService, preselectedAccountPk = linkedAccounts.firstOrNull { !it.isCashInHand }?.pk) {
            showCreateFD = false
        }
    }
    if (showLinkAccounts) {
        var selected by remember { mutableStateOf(linkedPks) }
        AlertDialog(
            onDismissRequest = { showLinkAccounts = false },
            title = { Text("Link Accounts to ${category.name}") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    state.bankAccounts.forEach { acct ->
                        val chk = selected.contains(acct.pk)
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                selected = if (chk) selected - acct.pk else selected + acct.pk
                            }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = chk, onCheckedChange = {
                                selected = if (chk) selected - acct.pk else selected + acct.pk
                            })
                            Text(state.displayTitleFor(acct), fontSize = 13.sp)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    portfolioService.linkBankAccountsToCategory(selected.toList(), category.pk)
                    showLinkAccounts = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showLinkAccounts = false }) { Text("Cancel") } }
        )
    }
}

// MARK: - Banking Module Shell (8 Horizontal Sections + Action Menu)

private enum class BankingSectionTab(val label: String) {
    OVERVIEW("Overview"),
    ACCOUNTS("Bank Accounts"),
    FDS("Fixed Deposits"),
    CARDS("Credit Cards"),
    EXPENSES("Expenses"),
    MATURITY("Maturity Calendar"),
    INTEREST("Interest Income"),
    LEDGER("Transactions")
}

@Composable
fun BankingModuleScreen(
    state: PortfolioState,
    prefs: AppPreferences,
    bankingService: BankingService,
    onSetFdAlertDays: (Int) -> Unit,
    onOpenBankAccount: (Long) -> Unit,
    onOpenFixedDeposit: (Long) -> Unit,
    onOpenCreditCard: (Long) -> Unit,
    initialSection: Int = 0
) {
    var selectedTab by remember(initialSection) {
        mutableStateOf(BankingSectionTab.values().getOrElse(initialSection) { BankingSectionTab.OVERVIEW })
    }
    var showAddMenu by remember { mutableStateOf(false) }
    var showCreateAccount by remember { mutableStateOf(false) }
    var showCreateFD by remember { mutableStateOf(false) }
    var showCreateCard by remember { mutableStateOf(false) }
    var showTransfer by remember { mutableStateOf(false) }
    var showCashWithdraw by remember { mutableStateOf(false) }
    var showRecordExpense by remember { mutableStateOf(false) }
    var showExpenseCategories by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var quickTxAccount by remember { mutableStateOf<BankAccountEntity?>(null) }
    var quickTxType by remember { mutableStateOf(BankTransactionType.DEPOSIT) }
    var quickCreditCardTx by remember { mutableStateOf<CreditCardEntity?>(null) }
    var quickPayCardBill by remember { mutableStateOf<CreditCardEntity?>(null) }

    LaunchedEffect(Unit) {
        bankingService.seedDefaultExpenseCategoriesIfNeeded()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BankingSectionTab.values().forEach { tab ->
                        val active = tab == selectedTab
                        FilterChip(
                            selected = active,
                            onClick = { selectedTab = tab },
                            label = { Text(tab.label, fontSize = 12.sp, maxLines = 1) }
                        )
                    }
                }
                Box {
                    IconButton(onClick = { showAddMenu = true }) {
                        Icon(Icons.Default.AddCircle, contentDescription = "Banking Actions", tint = AppTheme.Accent)
                    }
                    DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                        DropdownMenuItem(text = { Text("New Bank Account") }, onClick = { showAddMenu = false; showCreateAccount = true })
                        DropdownMenuItem(text = { Text("New Fixed / Recurring Deposit") }, onClick = { showAddMenu = false; showCreateFD = true })
                        DropdownMenuItem(text = { Text("New Credit Card") }, onClick = { showAddMenu = false; showCreateCard = true })
                        DropdownMenuItem(text = { Text("Bank-to-Bank Transfer") }, onClick = { showAddMenu = false; showTransfer = true })
                        DropdownMenuItem(text = { Text("Withdraw Cash to Hand") }, onClick = { showAddMenu = false; showCashWithdraw = true })
                        DropdownMenuItem(text = { Text("Record Expense") }, onClick = { showAddMenu = false; showRecordExpense = true })
                        DropdownMenuItem(text = { Text("Expense Categories") }, onClick = { showAddMenu = false; showExpenseCategories = true })
                        Divider()
                        DropdownMenuItem(text = { Text("Banking Diagnostics & Tests") }, onClick = { showAddMenu = false; showDiagnostics = true })
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            when (selectedTab) {
                BankingSectionTab.OVERVIEW -> BankingDashboardView(
                    state = state,
                    prefs = prefs,
                    bankingService = bankingService,
                    onOpenSection = { selectedTab = it },
                    onOpenBankAccount = onOpenBankAccount,
                    onOpenFixedDeposit = onOpenFixedDeposit,
                    onOpenCreditCard = onOpenCreditCard,
                    onNewAccount = { showCreateAccount = true },
                    onNewFD = { showCreateFD = true },
                    onTransfer = { showTransfer = true },
                    onRecordExpense = { showRecordExpense = true }
                )
                BankingSectionTab.ACCOUNTS -> BankAccountsListView(
                    state = state,
                    bankingService = bankingService,
                    onOpenBankAccount = onOpenBankAccount,
                    onCreateAccount = { showCreateAccount = true },
                    onCashWithdraw = { showCashWithdraw = true },
                    onQuickTx = { acct, type -> quickTxAccount = acct; quickTxType = type },
                    onTransfer = { showTransfer = true },
                    onCreateFD = { showCreateFD = true }
                )
                BankingSectionTab.FDS -> FixedDepositsListView(
                    state = state,
                    onOpenFixedDeposit = onOpenFixedDeposit,
                    onCreateFD = { showCreateFD = true }
                )
                BankingSectionTab.CARDS -> CreditCardsListView(
                    state = state,
                    onOpenCreditCard = onOpenCreditCard,
                    onCreateCard = { showCreateCard = true },
                    onAddCardTx = { quickCreditCardTx = it },
                    onPayBill = { quickPayCardBill = it }
                )
                BankingSectionTab.EXPENSES -> ExpensesDashboardScreen(state = state, bankingService = bankingService)
                BankingSectionTab.MATURITY -> FDMaturityCalendarView(
                    state = state,
                    prefs = prefs,
                    bankingService = bankingService,
                    onSetFdAlertDays = onSetFdAlertDays,
                    onOpenFixedDeposit = onOpenFixedDeposit
                )
                BankingSectionTab.INTEREST -> BankInterestIncomeView(state = state, bankingService = bankingService)
                BankingSectionTab.LEDGER -> BankTransactionLedgerView(state = state, bankingService = bankingService)
            }
        }
    }

    if (showCreateAccount) {
        BankAccountFormDialog(state, null, null, bankingService) { showCreateAccount = false }
    }
    if (showCreateFD) {
        CreateFixedDepositDialog(state, bankingService, null) { showCreateFD = false }
    }
    if (showCreateCard) {
        CreateCreditCardDialog(state, bankingService) { showCreateCard = false }
    }
    if (showTransfer) {
        BankTransferDialog(state, bankingService) { showTransfer = false }
    }
    if (showCashWithdraw) {
        CashWithdrawToHandDialog(state, bankingService) { showCashWithdraw = false }
    }
    if (showRecordExpense) {
        RecordExpenseDialog(state, bankingService) { showRecordExpense = false }
    }
    if (showExpenseCategories) {
        ExpenseCategoriesDialog(state, bankingService) { showExpenseCategories = false }
    }
    if (showDiagnostics) {
        BankingDiagnosticsDialog { showDiagnostics = false }
    }
    quickTxAccount?.let { acct ->
        BankTransactionSheetDialog(state, acct, quickTxType, bankingService) { quickTxAccount = null }
    }
    quickCreditCardTx?.let { cc ->
        CreditCardTransactionDialog(state, cc, bankingService) { quickCreditCardTx = null }
    }
    quickPayCardBill?.let { cc ->
        PayCreditCardBillDialog(state, cc, bankingService) { quickPayCardBill = null }
    }
}

// MARK: - 1. Banking Overview Dashboard

@Composable
private fun BankingDashboardView(
    state: PortfolioState,
    prefs: AppPreferences,
    bankingService: BankingService,
    onOpenSection: (BankingSectionTab) -> Unit,
    onOpenBankAccount: (Long) -> Unit,
    onOpenFixedDeposit: (Long) -> Unit,
    onOpenCreditCard: (Long) -> Unit,
    onNewAccount: () -> Unit,
    onNewFD: () -> Unit,
    onTransfer: () -> Unit,
    onRecordExpense: () -> Unit
) {
    val bankBal = remember(state) { BankingPortfolioIntegration.totalBankBalance(state) }
    val savingsBal = remember(state) { BankingPortfolioIntegration.savingsBalance(state) }
    val currentBal = remember(state) { BankingPortfolioIntegration.currentAccountBalance(state) }
    val fdCurrentVal = remember(state) { BankingPortfolioIntegration.totalFDCurrentValue(state) }
    val cardDebt = remember(state) { BankingPortfolioIntegration.totalCreditCardOutstanding(state) }
    val netTotal = bankBal.add(fdCurrentVal).subtract(cardDebt)
    val fyNow = remember { BankingCalculator.indianFinancialYear(System.currentTimeMillis()) }
    val fyInterest = remember(state) { BankingPortfolioIntegration.totalInterestEarned(state.passiveIncomeEntries, fyNow) }

    val maturingFDs = remember(state, prefs.fdAlertWindowDays) {
        BankingPortfolioIntegration.fdsMaturingWithin(prefs.fdAlertWindowDays, state.fixedDeposits)
    }
    val awaitingFDs = remember(state) { BankingPortfolioIntegration.fdsAwaitingInstructions(state.fixedDeposits) }
    val pendingPayouts = remember(state) { BankingPortfolioIntegration.pendingScheduledPayouts(state) }

    var actionFD by remember { mutableStateOf<FixedDepositEntity?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Alerts Banner
        if (maturingFDs.isNotEmpty() || awaitingFDs.isNotEmpty() || pendingPayouts.isNotEmpty()) {
            item {
                AppCard(containerColor = AppTheme.Warning.copy(alpha = 0.1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.NotificationsActive, null, tint = AppTheme.Warning, modifier = Modifier.size(18.dp))
                        Text("Banking Alerts & Action Items", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = AppTheme.Warning)
                    }
                    Spacer(Modifier.height(6.dp))
                    awaitingFDs.forEach { fd ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${fd.displayName()} matured", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                Text("Matured on ${Formatters.formatDateAbbreviated(fd.maturityDateMillis)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Button(onClick = { actionFD = fd }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                Text("Decide", fontSize = 11.sp)
                            }
                        }
                    }
                    maturingFDs.filter { !awaitingFDs.contains(it) }.take(3).forEach { fd ->
                        Row(modifier = Modifier.fillMaxWidth().clickable { onOpenFixedDeposit(fd.pk) }.padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("${fd.displayName()} maturing soon", fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(Formatters.formatDateShort(fd.maturityDateMillis), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Warning)
                        }
                    }
                    pendingPayouts.take(3).forEach { (fd, sched) ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${fd.displayName()} Payout Due", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text("${Formatters.formatDateAbbreviated(sched.dueDateMillis)} • ${sched.projectedGrossAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedButton(onClick = {
                                val acct = fd.bankAccountPk?.let { state.bankAccountsByPk[it] }
                                bankingService.recordFDInterestPayout(
                                    fd = fd,
                                    bankAccount = acct,
                                    bankName = acct?.let { state.bankNameFor(it) } ?: "Bank",
                                    existingInterests = state.interestTransactionsForFD(fd.pk),
                                    grossInterest = sched.projectedGrossAmount,
                                    tdsAmount = BigDecimal.ZERO,
                                    creditDateMillis = sched.dueDateMillis,
                                    schedulePeriodKey = sched.periodKey
                                )
                            }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                Text("Credit", fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }

        // Hero Net Banking & Cash Card
        item {
            AppCard(containerColor = Color.Transparent, contentPadding = PaddingValues(0.dp)) {
                Box(modifier = Modifier.fillMaxWidth().background(AppTheme.HeroGradient, RoundedCornerShape(14.dp)).padding(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Net Cash & Banking Liquidity", color = Color.White.copy(alpha = 0.85f), fontSize = 13.sp)
                        Text(netTotal.formattedINR(), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Bank + Cash", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
                                Text(bankBal.formattedINRCompact(), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            }
                            Column {
                                Text("FD / RD Value", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
                                Text(fdCurrentVal.formattedINRCompact(), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Card Debt", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
                                Text(cardDebt.formattedINRCompact(), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        // Quick Actions Row
        item {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onNewAccount) { Text("+ Bank Account", fontSize = 12.sp) }
                FilledTonalButton(onClick = onNewFD) { Text("+ Fixed Deposit", fontSize = 12.sp) }
                FilledTonalButton(onClick = onTransfer) { Text("Transfer", fontSize = 12.sp) }
                FilledTonalButton(onClick = onRecordExpense) { Text("+ Expense", fontSize = 12.sp) }
            }
        }

        // KPI Grid (2x4)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiMiniCard("Savings Bal", savingsBal.formattedINRCompact(), AppTheme.Accent, Modifier.weight(1f)) { onOpenSection(BankingSectionTab.ACCOUNTS) }
                    KpiMiniCard("Current/Cash", currentBal.formattedINRCompact(), AppTheme.AccentSecondary, Modifier.weight(1f)) { onOpenSection(BankingSectionTab.ACCOUNTS) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiMiniCard("Active FDs/RDs", "${state.fixedDeposits.count { it.status.isOpen }}", AppTheme.Profit, Modifier.weight(1f)) { onOpenSection(BankingSectionTab.FDS) }
                    KpiMiniCard("$fyNow Interest", fyInterest.formattedINRCompact(), AppTheme.Profit, Modifier.weight(1f)) { onOpenSection(BankingSectionTab.INTEREST) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    KpiMiniCard("Credit Cards", "${state.creditCards.count { it.status == CreditCardStatus.ACTIVE }}", AppTheme.Warning, Modifier.weight(1f)) { onOpenSection(BankingSectionTab.CARDS) }
                    KpiMiniCard("Maturing Soon", "${maturingFDs.size}", if (maturingFDs.isNotEmpty()) AppTheme.Loss else AppTheme.Profit, Modifier.weight(1f)) { onOpenSection(BankingSectionTab.MATURITY) }
                }
            }
        }

        // Liquidity Split Chart
        item {
            val slices = listOf(
                PieSlice("Savings & Cash", savingsBal.toDouble().coerceAtLeast(0.0)),
                PieSlice("Current Accounts", currentBal.toDouble().coerceAtLeast(0.0)),
                PieSlice("Fixed Deposits", fdCurrentVal.toDouble().coerceAtLeast(0.0))
            ).filter { it.value > 0 }
            if (slices.isNotEmpty()) {
                AppCard {
                    Text("Liquidity Mix", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    PieChartView(slices = slices)
                }
            }
        }

        // Top Accounts & FDs
        if (state.bankAccounts.isNotEmpty()) {
            item {
                AppCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Accounts Snapshot", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        TextButton(onClick = { onOpenSection(BankingSectionTab.ACCOUNTS) }) { Text("View All") }
                    }
                    state.bankAccounts.filter { it.status == BankAccountStatus.ACTIVE }.take(5).forEach { acct ->
                        val bal = BankingCalculator.accountBalance(acct, state.transactionsForBankAccount(acct.pk))
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onOpenBankAccount(acct.pk) }.padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(state.displayTitleFor(acct), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(bal.formattedINR(), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }

    actionFD?.let { fd ->
        FDMaturityWorkflowDialog(fd, state, bankingService) { actionFD = null }
    }
}

@Composable
private fun KpiMiniCard(title: String, value: String, color: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    AppCard(modifier = modifier.clickable(onClick = onClick), contentPadding = PaddingValues(12.dp)) {
        Text(title, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Text(value, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = color, maxLines = 1)
    }
}

// MARK: - 2. Bank Accounts List, Forms, Detail & Transactions

@Composable
private fun BankAccountsListView(
    state: PortfolioState,
    bankingService: BankingService,
    onOpenBankAccount: (Long) -> Unit,
    onCreateAccount: () -> Unit,
    onCashWithdraw: () -> Unit,
    onQuickTx: (BankAccountEntity, BankTransactionType) -> Unit,
    onTransfer: () -> Unit,
    onCreateFD: () -> Unit
) {
    var filterTab by remember { mutableStateOf(0) } // 0 Active, 1 Archived
    var accountToEdit by remember { mutableStateOf<BankAccountEntity?>(null) }

    val filtered = remember(state.bankAccounts, filterTab) {
        if (filterTab == 0) state.bankAccounts.filter { it.status == BankAccountStatus.ACTIVE }
        else state.bankAccounts.filter { it.status != BankAccountStatus.ACTIVE }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    SegmentedControl(listOf("Active", "Inactive / Archived"), filterTab) { filterTab = it }
                }
                Button(onClick = onCreateAccount) { Text("+ Add") }
            }
        }
        items(filtered, key = { it.pk }) { acct ->
            val txs = state.transactionsForBankAccount(acct.pk)
            val bal = BankingCalculator.accountBalance(acct, txs)
            AppCard(modifier = Modifier.clickable { onOpenBankAccount(acct.pk) }) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(state.displayTitleFor(acct), fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${acct.accountType.rawValue} • ${acct.maskedAccountNumber} • ${acct.interestRate}% p.a.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(bal.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = AppTheme.Accent)
                        PillBadge(acct.status.rawValue, if (acct.status == BankAccountStatus.ACTIVE) AppTheme.Profit else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (acct.isCashInHand) {
                        OutlinedButton(onClick = { onQuickTx(acct, BankTransactionType.CASH_SPEND) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("Cash Spend", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = onCashWithdraw, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("Withdraw ATM", fontSize = 11.sp)
                        }
                    } else {
                        OutlinedButton(onClick = { onQuickTx(acct, BankTransactionType.DEPOSIT) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("+ Deposit", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = { onQuickTx(acct, BankTransactionType.WITHDRAWAL) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("- Withdraw", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = { onQuickTx(acct, BankTransactionType.INTEREST_CREDIT) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("Interest", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = onTransfer, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("Transfer", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = onCreateFD, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("+ FD", fontSize = 11.sp)
                        }
                    }
                    OutlinedButton(onClick = { accountToEdit = acct }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                        Text("Edit", fontSize = 11.sp)
                    }
                }
            }
        }
    }

    accountToEdit?.let { acct ->
        BankAccountFormDialog(state, acct, acct.categoryPk, bankingService) { accountToEdit = null }
    }
}

@Composable
fun BankAccountFormDialog(
    state: PortfolioState,
    accountToEdit: BankAccountEntity?,
    defaultCategoryPk: Long?,
    bankingService: BankingService,
    onDismiss: () -> Unit
) {
    val existingInstName = accountToEdit?.let { state.bankNameFor(it) } ?: ""
    var bankName by remember { mutableStateOf(existingInstName) }
    var nickname by remember { mutableStateOf(accountToEdit?.nickname ?: "") }
    var accountNumber by remember { mutableStateOf(accountToEdit?.accountNumber ?: "") }
    var accountType by remember { mutableStateOf(accountToEdit?.accountType ?: BankAccountType.SAVINGS) }
    var ifsc by remember { mutableStateOf(accountToEdit?.ifsc ?: "") }
    var branch by remember { mutableStateOf(accountToEdit?.branch ?: "") }
    var accountHolder by remember { mutableStateOf(accountToEdit?.accountHolder ?: "") }
    var openingBalStr by remember { mutableStateOf(accountToEdit?.openingBalance?.toPlainString() ?: "0") }
    var openingDateMillis by remember { mutableStateOf(accountToEdit?.openingBalanceDateMillis ?: System.currentTimeMillis()) }
    var interestRateStr by remember { mutableStateOf(accountToEdit?.interestRate?.toPlainString() ?: "3.5") }
    var calcFreq by remember { mutableStateOf(accountToEdit?.interestCalculationFrequency ?: InterestFrequency.QUARTERLY) }
    var creditFreq by remember { mutableStateOf(accountToEdit?.interestCreditFrequency ?: InterestFrequency.QUARTERLY) }
    var status by remember { mutableStateOf(accountToEdit?.status ?: BankAccountStatus.ACTIVE) }
    var selectedCategoryPk by remember { mutableStateOf(accountToEdit?.categoryPk ?: defaultCategoryPk) }
    var notes by remember { mutableStateOf(accountToEdit?.notes ?: "") }
    var err by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.9f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (accountToEdit == null) "New Bank Account" else "Edit Bank Account", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(bankName, { bankName = it }, label = { Text("Bank Name * (e.g. HDFC Bank)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(nickname, { nickname = it }, label = { Text("Account Nickname *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    DropdownSelector("Account Type", accountType.rawValue, BankAccountType.values().toList(), { it.rawValue }) { accountType = it }
                    DropdownSelector(
                        label = "Portfolio Bank Category",
                        selectedText = selectedCategoryPk?.let { state.categoriesByPk[it]?.name } ?: "Unlinked",
                        options = listOf<CategoryEntity?>(null) + state.categories.filter { it.isBankCategory },
                        optionLabel = { it?.name ?: "Unlinked" },
                        onSelect = { selectedCategoryPk = it?.pk }
                    )
                    if (accountToEdit == null) {
                        OutlinedTextField(openingBalStr, { openingBalStr = it }, label = { Text("Opening Balance (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                        DatePickerRow("Opening Date", openingDateMillis, { openingDateMillis = it })
                    }
                    OutlinedTextField(interestRateStr, { interestRateStr = it }, label = { Text("Interest Rate (% p.a.)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    DropdownSelector("Interest Calc Frequency", calcFreq.rawValue, InterestFrequency.values().toList(), { it.rawValue }) { calcFreq = it }
                    DropdownSelector("Interest Credit Frequency", creditFreq.rawValue, InterestFrequency.values().toList(), { it.rawValue }) { creditFreq = it }
                    OutlinedTextField(accountNumber, { accountNumber = it }, label = { Text("Account Number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(ifsc, { ifsc = it }, label = { Text("IFSC Code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(branch, { branch = it }, label = { Text("Branch") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(accountHolder, { accountHolder = it }, label = { Text("Account Holder") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (accountToEdit != null) {
                        DropdownSelector("Status", status.rawValue, BankAccountStatus.values().toList(), { it.rawValue }) { status = it }
                    }
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                    err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = {
                        if (bankName.isBlank() || nickname.isBlank()) {
                            err = "Bank name and nickname are required."; return@Button
                        }
                        try {
                            val rate = parseBigDec(interestRateStr) ?: BigDecimal.ZERO
                            if (accountToEdit == null) {
                                bankingService.createBankAccount(
                                    bankName = bankName.trim(),
                                    nickname = nickname.trim(),
                                    categoryPk = selectedCategoryPk,
                                    accountNumber = accountNumber,
                                    accountType = accountType,
                                    ifsc = ifsc,
                                    branch = branch,
                                    accountHolder = accountHolder,
                                    openingBalance = parseBigDec(openingBalStr) ?: BigDecimal.ZERO,
                                    openingBalanceDateMillis = openingDateMillis,
                                    interestRate = rate,
                                    interestCalculationFrequency = calcFreq,
                                    interestCreditFrequency = creditFreq,
                                    notes = notes
                                )
                            } else {
                                bankingService.updateBankAccount(
                                    account = accountToEdit,
                                    bankName = bankName.trim(),
                                    nickname = nickname.trim(),
                                    categoryPk = selectedCategoryPk,
                                    accountNumber = accountNumber,
                                    accountType = accountType,
                                    ifsc = ifsc,
                                    branch = branch,
                                    accountHolder = accountHolder,
                                    interestRate = rate,
                                    interestCalculationFrequency = calcFreq,
                                    interestCreditFrequency = creditFreq,
                                    status = status,
                                    notes = notes
                                )
                            }
                            onDismiss()
                        } catch (e: Exception) { err = e.message }
                    }, modifier = Modifier.weight(1f)) { Text("Save") }
                }
            }
        }
    }
}

@Composable
fun BankAccountDetailScreen(
    accountPk: Long,
    state: PortfolioState,
    bankingService: BankingService,
    onOpenFixedDeposit: (Long) -> Unit,
    onOpenCreditCard: (Long) -> Unit
) {
    val account = state.bankAccountsByPk[accountPk] ?: return
    val txs = remember(state.bankTransactions, accountPk) {
        state.transactionsForBankAccount(accountPk).sortedByDescending { it.transactionDateMillis }
    }
    val fds = remember(state.fixedDeposits, accountPk) { state.fixedDepositsForAccount(accountPk) }
    val cards = remember(state.creditCards, accountPk) { state.creditCardsForAccount(accountPk) }
    val bal = remember(account, txs) { BankingCalculator.accountBalance(account, txs) }
    val fyNow = remember { BankingCalculator.indianFinancialYear(System.currentTimeMillis()) }
    val fyInt = remember(state.passiveIncomeEntries, accountPk) {
        BankingPortfolioIntegration.interestEarnedForAccount(account, state.passiveIncomeEntries, fyNow)
    }

    var txSheetType by remember { mutableStateOf<BankTransactionType?>(null) }
    var txToEdit by remember { mutableStateOf<BankTransactionEntity?>(null) }
    var showEditAccount by remember { mutableStateOf(false) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            AppCard(containerColor = Color.Transparent, contentPadding = PaddingValues(0.dp)) {
                Box(modifier = Modifier.fillMaxWidth().background(AppTheme.HeroGradient, RoundedCornerShape(14.dp)).padding(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(state.displayTitleFor(account), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("${account.accountType.rawValue} • ${account.maskedAccountNumber} • ${account.interestRate}% p.a.", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(bal.formattedINR(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 26.sp)
                        Text("$fyNow Interest Credited: ${fyInt.formattedINR()}", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                    }
                }
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { txSheetType = BankTransactionType.DEPOSIT }) { Text("+ Deposit") }
                OutlinedButton(onClick = { txSheetType = BankTransactionType.WITHDRAWAL }) { Text("- Withdraw") }
                OutlinedButton(onClick = { txSheetType = BankTransactionType.INTEREST_CREDIT }) { Text("+ Interest") }
                OutlinedButton(onClick = { showEditAccount = true }) { Text("Edit Account") }
            }
        }
        if (fds.isNotEmpty()) {
            item {
                AppCard {
                    Text("Linked Fixed Deposits (${fds.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    fds.forEach { fd ->
                        Row(modifier = Modifier.fillMaxWidth().clickable { onOpenFixedDeposit(fd.pk) }.padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(fd.displayName(state.bankNameFor(account)), fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text(BankingCalculator.currentFDValue(fd, state.interestTransactionsForFD(fd.pk)).formattedINR(), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        if (cards.isNotEmpty()) {
            item {
                AppCard {
                    Text("Linked Credit Cards (${cards.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    cards.forEach { cc ->
                        Row(modifier = Modifier.fillMaxWidth().clickable { onOpenCreditCard(cc.pk) }.padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(cc.displayTitle(state.bankNameFor(account)), fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text(BankingCalculator.outstandingBalance(cc, state.transactionsForCreditCard(cc.pk)).formattedINR(), color = AppTheme.Loss, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        item { Text("Ledger Transactions (${txs.size})", fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        items(txs, key = { it.pk }) { tx ->
            val isCredit = tx.entrySide == LedgerEntrySide.CREDIT
            AppCard(modifier = Modifier.clickable { txToEdit = tx }, contentPadding = PaddingValues(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tx.txDescription.ifBlank { tx.transactionType.rawValue }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${Formatters.formatDateAbbreviated(tx.transactionDateMillis)} • ${tx.transactionType.rawValue}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        "${if (isCredit) "+" else "-"}${tx.amount.formattedINR()}",
                        color = if (isCredit) AppTheme.Profit else AppTheme.Loss,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }

    txSheetType?.let { type ->
        BankTransactionSheetDialog(state, account, type, bankingService) { txSheetType = null }
    }
    txToEdit?.let { tx ->
        EditBankTransactionDialog(tx, bankingService) { txToEdit = null }
    }
    if (showEditAccount) {
        BankAccountFormDialog(state, account, account.categoryPk, bankingService) { showEditAccount = false }
    }
}

@Composable
private fun BankTransactionSheetDialog(
    state: PortfolioState,
    account: BankAccountEntity,
    initialType: BankTransactionType,
    bankingService: BankingService,
    onDismiss: () -> Unit
) {
    var txType by remember { mutableStateOf(initialType) }
    var amountStr by remember { mutableStateOf("") }
    var tdsStr by remember { mutableStateOf("0") }
    var dateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var desc by remember { mutableStateOf("") }
    var refNo by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var linkAsExpense by remember { mutableStateOf(initialType == BankTransactionType.CASH_SPEND) }
    var selectedExpCatPk by remember { mutableStateOf(state.expenseCategories.firstOrNull()?.pk) }
    var merchant by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    val availableTypes = if (account.isCashInHand) {
        listOf(BankTransactionType.CASH_SPEND, BankTransactionType.DEPOSIT, BankTransactionType.WITHDRAWAL, BankTransactionType.ADJUSTMENT)
    } else {
        listOf(
            BankTransactionType.DEPOSIT, BankTransactionType.WITHDRAWAL, BankTransactionType.INTEREST_CREDIT,
            BankTransactionType.BANK_CHARGES, BankTransactionType.TDS_DEDUCTION,
            BankTransactionType.INVESTMENT_OUTFLOW, BankTransactionType.INVESTMENT_REDEMPTION, BankTransactionType.ADJUSTMENT
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record ${txType.rawValue}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector("Transaction Type", txType.rawValue, availableTypes, { it.rawValue }) { txType = it }
                OutlinedTextField(amountStr, { amountStr = it }, label = { Text(if (txType == BankTransactionType.INTEREST_CREDIT) "Gross Interest (₹)" else "Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                if (txType == BankTransactionType.INTEREST_CREDIT) {
                    OutlinedTextField(tdsStr, { tdsStr = it }, label = { Text("TDS Deducted (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                }
                DatePickerRow("Date", dateMillis, { dateMillis = it })
                OutlinedTextField(desc, { desc = it }, label = { Text("Description") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(refNo, { refNo = it }, label = { Text("Reference / UTR") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (txType.canLinkAsExpense) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Log in Expenses Tracker", fontSize = 13.sp)
                        Switch(checked = linkAsExpense, onCheckedChange = { linkAsExpense = it })
                    }
                    if (linkAsExpense) {
                        DropdownSelector(
                            "Expense Category",
                            selectedExpCatPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Uncategorized",
                            state.expenseCategories,
                            { it.name }
                        ) { selectedExpCatPk = it.pk }
                        OutlinedTextField(merchant, { merchant = it }, label = { Text("Merchant") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                }
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                if (amt <= BigDecimal.ZERO) { err = "Enter positive amount"; return@Button }
                try {
                    if (txType == BankTransactionType.INTEREST_CREDIT) {
                        bankingService.recordSavingsInterest(
                            account = account,
                            displayTitle = state.displayTitleFor(account),
                            bankName = state.bankNameFor(account),
                            grossInterest = amt,
                            tdsAmount = parseBigDec(tdsStr) ?: BigDecimal.ZERO,
                            creditDateMillis = dateMillis,
                            notes = notes.ifBlank { null }
                        )
                    } else {
                        bankingService.recordBankTransaction(
                            account = account,
                            displayTitle = state.displayTitleFor(account),
                            type = txType,
                            amount = amt,
                            dateMillis = dateMillis,
                            description = desc,
                            referenceNumber = refNo,
                            notes = notes,
                            expenseCategoryPk = selectedExpCatPk,
                            linkAsExpense = linkAsExpense && txType.canLinkAsExpense,
                            expenseMerchant = merchant
                        )
                    }
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun EditBankTransactionDialog(
    tx: BankTransactionEntity,
    bankingService: BankingService,
    onDismiss: () -> Unit
) {
    var amountStr by remember { mutableStateOf(tx.amount.toPlainString()) }
    var dateMillis by remember { mutableStateOf(tx.transactionDateMillis) }
    var desc by remember { mutableStateOf(tx.txDescription) }
    var refNo by remember { mutableStateOf(tx.referenceNumber ?: "") }
    var notes by remember { mutableStateOf(tx.notes ?: "") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit ${tx.transactionType.rawValue}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(amountStr, { amountStr = it }, label = { Text("Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                DatePickerRow("Date", dateMillis, { dateMillis = it })
                OutlinedTextField(desc, { desc = it }, label = { Text("Description") }, singleLine = true)
                OutlinedTextField(refNo, { refNo = it }, label = { Text("Reference") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                try {
                    bankingService.updateBankTransaction(tx, amt, dateMillis, desc, refNo, notes)
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Update") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    bankingService.deleteBankTransaction(tx)
                    onDismiss()
                }, colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss)) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun BankTransferDialog(
    state: PortfolioState,
    bankingService: BankingService,
    onDismiss: () -> Unit
) {
    val activeAccounts = remember(state.bankAccounts) { state.bankAccounts.filter { it.status == BankAccountStatus.ACTIVE && !it.isCashInHand } }
    var sourcePk by remember { mutableStateOf(activeAccounts.firstOrNull()?.pk) }
    var destPk by remember { mutableStateOf(activeAccounts.getOrNull(1)?.pk) }
    var amountStr by remember { mutableStateOf("") }
    var dateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var refNo by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bank-to-Bank Transfer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector("From Account", sourcePk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Select", activeAccounts, { state.displayTitleFor(it) }) { sourcePk = it.pk }
                DropdownSelector("To Account", destPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Select", activeAccounts, { state.displayTitleFor(it) }) { destPk = it.pk }
                OutlinedTextField(amountStr, { amountStr = it }, label = { Text("Transfer Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                DatePickerRow("Date", dateMillis, { dateMillis = it })
                OutlinedTextField(refNo, { refNo = it }, label = { Text("UTR / Ref") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val src = sourcePk?.let { state.bankAccountsByPk[it] }
                val dst = destPk?.let { state.bankAccountsByPk[it] }
                val amt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                if (src == null || dst == null) { err = "Select source and destination"; return@Button }
                try {
                    bankingService.transferBetweenAccounts(src, state.displayTitleFor(src), dst, state.displayTitleFor(dst), amt, dateMillis, refNo, notes)
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Transfer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CashWithdrawToHandDialog(
    state: PortfolioState,
    bankingService: BankingService,
    onDismiss: () -> Unit
) {
    val activeBanks = remember(state.bankAccounts) { state.bankAccounts.filter { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE } }
    var fromPk by remember { mutableStateOf(activeBanks.firstOrNull()?.pk) }
    var amountStr by remember { mutableStateOf("") }
    var dateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var notes by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Withdraw Cash to Hand") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector("From Bank Account", fromPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Select", activeBanks, { state.displayTitleFor(it) }) { fromPk = it.pk }
                OutlinedTextField(amountStr, { amountStr = it }, label = { Text("Cash Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                DatePickerRow("Date", dateMillis, { dateMillis = it })
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val src = fromPk?.let { state.bankAccountsByPk[it] }
                val amt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                if (src == null) { err = "Select bank account"; return@Button }
                try {
                    bankingService.withdrawCashToHand(src, state.displayTitleFor(src), amt, dateMillis, notes)
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Withdraw") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

// MARK: - 3. Fixed Deposits & Recurring Deposits

@Composable
private fun FixedDepositsListView(
    state: PortfolioState,
    onOpenFixedDeposit: (Long) -> Unit,
    onCreateFD: () -> Unit
) {
    var statusTab by remember { mutableStateOf(0) } // 0 Active, 1 Closed/Renewed
    val list = remember(state.fixedDeposits, statusTab) {
        val base = if (statusTab == 0) state.fixedDeposits.filter { it.status.isOpen } else state.fixedDeposits.filter { !it.status.isOpen }
        base.sortedBy { it.maturityDateMillis }
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(modifier = Modifier.weight(1f)) { SegmentedControl(listOf("Active", "Closed / Renewed"), statusTab) { statusTab = it } }
                Button(onClick = onCreateFD) { Text("+ FD/RD") }
            }
        }
        items(list, key = { it.pk }) { fd ->
            val intTxs = state.interestTransactionsForFD(fd.pk)
            val curVal = BankingCalculator.currentFDValue(fd, intTxs)
            val acctName = fd.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } } ?: "Bank"
            val urgency = BankingCalculator.urgencyStatus(fd)
            val badgeColor = when (urgency) {
                FDAlertUrgency.ACTION_REQUIRED, FDAlertUrgency.NEAR_MATURITY -> AppTheme.Loss
                FDAlertUrgency.UPCOMING -> AppTheme.Warning
                FDAlertUrgency.NORMAL -> AppTheme.Profit
                FDAlertUrgency.CLOSED -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            AppCard(modifier = Modifier.clickable { onOpenFixedDeposit(fd.pk) }) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(fd.displayName(acctName), fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${fd.depositKind.shortLabel} • ${fd.interestRate}% • ${fd.tenureSummaryText}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    PillBadge(urgency.rawValue, badgeColor)
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Principal: ${fd.principalAmount.formattedINRCompact()}", fontSize = 12.sp)
                    Text("Current: ${curVal.formattedINR()}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = AppTheme.Accent)
                }
                Text("Matures: ${Formatters.formatDateAbbreviated(fd.maturityDateMillis)} • Est. Mat: ${fd.effectiveExpectedMaturityAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CreateFixedDepositDialog(
    state: PortfolioState,
    bankingService: BankingService,
    preselectedAccountPk: Long?,
    onDismiss: () -> Unit
) {
    val activeBanks = remember(state.bankAccounts) { state.bankAccounts.filter { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE } }
    var bankAccountPk by remember { mutableStateOf(preselectedAccountPk ?: activeBanks.firstOrNull()?.pk) }
    var depositKind by remember { mutableStateOf(DepositKind.FIXED_DEPOSIT) }
    var fdName by remember { mutableStateOf("") }
    var fdNumber by remember { mutableStateOf("") }
    var principalStr by remember { mutableStateOf("") }
    var monthlyInstStr by remember { mutableStateOf("5000") }
    var paidInstStr by remember { mutableStateOf("1") }
    var bookingMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var tenureYearsStr by remember { mutableStateOf("1") }
    var tenureMonthsStr by remember { mutableStateOf("0") }
    var tenureDaysStr by remember { mutableStateOf("0") }
    var rateStr by remember { mutableStateOf("7.25") }
    var interestType by remember { mutableStateOf(FDInterestType.CUMULATIVE) }
    var compoundingFreq by remember { mutableStateOf(InterestFrequency.QUARTERLY) }
    var payoutFreq by remember { mutableStateOf(FDPayoutFrequency.MONTHLY) }
    var convention by remember { mutableStateOf(FDCalculationConvention.INDIAN_QUARTERLY) }
    var confirmedMatStr by remember { mutableStateOf("") }
    var deductFromBank by remember { mutableStateOf(true) }
    var nominee by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxWidth(0.95f).fillMaxHeight(0.92f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Create Fixed / Recurring Deposit", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SegmentedControl(DepositKind.values().map { it.shortLabel }, DepositKind.values().indexOf(depositKind)) {
                        depositKind = DepositKind.values()[it]
                    }
                    DropdownSelector("Linked Bank Account *", bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Select", activeBanks, { state.displayTitleFor(it) }) { bankAccountPk = it.pk }
                    OutlinedTextField(fdName, { fdName = it }, label = { Text("Deposit Label") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(fdNumber, { fdNumber = it }, label = { Text("FD / Receipt Number") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (depositKind == DepositKind.FIXED_DEPOSIT) {
                        OutlinedTextField(principalStr, { principalStr = it }, label = { Text("Principal Amount (₹) *") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    } else {
                        OutlinedTextField(monthlyInstStr, { monthlyInstStr = it }, label = { Text("Monthly Installment (₹) *") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(paidInstStr, { paidInstStr = it }, label = { Text("Installments Already Paid") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    }
                    DatePickerRow("Booking / Start Date", bookingMillis, { bookingMillis = it })
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(tenureYearsStr, { tenureYearsStr = it }, label = { Text("Years") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                        OutlinedTextField(tenureMonthsStr, { tenureMonthsStr = it }, label = { Text("Months") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                        OutlinedTextField(tenureDaysStr, { tenureDaysStr = it }, label = { Text("Days") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(rateStr, { rateStr = it }, label = { Text("Interest Rate (% p.a.) *") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    if (depositKind == DepositKind.FIXED_DEPOSIT) {
                        DropdownSelector("Interest Mode", interestType.rawValue, FDInterestType.values().toList(), { it.rawValue }) { interestType = it }
                        if (interestType == FDInterestType.NON_CUMULATIVE) {
                            DropdownSelector("Payout Frequency", payoutFreq.rawValue, FDPayoutFrequency.values().filter { it != FDPayoutFrequency.AT_MATURITY }, { it.rawValue }) { payoutFreq = it }
                        }
                    }
                    DropdownSelector("Compounding", compoundingFreq.rawValue, InterestFrequency.values().toList(), { it.rawValue }) { compoundingFreq = it }
                    DropdownSelector("Day-Count Convention", convention.shortName, FDCalculationConvention.values().toList(), { it.shortName }) { convention = it }
                    OutlinedTextField(confirmedMatStr, { confirmedMatStr = it }, label = { Text("Bank Confirmed Maturity Override (Optional)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(nominee, { nominee = it }, label = { Text("Nominee") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Deduct opening principal from Bank Account", fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Switch(checked = deductFromBank, onCheckedChange = { deductFromBank = it })
                    }
                    err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = {
                        val acct = bankAccountPk?.let { state.bankAccountsByPk[it] }
                        if (acct == null) { err = "Please select a linked bank account"; return@Button }
                        try {
                            bankingService.createFixedDeposit(
                                bankAccount = acct,
                                bankName = state.bankNameFor(acct),
                                fdName = fdName,
                                fdNumber = fdNumber,
                                depositKind = depositKind,
                                monthlyInstallment = parseBigDec(monthlyInstStr),
                                totalInstallmentsCount = null,
                                installmentsPaidCount = paidInstStr.toIntOrNull(),
                                principalAmount = parseBigDec(principalStr) ?: parseBigDec(monthlyInstStr) ?: BigDecimal.ZERO,
                                bookingDateMillis = bookingMillis,
                                tenureYears = tenureYearsStr.toIntOrNull() ?: 0,
                                tenureMonths = tenureMonthsStr.toIntOrNull() ?: 0,
                                tenureDays = tenureDaysStr.toIntOrNull() ?: 0,
                                interestRate = parseBigDec(rateStr) ?: BigDecimal.ZERO,
                                interestType = interestType,
                                compoundingFrequency = compoundingFreq,
                                payoutFrequency = payoutFreq,
                                calculationConvention = convention,
                                bankConfirmedMaturityAmount = parseBigDec(confirmedMatStr),
                                nominee = nominee,
                                deductFromBankBalance = deductFromBank
                            )
                            onDismiss()
                        } catch (e: Exception) { err = e.message }
                    }, modifier = Modifier.weight(1f)) { Text("Create FD") }
                }
            }
        }
    }
}

@Composable
fun FixedDepositDetailScreen(
    fdPk: Long,
    state: PortfolioState,
    bankingService: BankingService,
    onOpenFixedDeposit: (Long) -> Unit
) {
    val fd = state.fixedDepositsByPk[fdPk] ?: return
    val acct = fd.bankAccountPk?.let { state.bankAccountsByPk[it] }
    val bankName = acct?.let { state.bankNameFor(it) } ?: "Bank"
    val interestTxs = remember(state.fdInterestTransactions, fdPk) {
        state.interestTransactionsForFD(fdPk).sortedByDescending { it.creditDateMillis }
    }
    val curVal = remember(fd, interestTxs) { BankingCalculator.currentFDValue(fd, interestTxs) }
    val accrued = remember(fd, interestTxs) { BankingCalculator.accruedInterest(fd, interestTxs) }
    val payouts = remember(fd, interestTxs) { BankingCalculator.periodicPayoutSchedule(fd, interestTxs) }
    val chain = remember(fd, state.fixedDeposits) { bankingService.renewalChain(fd, state.fixedDeposits) }

    var showMaturityWorkflow by remember { mutableStateOf(false) }
    var showManualInterest by remember { mutableStateOf(false) }
    var confirmedOverrideStr by remember(fd.pk) { mutableStateOf(fd.bankConfirmedMaturityAmount?.toPlainString() ?: "") }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            AppCard(containerColor = Color.Transparent, contentPadding = PaddingValues(0.dp)) {
                Box(modifier = Modifier.fillMaxWidth().background(AppTheme.HeroGradient, RoundedCornerShape(14.dp)).padding(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(fd.displayName(bankName), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("${fd.depositKind.rawValue} • ${fd.interestRate}% • ${fd.interestType.rawValue}", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(curVal.formattedINR(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 26.sp)
                        Text("Principal: ${fd.principalAmount.formattedINR()} • Accrued Int: ${accrued.formattedINR()}", color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
                        Text("Maturity: ${Formatters.formatDateAbbreviated(fd.maturityDateMillis)} • Expected: ${fd.effectiveExpectedMaturityAmount.formattedINR()}", color = Color.White.copy(alpha = 0.9f), fontSize = 12.sp)
                    }
                }
            }
        }

        if (fd.status.isOpen) {
            item {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { showMaturityWorkflow = true }) { Text("Close / Renew / Maturity") }
                    OutlinedButton(onClick = { showManualInterest = true }) { Text("+ Record Interest") }
                    if (fd.isRecurringDeposit) {
                        OutlinedButton(onClick = {
                            bankingService.recordRDInstallment(fd, acct, bankName)
                            statusNotice = "Recorded next RD installment."
                        }) { Text("+ Pay RD Installment") }
                    }
                }
            }
        }

        statusNotice?.let { item { Text(it, color = AppTheme.Profit, fontWeight = FontWeight.SemiBold, fontSize = 12.sp) } }

        item {
            AppCard {
                Text("Bank-Confirmed Maturity Amount", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        confirmedOverrideStr,
                        { confirmedOverrideStr = it },
                        label = { Text("Confirmed Maturity (₹)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        bankingService.updateConfirmedMaturityAmount(fd.pk, parseBigDec(confirmedOverrideStr))
                        statusNotice = "Updated bank-confirmed maturity override."
                    }) { Text("Save") }
                }
            }
        }

        if (chain.size > 1) {
            item {
                AppCard {
                    Text("FD Renewal Lineage (${chain.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    chain.forEachIndexed { idx, node ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onOpenFixedDeposit(node.pk) }.padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("#${idx + 1} ${node.displayName(bankName)} (${node.status.rawValue})", fontSize = 12.sp, fontWeight = if (node.pk == fd.pk) FontWeight.Bold else FontWeight.Normal)
                            Text(node.principalAmount.formattedINRCompact(), fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (payouts.isNotEmpty()) {
            item {
                AppCard {
                    Text("Periodic Interest Schedule (${payouts.size})", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    payouts.forEach { p ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(Formatters.formatDateAbbreviated(p.dueDateMillis), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Text("${p.daysInPeriod} days • Est. ${p.projectedGrossAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (p.isPaid) {
                                PillBadge("Paid", AppTheme.Profit)
                            } else if (fd.status.isOpen) {
                                OutlinedButton(onClick = {
                                    bankingService.recordFDInterestPayout(fd, acct, bankName, interestTxs, p.projectedGrossAmount, BigDecimal.ZERO, p.dueDateMillis, true, p.periodKey)
                                }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                    Text("Mark Credited", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        item { Text("Interest Transactions (${interestTxs.size})", fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
        items(interestTxs, key = { it.pk }) { itx ->
            AppCard(contentPadding = PaddingValues(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(itx.interestKind.rawValue, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("${Formatters.formatDateAbbreviated(itx.creditDateMillis)} • FY ${itx.financialYear} • TDS: ${itx.tdsAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("+${itx.netInterest.formattedINR()}", color = AppTheme.Profit, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showMaturityWorkflow) {
        FDMaturityWorkflowDialog(fd, state, bankingService) { showMaturityWorkflow = false }
    }
    if (showManualInterest) {
        var grossStr by remember { mutableStateOf("") }
        var tdsStr by remember { mutableStateOf("0") }
        var dtMillis by remember { mutableStateOf(System.currentTimeMillis()) }
        AlertDialog(
            onDismissRequest = { showManualInterest = false },
            title = { Text("Record FD Interest Payout") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(grossStr, { grossStr = it }, label = { Text("Gross Interest (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(tdsStr, { tdsStr = it }, label = { Text("TDS Deducted (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    DatePickerRow("Credit Date", dtMillis, { dtMillis = it })
                }
            },
            confirmButton = {
                Button(onClick = {
                    val g = parseBigDec(grossStr) ?: BigDecimal.ZERO
                    if (g > BigDecimal.ZERO) {
                        bankingService.recordFDInterestPayout(fd, acct, bankName, interestTxs, g, parseBigDec(tdsStr) ?: BigDecimal.ZERO, dtMillis)
                        showManualInterest = false
                    }
                }) { Text("Credit") }
            },
            dismissButton = { TextButton(onClick = { showManualInterest = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun FDMaturityWorkflowDialog(
    fd: FixedDepositEntity,
    state: PortfolioState,
    bankingService: BankingService,
    onDismiss: () -> Unit
) {
    var step by remember { mutableStateOf(1) }
    var instruction by remember { mutableStateOf(FDMaturityInstructionType.CLOSE_FD) }
    var execMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var isPremature by remember { mutableStateOf(System.currentTimeMillis() < fd.maturityDateMillis) }
    var penaltyStr by remember { mutableStateOf("1.0") }
    var tdsStr by remember { mutableStateOf("0") }
    var overrideStr by remember { mutableStateOf("") }
    var newRateStr by remember { mutableStateOf(fd.interestRate.toPlainString()) }
    var newYearsStr by remember { mutableStateOf("${fd.tenureYears}") }
    var newMonthsStr by remember { mutableStateOf("${fd.tenureMonths}") }
    var newDaysStr by remember { mutableStateOf("${fd.tenureDays}") }
    var err by remember { mutableStateOf<String?>(null) }

    val interestTxs = state.interestTransactionsForFD(fd.pk)
    val summary = remember(instruction, execMillis, isPremature, penaltyStr, tdsStr, overrideStr, newRateStr, newYearsStr, newMonthsStr, newDaysStr) {
        bankingService.buildMaturityConfirmationSummary(
            fd = fd,
            interestTxs = interestTxs,
            instructionType = instruction,
            executionDateMillis = execMillis,
            isPremature = isPremature,
            penaltyRatePercent = parseBigDec(penaltyStr) ?: BigDecimal.ZERO,
            tdsAmount = parseBigDec(tdsStr) ?: BigDecimal.ZERO,
            manualMaturityOverride = parseBigDec(overrideStr),
            newRate = parseBigDec(newRateStr),
            newTenureYears = newYearsStr.toIntOrNull(),
            newTenureMonths = newMonthsStr.toIntOrNull(),
            newTenureDays = newDaysStr.toIntOrNull()
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (step == 1) "FD Maturity / Closure Setup" else "Confirm Settlement") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (step == 1) {
                    DropdownSelector("Action", instruction.rawValue, FDMaturityInstructionType.values().toList(), { it.rawValue }) { instruction = it }
                    Text(instruction.subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    DatePickerRow("Execution Date", execMillis, { execMillis = it })
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Premature Closure", fontSize = 13.sp)
                        Switch(checked = isPremature, onCheckedChange = { isPremature = it })
                    }
                    if (isPremature) {
                        OutlinedTextField(penaltyStr, { penaltyStr = it }, label = { Text("Penalty Rate (%)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                    OutlinedTextField(tdsStr, { tdsStr = it }, label = { Text("TDS Deducted (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(overrideStr, { overrideStr = it }, label = { Text("Bank Final Payout Override (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    if (instruction == FDMaturityInstructionType.RENEW_PRINCIPAL_ONLY || instruction == FDMaturityInstructionType.RENEW_PRINCIPAL_AND_INTEREST) {
                        OutlinedTextField(newRateStr, { newRateStr = it }, label = { Text("New FD Interest Rate (%)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(newYearsStr, { newYearsStr = it }, label = { Text("Y") }, modifier = Modifier.weight(1f))
                            OutlinedTextField(newMonthsStr, { newMonthsStr = it }, label = { Text("M") }, modifier = Modifier.weight(1f))
                            OutlinedTextField(newDaysStr, { newDaysStr = it }, label = { Text("D") }, modifier = Modifier.weight(1f))
                        }
                    }
                } else {
                    Text("Action: ${summary.instructionType.rawValue}", fontWeight = FontWeight.Bold)
                    Text("Original Principal: ${summary.originalPrincipal.formattedINR()}")
                    Text("Total Interest Earned: ${summary.totalInterestEarned.formattedINR()}")
                    Text("TDS Deducted: ${summary.tdsDeducted.formattedINR()}")
                    Text("Total Maturity Value: ${summary.totalMaturityAmount.formattedINR()}", fontWeight = FontWeight.SemiBold)
                    Text("Credited to Bank: ${summary.amountCreditedToBank.formattedINR()}", color = AppTheme.Profit, fontWeight = FontWeight.Bold)
                    if (summary.amountReinvested > BigDecimal.ZERO) {
                        Text("Reinvested into New FD: ${summary.amountReinvested.formattedINR()}", color = AppTheme.Accent, fontWeight = FontWeight.Bold)
                    }
                }
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            if (step == 1) {
                Button(onClick = { step = 2 }) { Text("Preview Settlement") }
            } else {
                Button(onClick = {
                    try {
                        bankingService.executeFDMaturityInstruction(
                            fd = fd,
                            instructionType = instruction,
                            executionDateMillis = execMillis,
                            isPremature = isPremature,
                            penaltyRatePercent = parseBigDec(penaltyStr) ?: BigDecimal.ZERO,
                            tdsAmount = parseBigDec(tdsStr) ?: BigDecimal.ZERO,
                            manualMaturityOverride = parseBigDec(overrideStr),
                            newRate = parseBigDec(newRateStr),
                            newTenureYears = newYearsStr.toIntOrNull(),
                            newTenureMonths = newMonthsStr.toIntOrNull(),
                            newTenureDays = newDaysStr.toIntOrNull()
                        )
                        onDismiss()
                    } catch (e: Exception) { err = e.message }
                }) { Text("Confirm & Execute") }
            }
        },
        dismissButton = {
            if (step == 2) TextButton(onClick = { step = 1 }) { Text("Back") }
            else TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
private fun FDMaturityCalendarView(
    state: PortfolioState,
    prefs: AppPreferences,
    bankingService: BankingService,
    onSetFdAlertDays: (Int) -> Unit,
    onOpenFixedDeposit: (Long) -> Unit
) {
    var actionFD by remember { mutableStateOf<FixedDepositEntity?>(null) }
    val sortedFDs = remember(state.fixedDeposits) { state.fixedDeposits.filter { it.status.isOpen }.sortedBy { it.maturityDateMillis } }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Alert Window: Next ${prefs.fdAlertWindowDays} Days", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    DropdownSelector(
                        label = "Window",
                        selectedText = "${prefs.fdAlertWindowDays}d",
                        options = listOf(7, 15, 30, 60, 90),
                        optionLabel = { "$it days" },
                        onSelect = onSetFdAlertDays
                    )
                }
            }
        }
        items(sortedFDs, key = { it.pk }) { fd ->
            val urgency = BankingCalculator.urgencyStatus(fd)
            val daysLeft = BankingCalculator.daysBetween(System.currentTimeMillis(), fd.maturityDateMillis)
            val badgeColor = when (urgency) {
                FDAlertUrgency.ACTION_REQUIRED, FDAlertUrgency.NEAR_MATURITY -> AppTheme.Loss
                FDAlertUrgency.UPCOMING -> AppTheme.Warning
                else -> AppTheme.Profit
            }
            AppCard(modifier = Modifier.clickable { onOpenFixedDeposit(fd.pk) }) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(fd.displayName(), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Maturity: ${Formatters.formatDateAbbreviated(fd.maturityDateMillis)} (${if (daysLeft < 0) "${-daysLeft}d overdue" else "in $daysLeft days"})", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (daysLeft <= 0) {
                        Button(onClick = { actionFD = fd }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("Settle", fontSize = 11.sp) }
                    } else {
                        PillBadge(urgency.rawValue, badgeColor)
                    }
                }
            }
        }
    }

    actionFD?.let { FDMaturityWorkflowDialog(it, state, bankingService) { actionFD = null } }
}

// MARK: - 4. Credit Cards

@Composable
private fun CreditCardsListView(
    state: PortfolioState,
    onOpenCreditCard: (Long) -> Unit,
    onCreateCard: () -> Unit,
    onAddCardTx: (CreditCardEntity) -> Unit,
    onPayBill: (CreditCardEntity) -> Unit
) {
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Credit Cards (${state.creditCards.size})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Button(onClick = onCreateCard) { Text("+ Add Card") }
            }
        }
        items(state.creditCards, key = { it.pk }) { cc ->
            val txs = state.transactionsForCreditCard(cc.pk)
            val outstanding = BankingCalculator.outstandingBalance(cc, txs)
            val avail = maxOf(BigDecimal.ZERO, cc.creditLimit.subtract(outstanding))
            val util = if (cc.creditLimit > BigDecimal.ZERO) (outstanding.toDouble() / cc.creditLimit.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
            val bankName = cc.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } } ?: ""

            AppCard(modifier = Modifier.clickable { onOpenCreditCard(cc.pk) }) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(cc.displayTitle(bankName), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Due Day ${cc.paymentDueDay} • Bill Cycle Day ${cc.billingCycleDay}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    PillBadge(cc.status.rawValue, if (cc.status == CreditCardStatus.ACTIVE) AppTheme.Profit else AppTheme.Loss)
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Outstanding: ${outstanding.formattedINR()}", fontWeight = FontWeight.Bold, color = if (outstanding > BigDecimal.ZERO) AppTheme.Loss else AppTheme.Profit, fontSize = 13.sp)
                    Text("Avail: ${avail.formattedINRCompact()}", fontSize = 12.sp)
                }
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(progress = util, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onAddCardTx(cc) }, modifier = Modifier.weight(1f)) { Text("+ Spend / Charge", fontSize = 11.sp) }
                    Button(onClick = { onPayBill(cc) }, modifier = Modifier.weight(1f)) { Text("Pay Bill", fontSize = 11.sp) }
                }
            }
        }
    }
}

@Composable
private fun CreateCreditCardDialog(state: PortfolioState, bankingService: BankingService, onDismiss: () -> Unit) {
    val activeBanks = remember(state.bankAccounts) { state.bankAccounts.filter { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE } }
    var bankPk by remember { mutableStateOf(activeBanks.firstOrNull()?.pk) }
    var name by remember { mutableStateOf("") }
    var last4 by remember { mutableStateOf("") }
    var limitStr by remember { mutableStateOf("100000") }
    var openBalStr by remember { mutableStateOf("0") }
    var cycleDayStr by remember { mutableStateOf("15") }
    var dueDayStr by remember { mutableStateOf("5") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Credit Card") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector("Linked Bank Account *", bankPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Select", activeBanks, { state.displayTitleFor(it) }) { bankPk = it.pk }
                OutlinedTextField(name, { name = it }, label = { Text("Card Name * (e.g. Regalia Gold)") }, singleLine = true)
                OutlinedTextField(last4, { last4 = it }, label = { Text("Last 4 Digits") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(limitStr, { limitStr = it }, label = { Text("Credit Limit (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                OutlinedTextField(openBalStr, { openBalStr = it }, label = { Text("Opening Unpaid Balance (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(cycleDayStr, { cycleDayStr = it }, label = { Text("Bill Day") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(dueDayStr, { dueDayStr = it }, label = { Text("Due Day") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val acct = bankPk?.let { state.bankAccountsByPk[it] }
                if (acct == null || name.isBlank()) { err = "Select bank account & card name"; return@Button }
                try {
                    bankingService.createCreditCard(
                        bankAccount = acct,
                        cardName = name.trim(),
                        lastFourDigits = last4,
                        creditLimit = parseBigDec(limitStr) ?: BigDecimal("100000"),
                        openingOutstanding = parseBigDec(openBalStr) ?: BigDecimal.ZERO,
                        billingCycleDay = cycleDayStr.toIntOrNull() ?: 15,
                        paymentDueDay = dueDayStr.toIntOrNull() ?: 5
                    )
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Save Card") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun CreditCardTransactionDialog(state: PortfolioState, card: CreditCardEntity, bankingService: BankingService, onDismiss: () -> Unit) {
    val curOut = remember(state.creditCardTransactions, card.pk) {
        BankingCalculator.outstandingBalance(card, state.transactionsForCreditCard(card.pk))
    }
    var txType by remember { mutableStateOf(CreditCardTransactionType.PURCHASE) }
    var amountStr by remember { mutableStateOf("") }
    var dateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var merchant by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var markAsExpense by remember { mutableStateOf(true) }
    var expCatPk by remember { mutableStateOf(state.expenseCategories.firstOrNull()?.pk) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Credit Card Entry – ${card.cardName}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector("Type", txType.rawValue, CreditCardTransactionType.values().filter { it != CreditCardTransactionType.BILL_PAYMENT }, { it.rawValue }) { txType = it }
                OutlinedTextField(amountStr, { amountStr = it }, label = { Text("Amount (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                DatePickerRow("Date", dateMillis, { dateMillis = it })
                OutlinedTextField(merchant, { merchant = it }, label = { Text("Merchant") }, singleLine = true)
                OutlinedTextField(desc, { desc = it }, label = { Text("Description") }, singleLine = true)
                if (txType.canLinkAsExpense) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Log in Expenses Tracker", fontSize = 13.sp)
                        Switch(checked = markAsExpense, onCheckedChange = { markAsExpense = it })
                    }
                    if (markAsExpense) {
                        DropdownSelector("Expense Category", expCatPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Select", state.expenseCategories, { it.name }) { expCatPk = it.pk }
                    }
                }
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                try {
                    bankingService.recordCreditCardTransaction(
                        card = card,
                        cardDisplayTitle = card.displayTitle(),
                        currentOutstanding = curOut,
                        type = txType,
                        amount = amt,
                        dateMillis = dateMillis,
                        description = desc,
                        merchant = merchant,
                        markAsExpense = markAsExpense && txType.canLinkAsExpense,
                        expenseCategoryPk = expCatPk
                    )
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun PayCreditCardBillDialog(state: PortfolioState, card: CreditCardEntity, bankingService: BankingService, onDismiss: () -> Unit) {
    val activeBanks = remember(state.bankAccounts) { state.bankAccounts.filter { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE } }
    val curOut = remember(state.creditCardTransactions, card.pk) {
        BankingCalculator.outstandingBalance(card, state.transactionsForCreditCard(card.pk))
    }
    var fromBankPk by remember { mutableStateOf(card.bankAccountPk ?: activeBanks.firstOrNull()?.pk) }
    var amountStr by remember { mutableStateOf(curOut.max(BigDecimal.ZERO).toPlainString()) }
    var dateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var refNo by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Pay Credit Card Bill") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector("Pay From Bank", fromBankPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Select", activeBanks, { state.displayTitleFor(it) }) { fromBankPk = it.pk }
                OutlinedTextField(amountStr, { amountStr = it }, label = { Text("Bill Payment Amount (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                DatePickerRow("Payment Date", dateMillis, { dateMillis = it })
                OutlinedTextField(refNo, { refNo = it }, label = { Text("UTR / Reference") }, singleLine = true)
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val acct = fromBankPk?.let { state.bankAccountsByPk[it] }
                val amt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                if (acct == null) { err = "Select source bank account"; return@Button }
                try {
                    bankingService.payCreditCardBill(
                        card = card,
                        cardDisplayTitle = card.displayTitle(),
                        fromBankAccount = acct,
                        fromBankDisplayTitle = state.displayTitleFor(acct),
                        fromBankName = state.bankNameFor(acct),
                        amount = amt,
                        dateMillis = dateMillis,
                        referenceNumber = refNo
                    )
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Pay Bill") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun CreditCardDetailScreen(cardPk: Long, state: PortfolioState, bankingService: BankingService) {
    val card = state.creditCardsByPk[cardPk] ?: return
    val txs = remember(state.creditCardTransactions, cardPk) {
        state.transactionsForCreditCard(cardPk).sortedByDescending { it.transactionDateMillis }
    }
    val outstanding = remember(card, txs) { BankingCalculator.outstandingBalance(card, txs) }
    var showAddTx by remember { mutableStateOf(false) }
    var showPayBill by remember { mutableStateOf(false) }
    var txToEdit by remember { mutableStateOf<CreditCardTransactionEntity?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            AppCard(containerColor = Color.Transparent, contentPadding = PaddingValues(0.dp)) {
                Box(modifier = Modifier.fillMaxWidth().background(AppTheme.HeroGradient, RoundedCornerShape(14.dp)).padding(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(card.displayTitle(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Credit Limit: ${card.creditLimit.formattedINR()}", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        Text("Outstanding: ${outstanding.formattedINR()}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { showAddTx = true }, modifier = Modifier.weight(1f)) { Text("+ Spend / Charge") }
                Button(onClick = { showPayBill = true }, modifier = Modifier.weight(1f)) { Text("Pay Bill") }
            }
        }
        items(txs, key = { it.pk }) { ccTx ->
            val reduces = ccTx.transactionType.outstandingSign < BigDecimal.ZERO
            AppCard(modifier = Modifier.clickable { txToEdit = ccTx }, contentPadding = PaddingValues(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(ccTx.txDescription.ifBlank { ccTx.transactionType.rawValue }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${Formatters.formatDateAbbreviated(ccTx.transactionDateMillis)} • ${ccTx.merchant ?: ccTx.transactionType.rawValue}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${if (reduces) "-" else "+"}${ccTx.amount.formattedINR()}", color = if (reduces) AppTheme.Profit else AppTheme.Loss, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showAddTx) CreditCardTransactionDialog(state, card, bankingService) { showAddTx = false }
    if (showPayBill) PayCreditCardBillDialog(state, card, bankingService) { showPayBill = false }
    txToEdit?.let { ccTx ->
        EditCreditCardTransactionDialog(state, card, ccTx, outstanding, bankingService) { txToEdit = null }
    }
}

@Composable
private fun EditCreditCardTransactionDialog(
    state: PortfolioState,
    card: CreditCardEntity,
    ccTx: CreditCardTransactionEntity,
    currentOutstanding: BigDecimal,
    bankingService: BankingService,
    onDismiss: () -> Unit
) {
    var amtStr by remember { mutableStateOf(ccTx.amount.toPlainString()) }
    var dtMillis by remember { mutableStateOf(ccTx.transactionDateMillis) }
    var desc by remember { mutableStateOf(ccTx.txDescription) }
    var merchant by remember { mutableStateOf(ccTx.merchant ?: "") }
    var markAsExp by remember { mutableStateOf(ccTx.isMarkedAsExpense) }
    var expCatPk by remember { mutableStateOf(state.expenseCategories.firstOrNull()?.pk) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Card Entry") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(amtStr, { amtStr = it }, label = { Text("Amount (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                DatePickerRow("Date", dtMillis, { dtMillis = it })
                OutlinedTextField(desc, { desc = it }, label = { Text("Description") })
                OutlinedTextField(merchant, { merchant = it }, label = { Text("Merchant") })
                if (ccTx.transactionType.canLinkAsExpense) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Log as Expense", fontSize = 13.sp)
                        Switch(checked = markAsExp, onCheckedChange = { markAsExp = it })
                    }
                    if (markAsExp) DropdownSelector("Category", expCatPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Select", state.expenseCategories, { it.name }) { expCatPk = it.pk }
                }
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = parseBigDec(amtStr) ?: BigDecimal.ZERO
                try {
                    bankingService.updateCreditCardTransaction(ccTx, card, card.displayTitle(), currentOutstanding, amt, dtMillis, desc, merchant, markAsExp, expCatPk, ccTx.referenceNumber, ccTx.notes)
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Update") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { bankingService.deleteCreditCardTransaction(ccTx); onDismiss() }, colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss)) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

// MARK: - 5. Expenses Dashboard & Category Manager

@Composable
fun ExpensesDashboardScreen(state: PortfolioState, bankingService: BankingService) {
    LaunchedEffect(Unit) { bankingService.seedDefaultExpenseCategoriesIfNeeded() }

    val cal = Calendar.getInstance()
    var periodType by remember { mutableStateOf(ExpensePeriodType.MONTHLY) }
    var selectedYear by remember { mutableStateOf(cal.get(Calendar.YEAR)) }
    var selectedMonth by remember { mutableStateOf(cal.get(Calendar.MONTH) + 1) }
    var showAddExpense by remember { mutableStateOf(false) }
    var showCategories by remember { mutableStateOf(false) }

    val entries = remember(state.expenseEntries, periodType, selectedYear, selectedMonth) {
        when (periodType) {
            ExpensePeriodType.MONTHLY -> BankingPortfolioIntegration.monthlyExpenses(state.expenseEntries, selectedYear, selectedMonth)
            ExpensePeriodType.YEARLY -> BankingPortfolioIntegration.yearlyExpenses(state.expenseEntries, selectedYear)
            ExpensePeriodType.DECADELY -> BankingPortfolioIntegration.decadelyExpenses(state.expenseEntries)
        }
    }
    val totalSpend = remember(entries) { BankingPortfolioIntegration.totalExpenseAmount(entries) }
    val byCat = remember(entries, state.expenseCategoriesByPk) {
        BankingPortfolioIntegration.expenseBreakdownByCategory(entries, state.expenseCategoriesByPk)
    }
    val monthNames = DateFormatSymbols(Locale.US).shortMonths

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { showAddExpense = true }, modifier = Modifier.weight(1f)) { Text("+ Record Expense") }
                OutlinedButton(onClick = { showCategories = true }, modifier = Modifier.weight(1f)) { Text("Categories") }
            }
        }
        item {
            AppCard {
                SegmentedControl(ExpensePeriodType.values().map { it.rawValue }, ExpensePeriodType.values().indexOf(periodType)) {
                    periodType = ExpensePeriodType.values()[it]
                }
                Spacer(Modifier.height(8.dp))
                if (periodType != ExpensePeriodType.DECADELY) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DropdownSelector("Year", "$selectedYear", (2020..cal.get(Calendar.YEAR) + 1).toList(), { "$it" }, Modifier.weight(1f)) { selectedYear = it }
                        if (periodType == ExpensePeriodType.MONTHLY) {
                            DropdownSelector("Month", monthNames[selectedMonth - 1], (1..12).toList(), { monthNames[it - 1] }, Modifier.weight(1f)) { selectedMonth = it }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Total Spend: ${totalSpend.formattedINR()}", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = AppTheme.Loss)
                Text("${entries.size} expense transaction(s)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (byCat.isNotEmpty()) {
            item {
                AppCard {
                    Text("Category Spend Breakdown", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    PieChartView(slices = byCat.map { PieSlice(it.categoryName, it.amount.toDouble()) })
                }
            }
        }
        if (periodType == ExpensePeriodType.YEARLY) {
            val series = BankingPortfolioIntegration.yearlyMonthlySpendSeries(state.expenseEntries, selectedYear)
            item {
                AppCard {
                    Text("Monthly Spend Trend ($selectedYear)", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    SimpleBarChartView(bars = series.map { it.second to it.third }, currencyCode = "INR", barColor = AppTheme.Loss)
                }
            }
        }
        items(entries, key = { it.pk }) { exp ->
            val catName = exp.expenseCategoryPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Uncategorized"
            AppCard(contentPadding = PaddingValues(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(exp.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${Formatters.formatDateAbbreviated(exp.expenseDateMillis)} • $catName • ${exp.sourceLabelSnapshot}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(exp.amount.formattedINR(), fontWeight = FontWeight.Bold, color = AppTheme.Loss)
                        IconButton(onClick = { bankingService.deleteExpenseEntry(exp) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Default.DeleteOutline, null, tint = AppTheme.Loss, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }

    if (showAddExpense) RecordExpenseDialog(state, bankingService) { showAddExpense = false }
    if (showCategories) ExpenseCategoriesDialog(state, bankingService) { showCategories = false }
}

@Composable
private fun RecordExpenseDialog(state: PortfolioState, bankingService: BankingService, onDismiss: () -> Unit) {
    var source by remember { mutableStateOf(ExpensePaymentSource.CASH_IN_HAND) }
    val activeBanks = remember(state.bankAccounts) { state.bankAccounts.filter { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE } }
    var bankPk by remember { mutableStateOf(activeBanks.firstOrNull()?.pk) }
    var cardPk by remember { mutableStateOf(state.creditCards.firstOrNull()?.pk) }
    var expCatPk by remember { mutableStateOf(state.expenseCategories.firstOrNull()?.pk) }
    var title by remember { mutableStateOf("") }
    var merchant by remember { mutableStateOf("") }
    var amtStr by remember { mutableStateOf("") }
    var dtMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var notes by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record Expense") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector("Payment Source", source.rawValue, ExpensePaymentSource.values().toList(), { it.rawValue }) { source = it }
                if (source == ExpensePaymentSource.BANK_ACCOUNT) {
                    DropdownSelector("Bank Account", bankPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Select", activeBanks, { state.displayTitleFor(it) }) { bankPk = it.pk }
                } else if (source == ExpensePaymentSource.CREDIT_CARD) {
                    DropdownSelector("Credit Card", cardPk?.let { state.creditCardsByPk[it]?.displayTitle() } ?: "Select", state.creditCards, { it.displayTitle() }) { cardPk = it.pk }
                }
                DropdownSelector("Expense Category", expCatPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Uncategorized", state.expenseCategories, { it.name }) { expCatPk = it.pk }
                OutlinedTextField(title, { title = it }, label = { Text("Expense Title *") }, singleLine = true)
                OutlinedTextField(amtStr, { amtStr = it }, label = { Text("Amount (₹) *") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                DatePickerRow("Expense Date", dtMillis, { dtMillis = it })
                OutlinedTextField(merchant, { merchant = it }, label = { Text("Merchant") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = parseBigDec(amtStr) ?: BigDecimal.ZERO
                if (amt <= BigDecimal.ZERO) { err = "Enter valid amount"; return@Button }
                val acct = if (source == ExpensePaymentSource.CASH_IN_HAND) bankingService.ensureDefaultCashInHandAccount() else bankPk?.let { state.bankAccountsByPk[it] }
                val cc = if (source == ExpensePaymentSource.CREDIT_CARD) cardPk?.let { state.creditCardsByPk[it] } else null
                val ccOut = cc?.let { BankingCalculator.outstandingBalance(it, state.transactionsForCreditCard(it.pk)) }
                try {
                    bankingService.recordStandaloneExpense(
                        paymentSource = source,
                        bankAccount = acct,
                        bankDisplayTitle = acct?.let { state.displayTitleFor(it) },
                        creditCard = cc,
                        cardDisplayTitle = cc?.displayTitle(),
                        cardOutstanding = ccOut,
                        expenseCategoryPk = expCatPk,
                        title = title,
                        merchant = merchant,
                        amount = amt,
                        dateMillis = dtMillis,
                        notes = notes
                    )
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Save Expense") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ExpenseCategoriesDialog(state: PortfolioState, bankingService: BankingService, onDismiss: () -> Unit) {
    var editingCat by remember { mutableStateOf<ExpenseCategoryEntity?>(null) }
    var showNew by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.85f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Expense Categories", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Button(onClick = { showNew = true }) { Text("+ New") }
                }
                LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.expenseCategories, key = { it.pk }) { ec ->
                        AppCard(contentPadding = PaddingValues(12.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(AppTheme.parseHexColor(ec.colorHex)))
                                    Column {
                                        Text(ec.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                        ec.monthlyBudget?.let { Text("Budget: ${it.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    }
                                }
                                Row {
                                    IconButton(onClick = { editingCat = ec }) { Icon(Icons.Default.Edit, null, modifier = Modifier.size(18.dp)) }
                                    IconButton(onClick = { bankingService.deleteExpenseCategory(ec.pk) }) { Icon(Icons.Default.DeleteOutline, null, tint = AppTheme.Loss, modifier = Modifier.size(18.dp)) }
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Close") }
            }
        }
    }

    if (showNew || editingCat != null) {
        val cat = editingCat
        var name by remember { mutableStateOf(cat?.name ?: "") }
        var colorHex by remember { mutableStateOf(cat?.colorHex ?: "0A84FF") }
        var budgetStr by remember { mutableStateOf(cat?.monthlyBudget?.toPlainString() ?: "") }
        AlertDialog(
            onDismissRequest = { showNew = false; editingCat = null },
            title = { Text(if (cat == null) "New Expense Category" else "Edit Category") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Category Name") }, singleLine = true)
                    OutlinedTextField(colorHex, { colorHex = it }, label = { Text("Color Hex (e.g. 0A84FF)") }, singleLine = true)
                    OutlinedTextField(budgetStr, { budgetStr = it }, label = { Text("Monthly Budget (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (cat == null) bankingService.createExpenseCategory(name, "tag.fill", colorHex, parseBigDec(budgetStr), null)
                    else bankingService.updateExpenseCategory(cat.pk, name, cat.iconName, colorHex, parseBigDec(budgetStr), cat.isArchived, cat.notes)
                    showNew = false; editingCat = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showNew = false; editingCat = null }) { Text("Cancel") } }
        )
    }
}

// MARK: - 6. Interest Income & Bank Transactions Ledger & Diagnostics

@Composable
private fun BankInterestIncomeView(state: PortfolioState, bankingService: BankingService) {
    var selectedFY by remember { mutableStateOf<String?>(null) }
    var showAddInterest by remember { mutableStateOf(false) }

    val fYs = remember(state.passiveIncomeEntries) {
        state.passiveIncomeEntries.map { it.financialYear }.filter { it.isNotEmpty() }.distinct().sortedDescending()
    }
    val filtered = remember(state.passiveIncomeEntries, selectedFY) {
        val list = if (selectedFY == null) state.passiveIncomeEntries else state.passiveIncomeEntries.filter { it.financialYear == selectedFY }
        list.sortedByDescending { it.creditDateMillis }
    }
    val gross = filtered.fold(BigDecimal.ZERO) { a, e -> a.add(e.grossAmount) }
    val tds = filtered.fold(BigDecimal.ZERO) { a, e -> a.add(e.tdsAmount) }
    val net = filtered.fold(BigDecimal.ZERO) { a, e -> a.add(e.netAmount) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                DropdownSelector("Financial Year", selectedFY ?: "All FYs", listOf<String?>(null) + fYs, { it ?: "All FYs" }, Modifier.weight(1f)) { selectedFY = it }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { showAddInterest = true }) { Text("+ Interest") }
            }
        }
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text("Gross", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(gross.formattedINR(), fontWeight = FontWeight.Bold) }
                    Column { Text("TDS", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(tds.formattedINR(), fontWeight = FontWeight.Bold, color = AppTheme.Loss) }
                    Column(horizontalAlignment = Alignment.End) { Text("Net Credited", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(net.formattedINR(), fontWeight = FontWeight.Bold, color = AppTheme.Profit) }
                }
            }
        }
        items(filtered, key = { it.pk }) { entry ->
            AppCard(contentPadding = PaddingValues(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${entry.bankName} – ${entry.incomeType.rawValue}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text("${Formatters.formatDateAbbreviated(entry.creditDateMillis)} • FY ${entry.financialYear} • TDS: ${entry.tdsAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("+${entry.netAmount.formattedINR()}", color = AppTheme.Profit, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showAddInterest) {
        val activeBanks = state.bankAccounts.filter { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE }
        var acctPk by remember { mutableStateOf(activeBanks.firstOrNull()?.pk) }
        var grossStr by remember { mutableStateOf("") }
        var tdsStr by remember { mutableStateOf("0") }
        var dtMillis by remember { mutableStateOf(System.currentTimeMillis()) }
        AlertDialog(
            onDismissRequest = { showAddInterest = false },
            title = { Text("Record Savings Bank Interest") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownSelector("Bank Account", acctPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Select", activeBanks, { state.displayTitleFor(it) }) { acctPk = it.pk }
                    OutlinedTextField(grossStr, { grossStr = it }, label = { Text("Gross Interest (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(tdsStr, { tdsStr = it }, label = { Text("TDS Deducted (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    DatePickerRow("Credit Date", dtMillis, { dtMillis = it })
                }
            },
            confirmButton = {
                Button(onClick = {
                    val acct = acctPk?.let { state.bankAccountsByPk[it] } ?: return@Button
                    val g = parseBigDec(grossStr) ?: BigDecimal.ZERO
                    if (g > BigDecimal.ZERO) {
                        bankingService.recordSavingsInterest(acct, state.displayTitleFor(acct), state.bankNameFor(acct), g, parseBigDec(tdsStr) ?: BigDecimal.ZERO, dtMillis)
                        showAddInterest = false
                    }
                }) { Text("Record") }
            },
            dismissButton = { TextButton(onClick = { showAddInterest = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun BankTransactionLedgerView(state: PortfolioState, bankingService: BankingService) {
    var search by remember { mutableStateOf("") }
    var txToEdit by remember { mutableStateOf<BankTransactionEntity?>(null) }
    val filtered = remember(state.bankTransactions, search) {
        val q = search.trim().lowercase()
        state.bankTransactions.filter { tx ->
            if (q.isEmpty()) true
            else tx.txDescription.lowercase().contains(q) || tx.transactionType.rawValue.lowercase().contains(q)
        }.sortedByDescending { it.transactionDateMillis }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(search, { search = it }, label = { Text("Search bank ledger...") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.pk }) { tx ->
                val isCredit = tx.entrySide == LedgerEntrySide.CREDIT
                val acctName = tx.accountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Account"
                AppCard(modifier = Modifier.clickable { txToEdit = tx }, contentPadding = PaddingValues(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tx.txDescription.ifBlank { tx.transactionType.rawValue }, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("$acctName • ${Formatters.formatDateAbbreviated(tx.transactionDateMillis)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${if (isCredit) "+" else "-"}${tx.amount.formattedINR()}", color = if (isCredit) AppTheme.Profit else AppTheme.Loss, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    txToEdit?.let { EditBankTransactionDialog(it, bankingService) { txToEdit = null } }
}

@Composable
private fun BankingDiagnosticsDialog(onDismiss: () -> Unit) {
    val reports = remember { BankingModuleTests.runAllTests() }
    val passed = reports.count { it.passed }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Banking & FD Engine Tests ($passed/${reports.size})") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                reports.forEach { rep ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (rep.passed) Icons.Default.CheckCircle else Icons.Default.Error, null, tint = if (rep.passed) AppTheme.Profit else AppTheme.Loss, modifier = Modifier.size(16.dp))
                        Column {
                            Text(rep.name, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(rep.message, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Close") } }
    )
}
