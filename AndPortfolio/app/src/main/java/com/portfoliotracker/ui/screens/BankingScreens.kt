package com.portfoliotracker.ui.screens

import java.util.UUID
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.portfoliotracker.data.*
import com.portfoliotracker.domain.*
import com.portfoliotracker.domain.Formatters.formatted1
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
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// MARK: - Helper Formatters & Safe Parsers

private fun parseBigDec(s: String): BigDecimal? = s.trim().replace(",", "").toBigDecimalOrNull()

private fun urgencyColor(urgency: FDAlertUrgency, defaultMuted: Color): Color = when (urgency) {
    FDAlertUrgency.ACTION_REQUIRED, FDAlertUrgency.NEAR_MATURITY -> AppTheme.Loss
    FDAlertUrgency.UPCOMING -> AppTheme.Warning
    FDAlertUrgency.NORMAL -> AppTheme.Profit
    FDAlertUrgency.CLOSED -> defaultMuted
}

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
    LaunchedEffect(category.pk) {
        bankingService.ensureDefaultCashInHandAccount(category.pk)
        bankingService.seedDefaultExpenseCategoriesIfNeeded()
    }

    var searchQuery by remember { mutableStateOf("") }
    var showActiveOnly by remember { mutableStateOf(true) }

    val categoryAccounts = remember(state.bankAccounts, category.pk) {
        state.bankAccounts.filter { it.categoryPk == category.pk }
    }
    val filteredAccounts = remember(categoryAccounts, state.fixedDeposits, searchQuery, showActiveOnly) {
        val q = searchQuery.trim().lowercase()
        categoryAccounts.filter { acc ->
            if (showActiveOnly && acc.status == BankAccountStatus.ARCHIVED) return@filter false
            if (q.isEmpty()) true
            else {
                val bankName = state.bankNameFor(acc).lowercase()
                val fds = state.fixedDepositsForAccount(acc.pk)
                bankName.contains(q) ||
                    acc.nickname.lowercase().contains(q) ||
                    fds.any { it.displayName(bankName).lowercase().contains(q) }
            }
        }
    }
    val unlinkedAccounts = remember(state.bankAccounts) {
        state.bankAccounts.filter { it.categoryPk == null && it.status != BankAccountStatus.ARCHIVED }
    }

    val activeCategoryAccounts = remember(categoryAccounts) {
        categoryAccounts.filter { it.status != BankAccountStatus.ARCHIVED }
    }
    val totalBankBal = remember(state, activeCategoryAccounts) {
        BankingPortfolioIntegration.totalBankBalance(state, activeCategoryAccounts)
    }
    val activeCategoryFDs = remember(state.fixedDeposits, activeCategoryAccounts) {
        val pks = activeCategoryAccounts.map { it.pk }.toSet()
        state.fixedDeposits.filter { it.bankAccountPk in pks }
    }
    val totalFDVal = remember(state, activeCategoryFDs) {
        BankingPortfolioIntegration.totalFDCurrentValue(state, activeCategoryFDs)
    }

    var showCreateAccount by remember { mutableStateOf(false) }
    var accountToEdit by remember { mutableStateOf<BankAccountEntity?>(null) }
    var quickTxContext by remember { mutableStateOf<Pair<BankAccountEntity, BankTransactionType>?>(null) }
    var fdCreationContext by remember { mutableStateOf<Pair<BankAccountEntity, DepositKind>?>(null) }
    var cardCreationAccount by remember { mutableStateOf<BankAccountEntity?>(null) }
    var cardToPay by remember { mutableStateOf<CreditCardEntity?>(null) }
    var transferSourceAccount by remember { mutableStateOf<BankAccountEntity?>(null) }
    var showTransfer by remember { mutableStateOf(false) }
    var showLinkAccounts by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Bank Category Action Header Card (mirrors BankCategoryDetailSection.swift)
        AppCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "BANKS, FDs & RDs",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.1.sp,
                        color = AppTheme.Profit
                    )
                    Text(
                        "${activeCategoryAccounts.size} Bank Account${if (activeCategoryAccounts.size == 1) "" else "s"}",
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (activeCategoryAccounts.size >= 2) {
                        OutlinedButton(
                            onClick = {
                                transferSourceAccount = activeCategoryAccounts.firstOrNull { !it.isCashInHand }
                                showTransfer = true
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Default.SwapHoriz, null, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Transfer", fontSize = 11.sp, maxLines = 1)
                        }
                    }
                    Button(
                        onClick = { showCreateAccount = true },
                        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Profit),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.AddCircle, null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add Bank", fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Divider()
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("Available Balances", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(totalBankBal.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = AppTheme.Accent)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Active FDs & RDs", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(totalFDVal.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 14.sp, color = AppTheme.AccentSecondary)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search bank or deposit...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                FilterChip(
                    selected = showActiveOnly,
                    onClick = { showActiveOnly = !showActiveOnly },
                    label = { Text(if (showActiveOnly) "Active" else "All", fontSize = 11.sp) }
                )
                IconButton(onClick = { showLinkAccounts = true }) {
                    Icon(Icons.Default.Link, contentDescription = "Link Existing Accounts", tint = AppTheme.Accent)
                }
            }
        }

        if (unlinkedAccounts.isNotEmpty()) {
            AppCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.AddLink, null, tint = AppTheme.Accent)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "${unlinkedAccounts.size} Standalone Bank Account${if (unlinkedAccounts.size == 1) "" else "s"} Found",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                        Text(
                            "Link them to '${category.name}' so they appear in this category's dashboard summary.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = {
                            val combined = (categoryAccounts.map { it.pk } + unlinkedAccounts.map { it.pk }).distinct()
                            portfolioService.linkBankAccountsToCategory(combined, category.pk)
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) { Text("Link All", fontSize = 11.sp) }
                }
            }
        }

        if (filteredAccounts.isEmpty()) {
            AppCard {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.AccountBalance, null, tint = AppTheme.Profit, modifier = Modifier.size(38.dp))
                    Text("No Banks Added Yet", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "Add a bank account with its opening balance, then add Fixed Deposits (FD) or Recurring Deposits (RD) directly under that bank.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = { showCreateAccount = true },
                        colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Profit)
                    ) {
                        Icon(Icons.Default.AddCircle, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add First Bank")
                    }
                }
            }
        } else {
            filteredAccounts.forEach { account ->
                val bankName = state.bankNameFor(account)
                val acctTxs = state.transactionsForBankAccount(account.pk)
                val bal = BankingCalculator.accountBalance(account, acctTxs)
                val accountFDs = state.fixedDepositsForAccount(account.pk)
                val openDeposits = accountFDs.filter { it.status.isOpen }.sortedBy { it.maturityDateMillis }
                val closedDeposits = accountFDs.filter { !it.status.isOpen }.sortedByDescending { it.closedAtMillis ?: it.maturityDateMillis }
                val accountCards = state.creditCardsForAccount(account.pk).sortedBy { it.cardName }
                val totalOpenFDVal = BankingPortfolioIntegration.totalFDCurrentValue(state, openDeposits)
                val totalCardDue = BankingPortfolioIntegration.totalCreditCardOutstanding(state, accountCards)

                AppCard {
                    // Header row
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onOpenBankAccount(account.pk) },
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier.size(38.dp).background(AppTheme.HeroGradient, RoundedCornerShape(9.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                if (account.isCashInHand || account.accountType == BankAccountType.CASH) Icons.Default.Payments else Icons.Default.AccountBalance,
                                null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("$bankName • ${account.accountType.rawValue}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                            Text(account.nickname, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${account.maskedAccountNumber} • ${account.interestRate.toDouble().formatted2()}% p.a.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(bal.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("Balance", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // Inline quick action pills matching iOS BankCategoryDetailSection
                    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (account.isCashInHand || account.accountType == BankAccountType.CASH) {
                            CategoryActionPill("Spend Cash", Icons.Default.ShoppingBag, AppTheme.Warning) {
                                quickTxContext = account to BankTransactionType.CASH_SPEND
                            }
                            CategoryActionPill("Add Cash", Icons.Default.AddCircle, AppTheme.Profit) {
                                quickTxContext = account to BankTransactionType.DEPOSIT
                            }
                            CategoryActionPill("Withdraw from Bank", Icons.Default.ArrowCircleDown, Color(0xFF008080)) {
                                transferSourceAccount = activeCategoryAccounts.firstOrNull { !it.isCashInHand }
                                showTransfer = true
                            }
                        } else {
                            CategoryActionPill("Add Money", Icons.Default.AddCircle, AppTheme.Profit) {
                                quickTxContext = account to BankTransactionType.DEPOSIT
                            }
                            CategoryActionPill("Withdraw / Spend", Icons.Default.RemoveCircle, AppTheme.Loss) {
                                quickTxContext = account to BankTransactionType.WITHDRAWAL
                            }
                            CategoryActionPill("Interest", Icons.Default.Percent, AppTheme.Accent) {
                                quickTxContext = account to BankTransactionType.INTEREST_CREDIT
                            }
                            CategoryActionPill("+ FD", Icons.Default.Lock, AppTheme.AccentSecondary) {
                                fdCreationContext = account to DepositKind.FIXED_DEPOSIT
                            }
                            CategoryActionPill("+ RD", Icons.Default.Repeat, Color(0xFF008080)) {
                                fdCreationContext = account to DepositKind.RECURRING_DEPOSIT
                            }
                            CategoryActionPill("+ Card", Icons.Default.CreditCard, Color(0xFF5856D6)) {
                                cardCreationAccount = account
                            }
                            CategoryActionPill("Edit", Icons.Default.Edit, MaterialTheme.colorScheme.onSurfaceVariant) {
                                accountToEdit = account
                            }
                        }
                    }

                    // Nested FDs/RDs and Credit Cards under this bank
                    if (!account.isCashInHand && account.accountType != BankAccountType.CASH) {
                        Spacer(Modifier.height(10.dp))
                        Divider()
                        Spacer(Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("FDs & RDs under ${account.nickname} (${openDeposits.size} active)", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (openDeposits.isNotEmpty()) {
                                Text(totalOpenFDVal.formattedINR(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.AccentSecondary)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        if (openDeposits.isEmpty() && closedDeposits.isEmpty()) {
                            Text("No FDs or RDs under this bank yet. Tap + FD or + RD above.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                openDeposits.forEach { dep ->
                                    val urgency = BankingCalculator.urgencyStatus(dep)
                                    val remDays = BankingCalculator.daysBetween(System.currentTimeMillis(), dep.maturityDateMillis).coerceAtLeast(0)
                                    val curVal = BankingCalculator.currentFDValue(dep, state.interestTransactionsForFD(dep.pk))
                                    val uCol = urgencyColor(urgency, MaterialTheme.colorScheme.onSurfaceVariant)
                                    val kCol = if (dep.isRecurringDeposit) Color(0xFF008080) else AppTheme.AccentSecondary
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().clickable { onOpenFixedDeposit(dep.pk) },
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                    ) {
                                        Row(modifier = Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Box(modifier = Modifier.background(kCol.copy(alpha = 0.15f), RoundedCornerShape(6.dp)).padding(horizontal = 7.dp, vertical = 4.dp)) {
                                                Text(dep.depositKind.shortLabel, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = kCol)
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(dep.displayName(bankName), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                val sub = if (dep.isRecurringDeposit) {
                                                    "RD ${(dep.monthlyInstallment ?: BigDecimal.ZERO).formattedINR()}/mo • ${dep.installmentsPaidCount ?: 1}/${dep.totalInstallmentsCount ?: 12} paid • ${dep.interestRate.toDouble().formatted2()}%"
                                                } else {
                                                    "Principal ${dep.principalAmount.formattedINR()} • ${dep.interestRate.toDouble().formatted2()}% • Matures ${Formatters.formatDateAbbreviated(dep.maturityDateMillis)}"
                                                }
                                                Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text(curVal.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 12.sp, color = AppTheme.Accent)
                                                Text(if (remDays == 0) "Matured" else "${remDays}d left", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = uCol)
                                            }
                                        }
                                    }
                                }
                                if (closedDeposits.isNotEmpty()) {
                                    Text("${closedDeposits.size} Closed / Renewed Deposit${if (closedDeposits.size == 1) "" else "s"}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }

                        if (accountCards.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Divider()
                            Spacer(Modifier.height(8.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Credit Cards (${accountCards.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("Dues: ${totalCardDue.formattedINR()}", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (totalCardDue > BigDecimal.ZERO) AppTheme.Loss else AppTheme.Profit)
                            }
                            Spacer(Modifier.height(6.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                accountCards.forEach { cc ->
                                    val out = BankingCalculator.outstandingBalance(cc, state.transactionsForCreditCard(cc.pk))
                                    val avail = maxOf(BigDecimal.ZERO, cc.creditLimit.subtract(out))
                                    Surface(
                                        modifier = Modifier.fillMaxWidth().clickable { onOpenCreditCard(cc.pk) },
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                                    ) {
                                        Row(modifier = Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.CreditCard, null, tint = Color(0xFF5856D6), modifier = Modifier.size(16.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(cc.displayTitle(bankName), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("Limit ${cc.creditLimit.formattedINR()} • Avail ${avail.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Column(horizontalAlignment = Alignment.End) {
                                                Text(out.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 12.sp, color = if (out > BigDecimal.ZERO) AppTheme.Loss else AppTheme.Profit)
                                                if (out > BigDecimal.ZERO) {
                                                    FilledTonalButton(
                                                        onClick = { cardToPay = cc },
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                                        modifier = Modifier.height(24.dp)
                                                    ) { Text("Pay", fontSize = 10.sp) }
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
        }
    }

    if (showCreateAccount) {
        BankAccountFormDialog(state, null, category.pk, bankingService) { showCreateAccount = false }
    }
    accountToEdit?.let { acct ->
        BankAccountFormDialog(state, acct, category.pk, bankingService) { accountToEdit = null }
    }
    quickTxContext?.let { (acct, tType) ->
        BankTransactionSheetDialog(state, acct, tType, bankingService) { quickTxContext = null }
    }
    fdCreationContext?.let { (acct, kind) ->
        CreateFixedDepositDialog(state, bankingService, preselectedAccountPk = acct.pk, initialDepositKind = kind) { fdCreationContext = null }
    }
    cardCreationAccount?.let { acct ->
        CreateCreditCardDialog(state, bankingService, preselectedBankPk = acct.pk) { cardCreationAccount = null }
    }
    cardToPay?.let { cc ->
        PayCreditCardBillDialog(state, cc, bankingService) { cardToPay = null }
    }
    if (showTransfer) {
        BankTransferDialog(state, bankingService, preselectedSourcePk = transferSourceAccount?.pk) { showTransfer = false }
    }
    if (showLinkAccounts) {
        var selected by remember { mutableStateOf(categoryAccounts.map { it.pk }.toSet()) }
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

@Composable
private fun CategoryActionPill(title: String, icon: ImageVector, color: Color, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = CircleShape,
        color = color.copy(alpha = 0.12f)
    ) {
        Row(modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, tint = color, modifier = Modifier.size(13.dp))
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

// MARK: - Banking Module Shell (8 Horizontal Sections + Action Menu)

private enum class BankingSectionTab(val label: String, val icon: ImageVector) {
    OVERVIEW("Overview", Icons.Default.Assessment),
    ACCOUNTS("Bank Accounts", Icons.Default.AccountBalance),
    FDS("Fixed Deposits", Icons.Default.Lock),
    CARDS("Credit Cards", Icons.Default.CreditCard),
    EXPENSES("Expenses", Icons.Default.ShoppingBag),
    MATURITY("Maturity Calendar", Icons.Default.DateRange),
    INTEREST("Interest Income", Icons.Default.CurrencyRupee),
    LEDGER("Transactions", Icons.Default.ReceiptLong)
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
    var fdPreselectedBankPk by remember { mutableStateOf<Long?>(null) }
    var showCreateCard by remember { mutableStateOf(false) }
    var showTransfer by remember { mutableStateOf(false) }
    var transferPreselectedBankPk by remember { mutableStateOf<Long?>(null) }
    var showCashWithdraw by remember { mutableStateOf(false) }
    var showRecordExpense by remember { mutableStateOf(false) }
    var showExpenseCategories by remember { mutableStateOf(false) }
    var showDiagnostics by remember { mutableStateOf(false) }
    var quickTxAccount by remember { mutableStateOf<BankAccountEntity?>(null) }
    var quickTxType by remember { mutableStateOf(BankTransactionType.DEPOSIT) }
    var quickCreditCardTx by remember { mutableStateOf<CreditCardEntity?>(null) }
    var quickPayCardBill by remember { mutableStateOf<CreditCardEntity?>(null) }

    val alertBadgeCount = remember(state.fixedDeposits, state.fdInterestTransactions) {
        BankingPortfolioIntegration.fdsAwaitingInstructions(state.fixedDeposits).size +
            BankingPortfolioIntegration.pendingScheduledPayouts(state).size
    }
    val hasActiveNonCashBanks = remember(state.bankAccounts) {
        state.bankAccounts.any { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE }
    }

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
                            leadingIcon = { Icon(tab.icon, null, modifier = Modifier.size(15.dp)) },
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(tab.label, fontSize = 12.sp, maxLines = 1)
                                    if (tab == BankingSectionTab.MATURITY && alertBadgeCount > 0) {
                                        Box(
                                            modifier = Modifier.clip(CircleShape).background(AppTheme.Loss).padding(horizontal = 5.dp, vertical = 1.dp)
                                        ) {
                                            Text("$alertBadgeCount", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
                Box {
                    IconButton(onClick = { showAddMenu = true }) {
                        Icon(Icons.Default.AddCircle, contentDescription = "Banking Actions", tint = AppTheme.Accent)
                    }
                    DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                        DropdownMenuItem(text = { Text("New Bank Account") }, leadingIcon = { Icon(Icons.Default.AccountBalance, null) }, onClick = { showAddMenu = false; showCreateAccount = true })
                        DropdownMenuItem(
                            text = { Text("New Fixed / Recurring Deposit") },
                            leadingIcon = { Icon(Icons.Default.Lock, null) },
                            enabled = hasActiveNonCashBanks,
                            onClick = { showAddMenu = false; fdPreselectedBankPk = null; showCreateFD = true }
                        )
                        DropdownMenuItem(
                            text = { Text("New Credit Card") },
                            leadingIcon = { Icon(Icons.Default.CreditCard, null) },
                            enabled = hasActiveNonCashBanks,
                            onClick = { showAddMenu = false; showCreateCard = true }
                        )
                        DropdownMenuItem(
                            text = { Text("Bank-to-Bank Transfer") },
                            leadingIcon = { Icon(Icons.Default.SwapHoriz, null) },
                            enabled = hasActiveNonCashBanks,
                            onClick = { showAddMenu = false; transferPreselectedBankPk = null; showTransfer = true }
                        )
                        DropdownMenuItem(
                            text = { Text("Withdraw Cash to Hand") },
                            leadingIcon = { Icon(Icons.Default.Payments, null) },
                            enabled = hasActiveNonCashBanks,
                            onClick = { showAddMenu = false; showCashWithdraw = true }
                        )
                        DropdownMenuItem(text = { Text("Record Expense") }, leadingIcon = { Icon(Icons.Default.ShoppingBag, null) }, onClick = { showAddMenu = false; showRecordExpense = true })
                        DropdownMenuItem(text = { Text("Expense Categories") }, leadingIcon = { Icon(Icons.Default.FolderOpen, null) }, onClick = { showAddMenu = false; showExpenseCategories = true })
                        Divider()
                        DropdownMenuItem(text = { Text("Banking & Regression Tests") }, leadingIcon = { Icon(Icons.Default.Science, null) }, onClick = { showAddMenu = false; showDiagnostics = true })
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
                    onNewAccount = { showCreateAccount = true },
                    onNewFD = { fdPreselectedBankPk = null; showCreateFD = true },
                    onTransfer = { transferPreselectedBankPk = null; showTransfer = true },
                    onRecordExpense = { showRecordExpense = true }
                )
                BankingSectionTab.ACCOUNTS -> BankAccountsListView(
                    state = state,
                    bankingService = bankingService,
                    onOpenBankAccount = onOpenBankAccount,
                    onCreateAccount = { showCreateAccount = true },
                    onCashWithdraw = { showCashWithdraw = true },
                    onQuickTx = { acct, type -> quickTxAccount = acct; quickTxType = type },
                    onTransfer = { srcPk -> transferPreselectedBankPk = srcPk; showTransfer = true },
                    onCreateFD = { srcPk -> fdPreselectedBankPk = srcPk; showCreateFD = true }
                )
                BankingSectionTab.FDS -> FixedDepositsListView(
                    state = state,
                    onOpenFixedDeposit = onOpenFixedDeposit,
                    onCreateFD = { fdPreselectedBankPk = null; showCreateFD = true }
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
        CreateFixedDepositDialog(state, bankingService, fdPreselectedBankPk) { showCreateFD = false }
    }
    if (showCreateCard) {
        CreateCreditCardDialog(state, bankingService) { showCreateCard = false }
    }
    if (showTransfer) {
        BankTransferDialog(state, bankingService, transferPreselectedBankPk) { showTransfer = false }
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
    onNewAccount: () -> Unit,
    onNewFD: () -> Unit,
    onTransfer: () -> Unit,
    onRecordExpense: () -> Unit
) {
    val bankBal = remember(state) { BankingPortfolioIntegration.totalBankBalance(state) }
    val savingsBal = remember(state) { BankingPortfolioIntegration.savingsBalance(state) }
    val currentBal = remember(state) { BankingPortfolioIntegration.currentAccountBalance(state) }
    val fdPrincipal = remember(state) { BankingPortfolioIntegration.totalFDPrincipal(state.fixedDeposits) }
    val fdCurrentVal = remember(state) { BankingPortfolioIntegration.totalFDCurrentValue(state) }
    val expectedFDInt = remember(state) { BankingPortfolioIntegration.totalFDExpectedInterest(state.fixedDeposits) }
    val cardDebt = remember(state) { BankingPortfolioIntegration.totalCreditCardOutstanding(state) }
    val totalBankingAssets = bankBal.add(fdCurrentVal)
    val fyNow = remember { BankingCalculator.indianFinancialYear(System.currentTimeMillis()) }
    val validPassiveEntries = remember(state.passiveIncomeEntries, state.bankAccounts, state.bankTransactions) {
        BankingPortfolioIntegration.validPassiveIncomeEntries(state)
    }
    val fyInterest = remember(validPassiveEntries, fyNow) { BankingPortfolioIntegration.totalInterestEarned(validPassiveEntries, fyNow) }
    val lifetimeInterest = remember(validPassiveEntries) { BankingPortfolioIntegration.totalInterestEarned(validPassiveEntries, null) }

    val maturingFDs = remember(state, prefs.fdAlertWindowDays) {
        BankingPortfolioIntegration.fdsMaturingWithin(prefs.fdAlertWindowDays, state.fixedDeposits)
    }
    val awaitingFDs = remember(state) { BankingPortfolioIntegration.fdsAwaitingInstructions(state.fixedDeposits) }
    val pendingPayouts = remember(state) { BankingPortfolioIntegration.pendingScheduledPayouts(state) }

    var actionFD by remember { mutableStateOf<FixedDepositEntity?>(null) }
    var payoutAlertMsg by remember { mutableStateOf<String?>(null) }

    // 6 Dashboard Chart datasets (matches BankingDashboardView.swift)
    val bankWiseBalBars = remember(state.bankAccounts, state.bankTransactions) {
        val map = mutableMapOf<String, Double>()
        BankingPortfolioIntegration.activeBankAccounts(state.bankAccounts).forEach { acct ->
            val bank = state.bankNameFor(acct)
            val bal = BankingCalculator.accountBalance(acct, state.transactionsForBankAccount(acct.pk)).toDouble()
            map[bank] = (map[bank] ?: 0.0) + bal
        }
        map.entries.filter { it.value > 0 }.sortedByDescending { it.value }.map { it.key to it.value }
    }
    val bankWiseFDBars = remember(state.fixedDeposits, state.fdInterestTransactions) {
        val map = mutableMapOf<String, Double>()
        state.fixedDeposits.filter { it.status.isOpen }.forEach { fd ->
            val bank = fd.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } } ?: "Other"
            val valD = BankingCalculator.currentFDValue(fd, state.interestTransactionsForFD(fd.pk)).toDouble()
            map[bank] = (map[bank] ?: 0.0) + valD
        }
        map.entries.filter { it.value > 0 }.sortedByDescending { it.value }.map { it.key to it.value }
    }
    val monthlyIntFYBars = remember(validPassiveEntries) {
        val cal = Calendar.getInstance()
        val startYear = BankingCalculator.indianFYStartYear(System.currentTimeMillis())
        val shortMonths = DateFormatSymbols(Locale.US).shortMonths
        listOf(4, 5, 6, 7, 8, 9, 10, 11, 12, 1, 2, 3).map { m ->
            val yr = if (m >= 4) startYear else startYear + 1
            val tot = validPassiveEntries.filter { e ->
                cal.timeInMillis = e.creditDateMillis
                cal.get(Calendar.YEAR) == yr && (cal.get(Calendar.MONTH) + 1) == m
            }.sumOf { it.grossAmount.toDouble() }
            shortMonths[m - 1] to tot
        }
    }
    val fyWiseIntBars = remember(validPassiveEntries) {
        val map = mutableMapOf<String, Double>()
        validPassiveEntries.forEach { e ->
            if (e.financialYear.isNotBlank()) map[e.financialYear] = (map[e.financialYear] ?: 0.0) + e.grossAmount.toDouble()
        }
        map.entries.sortedBy { it.key }.map { it.key to it.value }
    }
    val upcomingMaturityBars = remember(state.fixedDeposits) {
        val fmt = SimpleDateFormat("MMM yy", Locale.US)
        val totals = linkedMapOf<String, Double>()
        state.fixedDeposits.filter { it.status.isOpen }.sortedBy { it.maturityDateMillis }.forEach { fd ->
            val key = fmt.format(Date(fd.maturityDateMillis))
            totals[key] = (totals[key] ?: 0.0) + fd.effectiveExpectedMaturityAmount.toDouble()
        }
        totals.entries.take(12).map { it.key to it.value }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.bankAccounts.isEmpty() && state.fixedDeposits.isEmpty()) {
            item {
                AppCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.AccountBalance, null, tint = AppTheme.Accent, modifier = Modifier.size(56.dp))
                        Text("Welcome to Banking & Fixed Deposits", fontWeight = FontWeight.Bold, fontSize = 18.sp, textAlign = TextAlign.Center)
                        Text(
                            "Track multiple Indian bank accounts (SBI, HDFC, Canara, Axis, TMB), manage cumulative & payout Fixed Deposits, monitor maturity dates, and integrate bank interest seamlessly into your Net Worth.",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Button(onClick = onNewAccount) {
                            Icon(Icons.Default.AddCircle, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add Your First Bank Account")
                        }
                    }
                }
            }
        } else {
            // Alerts Banner
            if (awaitingFDs.isNotEmpty() || maturingFDs.isNotEmpty() || pendingPayouts.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (awaitingFDs.isNotEmpty()) {
                            AppCard(containerColor = AppTheme.Loss.copy(alpha = 0.08f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.Warning, null, tint = AppTheme.Loss, modifier = Modifier.size(16.dp))
                                    Text("${awaitingFDs.size} FD(s) Awaiting Maturity Instructions", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = AppTheme.Loss)
                                }
                                Spacer(Modifier.height(6.dp))
                                awaitingFDs.take(3).forEach { fd ->
                                    val acctName = fd.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } } ?: "Bank"
                                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(fd.displayName(acctName), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                            Text("Matured ${Formatters.formatDateAbbreviated(fd.maturityDateMillis)} · ${fd.effectiveExpectedMaturityAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Button(
                                            onClick = { actionFD = fd },
                                            colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Loss),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Decide", fontSize = 11.sp) }
                                    }
                                }
                            }
                        }

                        if (pendingPayouts.isNotEmpty()) {
                            AppCard(containerColor = AppTheme.Warning.copy(alpha = 0.09f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.NotificationsActive, null, tint = AppTheme.Warning, modifier = Modifier.size(16.dp))
                                    Text("${pendingPayouts.size} Scheduled FD Interest Payout(s) Due", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = AppTheme.Warning)
                                }
                                Spacer(Modifier.height(6.dp))
                                pendingPayouts.take(3).forEach { (fd, sched) ->
                                    val acct = fd.bankAccountPk?.let { state.bankAccountsByPk[it] }
                                    val bankName = acct?.let { state.bankNameFor(it) } ?: "Bank"
                                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(fd.displayName(bankName), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                            Text("Due ${Formatters.formatDateAbbreviated(sched.dueDateMillis)} · ${sched.projectedGrossAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Button(
                                            onClick = {
                                                try {
                                                    bankingService.recordFDInterestPayout(
                                                        fd = fd,
                                                        bankAccount = acct,
                                                        bankName = bankName,
                                                        existingInterests = state.interestTransactionsForFD(fd.pk),
                                                        grossInterest = sched.projectedGrossAmount,
                                                        tdsAmount = BigDecimal.ZERO,
                                                        creditDateMillis = sched.dueDateMillis,
                                                        creditToBankAccount = true,
                                                        schedulePeriodKey = sched.periodKey,
                                                        isAutoGenerated = true,
                                                        notes = "Scheduled ${fd.payoutFrequency.rawValue} payout"
                                                    )
                                                    payoutAlertMsg = "Credited ${sched.projectedGrossAmount.formattedINR()} to ${acct?.let { state.displayTitleFor(it) } ?: "bank account"}."
                                                } catch (e: Exception) {
                                                    payoutAlertMsg = e.message ?: "Unable to record FD payout."
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Profit),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) { Text("Credit", fontSize = 11.sp) }
                                    }
                                }
                            }
                        }

                        val onlyMaturingSoon = maturingFDs.filter { m -> awaitingFDs.none { it.pk == m.pk } }
                        if (onlyMaturingSoon.isNotEmpty()) {
                            AppCard(containerColor = AppTheme.Accent.copy(alpha = 0.08f)) {
                                onlyMaturingSoon.take(3).forEach { fd ->
                                    val acctName = fd.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } } ?: "Bank"
                                    Row(modifier = Modifier.fillMaxWidth().clickable { onOpenFixedDeposit(fd.pk) }.padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("${fd.displayName(acctName)} maturing soon", fontSize = 12.sp, modifier = Modifier.weight(1f))
                                        Text(Formatters.formatDateShort(fd.maturityDateMillis), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Warning)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Hero Card (matching BankingDashboardView.swift)
            item {
                AppCard(containerColor = Color.Transparent, contentPadding = PaddingValues(0.dp)) {
                    Box(modifier = Modifier.fillMaxWidth().background(AppTheme.HeroGradient, RoundedCornerShape(16.dp)).padding(16.dp)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                                Column {
                                    Text("TOTAL BANKING & FD ASSETS", color = Color.White.copy(alpha = 0.8f), fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                                    Text(totalBankingAssets.formattedINR(), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                                }
                                Icon(Icons.Default.AccountBalance, null, tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(28.dp))
                            }
                            Divider(color = Color.White.copy(alpha = 0.25f))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text("Bank Balances (${BankingPortfolioIntegration.activeBankAccounts(state.bankAccounts).size})", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
                                    Text(bankBal.formattedINR(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                                if (cardDebt > BigDecimal.ZERO) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Card Dues", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
                                        Text(cardDebt.formattedINRCompact(), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                    }
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("Active FD Value (${state.fixedDeposits.count { it.status.isOpen }})", color = Color.White.copy(alpha = 0.75f), fontSize = 11.sp)
                                    Text(fdCurrentVal.formattedINR(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }

            // Quick Actions Row (includes Maturity Calendar & Interest Log pills matching iOS)
            item {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickActionPill("Add Account", Icons.Default.AddCircle, AppTheme.Accent, onNewAccount)
                    QuickActionPill("Create FD", Icons.Default.Lock, AppTheme.AccentSecondary, onNewFD)
                    QuickActionPill("Transfer", Icons.Default.SwapHoriz, Color(0xFF008080), onTransfer)
                    QuickActionPill("Maturity Calendar", Icons.Default.DateRange, AppTheme.Warning) { onOpenSection(BankingSectionTab.MATURITY) }
                    QuickActionPill("Interest Log", Icons.Default.CurrencyRupee, AppTheme.Profit) { onOpenSection(BankingSectionTab.INTEREST) }
                    QuickActionPill("+ Expense", Icons.Default.ShoppingBag, AppTheme.Loss, onRecordExpense)
                }
            }

            // 8 Summary KPI Cards Grid (2x4 matching BankingDashboardView.swift)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiMiniCard("Total Bank Balance", bankBal.formattedINRCompact(), bankBal.formattedINR(), Icons.Default.AccountBalanceWallet, AppTheme.Accent, Modifier.weight(1f)) { onOpenSection(BankingSectionTab.ACCOUNTS) }
                        KpiMiniCard("Total FD Principal", fdPrincipal.formattedINRCompact(), fdPrincipal.formattedINR(), Icons.Default.Lock, AppTheme.AccentSecondary, Modifier.weight(1f)) { onOpenSection(BankingSectionTab.FDS) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiMiniCard("Current FD Value", fdCurrentVal.formattedINRCompact(), "Incl. accrued interest", Icons.Default.TrendingUp, AppTheme.Profit, Modifier.weight(1f)) { onOpenSection(BankingSectionTab.FDS) }
                        KpiMiniCard("Expected FD Interest", expectedFDInt.formattedINRCompact(), "Projected at maturity", Icons.Default.AutoAwesome, Color(0xFF008080), Modifier.weight(1f)) { onOpenSection(BankingSectionTab.FDS) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiMiniCard("Interest ($fyNow)", fyInterest.formattedINRCompact(), "Credited & realized", Icons.Default.CurrencyRupee, AppTheme.Profit, Modifier.weight(1f)) { onOpenSection(BankingSectionTab.INTEREST) }
                        KpiMiniCard("Lifetime Interest", lifetimeInterest.formattedINRCompact(), "${validPassiveEntries.size} entries", Icons.Default.Inventory2, Color(0xFF5856D6), Modifier.weight(1f)) { onOpenSection(BankingSectionTab.INTEREST) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiMiniCard(
                            title = "Maturing in ${prefs.fdAlertWindowDays}d",
                            value = "${maturingFDs.size}",
                            subtitle = maturingFDs.firstOrNull()?.let { "Next: ${Formatters.formatDateAbbreviated(it.maturityDateMillis)}" } ?: "None upcoming",
                            icon = Icons.Default.Event,
                            color = if (maturingFDs.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else AppTheme.Warning,
                            modifier = Modifier.weight(1f)
                        ) { onOpenSection(BankingSectionTab.MATURITY) }
                        KpiMiniCard(
                            title = "Awaiting Instructions",
                            value = "${awaitingFDs.size}",
                            subtitle = if (awaitingFDs.isEmpty()) "All up to date" else "Action required",
                            icon = Icons.Default.Warning,
                            color = if (awaitingFDs.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else AppTheme.Loss,
                            modifier = Modifier.weight(1f)
                        ) { onOpenSection(BankingSectionTab.MATURITY) }
                    }
                }
            }

            // All 6 Banking Analytics Charts
            if (bankWiseBalBars.isNotEmpty()) {
                item {
                    AppCard {
                        Text("Bank-wise Balance Distribution", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Available liquidity across banks", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        SimpleBarChartView(bars = bankWiseBalBars, barColor = AppTheme.Accent)
                    }
                }
            }
            if (bankWiseFDBars.isNotEmpty()) {
                item {
                    AppCard {
                        Text("Bank-wise Fixed Deposit Distribution", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Current FD valuation per bank", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        SimpleBarChartView(bars = bankWiseFDBars, barColor = AppTheme.AccentSecondary)
                    }
                }
            }
            if (monthlyIntFYBars.any { it.second > 0 }) {
                item {
                    AppCard {
                        Text("Monthly Interest Income ($fyNow)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Savings & FD interest credited Apr–Mar", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        SimpleBarChartView(bars = monthlyIntFYBars, barColor = AppTheme.Profit)
                    }
                }
            }
            if (fyWiseIntBars.isNotEmpty()) {
                item {
                    AppCard {
                        Text("Financial-Year-wise Interest Income", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Indian FY (April–March) gross interest", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        SimpleBarChartView(bars = fyWiseIntBars, barColor = Color(0xFF008080))
                    }
                }
            }
            if (upcomingMaturityBars.isNotEmpty()) {
                item {
                    AppCard {
                        Text("Upcoming FD Maturity Timeline", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Expected maturity inflow by month", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(10.dp))
                        SimpleBarChartView(bars = upcomingMaturityBars, barColor = AppTheme.Warning)
                    }
                }
            }
            if (bankBal > BigDecimal.ZERO || fdCurrentVal > BigDecimal.ZERO) {
                val slices = listOf(
                    PieSlice("Bank Account Balances", bankBal.toDouble().coerceAtLeast(0.0)),
                    PieSlice("Fixed Deposits", fdCurrentVal.toDouble().coerceAtLeast(0.0))
                ).filter { it.value > 0 }
                if (slices.isNotEmpty()) {
                    item {
                        AllocationChartOrTableCard(
                            title = "Savings & Bank Balances vs Fixed Deposits",
                            subtitle = "Liquid cash vs term deposits (Savings: ${savingsBal.formattedINRCompact()} • Current/Cash: ${currentBal.formattedINRCompact()})",
                            slices = slices,
                            currencyCode = "INR"
                        )
                    }
                }
            }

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
    }

    actionFD?.let { fd ->
        FDMaturityWorkflowDialog(fd, state, bankingService) { actionFD = null }
    }
    payoutAlertMsg?.let { msg ->
        AlertDialog(
            onDismissRequest = { payoutAlertMsg = null },
            title = { Text("Interest Payout") },
            text = { Text(msg) },
            confirmButton = { Button(onClick = { payoutAlertMsg = null }) { Text("OK") } }
        )
    }
}

@Composable
private fun QuickActionPill(title: String, icon: ImageVector, color: Color, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun KpiMiniCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    AppCard(modifier = modifier.clickable(onClick = onClick), contentPadding = PaddingValues(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Icon(icon, null, tint = color, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(value, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(subtitle, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    onTransfer: (Long) -> Unit,
    onCreateFD: (Long) -> Unit
) {
    var filterTab by remember { mutableStateOf(0) } // 0 Active, 1 Archived
    var searchQuery by remember { mutableStateOf("") }
    var accountToEdit by remember { mutableStateOf<BankAccountEntity?>(null) }

    val fyNow = remember { BankingCalculator.indianFinancialYear(System.currentTimeMillis()) }
    val activeCount = remember(state.bankAccounts) { state.bankAccounts.count { it.status == BankAccountStatus.ACTIVE } }
    val inactiveCount = remember(state.bankAccounts) { state.bankAccounts.count { it.status != BankAccountStatus.ACTIVE } }
    val filtered = remember(state.bankAccounts, filterTab, searchQuery) {
        val q = searchQuery.trim().lowercase()
        state.bankAccounts.filter { acct ->
            val tabMatch = if (filterTab == 0) acct.status == BankAccountStatus.ACTIVE else acct.status != BankAccountStatus.ACTIVE
            if (!tabMatch) return@filter false
            if (q.isEmpty()) true
            else state.displayTitleFor(acct).lowercase().contains(q) ||
                state.bankNameFor(acct).lowercase().contains(q) ||
                (acct.accountNumber?.lowercase()?.contains(q) == true)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(modifier = Modifier.weight(1f)) {
                        SegmentedControl(listOf("Active ($activeCount)", "Inactive ($inactiveCount)"), filterTab) { filterTab = it }
                    }
                    Button(onClick = onCreateAccount) { Text("+ Add") }
                }
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search bank or nickname...", fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        items(filtered, key = { it.pk }) { acct ->
            val txs = state.transactionsForBankAccount(acct.pk)
            val bal = BankingCalculator.accountBalance(acct, txs)
            val fyInt = BankingPortfolioIntegration.interestEarnedForAccount(acct, state.passiveIncomeEntries, fyNow, state = state)
            val openFDCount = state.fixedDepositsForAccount(acct.pk).count { it.status.isOpen }
            val isCash = acct.isCashInHand || acct.accountType == BankAccountType.CASH
            AppCard(modifier = Modifier.clickable { onOpenBankAccount(acct.pk) }) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(state.displayTitleFor(acct), fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (isCash) PillBadge("Cash", AppTheme.Warning)
                        }
                        Text("${acct.accountType.rawValue} • ${acct.maskedAccountNumber} • ${acct.interestRate.toDouble().formatted2()}% p.a.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(bal.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 16.sp, color = AppTheme.Accent)
                        PillBadge(acct.status.rawValue, if (acct.status == BankAccountStatus.ACTIVE) AppTheme.Profit else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (!isCash) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillBadge("Interest $fyNow: ${fyInt.formattedINRCompact()}", AppTheme.Profit)
                        PillBadge("Active FDs: $openFDCount", AppTheme.AccentSecondary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (isCash) {
                        OutlinedButton(onClick = { onQuickTx(acct, BankTransactionType.CASH_SPEND) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("Spend Cash", fontSize = 11.sp)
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
                        OutlinedButton(onClick = { onTransfer(acct.pk) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("Transfer", fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = { onCreateFD(acct.pk) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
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
    val popularBanks = remember {
        listOf("SBI", "HDFC Bank", "ICICI Bank", "Canara Bank", "Axis Bank", "TMB", "Kotak Mahindra", "IDFC First")
    }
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
                    if (accountToEdit == null) {
                        Text("Popular Banks (tap to fill)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            popularBanks.forEach { preset ->
                                AssistChip(
                                    onClick = { bankName = preset },
                                    label = { Text(preset, fontSize = 11.sp) }
                                )
                            }
                        }
                    }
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
    onOpenCreditCard: (Long) -> Unit,
    onOpenImportStatement: () -> Unit = {},
    onOpenExportStatement: () -> Unit = {}
) {
    val account = state.bankAccountsByPk[accountPk] ?: return
    val isCash = account.isCashInHand || account.accountType == BankAccountType.CASH
    val txs = remember(state.bankTransactions, accountPk) {
        state.transactionsForBankAccount(accountPk).sortedByDescending { it.transactionDateMillis }
    }
    var statementFilter by remember { mutableStateOf(0) } // 0 All, 1 Credits, 2 Debits
    val filteredTxs = remember(txs, statementFilter) {
        when (statementFilter) {
            1 -> txs.filter { it.entrySide == LedgerEntrySide.CREDIT }
            2 -> txs.filter { it.entrySide == LedgerEntrySide.DEBIT }
            else -> txs
        }
    }
    val fds = remember(state.fixedDeposits, accountPk) { state.fixedDepositsForAccount(accountPk) }
    val cards = remember(state.creditCards, accountPk) { state.creditCardsForAccount(accountPk) }
    val bal = remember(account, txs) { BankingCalculator.accountBalance(account, txs) }
    val historyPoints = remember(account, txs) { BankingCalculator.balanceHistory(account, txs) }
    val fyNow = remember { BankingCalculator.indianFinancialYear(System.currentTimeMillis()) }
    val fyInt = remember(state.passiveIncomeEntries, accountPk) {
        BankingPortfolioIntegration.interestEarnedForAccount(account, state.passiveIncomeEntries, fyNow, state = state)
    }

    var txSheetType by remember { mutableStateOf<BankTransactionType?>(null) }
    var txToEdit by remember { mutableStateOf<BankTransactionEntity?>(null) }
    var showEditAccount by remember { mutableStateOf(false) }
    var showTransfer by remember { mutableStateOf(false) }
    var showCreateFD by remember { mutableStateOf(false) }
    var showCreateCard by remember { mutableStateOf(false) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            AppCard(containerColor = Color.Transparent, contentPadding = PaddingValues(0.dp)) {
                Box(modifier = Modifier.fillMaxWidth().background(AppTheme.HeroGradient, RoundedCornerShape(16.dp)).padding(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(state.displayTitleFor(account), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                            Surface(color = Color.White.copy(alpha = 0.2f), shape = CircleShape) {
                                Text(account.status.rawValue, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                            }
                        }
                        Text("${account.accountType.rawValue} • ${account.maskedAccountNumber} • ${account.interestRate.toDouble().formatted2()}% p.a.", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        Text(bal.formattedINR(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 28.sp)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Interest Rate: ${account.interestRate.toDouble().formatted2()}%", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                            Text("FY Interest: ${fyInt.formattedINR()}", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        item {
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isCash) {
                    Button(onClick = { txSheetType = BankTransactionType.CASH_SPEND }) { Text("Spend Cash") }
                    OutlinedButton(onClick = { txSheetType = BankTransactionType.DEPOSIT }) { Text("+ Add Cash") }
                    OutlinedButton(onClick = { showTransfer = true }) { Text("Transfer") }
                    OutlinedButton(onClick = onOpenExportStatement) { Text("Export XLSX") }
                } else {
                    Button(onClick = { txSheetType = BankTransactionType.DEPOSIT }) { Text("+ Add Money") }
                    OutlinedButton(onClick = { txSheetType = BankTransactionType.WITHDRAWAL }) { Text("- Withdraw") }
                    OutlinedButton(onClick = { showTransfer = true }) { Text("Transfer") }
                    OutlinedButton(onClick = { txSheetType = BankTransactionType.INTEREST_CREDIT }) { Text("+ Interest") }
                    OutlinedButton(onClick = { showCreateFD = true }) { Text("+ FD/RD") }
                    OutlinedButton(onClick = { showCreateCard = true }) { Text("+ Card") }
                    OutlinedButton(onClick = onOpenImportStatement) { Text("Import / LLM") }
                    OutlinedButton(onClick = onOpenExportStatement) { Text("Export XLSX") }
                }
                OutlinedButton(onClick = { showEditAccount = true }) { Text("Edit") }
                if (!isCash) {
                    OutlinedButton(onClick = {
                        val nextStatus = if (account.status == BankAccountStatus.ARCHIVED) BankAccountStatus.ACTIVE else BankAccountStatus.ARCHIVED
                        bankingService.setBankAccountStatus(account.pk, nextStatus)
                    }) {
                        Text(if (account.status == BankAccountStatus.ARCHIVED) "Restore" else "Archive")
                    }
                }
            }
        }

        // Account Details Card (matches BankAccountDetailView.swift)
        item {
            AppCard {
                Text("Account Details", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                DetailKeyValueRow("IFSC", account.ifsc?.takeIf { it.isNotBlank() } ?: "—")
                DetailKeyValueRow("Branch", account.branch?.takeIf { it.isNotBlank() } ?: "—")
                DetailKeyValueRow("Holder", account.accountHolder?.takeIf { it.isNotBlank() } ?: "—")
                DetailKeyValueRow("Calc / Credit Freq", "${account.interestCalculationFrequency.rawValue} / ${account.interestCreditFrequency.rawValue}")
                DetailKeyValueRow("Opening Balance", "${account.openingBalance.formattedINR()} on ${Formatters.formatDateAbbreviated(account.openingBalanceDateMillis)}")
                if (!account.notes.isNullOrBlank()) {
                    DetailKeyValueRow("Notes", account.notes)
                }
            }
        }

        // Balance History Chart
        if (historyPoints.size >= 2) {
            item {
                AppCard {
                    Text("Balance History", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    SingleSeriesAreaChart(points = historyPoints.map { it.first to it.second.toDouble() })
                }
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
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Statement / Ledger (${filteredTxs.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                SegmentedControl(listOf("All", "Credits", "Debits"), statementFilter) { statementFilter = it }
            }
        }
        items(filteredTxs, key = { it.pk }) { tx ->
            val isCredit = tx.entrySide == LedgerEntrySide.CREDIT
            AppCard(modifier = Modifier.clickable { txToEdit = tx }, contentPadding = PaddingValues(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tx.txDescription.ifBlank { tx.transactionType.rawValue }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${Formatters.formatDateAbbreviated(tx.transactionDateMillis)} • ${tx.transactionType.rawValue}${tx.referenceNumber?.takeIf { it.isNotBlank() }?.let { " • Ref: $it" } ?: ""}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f, fill = false))
                            if (tx.transferGroupId != null || tx.transactionType.isTransfer) {
                                PillBadge(if (tx.transferGroupId != null) "TRANSFER (PAIRED)" else "TRANSFER", Color(0xFF6366F1))
                            } else if (tx.isSalaryCredit) {
                                PillBadge("SALARY", Color(0xFF00BFA5))
                            } else if (!isCash && tx.transactionType.isInterestIncome) {
                                PillBadge("PASSIVE INCOME", AppTheme.Profit)
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            "${if (isCredit) "+" else "-"}${tx.amount.formattedINR()}",
                            color = if (isCredit) AppTheme.Profit else AppTheme.Loss,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        if (tx.canToggleSalaryStatus) {
                            IconButton(
                                onClick = { runCatching { bankingService.toggleSalaryStatus(tx) } },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Work,
                                    contentDescription = if (tx.isSalaryCredit) "Unmark as Salary" else "Mark as Salary",
                                    tint = if (tx.isSalaryCredit) Color(0xFF00BFA5) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    txSheetType?.let { type ->
        BankTransactionSheetDialog(state, account, type, bankingService) { txSheetType = null }
    }
    txToEdit?.let { tx ->
        EditBankTransactionDialog(state, tx, bankingService) { txToEdit = null }
    }
    if (showEditAccount) {
        BankAccountFormDialog(state, account, account.categoryPk, bankingService) { showEditAccount = false }
    }
    if (showTransfer) {
        BankTransferDialog(state, bankingService, preselectedSourcePk = account.pk) { showTransfer = false }
    }
    if (showCreateFD) {
        CreateFixedDepositDialog(state, bankingService, preselectedAccountPk = account.pk) { showCreateFD = false }
    }
    if (showCreateCard) {
        CreateCreditCardDialog(state, bankingService, preselectedBankPk = account.pk) { showCreateCard = false }
    }
}

@Composable
private fun DetailKeyValueRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.End, modifier = Modifier.weight(1f, fill = false))
    }
}

@Composable
private fun SingleSeriesAreaChart(points: List<Pair<Long, Double>>, lineColor: Color = AppTheme.Accent) {
    val minVal = points.minOfOrNull { it.second } ?: 0.0
    val maxVal = points.maxOfOrNull { it.second } ?: 1.0
    val range = maxOf(1.0, maxVal - minVal)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(BigDecimal.valueOf(maxVal).formattedINRCompact(), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(Formatters.formatDateShort(points.last().first), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Canvas(modifier = Modifier.fillMaxWidth().height(120.dp)) {
            val w = size.width
            val h = size.height
            val n = points.size
            val coords = points.mapIndexed { idx, p ->
                val x = if (n <= 1) w / 2f else (idx.toFloat() / (n - 1).toFloat()) * w
                val y = h - (((p.second - minVal) / range).toFloat() * (h * 0.85f) + h * 0.075f)
                Offset(x, y)
            }
            val linePath = Path().apply {
                coords.forEachIndexed { idx, pt -> if (idx == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y) }
            }
            val fillPath = Path().apply {
                addPath(linePath)
                lineTo(coords.last().x, h)
                lineTo(coords.first().x, h)
                close()
            }
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f)))
            )
            drawPath(path = linePath, color = lineColor, style = Stroke(width = 4f, cap = StrokeCap.Round))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(BigDecimal.valueOf(minVal).formattedINRCompact(), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(Formatters.formatDateShort(points.first().first), fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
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
    var adjustmentSide by remember { mutableStateOf(LedgerEntrySide.CREDIT) }
    var amountStr by remember { mutableStateOf("") }
    var tdsStr by remember { mutableStateOf("0") }
    var dateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var desc by remember { mutableStateOf("") }
    var refNo by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var linkAsExpense by remember { mutableStateOf(initialType == BankTransactionType.CASH_SPEND) }
    var selectedExpCatPk by remember { mutableStateOf(state.expenseCategories.firstOrNull { !it.isArchived }?.pk) }
    var merchant by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    val isCash = account.isCashInHand || account.accountType == BankAccountType.CASH
    val creditTypes = remember(isCash) { BankTransactionType.manualCreditTypes(isCash) }
    val debitTypes = remember(isCash) { BankTransactionType.manualDebitTypes(isCash) }
    val availableTypes = remember(creditTypes, debitTypes) {
        creditTypes + debitTypes + listOf(BankTransactionType.ADJUSTMENT)
    }
    var withdrawToCashInHand by remember { mutableStateOf(false) }
    val supportsCashToHand = (txType == BankTransactionType.WITHDRAWAL || txType == BankTransactionType.ATM_CASH_WITHDRAWAL) && !isCash
    val effectiveSide = if (txType == BankTransactionType.ADJUSTMENT) adjustmentSide else txType.defaultSide
    val canExpenseLink = txType.canLinkAsExpense && effectiveSide == LedgerEntrySide.DEBIT && !withdrawToCashInHand

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Record ${txType.rawValue}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector(
                    "Transaction Type",
                    txType.rawValue,
                    availableTypes,
                    { t ->
                        when {
                            t == BankTransactionType.ADJUSTMENT -> "${t.rawValue} (Flexible)"
                            t.defaultSide == LedgerEntrySide.CREDIT -> "+ ${t.rawValue} (Credit)"
                            else -> "− ${t.rawValue} (Debit)"
                        }
                    }
                ) { nextType ->
                    txType = nextType
                    if (nextType == BankTransactionType.CASH_SPEND) linkAsExpense = true
                    if (!nextType.canLinkAsExpense || nextType.defaultSide != LedgerEntrySide.DEBIT) linkAsExpense = false
                    if (nextType != BankTransactionType.WITHDRAWAL && nextType != BankTransactionType.ATM_CASH_WITHDRAWAL) withdrawToCashInHand = false
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Effect on Balance", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    PillBadge(
                        if (effectiveSide == LedgerEntrySide.CREDIT) "Credit (+ Balance)" else "Debit (− Balance)",
                        if (effectiveSide == LedgerEntrySide.CREDIT) AppTheme.Profit else AppTheme.Loss
                    )
                }
                if (effectiveSide == LedgerEntrySide.CREDIT && txType != BankTransactionType.INTEREST_CREDIT && txType != BankTransactionType.INVESTMENT_REDEMPTION) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Mark as Salary Income", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Switch(
                            checked = txType == BankTransactionType.SALARY_CREDIT,
                            onCheckedChange = { isSalary ->
                                txType = if (isSalary) BankTransactionType.SALARY_CREDIT else BankTransactionType.DEPOSIT
                            }
                        )
                    }
                    Text(
                        "Statement credit only — updates bank balance, not counted as Bank Passive Income. Salary credits count toward Monthly & Yearly Savings %.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (supportsCashToHand) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Withdraw to Cash in Hand", fontSize = 13.sp)
                            Text("Credits your Cash in Hand wallet (net-worth neutral)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = withdrawToCashInHand, onCheckedChange = {
                            withdrawToCashInHand = it
                            if (it) linkAsExpense = false
                        })
                    }
                }
                if (txType == BankTransactionType.ADJUSTMENT) {
                    Text("Adjustment Direction", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SegmentedControl(
                        listOf("Credit (+ Balance)", "Debit (- Balance)"),
                        if (adjustmentSide == LedgerEntrySide.CREDIT) 0 else 1
                    ) { adjustmentSide = if (it == 0) LedgerEntrySide.CREDIT else LedgerEntrySide.DEBIT }
                }
                OutlinedTextField(amountStr, { amountStr = it }, label = { Text(if (txType == BankTransactionType.INTEREST_CREDIT) "Gross Interest (₹)" else "Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                if (txType == BankTransactionType.INTEREST_CREDIT) {
                    OutlinedTextField(tdsStr, { tdsStr = it }, label = { Text("TDS Deducted (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    val gAmt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                    val tAmt = parseBigDec(tdsStr) ?: BigDecimal.ZERO
                    if (gAmt > BigDecimal.ZERO) {
                        val netPreview = maxOf(BigDecimal.ZERO, gAmt.subtract(minOf(tAmt, gAmt)))
                        Text("Net Credited Preview: ${netPreview.formattedINR()}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Profit)
                    }
                }
                DatePickerRow("Date", dateMillis, { dateMillis = it })
                OutlinedTextField(desc, { desc = it }, label = { Text("Description") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(refNo, { refNo = it }, label = { Text("Reference / UTR") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (canExpenseLink) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Log in Expenses Tracker", fontSize = 13.sp)
                        Switch(checked = linkAsExpense, onCheckedChange = { linkAsExpense = it })
                    }
                    if (linkAsExpense) {
                        val activeCats = state.expenseCategories.filter { !it.isArchived }
                        DropdownSelector(
                            "Expense Category",
                            selectedExpCatPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Uncategorized",
                            activeCats,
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
                    if (withdrawToCashInHand && supportsCashToHand) {
                        bankingService.withdrawCashToHand(
                            fromAccount = account,
                            fromDisplayTitle = state.displayTitleFor(account),
                            amount = amt,
                            dateMillis = dateMillis,
                            referenceNumber = refNo,
                            notes = notes
                        )
                    } else if (txType == BankTransactionType.INTEREST_CREDIT && !isCash) {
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
                            entrySideOverride = if (txType == BankTransactionType.ADJUSTMENT) adjustmentSide else null,
                            expenseCategoryPk = selectedExpCatPk,
                            linkAsExpense = linkAsExpense && canExpenseLink,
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
    state: PortfolioState,
    tx: BankTransactionEntity,
    bankingService: BankingService,
    onDismiss: () -> Unit
) {
    val linkedIncome = remember(state.passiveIncomeEntries, tx.id) {
        state.passiveIncomeEntries.firstOrNull { it.linkedBankTransactionId == tx.id }
    }
    val linkedFDInt = remember(state.fdInterestTransactions, tx.id) {
        state.fdInterestTransactions.firstOrNull { it.linkedBankTransactionId == tx.id }
    }
    val isInterestLinked = linkedIncome != null || linkedFDInt != null
    val linkedExp = remember(state.expenseEntries, tx) {
        state.expenseEntries.firstOrNull { it.id == tx.linkedExpenseId || it.linkedBankTransactionId == tx.id }
    }

    val initialAmt = linkedIncome?.grossAmount ?: linkedFDInt?.grossInterest ?: tx.amount
    val initialTds = linkedIncome?.tdsAmount ?: linkedFDInt?.tdsAmount ?: BigDecimal.ZERO

    var txType by remember(tx.pk) { mutableStateOf(tx.transactionType) }
    var amountStr by remember { mutableStateOf(initialAmt.toPlainString()) }
    var tdsStr by remember { mutableStateOf(initialTds.toPlainString()) }
    var dateMillis by remember { mutableStateOf(tx.transactionDateMillis) }
    var desc by remember { mutableStateOf(tx.txDescription) }
    var refNo by remember { mutableStateOf(tx.referenceNumber ?: "") }
    var notes by remember { mutableStateOf(tx.notes ?: "") }
    var entrySide by remember { mutableStateOf(tx.entrySide) }
    var linkAsExpense by remember { mutableStateOf(linkedExp != null) }
    var expCatPk by remember { mutableStateOf(linkedExp?.expenseCategoryPk ?: state.expenseCategories.firstOrNull { !it.isArchived }?.pk) }
    var expMerchant by remember { mutableStateOf(linkedExp?.merchant ?: "") }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    val txAccount = tx.accountPk?.let { state.bankAccountsByPk[it] }
    val isCashAccount = txAccount?.let { it.isCashInHand || it.accountType == BankAccountType.CASH } == true
    val existingPeer = remember(state.bankTransactions, tx.transferGroupId, tx.id) {
        tx.transferGroupId?.let { gid -> state.bankTransactions.firstOrNull { it.transferGroupId == gid && it.id != tx.id } }
    }
    val existingPeerAccountId = existingPeer?.accountPk?.let { state.bankAccountsByPk[it]?.id }
    val otherAccounts = remember(state.bankAccounts, txAccount?.pk, tx.counterpartyAccountId, existingPeerAccountId) {
        state.bankAccounts.filter { acc ->
            acc.pk != txAccount?.pk && (
                acc.status != BankAccountStatus.ARCHIVED ||
                    acc.id == tx.counterpartyAccountId ||
                    acc.id == existingPeerAccountId
                )
        }
    }
    val wasPairedTransfer = tx.transferGroupId != null
    var isTransferMode by remember(tx.pk) { mutableStateOf(wasPairedTransfer) }
    var isTransferOut by remember(tx.pk) {
        mutableStateOf(
            if (wasPairedTransfer) (tx.transactionType == BankTransactionType.BANK_TRANSFER_OUT || tx.entrySide == LedgerEntrySide.DEBIT)
            else (tx.entrySide == LedgerEntrySide.DEBIT)
        )
    }
    var selectedCounterpartyId by remember(tx.pk) {
        mutableStateOf(
            existingPeerAccountId
                ?: tx.counterpartyAccountId?.takeIf { cpId -> otherAccounts.any { it.id == cpId } }
                ?: BankStatementImportEngine.inferCounterpartyAccount(
                    description = tx.txDescription,
                    notes = tx.notes,
                    currentAccountId = txAccount?.id,
                    otherAccounts = otherAccounts,
                    institutionsByPk = state.institutionsByPk
                )?.id
                ?: otherAccounts.firstOrNull()?.id
        )
    }
    var selectedExistingPeerId by remember(tx.pk) { mutableStateOf<UUID?>(null) }
    var deletePeerWhenUnlinking by remember(tx.pk) { mutableStateOf(true) }

    val isTypeLocked = linkedFDInt != null ||
        tx.linkedFDId != null ||
        tx.linkedCreditCardTransactionId != null ||
        tx.transactionType == BankTransactionType.OPENING_BALANCE ||
        tx.transactionType == BankTransactionType.FD_RENEWAL

    val editableTypes = remember(isCashAccount, tx.transactionType) {
        val list = (BankTransactionType.manualCreditTypes(isCashAccount) +
            listOf(BankTransactionType.BANK_TRANSFER_IN) +
            BankTransactionType.manualDebitTypes(isCashAccount) +
            listOf(BankTransactionType.BANK_TRANSFER_OUT, BankTransactionType.ADJUSTMENT)).distinct().toMutableList()
        if (!list.contains(tx.transactionType)) list.add(0, tx.transactionType)
        list
    }
    val effectiveSide = when {
        isTypeLocked -> tx.entrySide
        isTransferMode -> if (isTransferOut) LedgerEntrySide.DEBIT else LedgerEntrySide.CREDIT
        txType == BankTransactionType.ADJUSTMENT -> entrySide
        else -> txType.defaultSide
    }
    val showsTDSField = !isTransferMode && ((linkedFDInt != null) || (txType == BankTransactionType.INTEREST_CREDIT && !isCashAccount))
    val canExpenseLink = if (isTransferMode || txType.isTransfer) false
    else if (txType == BankTransactionType.ADJUSTMENT) entrySide == LedgerEntrySide.DEBIT
    else (txType.canLinkAsExpense && effectiveSide == LedgerEntrySide.DEBIT)

    val selectedCounterparty = selectedCounterpartyId?.let { id -> otherAccounts.firstOrNull { it.id == id } }
    val matchingUnlinkedPeers = remember(isTransferMode, wasPairedTransfer, selectedCounterparty, dateMillis, amountStr, isTransferOut, state.bankTransactions) {
        if (!isTransferMode || wasPairedTransfer || selectedCounterparty == null) emptyList()
        else {
            val parsedAmt = parseBigDec(amountStr) ?: BigDecimal.ZERO
            BankingService.matchingUnlinkedPeers(
                forDateMillis = dateMillis,
                amount = parsedAmt,
                isTransferOut = isTransferOut,
                counterpartyTransactions = state.transactionsForBankAccount(selectedCounterparty.pk)
            )
        }
    }
    val validAmt = (parseBigDec(amountStr) ?: BigDecimal.ZERO) > BigDecimal.ZERO
    val canSave = validAmt && (!isTransferMode || (selectedCounterparty != null && selectedCounterparty.id != txAccount?.id))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit ${txType.rawValue}") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isTypeLocked) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Transaction Type", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        PillBadge("${tx.transactionType.rawValue} (Locked)", MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("Transaction type is locked for opening balances, fixed deposits, and credit card bill payments (amount, date, and details remain editable).", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (!isTransferMode) {
                    DropdownSelector(
                        "Type",
                        txType.rawValue,
                        editableTypes,
                        { t ->
                            when {
                                t == BankTransactionType.ADJUSTMENT -> "${t.rawValue} (Flexible)"
                                t.defaultSide == LedgerEntrySide.CREDIT -> "+ ${t.rawValue} (Credit)"
                                else -> "− ${t.rawValue} (Debit)"
                            }
                        }
                    ) { newType ->
                        val prevType = txType
                        txType = newType
                        if (newType != BankTransactionType.ADJUSTMENT) entrySide = newType.defaultSide
                        if (!newType.canLinkAsExpense || entrySide != LedgerEntrySide.DEBIT) linkAsExpense = false
                        if (desc.trim() == prevType.rawValue) desc = newType.rawValue
                        if (newType.isTransfer && otherAccounts.isNotEmpty()) {
                            isTransferOut = (newType == BankTransactionType.BANK_TRANSFER_OUT)
                        }
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Transaction Type", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        PillBadge(
                            if (isTransferOut) BankTransactionType.BANK_TRANSFER_OUT.rawValue else BankTransactionType.BANK_TRANSFER_IN.rawValue,
                            Color(0xFF6366F1)
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Effect on Balance", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    PillBadge(
                        if (effectiveSide == LedgerEntrySide.CREDIT) "Credit (+ Balance)" else "Debit (− Balance)",
                        if (effectiveSide == LedgerEntrySide.CREDIT) AppTheme.Profit else AppTheme.Loss
                    )
                }
                if (!isTypeLocked && !isTransferMode && effectiveSide == LedgerEntrySide.CREDIT && !showsTDSField && !txType.isInterestIncome && !txType.isInvestmentFlow && !txType.isTransfer) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Mark as Salary Income", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Switch(
                            checked = txType == BankTransactionType.SALARY_CREDIT,
                            onCheckedChange = { isSalary ->
                                txType = if (isSalary) BankTransactionType.SALARY_CREDIT else BankTransactionType.DEPOSIT
                            }
                        )
                    }
                }
                if (!isTypeLocked && !isTransferMode && effectiveSide == LedgerEntrySide.CREDIT && txType != BankTransactionType.INTEREST_CREDIT && txType != BankTransactionType.FD_INTEREST_PAYOUT && txType != BankTransactionType.INVESTMENT_REDEMPTION && txType != BankTransactionType.SALARY_CREDIT && !txType.isTransfer) {
                    Text("Statement credit only — not counted as Bank Passive Income (dividends & other passive incomes are tracked separately).", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (showsTDSField) {
                    Text("Linked to Passive Income: edits sync gross interest, TDS, and net credit.", fontSize = 11.sp, color = AppTheme.Profit)
                }

                if (!isTypeLocked && (otherAccounts.isNotEmpty() || wasPairedTransfer)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF6366F1).copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, Color(0xFF6366F1).copy(alpha = 0.28f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Linked Inter-Bank Transfer", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color(0xFF6366F1))
                                    Text("Syncs both accounts automatically", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(
                                    checked = isTransferMode,
                                    onCheckedChange = { enabled ->
                                        isTransferMode = enabled
                                        if (enabled) {
                                            isTransferOut = (entrySide == LedgerEntrySide.DEBIT || txType == BankTransactionType.BANK_TRANSFER_OUT)
                                            txType = if (isTransferOut) BankTransactionType.BANK_TRANSFER_OUT else BankTransactionType.BANK_TRANSFER_IN
                                            entrySide = if (isTransferOut) LedgerEntrySide.DEBIT else LedgerEntrySide.CREDIT
                                            linkAsExpense = false
                                            if (selectedCounterpartyId == null) {
                                                selectedCounterpartyId = BankStatementImportEngine.inferCounterpartyAccount(
                                                    description = desc,
                                                    notes = notes,
                                                    currentAccountId = txAccount?.id,
                                                    otherAccounts = otherAccounts,
                                                    institutionsByPk = state.institutionsByPk
                                                )?.id ?: otherAccounts.firstOrNull()?.id
                                            }
                                            if (!wasPairedTransfer && selectedExistingPeerId == null) {
                                                val cpAcc = selectedCounterpartyId?.let { id -> otherAccounts.firstOrNull { it.id == id } }
                                                val parsedAmt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                                                if (cpAcc != null && parsedAmt > BigDecimal.ZERO) {
                                                    selectedExistingPeerId = BankingService.matchingUnlinkedPeers(
                                                        forDateMillis = dateMillis,
                                                        amount = parsedAmt,
                                                        isTransferOut = isTransferOut,
                                                        counterpartyTransactions = state.transactionsForBankAccount(cpAcc.pk)
                                                    ).firstOrNull()?.id
                                                }
                                            }
                                        } else {
                                            selectedExistingPeerId = null
                                            if (txType == BankTransactionType.BANK_TRANSFER_OUT) {
                                                txType = BankTransactionType.WITHDRAWAL
                                                entrySide = LedgerEntrySide.DEBIT
                                            } else if (txType == BankTransactionType.BANK_TRANSFER_IN) {
                                                txType = BankTransactionType.DEPOSIT
                                                entrySide = LedgerEntrySide.CREDIT
                                            }
                                        }
                                    }
                                )
                            }

                            if (isTransferMode) {
                                SegmentedControl(
                                    options = listOf("Transfer Out", "Transfer In"),
                                    selectedIndex = if (isTransferOut) 0 else 1,
                                    onSelect = { idx ->
                                        isTransferOut = (idx == 0)
                                        txType = if (isTransferOut) BankTransactionType.BANK_TRANSFER_OUT else BankTransactionType.BANK_TRANSFER_IN
                                        entrySide = if (isTransferOut) LedgerEntrySide.DEBIT else LedgerEntrySide.CREDIT
                                        selectedExistingPeerId = if (!wasPairedTransfer && selectedCounterparty != null) {
                                            val parsedAmt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                                            if (parsedAmt > BigDecimal.ZERO) {
                                                BankingService.matchingUnlinkedPeers(
                                                    forDateMillis = dateMillis,
                                                    amount = parsedAmt,
                                                    isTransferOut = isTransferOut,
                                                    counterpartyTransactions = state.transactionsForBankAccount(selectedCounterparty.pk)
                                                ).firstOrNull()?.id
                                            } else null
                                        } else null
                                    }
                                )
                                DropdownSelector(
                                    label = "Other Account",
                                    selectedLabel = selectedCounterparty?.let { state.displayTitleFor(it) } ?: "Select Account",
                                    options = otherAccounts.map { state.displayTitleFor(it) to it.id },
                                    onSelect = { cpId ->
                                        selectedCounterpartyId = cpId
                                        val cpAcc = otherAccounts.firstOrNull { it.id == cpId }
                                        selectedExistingPeerId = if (!wasPairedTransfer && cpAcc != null) {
                                            val parsedAmt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                                            if (parsedAmt > BigDecimal.ZERO) {
                                                BankingService.matchingUnlinkedPeers(
                                                    forDateMillis = dateMillis,
                                                    amount = parsedAmt,
                                                    isTransferOut = isTransferOut,
                                                    counterpartyTransactions = state.transactionsForBankAccount(cpAcc.pk)
                                                ).firstOrNull()?.id
                                            } else null
                                        } else null
                                    }
                                )
                                val parsedPreviewAmt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                                if (selectedCounterparty != null && parsedPreviewAmt > BigDecimal.ZERO) {
                                    val curTitle = txAccount?.let { state.displayTitleFor(it) } ?: "Current"
                                    val cpTitle = state.displayTitleFor(selectedCounterparty)
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            if (wasPairedTransfer) "Both Accounts Will Update Automatically:" else "Linked Transfer Impact:",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFF6366F1)
                                        )
                                        Text(
                                            "• $curTitle: ${if (isTransferOut) "-" else "+"}${parsedPreviewAmt.formattedINR()} (${if (isTransferOut) "Transfer Out" else "Transfer In"})",
                                            fontSize = 11.sp,
                                            color = if (isTransferOut) AppTheme.Loss else AppTheme.Profit
                                        )
                                        Text(
                                            "• $cpTitle: ${if (isTransferOut) "+" else "-"}${parsedPreviewAmt.formattedINR()} (${if (isTransferOut) "Transfer In" else "Transfer Out"})",
                                            fontSize = 11.sp,
                                            color = if (isTransferOut) AppTheme.Profit else AppTheme.Loss
                                        )
                                    }
                                }
                                if (!wasPairedTransfer && matchingUnlinkedPeers.isNotEmpty() && selectedCounterparty != null) {
                                    val cpTitle = state.displayTitleFor(selectedCounterparty)
                                    val peerOpts = listOf("Create New Paired Entry in $cpTitle" to null) + matchingUnlinkedPeers.map { peer ->
                                        "Pair Existing: ${Formatters.formatDateAbbreviated(peer.transactionDateMillis)} · ${peer.txDescription} (${peer.amount.formattedINR()})" to peer.id
                                    }
                                    val curPeerLbl = peerOpts.firstOrNull { it.second == selectedExistingPeerId }?.first
                                        ?: "Create New Paired Entry in $cpTitle"
                                    DropdownSelector(
                                        label = "Counterparty Entry",
                                        selectedLabel = curPeerLbl,
                                        options = peerOpts,
                                        onSelect = { selectedExistingPeerId = it }
                                    )
                                }
                            } else if (wasPairedTransfer) {
                                val unlinkOpts = listOf(
                                    "Delete Counterparty Entry" to true,
                                    "Keep as Standalone Entry" to false
                                )
                                DropdownSelector(
                                    label = "Other Bank's Paired Entry",
                                    selectedLabel = if (deletePeerWhenUnlinking) "Delete Counterparty Entry" else "Keep as Standalone Entry",
                                    options = unlinkOpts,
                                    onSelect = { deletePeerWhenUnlinking = it }
                                )
                                val peerAccTitle = existingPeer?.accountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "the other bank"
                                Text(
                                    "Unlinking converts this entry to ${txType.rawValue} and ${if (deletePeerWhenUnlinking) "removes" else "keeps standalone"} the matching entry in $peerAccTitle.",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (!isTypeLocked && !isTransferMode && txType == BankTransactionType.ADJUSTMENT) {
                    SegmentedControl(
                        listOf("Credit (+ Balance)", "Debit (- Balance)"),
                        if (entrySide == LedgerEntrySide.CREDIT) 0 else 1
                    ) { entrySide = if (it == 0) LedgerEntrySide.CREDIT else LedgerEntrySide.DEBIT }
                }
                OutlinedTextField(amountStr, { amountStr = it }, label = { Text(if (showsTDSField) "Gross Interest Amount (₹)" else "Amount (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                if (showsTDSField) {
                    OutlinedTextField(tdsStr, { tdsStr = it }, label = { Text("TDS Deducted (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                DatePickerRow("Date", dateMillis, { dateMillis = it })
                OutlinedTextField(desc, { desc = it }, label = { Text("Description") }, singleLine = true)
                OutlinedTextField(refNo, { refNo = it }, label = { Text("Reference / UTR #") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                if (canExpenseLink) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Link as Expense", fontSize = 13.sp)
                        Switch(checked = linkAsExpense, onCheckedChange = { linkAsExpense = it })
                    }
                    if (linkAsExpense) {
                        val activeCats = state.expenseCategories.filter { !it.isArchived }
                        DropdownSelector(
                            "Expense Category",
                            expCatPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Uncategorized",
                            listOf<ExpenseCategoryEntity?>(null) + activeCats,
                            { it?.name ?: "Uncategorized" }
                        ) { expCatPk = it?.pk }
                        OutlinedTextField(expMerchant, { expMerchant = it }, label = { Text("Merchant") }, singleLine = true)
                    }
                }
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(
                enabled = canSave,
                onClick = {
                    val amt = parseBigDec(amountStr) ?: BigDecimal.ZERO
                    val tdsAmt = if (showsTDSField) parseBigDec(tdsStr) ?: BigDecimal.ZERO else null
                    val targetType = if (isTransferMode) {
                        if (isTransferOut) BankTransactionType.BANK_TRANSFER_OUT else BankTransactionType.BANK_TRANSFER_IN
                    } else txType
                    val targetSide = if (targetType == BankTransactionType.ADJUSTMENT) entrySide else targetType.defaultSide
                    try {
                        bankingService.updateBankTransaction(
                            tx = tx,
                            amount = amt,
                            dateMillis = dateMillis,
                            description = desc,
                            referenceNumber = refNo,
                            notes = notes,
                            transactionType = if (isTypeLocked) null else targetType,
                            entrySide = if (isTypeLocked) null else targetSide,
                            tdsAmount = tdsAmt,
                            linkAsExpense = if (canExpenseLink) linkAsExpense else false,
                            expenseCategoryPk = if (canExpenseLink && linkAsExpense) expCatPk else null,
                            expenseMerchant = if (canExpenseLink && linkAsExpense) expMerchant else null
                        )
                        if (!isTypeLocked) {
                            if (isTransferMode && selectedCounterparty != null) {
                                val chosenPeer = if (!wasPairedTransfer) {
                                    matchingUnlinkedPeers.firstOrNull { it.id == selectedExistingPeerId }
                                } else null
                                bankingService.applyTransferLinkage(
                                    txId = tx.id,
                                    counterparty = selectedCounterparty,
                                    isTransferOut = isTransferOut,
                                    existingUnlinkedPeer = chosenPeer
                                )
                            } else if (wasPairedTransfer) {
                                bankingService.unlinkTransferRelationship(
                                    txId = tx.id,
                                    deleteCounterpartyEntry = deletePeerWhenUnlinking
                                )
                            }
                        }
                        onDismiss()
                    } catch (e: Exception) { err = e.message }
                }
            ) { Text("Update") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { showDeleteConfirm = true }, colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss)) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )

    if (showDeleteConfirm) {
        val msg = when {
            tx.transferGroupId != null -> "This is an inter-account transfer. Deleting it will remove BOTH entries across linked accounts."
            isInterestLinked -> "Deleting this interest entry will also remove the linked Passive Income / FD Interest record."
            tx.transactionType == BankTransactionType.OPENING_BALANCE -> "Deleting the Opening Balance entry will reset the account's opening balance to ₹0.00."
            else -> "Are you sure you want to delete this statement entry? The account balance will be recalculated automatically."
        }
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Statement Entry") },
            text = { Text(msg) },
            confirmButton = {
                Button(
                    onClick = {
                        bankingService.deleteBankTransaction(tx)
                        showDeleteConfirm = false
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Loss)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun BankTransferDialog(
    state: PortfolioState,
    bankingService: BankingService,
    preselectedSourcePk: Long? = null,
    onDismiss: () -> Unit
) {
    val activeAccounts = remember(state.bankAccounts) { state.bankAccounts.filter { it.status == BankAccountStatus.ACTIVE && !it.isCashInHand } }
    var sourcePk by remember { mutableStateOf(preselectedSourcePk ?: activeAccounts.firstOrNull()?.pk) }
    var destPk by remember { mutableStateOf(activeAccounts.firstOrNull { it.pk != (preselectedSourcePk ?: activeAccounts.firstOrNull()?.pk) }?.pk) }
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
    var statusTab by remember { mutableStateOf(0) } // 0 Active, 1 Maturing Soon, 2 Awaiting, 3 Closed
    var selectedBankFilter by remember { mutableStateOf("All Banks") }
    var searchQuery by remember { mutableStateOf("") }

    val bankNames = remember(state.fixedDeposits, state.bankAccountsByPk, state.institutionsByPk) {
        listOf("All Banks") + state.fixedDeposits.mapNotNull { fd ->
            fd.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } }
        }.distinct().sorted()
    }

    val list = remember(state.fixedDeposits, statusTab, selectedBankFilter, searchQuery) {
        val q = searchQuery.trim().lowercase()
        val now = System.currentTimeMillis()
        val base = when (statusTab) {
            0 -> state.fixedDeposits.filter { it.status.isOpen }
            1 -> state.fixedDeposits.filter {
                val u = BankingCalculator.urgencyStatus(it, now)
                it.status.isOpen && (u == FDAlertUrgency.NEAR_MATURITY || u == FDAlertUrgency.UPCOMING)
            }
            2 -> BankingPortfolioIntegration.fdsAwaitingInstructions(state.fixedDeposits, now)
            else -> state.fixedDeposits.filter { !it.status.isOpen }
        }
        base.filter { fd ->
            val bankName = fd.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } } ?: "Bank"
            val bankMatch = selectedBankFilter == "All Banks" || bankName == selectedBankFilter
            val searchMatch = q.isEmpty() || fd.displayName(bankName).lowercase().contains(q) || (fd.fdNumber?.lowercase()?.contains(q) == true)
            bankMatch && searchMatch
        }.sortedBy { it.maturityDateMillis }
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Deposits (${list.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Button(onClick = onCreateFD) { Text("+ FD/RD") }
                }
                SegmentedControl(listOf("Active", "Maturing", "Awaiting", "Closed"), statusTab) { statusTab = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search FD name or #", fontSize = 12.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    DropdownSelector("Bank", selectedBankFilter, bankNames, { it }, Modifier.weight(0.9f)) { selectedBankFilter = it }
                }
            }
        }
        if (list.isEmpty()) {
            item {
                AppCard {
                    Text("No fixed or recurring deposits match the selected filters.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        items(list, key = { it.pk }) { fd ->
            val intTxs = state.interestTransactionsForFD(fd.pk)
            val curVal = BankingCalculator.currentFDValue(fd, intTxs)
            val acctName = fd.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } } ?: "Bank"
            val urgency = BankingCalculator.urgencyStatus(fd)
            val badgeColor = urgencyColor(urgency, MaterialTheme.colorScheme.onSurfaceVariant)
            val totalDays = BankingCalculator.daysBetween(fd.bookingDateMillis, fd.maturityDateMillis).coerceAtLeast(1)
            val elapsedDays = BankingCalculator.daysBetween(fd.bookingDateMillis, System.currentTimeMillis()).coerceIn(0, totalDays)
            val progress = (elapsedDays.toFloat() / totalDays.toFloat()).coerceIn(0f, 1f)

            AppCard(modifier = Modifier.clickable { onOpenFixedDeposit(fd.pk) }) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(fd.displayName(acctName), fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${fd.depositKind.shortLabel} • $acctName • ${fd.interestRate.toDouble().formatted2()}% • ${fd.tenureSummaryText}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    PillBadge(urgency.rawValue, badgeColor)
                }
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        if (fd.isRecurringDeposit) "RD: ${(fd.monthlyInstallment ?: BigDecimal.ZERO).formattedINRCompact()}/mo (${fd.installmentsPaidCount ?: 1}/${fd.totalInstallmentsCount ?: 12})"
                        else "Principal: ${fd.principalAmount.formattedINRCompact()}",
                        fontSize = 12.sp
                    )
                    Text("Current: ${curVal.formattedINR()}", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = AppTheme.Accent)
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = progress,
                    color = badgeColor,
                    modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape)
                )
                Spacer(Modifier.height(4.dp))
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
    initialDepositKind: DepositKind = DepositKind.FIXED_DEPOSIT,
    onDismiss: () -> Unit
) {
    val activeBanks = remember(state.bankAccounts) { state.bankAccounts.filter { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE } }
    var bankAccountPk by remember { mutableStateOf(preselectedAccountPk ?: activeBanks.firstOrNull()?.pk) }
    var depositKind by remember { mutableStateOf(initialDepositKind) }
    var fdName by remember { mutableStateOf("") }
    var fdNumber by remember { mutableStateOf("") }
    var principalStr by remember { mutableStateOf("") }
    var monthlyInstStr by remember { mutableStateOf("5000") }
    var paidInstStr by remember { mutableStateOf("1") }
    var bookingMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var tenureYearsStr by remember { mutableStateOf("1") }
    var tenureMonthsStr by remember { mutableStateOf("0") }
    var tenureDaysStr by remember { mutableStateOf("0") }
    var useMatOverride by remember { mutableStateOf(false) }
    var overrideMatMillis by remember { mutableStateOf(BankingCalculator.calculateMaturityDate(System.currentTimeMillis(), 1, 0, 0)) }
    var rateStr by remember { mutableStateOf("7.25") }
    var interestType by remember { mutableStateOf(FDInterestType.CUMULATIVE) }
    var compoundingFreq by remember { mutableStateOf(InterestFrequency.QUARTERLY) }
    var payoutFreq by remember { mutableStateOf(FDPayoutFrequency.MONTHLY) }
    var convention by remember { mutableStateOf(FDCalculationConvention.INDIAN_QUARTERLY) }
    var confirmedMatStr by remember { mutableStateOf("") }
    var deductFromBank by remember { mutableStateOf(true) }
    var userToggledDeduct by remember { mutableStateOf(false) }
    var nominee by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    val matchingExistingDebits = remember(bankAccountPk, depositKind, principalStr, monthlyInstStr, bookingMillis, state.bankTransactions) {
        val pk = bankAccountPk ?: return@remember emptyList()
        val targetAmt = if (depositKind == DepositKind.RECURRING_DEPOSIT) {
            parseBigDec(monthlyInstStr) ?: BigDecimal.ZERO
        } else {
            parseBigDec(principalStr) ?: BigDecimal.ZERO
        }
        BankingService.matchingUnlinkedFDCreationDebits(
            accountTransactions = state.transactionsForBankAccount(pk),
            amount = targetAmt,
            aroundDateMillis = bookingMillis
        )
    }

    LaunchedEffect(matchingExistingDebits) {
        if (!userToggledDeduct) {
            deductFromBank = matchingExistingDebits.isEmpty()
        }
    }

    val tY = tenureYearsStr.toIntOrNull() ?: 0
    val tM = tenureMonthsStr.toIntOrNull() ?: 0
    val tD = tenureDaysStr.toIntOrNull() ?: 0
    val resolvedMaturityMillis = if (useMatOverride) overrideMatMillis else BankingCalculator.calculateMaturityDate(bookingMillis, tY.coerceAtLeast(0), tM.coerceAtLeast(0), tD.coerceAtLeast(0))
    val rateParsed = maxOf(BigDecimal.ZERO, parseBigDec(rateStr) ?: BigDecimal.ZERO)
    val previewProjected = remember(depositKind, principalStr, monthlyInstStr, tY, tM, resolvedMaturityMillis, rateParsed, interestType, compoundingFreq, convention, bookingMillis) {
        if (depositKind == DepositKind.RECURRING_DEPOSIT) {
            val inst = parseBigDec(monthlyInstStr) ?: BigDecimal.ZERO
            val months = maxOf(1, tY * 12 + tM)
            BankingCalculator.calculateRDMaturity(inst, rateParsed, months, compoundingFreq)
        } else {
            val p = parseBigDec(principalStr) ?: BigDecimal.ZERO
            if (interestType == FDInterestType.CUMULATIVE) {
                BankingCalculator.calculateCumulativeMaturity(p, rateParsed, bookingMillis, resolvedMaturityMillis, compoundingFreq, convention)
            } else {
                p.add(BankingCalculator.projectedNonCumulativeTotalInterest(p, rateParsed, bookingMillis, resolvedMaturityMillis, convention))
            }
        }
    }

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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Override Maturity Date", fontSize = 13.sp)
                        Switch(checked = useMatOverride, onCheckedChange = { useMatOverride = it })
                    }
                    if (useMatOverride) {
                        DatePickerRow("Manual Maturity Date", overrideMatMillis, { overrideMatMillis = it })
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
                    AppCard(containerColor = AppTheme.Accent.copy(alpha = 0.08f), contentPadding = PaddingValues(10.dp)) {
                        Text("Projected Maturity Preview", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = AppTheme.Accent)
                        Text("Maturity Date: ${Formatters.formatDateAbbreviated(resolvedMaturityMillis)}", fontSize = 11.sp)
                        Text("Estimated Maturity Total: ${previewProjected.formattedINR()}", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                    }
                    OutlinedTextField(confirmedMatStr, { confirmedMatStr = it }, label = { Text("Bank Confirmed Maturity Override (Optional)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(nominee, { nominee = it }, label = { Text("Nominee") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            if (depositKind == DepositKind.RECURRING_DEPOSIT) "Debit 1st Installment from Bank Account" else "Deduct opening principal from Bank Account",
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(checked = deductFromBank, onCheckedChange = { newVal ->
                            userToggledDeduct = true
                            deductFromBank = newVal
                        })
                    }
                    matchingExistingDebits.firstOrNull()?.let { existingMatch ->
                        val alertColor = if (deductFromBank) AppTheme.Warning else AppTheme.Profit
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = alertColor.copy(alpha = 0.1f),
                            border = BorderStroke(1.dp, alertColor.copy(alpha = 0.35f))
                        ) {
                            Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    if (deductFromBank) "Possible Double Deduction Detected" else "Already Recorded in Bank Statement",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = alertColor
                                )
                                Text(
                                    "Matched ${Formatters.formatDateAbbreviated(existingMatch.transactionDateMillis)} · ${existingMatch.txDescription} (${existingMatch.amount.formattedINR()}). " +
                                        if (deductFromBank) "Keeping this toggle ON will deduct ${existingMatch.amount.formattedINR()} a second time."
                                        else "Bank balance deduction is turned OFF so the balance is not deducted twice.",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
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
                                totalInstallmentsCount = if (depositKind == DepositKind.RECURRING_DEPOSIT) maxOf(1, tY * 12 + tM) else null,
                                installmentsPaidCount = paidInstStr.toIntOrNull(),
                                principalAmount = if (depositKind == DepositKind.FIXED_DEPOSIT) (parseBigDec(principalStr) ?: BigDecimal.ZERO) else BigDecimal.ZERO,
                                bookingDateMillis = bookingMillis,
                                tenureYears = tY,
                                tenureMonths = tM,
                                tenureDays = tD,
                                maturityDateOverrideMillis = if (useMatOverride) overrideMatMillis else null,
                                interestRate = parseBigDec(rateStr) ?: BigDecimal.ZERO,
                                interestType = interestType,
                                compoundingFrequency = compoundingFreq,
                                payoutFrequency = payoutFreq,
                                calculationConvention = convention,
                                bankConfirmedMaturityAmount = parseBigDec(confirmedMatStr),
                                nominee = nominee,
                                notes = notes,
                                deductFromBankBalance = deductFromBank
                            )
                            onDismiss()
                        } catch (e: Exception) { err = e.message }
                    }, modifier = Modifier.weight(1f)) { Text("Create Deposit") }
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

    val totalDays = remember(fd) { BankingCalculator.daysBetween(fd.bookingDateMillis, fd.maturityDateMillis).coerceAtLeast(1) }
    val remainingDays = remember(fd) { BankingCalculator.daysBetween(System.currentTimeMillis(), fd.maturityDateMillis).coerceAtLeast(0) }
    val elapsedDays = (totalDays - remainingDays).coerceIn(0, totalDays)
    val tenureProgress = (elapsedDays.toFloat() / totalDays.toFloat()).coerceIn(0f, 1f)
    val urgency = remember(fd) { BankingCalculator.urgencyStatus(fd) }

    var showMaturityWorkflow by remember { mutableStateOf(false) }
    var startPrematureClosure by remember { mutableStateOf(false) }
    var showManualInterest by remember { mutableStateOf(false) }
    var showRemoveDuplicateDebitConfirm by remember { mutableStateOf(false) }
    var confirmedOverrideStr by remember(fd.pk) { mutableStateOf(fd.bankConfirmedMaturityAmount?.toPlainString() ?: "") }
    var statusNotice by remember { mutableStateOf<String?>(null) }

    val linkedFDCreationTransactions = remember(acct?.pk, state.bankTransactions, fd.id) {
        val accountPk = acct?.pk ?: return@remember emptyList()
        BankingService.linkedFDCreationTransactions(fd, state.transactionsForBankAccount(accountPk))
    }
    val matchingStatementDebits = remember(acct?.pk, state.bankTransactions, fd.principalAmount, fd.bookingDateMillis) {
        val accountPk = acct?.pk ?: return@remember emptyList()
        BankingService.matchingUnlinkedFDCreationDebits(
            accountTransactions = state.transactionsForBankAccount(accountPk),
            amount = fd.principalAmount,
            aroundDateMillis = fd.bookingDateMillis
        )
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            AppCard(containerColor = Color.Transparent, contentPadding = PaddingValues(0.dp)) {
                Box(modifier = Modifier.fillMaxWidth().background(AppTheme.HeroGradient, RoundedCornerShape(16.dp)).padding(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(fd.displayName(bankName), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                Text("${fd.depositKind.rawValue} • ${fd.interestRate.toDouble().formatted2()}% • ${fd.interestType.rawValue}", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                                Spacer(Modifier.height(4.dp))
                                Text(curVal.formattedINR(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 28.sp)
                            }
                            if (fd.status.isOpen) {
                                Column(horizontalAlignment = Alignment.End) {
                                    Text("MATURITY COUNTDOWN", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.75f))
                                    Text(if (remainingDays == 0) "MATURED" else "$remainingDays Days", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = if (remainingDays <= 7) Color(0xFFFFD60A) else Color.White)
                                }
                            } else {
                                PillBadge(fd.status.rawValue, Color.White)
                            }
                        }
                        LinearProgressIndicator(
                            progress = tenureProgress,
                            color = Color.White,
                            trackColor = Color.White.copy(alpha = 0.25f),
                            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape)
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Elapsed: ${elapsedDays}d", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
                            Text("Total: ${totalDays}d (${fd.tenureSummaryText})", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
                            Text("Left: ${remainingDays}d", color = Color.White.copy(alpha = 0.9f), fontSize = 11.sp)
                        }
                    }
                }
            }
        }

        if (linkedFDCreationTransactions.isNotEmpty() && matchingStatementDebits.isNotEmpty()) {
            val dupMatch = matchingStatementDebits.first()
            item {
                AppCard(containerColor = AppTheme.Warning.copy(alpha = 0.1f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Duplicate Bank Balance Deduction Detected", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = AppTheme.Warning)
                        Text(
                            "Your linked bank account already has an unlinked debit matching this deposit (${Formatters.formatDateAbbreviated(dupMatch.transactionDateMillis)} · ${dupMatch.txDescription} · ${dupMatch.amount.formattedINR()}), in addition to the auto-created FD Creation debit.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = { showRemoveDuplicateDebitConfirm = true },
                            colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Warning),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Remove Duplicate FD Creation Debit (+${dupMatch.amount.formattedINR()})", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        if (fd.status.isOpen) {
            item {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { startPrematureClosure = false; showMaturityWorkflow = true },
                        colors = ButtonDefaults.buttonColors(containerColor = if (urgency == FDAlertUrgency.ACTION_REQUIRED) AppTheme.Loss else AppTheme.Accent)
                    ) { Text("Close / Renew / Maturity") }
                    OutlinedButton(onClick = { startPrematureClosure = true; showMaturityWorkflow = true }) { Text("Premature Close") }
                    OutlinedButton(onClick = { showManualInterest = true }) { Text("+ Record Interest") }
                    if (fd.isRecurringDeposit) {
                        OutlinedButton(onClick = {
                            try {
                                bankingService.recordRDInstallment(fd, acct, bankName)
                                statusNotice = "Recorded next RD installment."
                            } catch (e: Exception) {
                                statusNotice = e.message ?: "Unable to record installment."
                            }
                        }) { Text("+ Pay RD Installment") }
                    }
                }
            }
        }

        statusNotice?.let { item { Text(it, color = AppTheme.Profit, fontWeight = FontWeight.SemiBold, fontSize = 12.sp) } }

        // Full Deposit Details Card (mirrors FixedDepositDetailView.swift)
        item {
            AppCard {
                Text("Deposit Details", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                DetailKeyValueRow("Linked Bank", acct?.let { state.displayTitleFor(it) } ?: "—")
                if (!fd.fdNumber.isNullOrBlank()) DetailKeyValueRow("Receipt / FD #", fd.fdNumber)
                if (fd.isRecurringDeposit) {
                    DetailKeyValueRow("Monthly Installment", "${(fd.monthlyInstallment ?: BigDecimal.ZERO).formattedINR()} (${fd.installmentsPaidCount ?: 1}/${fd.totalInstallmentsCount ?: 12} paid)")
                    DetailKeyValueRow("Total Deposited", fd.principalAmount.formattedINR())
                } else {
                    DetailKeyValueRow("Principal Amount", fd.principalAmount.formattedINR())
                }
                DetailKeyValueRow("Booking Date", Formatters.formatDateAbbreviated(fd.bookingDateMillis))
                DetailKeyValueRow("Maturity Date", Formatters.formatDateAbbreviated(fd.maturityDateMillis))
                DetailKeyValueRow("Effective Maturity Value", fd.effectiveExpectedMaturityAmount.formattedINR())
                DetailKeyValueRow("Compounding", fd.compoundingFrequency.rawValue)
                DetailKeyValueRow("Convention", fd.calculationConvention.shortName)
                DetailKeyValueRow("Payout Mode", fd.payoutFrequency.rawValue)
                DetailKeyValueRow("Accrued Interest", accrued.formattedINR())
                if (fd.tdsDeductedTotal > BigDecimal.ZERO) DetailKeyValueRow("Total TDS Deducted", fd.tdsDeductedTotal.formattedINR())
                if (!fd.nominee.isNullOrBlank()) DetailKeyValueRow("Nominee", fd.nominee)
                if (!fd.notes.isNullOrBlank()) DetailKeyValueRow("Notes", fd.notes)
                if (linkedFDCreationTransactions.isNotEmpty()) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Bank Creation Debit", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { showRemoveDuplicateDebitConfirm = true }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                            Text("Remove Auto-Debit", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = AppTheme.Loss)
                        }
                    }
                } else {
                    DetailKeyValueRow("Bank Creation Debit", "Not deducted on FD creation (statement-backed)")
                }
                DetailKeyValueRow("Urgency Status", urgency.rawValue)
            }
        }

        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Bank-Confirmed Maturity Override", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    if (fd.bankConfirmedMaturityAmount != null) {
                        TextButton(onClick = {
                            bankingService.updateConfirmedMaturityAmount(fd.pk, null)
                            confirmedOverrideStr = ""
                            statusNotice = "Cleared bank-confirmed maturity override."
                        }) { Text("Clear Override", fontSize = 11.sp, color = AppTheme.Loss) }
                    }
                }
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

        if (fd.interestType == FDInterestType.NON_CUMULATIVE && payouts.isNotEmpty()) {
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
                                    try {
                                        bankingService.recordFDInterestPayout(fd, acct, bankName, interestTxs, p.projectedGrossAmount, BigDecimal.ZERO, p.dueDateMillis, true, p.periodKey, isAutoGenerated = false, notes = "Scheduled ${fd.payoutFrequency.rawValue} payout")
                                        statusNotice = "Marked periodic payout as credited."
                                    } catch (e: Exception) {
                                        statusNotice = e.message ?: "Unable to record payout."
                                    }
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
        FDMaturityWorkflowDialog(fd, state, bankingService, initialPremature = startPrematureClosure) { showMaturityWorkflow = false }
    }
    if (showRemoveDuplicateDebitConfirm) {
        AlertDialog(
            onDismissRequest = { showRemoveDuplicateDebitConfirm = false },
            title = { Text("Remove Auto-Created FD Bank Debit?") },
            text = {
                Text("This deletes the auto-generated 'FD Creation' debit entry from ${acct?.let { state.displayTitleFor(it) } ?: "the bank account"} and recalculates the bank balance without deleting this Fixed Deposit.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRemoveDuplicateDebitConfirm = false
                        val removed = bankingService.removeFDCreationBankDebit(fd)
                        statusNotice = if (removed > 0) {
                            "Removed $removed FD Creation debit entry. Linked bank balance has been recalculated."
                        } else {
                            "No auto-generated FD Creation debit was found on the linked bank account."
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Loss)
                ) { Text("Remove FD Creation Debit") }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveDuplicateDebitConfirm = false }) { Text("Cancel") }
            }
        )
    }
    if (showManualInterest) {
        var grossStr by remember { mutableStateOf("") }
        var tdsStr by remember { mutableStateOf("0") }
        var dtMillis by remember { mutableStateOf(System.currentTimeMillis()) }
        var creditToBank by remember { mutableStateOf(true) }
        var notes by remember { mutableStateOf("") }
        var intErr by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showManualInterest = false },
            title = { Text("Record FD Interest Payout") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(grossStr, { grossStr = it }, label = { Text("Gross Interest (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(tdsStr, { tdsStr = it }, label = { Text("TDS Deducted (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    DatePickerRow("Credit Date", dtMillis, { dtMillis = it })
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Credit Net Interest to Bank Balance", fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Switch(checked = creditToBank, onCheckedChange = { creditToBank = it })
                    }
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                    intErr?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val g = parseBigDec(grossStr) ?: BigDecimal.ZERO
                    if (g <= BigDecimal.ZERO) { intErr = "Enter positive gross interest"; return@Button }
                    try {
                        bankingService.recordFDInterestPayout(fd, acct, bankName, interestTxs, g, parseBigDec(tdsStr) ?: BigDecimal.ZERO, dtMillis, creditToBankAccount = creditToBank, notes = notes.ifBlank { null })
                        showManualInterest = false
                    } catch (e: Exception) { intErr = e.message }
                }) { Text("Save") }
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
    initialPremature: Boolean = (System.currentTimeMillis() < fd.maturityDateMillis),
    onDismiss: () -> Unit
) {
    var step by remember { mutableStateOf(1) }
    var instruction by remember { mutableStateOf(FDMaturityInstructionType.CLOSE_FD) }
    var execMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var isPremature by remember { mutableStateOf(initialPremature) }
    var penaltyStr by remember { mutableStateOf("1.0") }
    var tdsStr by remember { mutableStateOf("0") }
    var overrideStr by remember { mutableStateOf("") }
    var newRateStr by remember { mutableStateOf(fd.interestRate.toPlainString()) }
    var newYearsStr by remember { mutableStateOf("${fd.tenureYears}") }
    var newMonthsStr by remember { mutableStateOf("${fd.tenureMonths}") }
    var newDaysStr by remember { mutableStateOf("${fd.tenureDays}") }
    var notes by remember { mutableStateOf("") }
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
                    OutlinedTextField(notes, { notes = it }, label = { Text("Settlement Notes") })
                } else {
                    Text("Action: ${summary.instructionType.rawValue}", fontWeight = FontWeight.Bold)
                    DetailKeyValueRow("Execution Date", Formatters.formatDateAbbreviated(execMillis))
                    DetailKeyValueRow("Original Principal", summary.originalPrincipal.formattedINR())
                    if (isPremature && (parseBigDec(penaltyStr) ?: BigDecimal.ZERO) > BigDecimal.ZERO) {
                        DetailKeyValueRow("Premature Penalty", "${penaltyStr}%")
                    }
                    DetailKeyValueRow("Total Interest Earned", summary.totalInterestEarned.formattedINR())
                    DetailKeyValueRow("TDS Deducted", summary.tdsDeducted.formattedINR())
                    DetailKeyValueRow("Total Maturity Value", summary.totalMaturityAmount.formattedINR())
                    Text("Credited to Bank: ${summary.amountCreditedToBank.formattedINR()}", color = AppTheme.Profit, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    if (summary.amountReinvested > BigDecimal.ZERO) {
                        Text("Reinvested into New FD: ${summary.amountReinvested.formattedINR()}", color = AppTheme.Accent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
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
                            newTenureDays = newDaysStr.toIntOrNull(),
                            notes = notes.ifBlank { null }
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
    var selectedBank by remember { mutableStateOf("All Banks") }
    var selectedMonth by remember { mutableStateOf("All Months") }
    var statusFilter by remember { mutableStateOf("Open Only") }
    var minRateStr by remember { mutableStateOf("") }
    var minPrincipalStr by remember { mutableStateOf("") }

    val monthFmt = remember { SimpleDateFormat("MMM yyyy", Locale.US) }
    val bankNames = remember(state.fixedDeposits, state.bankAccountsByPk, state.institutionsByPk) {
        listOf("All Banks") + state.fixedDeposits.mapNotNull { fd ->
            fd.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } }
        }.distinct().sorted()
    }
    val monthKeys = remember(state.fixedDeposits) {
        listOf("All Months") + state.fixedDeposits.map { monthFmt.format(Date(it.maturityDateMillis)) }.distinct()
    }

    val filtered = remember(state.fixedDeposits, selectedBank, selectedMonth, statusFilter, minRateStr, minPrincipalStr) {
        val minRate = parseBigDec(minRateStr) ?: BigDecimal.ZERO
        val minPrincipal = parseBigDec(minPrincipalStr) ?: BigDecimal.ZERO
        state.fixedDeposits.filter { fd ->
            val bankName = fd.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } } ?: "Bank"
            if (selectedBank != "All Banks" && bankName != selectedBank) return@filter false
            if (selectedMonth != "All Months" && monthFmt.format(Date(fd.maturityDateMillis)) != selectedMonth) return@filter false
            if (statusFilter == "Open Only" && !fd.status.isOpen) return@filter false
            if (statusFilter == "Closed Only" && fd.status.isOpen) return@filter false
            if (fd.interestRate < minRate || fd.principalAmount < minPrincipal) return@filter false
            true
        }.sortedBy { it.maturityDateMillis }
    }

    val now = System.currentTimeMillis()
    val overdueOrAwaiting = filtered.filter { BankingCalculator.urgencyStatus(it, now) == FDAlertUrgency.ACTION_REQUIRED }
    val near7d = filtered.filter { BankingCalculator.urgencyStatus(it, now) == FDAlertUrgency.NEAR_MATURITY }
    val upcoming30d = filtered.filter { BankingCalculator.urgencyStatus(it, now) == FDAlertUrgency.UPCOMING }
    val next90d = filtered.filter {
        val u = BankingCalculator.urgencyStatus(it, now)
        val rem = BankingCalculator.daysBetween(now, it.maturityDateMillis)
        it.status.isOpen && u != FDAlertUrgency.ACTION_REQUIRED && rem in 31..90
    }
    val laterFDs = filtered.filter {
        val u = BankingCalculator.urgencyStatus(it, now)
        val rem = BankingCalculator.daysBetween(now, it.maturityDateMillis)
        it.status.isOpen && u != FDAlertUrgency.ACTION_REQUIRED && rem > 90
    }
    val closedFDs = filtered.filter { !it.status.isOpen }.sortedByDescending { it.closedAtMillis ?: it.maturityDateMillis }

    val buckets = listOf(
        Triple("Overdue / Awaiting Instructions", overdueOrAwaiting, AppTheme.Loss),
        Triple("Maturing in 7 Days", near7d, AppTheme.Loss),
        Triple("Upcoming (8–30 Days)", upcoming30d, AppTheme.Warning),
        Triple("Next 90 Days", next90d, AppTheme.Accent),
        Triple("Later (> 90 Days)", laterFDs, AppTheme.Profit),
        Triple("Closed / Renewed", closedFDs, MaterialTheme.colorScheme.onSurfaceVariant)
    ).filter { it.second.isNotEmpty() }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Alert Window: ${prefs.fdAlertWindowDays} Days", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    DropdownSelector("Window", "${prefs.fdAlertWindowDays}d", listOf(7, 15, 30, 60, 90), { "$it days" }, onSelect = onSetFdAlertDays)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DropdownSelector("Status", statusFilter, listOf("Open Only", "Closed Only", "All"), { it }, Modifier.weight(1f)) { statusFilter = it }
                    DropdownSelector("Bank", selectedBank, bankNames, { it }, Modifier.weight(1f)) { selectedBank = it }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DropdownSelector("Month", selectedMonth, monthKeys, { it }, Modifier.weight(1f)) { selectedMonth = it }
                    OutlinedTextField(minRateStr, { minRateStr = it }, label = { Text("Min %") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(0.7f))
                    OutlinedTextField(minPrincipalStr, { minPrincipalStr = it }, label = { Text("Min ₹") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(0.9f))
                }
            }
        }
        buckets.forEach { (bucketTitle, itemsList, bucketColor) ->
            item {
                Text("$bucketTitle (${itemsList.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = bucketColor)
            }
            items(itemsList, key = { "$bucketTitle-${it.pk}" }) { fd ->
                val urgency = BankingCalculator.urgencyStatus(fd)
                val daysLeft = BankingCalculator.daysBetween(System.currentTimeMillis(), fd.maturityDateMillis)
                val acctName = fd.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.bankNameFor(a) } } ?: "Bank"
                AppCard(modifier = Modifier.clickable { onOpenFixedDeposit(fd.pk) }) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(fd.displayName(acctName), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Maturity: ${Formatters.formatDateAbbreviated(fd.maturityDateMillis)} (${if (daysLeft < 0) "${-daysLeft}d overdue" else if (!fd.status.isOpen) fd.status.rawValue else "in $daysLeft days"}) • ${fd.effectiveExpectedMaturityAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (fd.status.isOpen && daysLeft <= 0) {
                            Button(onClick = { actionFD = fd }, colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Loss), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("Settle", fontSize = 11.sp) }
                        } else {
                            PillBadge(urgency.rawValue, urgencyColor(urgency, MaterialTheme.colorScheme.onSurfaceVariant))
                        }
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
    val totalOutstanding = remember(state.creditCards, state.creditCardTransactions) {
        BankingPortfolioIntegration.totalCreditCardOutstanding(state)
    }
    val totalLimit = remember(state.creditCards) {
        state.creditCards.filter { it.status == CreditCardStatus.ACTIVE }.fold(BigDecimal.ZERO) { a, c -> a.add(c.creditLimit) }
    }
    val totalAvail = maxOf(BigDecimal.ZERO, totalLimit.subtract(totalOutstanding))

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text("CREDIT CARDS (${state.creditCards.size})", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                        Text(totalOutstanding.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 22.sp, color = if (totalOutstanding > BigDecimal.ZERO) AppTheme.Loss else AppTheme.Profit)
                        Text("Limit: ${totalLimit.formattedINRCompact()} • Avail: ${totalAvail.formattedINRCompact()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(onClick = onCreateCard) { Text("+ Add Card") }
                }
            }
        }
        items(state.creditCards, key = { it.pk }) { cc ->
            val txs = state.transactionsForCreditCard(cc.pk)
            val outstanding = BankingCalculator.outstandingBalance(cc, txs)
            val avail = maxOf(BigDecimal.ZERO, cc.creditLimit.subtract(outstanding))
            val util = if (cc.creditLimit > BigDecimal.ZERO) (outstanding.toDouble() / cc.creditLimit.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
            val utilColor = if (util > 0.75f) AppTheme.Loss else AppTheme.Accent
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
                LinearProgressIndicator(progress = util, color = utilColor, modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onAddCardTx(cc) }, modifier = Modifier.weight(1f)) { Text("+ Spend / Charge", fontSize = 11.sp) }
                    if (outstanding > BigDecimal.ZERO) {
                        Button(onClick = { onPayBill(cc) }, modifier = Modifier.weight(1f)) { Text("Pay Bill", fontSize = 11.sp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CreateCreditCardDialog(
    state: PortfolioState,
    bankingService: BankingService,
    preselectedBankPk: Long? = null,
    onDismiss: () -> Unit
) {
    val activeBanks = remember(state.bankAccounts) { state.bankAccounts.filter { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE } }
    var bankPk by remember { mutableStateOf(preselectedBankPk ?: activeBanks.firstOrNull()?.pk) }
    var name by remember { mutableStateOf("") }
    var last4 by remember { mutableStateOf("") }
    var limitStr by remember { mutableStateOf("100000") }
    var openBalStr by remember { mutableStateOf("0") }
    var cycleDayStr by remember { mutableStateOf("15") }
    var dueDayStr by remember { mutableStateOf("5") }
    var notes by remember { mutableStateOf("") }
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
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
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
                        paymentDueDay = dueDayStr.toIntOrNull() ?: 5,
                        notes = notes.ifBlank { null }
                    )
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Save Card") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun EditCreditCardDialog(
    state: PortfolioState,
    card: CreditCardEntity,
    bankingService: BankingService,
    onDismiss: () -> Unit
) {
    val activeBanks = remember(state.bankAccounts) { state.bankAccounts.filter { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE } }
    var bankPk by remember { mutableStateOf(card.bankAccountPk ?: activeBanks.firstOrNull()?.pk ?: 0L) }
    var name by remember { mutableStateOf(card.cardName) }
    var last4 by remember { mutableStateOf(card.lastFourDigits ?: "") }
    var limitStr by remember { mutableStateOf(card.creditLimit.toPlainString()) }
    var cycleDayStr by remember { mutableStateOf("${card.billingCycleDay}") }
    var dueDayStr by remember { mutableStateOf("${card.paymentDueDay}") }
    var status by remember { mutableStateOf(card.status) }
    var notes by remember { mutableStateOf(card.notes ?: "") }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Credit Card") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DropdownSelector("Linked Bank Account", state.bankAccountsByPk[bankPk]?.let { state.displayTitleFor(it) } ?: "Select", activeBanks, { state.displayTitleFor(it) }) { bankPk = it.pk }
                OutlinedTextField(name, { name = it }, label = { Text("Card Name *") }, singleLine = true)
                OutlinedTextField(last4, { last4 = it }, label = { Text("Last 4 Digits") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                OutlinedTextField(limitStr, { limitStr = it }, label = { Text("Credit Limit (₹)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(cycleDayStr, { cycleDayStr = it }, label = { Text("Bill Day") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    OutlinedTextField(dueDayStr, { dueDayStr = it }, label = { Text("Due Day") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                DropdownSelector("Status", status.rawValue, CreditCardStatus.values().toList(), { it.rawValue }) { status = it }
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                try {
                    bankingService.updateCreditCard(
                        cardPk = card.pk,
                        bankAccountPk = bankPk,
                        cardName = name.trim(),
                        lastFourDigits = last4,
                        creditLimit = parseBigDec(limitStr) ?: BigDecimal.ZERO,
                        billingCycleDay = cycleDayStr.toIntOrNull() ?: 15,
                        paymentDueDay = dueDayStr.toIntOrNull() ?: 5,
                        status = status,
                        notes = notes
                    )
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Update") }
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
    var refNo by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var markAsExpense by remember { mutableStateOf(true) }
    var expCatPk by remember { mutableStateOf(state.expenseCategories.firstOrNull { !it.isArchived }?.pk) }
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
                OutlinedTextField(refNo, { refNo = it }, label = { Text("Reference #") }, singleLine = true)
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                if (txType.canLinkAsExpense) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Log in Expenses Tracker", fontSize = 13.sp)
                        Switch(checked = markAsExpense, onCheckedChange = { markAsExpense = it })
                    }
                    if (markAsExpense) {
                        val activeCats = state.expenseCategories.filter { !it.isArchived }
                        DropdownSelector("Expense Category", expCatPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Uncategorized", listOf<ExpenseCategoryEntity?>(null) + activeCats, { it?.name ?: "Uncategorized" }) { expCatPk = it?.pk }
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
                        expenseCategoryPk = expCatPk,
                        referenceNumber = refNo,
                        notes = notes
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
    var notes by remember { mutableStateOf("") }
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
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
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
                        referenceNumber = refNo,
                        notes = notes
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
    val availCredit = maxOf(BigDecimal.ZERO, card.creditLimit.subtract(outstanding))
    val bankName = card.bankAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "—"

    var showAddTx by remember { mutableStateOf(false) }
    var showPayBill by remember { mutableStateOf(false) }
    var showEditCard by remember { mutableStateOf(false) }
    var txToEdit by remember { mutableStateOf<CreditCardTransactionEntity?>(null) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            AppCard(containerColor = Color.Transparent, contentPadding = PaddingValues(0.dp)) {
                Box(modifier = Modifier.fillMaxWidth().background(AppTheme.HeroGradient, RoundedCornerShape(16.dp)).padding(16.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(card.displayTitle(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text("Credit Limit: ${card.creditLimit.formattedINR()} • Avail: ${availCredit.formattedINR()}", color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
                        Spacer(Modifier.height(4.dp))
                        Text("Outstanding: ${outstanding.formattedINR()}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 24.sp)
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = { showAddTx = true }, modifier = Modifier.weight(1f)) { Text("+ Spend / Charge", fontSize = 12.sp) }
                if (outstanding > BigDecimal.ZERO) {
                    Button(onClick = { showPayBill = true }, modifier = Modifier.weight(1f)) { Text("Pay Bill", fontSize = 12.sp) }
                }
                OutlinedButton(onClick = { showEditCard = true }) { Text("Edit Card", fontSize = 12.sp) }
            }
        }
        item {
            AppCard {
                Text("Card Details", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                DetailKeyValueRow("Linked Bank", bankName)
                DetailKeyValueRow("Billing Cycle Day", "Day ${card.billingCycleDay}")
                DetailKeyValueRow("Payment Due Day", "Day ${card.paymentDueDay}")
                DetailKeyValueRow("Status", card.status.rawValue)
                if (!card.notes.isNullOrBlank()) DetailKeyValueRow("Notes", card.notes)
            }
        }
        item { Text("Card Transactions (${txs.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp) }
        items(txs, key = { it.pk }) { ccTx ->
            val reduces = ccTx.transactionType.outstandingSign < BigDecimal.ZERO
            AppCard(modifier = Modifier.clickable { txToEdit = ccTx }, contentPadding = PaddingValues(12.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(ccTx.txDescription.ifBlank { ccTx.transactionType.rawValue }, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${Formatters.formatDateAbbreviated(ccTx.transactionDateMillis)} • ${ccTx.merchant ?: ccTx.transactionType.rawValue}${if (ccTx.isMarkedAsExpense) " • Expense" else ""}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("${if (reduces) "-" else "+"}${ccTx.amount.formattedINR()}", color = if (reduces) AppTheme.Profit else AppTheme.Loss, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showAddTx) CreditCardTransactionDialog(state, card, bankingService) { showAddTx = false }
    if (showPayBill) PayCreditCardBillDialog(state, card, bankingService) { showPayBill = false }
    if (showEditCard) EditCreditCardDialog(state, card, bankingService) { showEditCard = false }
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
    val linkedExp = remember(state.expenseEntries, ccTx) {
        state.expenseEntries.firstOrNull { it.id == ccTx.linkedExpenseId || it.linkedCreditCardTransactionId == ccTx.id }
    }
    var amtStr by remember { mutableStateOf(ccTx.amount.toPlainString()) }
    var dtMillis by remember { mutableStateOf(ccTx.transactionDateMillis) }
    var desc by remember { mutableStateOf(ccTx.txDescription) }
    var merchant by remember { mutableStateOf(ccTx.merchant ?: "") }
    var refNo by remember { mutableStateOf(ccTx.referenceNumber ?: "") }
    var notes by remember { mutableStateOf(ccTx.notes ?: "") }
    var markAsExp by remember { mutableStateOf(ccTx.isMarkedAsExpense) }
    var expCatPk by remember { mutableStateOf(linkedExp?.expenseCategoryPk ?: state.expenseCategories.firstOrNull { !it.isArchived }?.pk) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit Card Entry") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(amtStr, { amtStr = it }, label = { Text("Amount (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                DatePickerRow("Date", dtMillis, { dtMillis = it })
                OutlinedTextField(desc, { desc = it }, label = { Text("Description") })
                OutlinedTextField(merchant, { merchant = it }, label = { Text("Merchant") })
                OutlinedTextField(refNo, { refNo = it }, label = { Text("Reference #") })
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                if (ccTx.transactionType.canLinkAsExpense) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Log as Expense", fontSize = 13.sp)
                        Switch(checked = markAsExp, onCheckedChange = { markAsExp = it })
                    }
                    if (markAsExp) {
                        val activeCats = state.expenseCategories.filter { !it.isArchived }
                        DropdownSelector("Category", expCatPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Uncategorized", listOf<ExpenseCategoryEntity?>(null) + activeCats, { it?.name ?: "Uncategorized" }) { expCatPk = it?.pk }
                    }
                }
                err?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = parseBigDec(amtStr) ?: BigDecimal.ZERO
                try {
                    bankingService.updateCreditCardTransaction(ccTx, card, card.displayTitle(), currentOutstanding, amt, dtMillis, desc, merchant, markAsExp, expCatPk, refNo, notes)
                    onDismiss()
                } catch (e: Exception) { err = e.message }
            }) { Text("Update") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { showDeleteConfirm = true }, colors = ButtonDefaults.textButtonColors(contentColor = AppTheme.Loss)) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Card Transaction") },
            text = { Text("Delete this credit card entry? Any linked expense or bill payment ledger entry will also be removed.") },
            confirmButton = {
                Button(
                    onClick = {
                        bankingService.deleteCreditCardTransaction(ccTx)
                        showDeleteConfirm = false
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Loss)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }
}

// MARK: - 5. Expenses Dashboard & Category Manager

@Composable
fun ExpensesDashboardScreen(state: PortfolioState, bankingService: BankingService) {
    LaunchedEffect(Unit) { bankingService.seedDefaultExpenseCategoriesIfNeeded() }

    val cal = remember { Calendar.getInstance() }
    val curYear = maxOf(BankingPortfolioIntegration.EXPENSE_TRACKING_START_YEAR, cal.get(Calendar.YEAR))
    val curMonth = cal.get(Calendar.MONTH) + 1
    val defaultMonth = if (curYear == BankingPortfolioIntegration.EXPENSE_TRACKING_START_YEAR && curMonth < 12) 12 else curMonth

    var periodType by remember { mutableStateOf(ExpensePeriodType.MONTHLY) }
    var selectedYear by remember { mutableStateOf(curYear) }
    var selectedMonth by remember { mutableStateOf(defaultMonth) }
    var decadeStartYear by remember { mutableStateOf(BankingPortfolioIntegration.EXPENSE_TRACKING_START_YEAR) }
    var selectedCategoryFilter by remember { mutableStateOf("All Categories") }
    var selectedSourceFilter by remember { mutableStateOf("All Sources") }
    var searchQuery by remember { mutableStateOf("") }

    var showAddExpense by remember { mutableStateOf(false) }
    var showCategories by remember { mutableStateOf(false) }
    var expenseToDelete by remember { mutableStateOf<ExpenseEntryEntity?>(null) }

    val availableYears = remember(state.expenseEntries) {
        val c = Calendar.getInstance()
        val dataYears = state.expenseEntries.map {
            c.timeInMillis = it.expenseDateMillis
            c.get(Calendar.YEAR)
        }.filter { it >= BankingPortfolioIntegration.EXPENSE_TRACKING_START_YEAR }
        (dataYears + BankingPortfolioIntegration.EXPENSE_TRACKING_START_YEAR + curYear).distinct().sortedDescending()
    }
    val availableMonths = remember(selectedYear) {
        if (selectedYear == BankingPortfolioIntegration.EXPENSE_TRACKING_START_YEAR) listOf(12) else (1..12).toList()
    }
    LaunchedEffect(selectedYear) {
        if (selectedMonth !in availableMonths) selectedMonth = availableMonths.first()
    }

    val periodEntries = remember(state.expenseEntries, state.expenseCategoriesByPk, periodType, selectedYear, selectedMonth, decadeStartYear, selectedCategoryFilter, selectedSourceFilter, searchQuery) {
        val base = when (periodType) {
            ExpensePeriodType.MONTHLY -> BankingPortfolioIntegration.monthlyExpenses(state.expenseEntries, selectedYear, selectedMonth)
            ExpensePeriodType.YEARLY -> BankingPortfolioIntegration.yearlyExpenses(state.expenseEntries, selectedYear)
            ExpensePeriodType.DECADELY -> BankingPortfolioIntegration.decadelyExpenses(state.expenseEntries, decadeStartYear)
        }
        val q = searchQuery.trim().lowercase()
        base.filter { exp ->
            val catName = exp.expenseCategoryPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Uncategorized"
            if (selectedCategoryFilter != "All Categories" && catName != selectedCategoryFilter) return@filter false
            if (selectedSourceFilter != "All Sources" && exp.paymentSource.rawValue != selectedSourceFilter) return@filter false
            if (q.isNotEmpty()) {
                val match = exp.title.lowercase().contains(q) ||
                    (exp.merchant?.lowercase()?.contains(q) == true) ||
                    catName.lowercase().contains(q) ||
                    (exp.notes?.lowercase()?.contains(q) == true)
                if (!match) return@filter false
            }
            true
        }
    }

    val totalSpend = remember(periodEntries) { BankingPortfolioIntegration.totalExpenseAmount(periodEntries) }
    val monthlySpend = remember(state.expenseEntries, selectedYear, selectedMonth) {
        BankingPortfolioIntegration.totalExpenseAmount(BankingPortfolioIntegration.monthlyExpenses(state.expenseEntries, selectedYear, selectedMonth))
    }
    val yearlySpend = remember(state.expenseEntries, selectedYear) {
        BankingPortfolioIntegration.totalExpenseAmount(BankingPortfolioIntegration.yearlyExpenses(state.expenseEntries, selectedYear))
    }
    val byCat = remember(periodEntries, state.expenseCategoriesByPk) {
        BankingPortfolioIntegration.expenseBreakdownByCategory(periodEntries, state.expenseCategoriesByPk)
    }
    val bySource = remember(periodEntries) {
        BankingPortfolioIntegration.expenseBreakdownBySource(periodEntries)
    }
    val monthNames = DateFormatSymbols(Locale.US).shortMonths
    val categoryNames = remember(state.expenseCategories) {
        listOf("All Categories") + state.expenseCategories.map { it.name } + listOf("Uncategorized")
    }
    val sourceNames = remember {
        listOf("All Sources") + ExpensePaymentSource.values().map { it.rawValue }
    }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("EXPENSES & SPEND ANALYTICS", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp, color = AppTheme.Warning)
                        Text("Tracking from Dec 2026", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { showCategories = true }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                            Text("Categories", fontSize = 11.sp)
                        }
                        Button(
                            onClick = { showAddExpense = true },
                            colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Warning),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) { Text("+ Add", fontSize = 11.sp) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                SegmentedControl(ExpensePeriodType.values().map { it.rawValue }, ExpensePeriodType.values().indexOf(periodType)) {
                    periodType = ExpensePeriodType.values()[it]
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (periodType == ExpensePeriodType.DECADELY) {
                        val decadeStarts = listOf(2026, 2036, 2046)
                        DropdownSelector("Decade", "$decadeStartYear–${decadeStartYear + 9}", decadeStarts, { "$it–${it + 9}" }, Modifier.weight(1f)) { decadeStartYear = it }
                    } else {
                        DropdownSelector("Year", "$selectedYear", availableYears, { "$it" }, Modifier.weight(1f)) { selectedYear = it }
                        if (periodType == ExpensePeriodType.MONTHLY) {
                            DropdownSelector("Month", monthNames[selectedMonth - 1], availableMonths, { monthNames[it - 1] }, Modifier.weight(1f)) { selectedMonth = it }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownSelector("Category", selectedCategoryFilter, categoryNames, { it }, Modifier.weight(1f)) { selectedCategoryFilter = it }
                    DropdownSelector("Source", selectedSourceFilter, sourceNames, { it }, Modifier.weight(1f)) { selectedSourceFilter = it }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Search merchant, title or notes...", fontSize = 12.sp) },
                    leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(16.dp)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        // KPI Cards (Hero Period Total + Monthly + Yearly avg)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppCard {
                    val periodLabel = when (periodType) {
                        ExpensePeriodType.MONTHLY -> "TOTAL SPEND (${monthNames[selectedMonth - 1].uppercase()} $selectedYear)"
                        ExpensePeriodType.YEARLY -> "TOTAL SPEND (YEAR $selectedYear)"
                        ExpensePeriodType.DECADELY -> "TOTAL SPEND (DECADE $decadeStartYear–${decadeStartYear + 9})"
                    }
                    Text(periodLabel, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(totalSpend.formattedINR(), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = AppTheme.Loss)
                    val topCat = byCat.firstOrNull()
                    Text(
                        "${periodEntries.size} expense(s)${topCat?.let { " • Top: ${it.categoryName} (${it.amount.formattedINRCompact()})" } ?: ""}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppCard(modifier = Modifier.weight(1f), contentPadding = PaddingValues(12.dp)) {
                        Text("MONTHLY SPEND", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(monthlySpend.formattedINR(), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.Warning)
                        Text("${monthNames[selectedMonth - 1]} $selectedYear", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    AppCard(modifier = Modifier.weight(1f), contentPadding = PaddingValues(12.dp)) {
                        Text("YEARLY SPEND ($selectedYear)", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(yearlySpend.formattedINR(), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                        val mCount = if (selectedYear == 2026) 1 else 12
                        Text("Avg: ${yearlySpend.divide(BigDecimal(mCount), 2, java.math.RoundingMode.HALF_UP).formattedINR()}/mo", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (periodType == ExpensePeriodType.YEARLY) {
            val series = BankingPortfolioIntegration.yearlyMonthlySpendSeries(state.expenseEntries, selectedYear)
            if (series.any { it.third > 0 }) {
                item {
                    AppCard {
                        Text("Monthly Spend Trend ($selectedYear)", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Spacer(Modifier.height(8.dp))
                        SimpleBarChartView(bars = series.map { it.second to it.third }, currencyCode = "INR", barColor = AppTheme.Warning)
                    }
                }
            }
        } else if (periodType == ExpensePeriodType.DECADELY) {
            val series = BankingPortfolioIntegration.decadelyYearlySpendSeries(state.expenseEntries, decadeStartYear)
            item {
                AppCard {
                    Text("Decadely Spend Trend ($decadeStartYear–${decadeStartYear + 9})", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    SimpleBarChartView(bars = series.map { it.second to it.third }, currencyCode = "INR", barColor = AppTheme.Loss)
                }
            }
        }

        if (byCat.isNotEmpty()) {
            item {
                AppCard {
                    Text("Spend by Expense Category", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(Modifier.height(8.dp))
                    PieChartView(slices = byCat.map { PieSlice(it.categoryName, it.amount.toDouble()) })
                    Spacer(Modifier.height(8.dp))
                    Divider()
                    Spacer(Modifier.height(6.dp))
                    byCat.forEach { item ->
                        val pct = if (totalSpend > BigDecimal.ZERO) (item.amount.toDouble() / totalSpend.toDouble()) * 100.0 else 0.0
                        val catObj = state.expenseCategories.firstOrNull { it.name == item.categoryName }
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(AppTheme.parseHexColor(item.colorHex)))
                                    Text("${item.categoryName} (${item.count})", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                }
                                Text("${pct.formatted1()}% • ${item.amount.formattedINR()}", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                            if (periodType == ExpensePeriodType.MONTHLY) {
                                val budget = catObj?.monthlyBudget
                                if (budget != null && budget > BigDecimal.ZERO) {
                                    val ratio = (item.amount.toDouble() / budget.toDouble()).toFloat().coerceIn(0f, 1f)
                                    val overBudget = item.amount > budget
                                    LinearProgressIndicator(
                                        progress = ratio,
                                        color = if (overBudget) AppTheme.Loss else AppTheme.Profit,
                                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape)
                                    )
                                    Text(
                                        "Budget: ${budget.formattedINR()}${if (overBudget) " (Over budget!)" else ""}",
                                        fontSize = 10.sp,
                                        color = if (overBudget) AppTheme.Loss else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        Divider()
                    }
                }
            }
        }

        if (bySource.isNotEmpty()) {
            item {
                AppCard {
                    Text("Spend by Payment Source", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Spacer(Modifier.height(6.dp))
                    bySource.forEach { (src, amt, cnt) ->
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(src.rawValue, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("$cnt tx • ${amt.formattedINR()}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        Divider()
                    }
                }
            }
        }

        item { Text("Expense Transactions (${periodEntries.size})", fontWeight = FontWeight.Bold, fontSize = 15.sp) }
        if (periodEntries.isEmpty()) {
            item {
                AppCard {
                    Text("No Expenses Recorded. Link any bank debit, Cash in Hand spend, or Credit Card transaction as an expense, or tap + Add above.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(periodEntries, key = { it.pk }) { exp ->
                val catObj = exp.expenseCategoryPk?.let { state.expenseCategoriesByPk[it] }
                val catName = catObj?.name ?: "Uncategorized"
                val catColor = catObj?.let { AppTheme.parseHexColor(it.colorHex) } ?: MaterialTheme.colorScheme.onSurfaceVariant
                AppCard(contentPadding = PaddingValues(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(catColor))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(exp.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                Text("${Formatters.formatDateAbbreviated(exp.expenseDateMillis)} • $catName • ${exp.sourceLabelSnapshot}${exp.merchant?.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(exp.amount.formattedINR(), fontWeight = FontWeight.Bold, color = AppTheme.Loss)
                            IconButton(onClick = { expenseToDelete = exp }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Default.DeleteOutline, null, tint = AppTheme.Loss, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddExpense) RecordExpenseDialog(state, bankingService) { showAddExpense = false }
    if (showCategories) ExpenseCategoriesDialog(state, bankingService) { showCategories = false }
    expenseToDelete?.let { exp ->
        AlertDialog(
            onDismissRequest = { expenseToDelete = null },
            title = { Text("Delete Expense") },
            text = { Text("Delete '${exp.title}' (${exp.amount.formattedINR()})?") },
            confirmButton = {
                Button(
                    onClick = {
                        bankingService.deleteExpenseEntry(exp)
                        expenseToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Loss)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { expenseToDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun RecordExpenseDialog(state: PortfolioState, bankingService: BankingService, onDismiss: () -> Unit) {
    var source by remember { mutableStateOf(ExpensePaymentSource.CASH_IN_HAND) }
    val activeBanks = remember(state.bankAccounts) { state.bankAccounts.filter { !it.isCashInHand && it.status == BankAccountStatus.ACTIVE } }
    val activeCats = remember(state.expenseCategories) { state.expenseCategories.filter { !it.isArchived } }
    var bankPk by remember { mutableStateOf(activeBanks.firstOrNull()?.pk) }
    var cardPk by remember { mutableStateOf(state.creditCards.firstOrNull()?.pk) }
    var expCatPk by remember { mutableStateOf(activeCats.firstOrNull()?.pk) }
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
                DropdownSelector("Expense Category", expCatPk?.let { state.expenseCategoriesByPk[it]?.name } ?: "Uncategorized", listOf<ExpenseCategoryEntity?>(null) + activeCats, { it?.name ?: "Uncategorized" }) { expCatPk = it?.pk }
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
    var catToDelete by remember { mutableStateOf<ExpenseCategoryEntity?>(null) }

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
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                                    Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(AppTheme.parseHexColor(ec.colorHex)))
                                    Column {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(ec.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                                            if (ec.isArchived) PillBadge("Archived", MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        ec.monthlyBudget?.let { Text("Budget: ${it.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                    }
                                }
                                Row {
                                    IconButton(onClick = { editingCat = ec }) { Icon(Icons.Default.Edit, null, modifier = Modifier.size(18.dp)) }
                                    IconButton(onClick = { catToDelete = ec }) { Icon(Icons.Default.DeleteOutline, null, tint = AppTheme.Loss, modifier = Modifier.size(18.dp)) }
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
        var iconName by remember { mutableStateOf(cat?.iconName ?: "tag.fill") }
        var colorHex by remember { mutableStateOf(cat?.colorHex ?: "0A84FF") }
        var budgetStr by remember { mutableStateOf(cat?.monthlyBudget?.toPlainString() ?: "") }
        var isArchived by remember { mutableStateOf(cat?.isArchived ?: false) }
        var notes by remember { mutableStateOf(cat?.notes ?: "") }
        val colorPresets = listOf("0A84FF", "30D158", "FF9F0A", "FF453A", "BF5AF2", "5E5CE6", "64D2FF", "FF375F")
        val iconPresets = listOf("tag.fill", "cart.fill", "fork.knife", "car.fill", "bolt.fill", "house.fill", "heart.fill", "airplane", "bag.fill")

        AlertDialog(
            onDismissRequest = { showNew = false; editingCat = null },
            title = { Text(if (cat == null) "New Expense Category" else "Edit Category") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Category Name *") }, singleLine = true)
                    Text("Color Swatch", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        colorPresets.forEach { hex ->
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(AppTheme.parseHexColor(hex))
                                    .clickable { colorHex = hex },
                                contentAlignment = Alignment.Center
                            ) {
                                if (colorHex.equals(hex, ignoreCase = true)) {
                                    Icon(Icons.Default.Check, null, tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                    OutlinedTextField(colorHex, { colorHex = it }, label = { Text("Color Hex (e.g. 0A84FF)") }, singleLine = true)
                    DropdownSelector("Icon Identifier", iconName, iconPresets, { it }) { iconName = it }
                    OutlinedTextField(budgetStr, { budgetStr = it }, label = { Text("Monthly Budget (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    if (cat != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text("Archived", fontSize = 13.sp)
                            Switch(checked = isArchived, onCheckedChange = { isArchived = it })
                        }
                    }
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (cat == null) bankingService.createExpenseCategory(name, iconName, colorHex, parseBigDec(budgetStr), notes.ifBlank { null })
                    else bankingService.updateExpenseCategory(cat.pk, name, iconName, colorHex, parseBigDec(budgetStr), isArchived, notes.ifBlank { null })
                    showNew = false; editingCat = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showNew = false; editingCat = null }) { Text("Cancel") } }
        )
    }

    catToDelete?.let { ec ->
        AlertDialog(
            onDismissRequest = { catToDelete = null },
            title = { Text("Delete Category") },
            text = { Text("Delete '${ec.name}'? Existing expenses will remain Uncategorized.") },
            confirmButton = {
                Button(
                    onClick = { bankingService.deleteExpenseCategory(ec.pk); catToDelete = null },
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Loss)
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { catToDelete = null }) { Text("Cancel") } }
        )
    }
}

// MARK: - 6. Interest Income & Bank Transactions Ledger & Diagnostics

@Composable
private fun BankInterestIncomeView(state: PortfolioState, bankingService: BankingService) {
    var selectedFY by remember { mutableStateOf("All FYs") }
    var selectedTypeFilter by remember { mutableStateOf("All Types") }
    var showAddInterest by remember { mutableStateOf(false) }
    var alertMessage by remember { mutableStateOf<String?>(null) }

    val validEntries = remember(state.passiveIncomeEntries, state.bankAccounts, state.bankTransactions) {
        BankingPortfolioIntegration.validPassiveIncomeEntries(state)
    }
    val fYs = remember(validEntries) {
        listOf("All FYs") + validEntries.map { it.financialYear }.filter { it.isNotEmpty() }.distinct().sortedDescending()
    }
    val filtered = remember(validEntries, selectedFY, selectedTypeFilter) {
        validEntries.filter { entry ->
            if (selectedFY != "All FYs" && entry.financialYear != selectedFY) return@filter false
            if (selectedTypeFilter == "Savings Interest" && entry.incomeType.categoryBucket != "Bank Savings Interest") return@filter false
            if (selectedTypeFilter == "FD Interest" && entry.incomeType.categoryBucket != "FD Interest") return@filter false
            true
        }.sortedByDescending { it.creditDateMillis }
    }
    val pendingPayouts = remember(state.fixedDeposits, state.fdInterestTransactions) {
        BankingPortfolioIntegration.pendingScheduledPayouts(state)
    }
    val gross = filtered.fold(BigDecimal.ZERO) { a, e -> a.add(e.grossAmount) }
    val tds = filtered.fold(BigDecimal.ZERO) { a, e -> a.add(e.tdsAmount) }
    val net = filtered.fold(BigDecimal.ZERO) { a, e -> a.add(e.netAmount) }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            AppCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                    Column {
                        Text("BANK INTEREST INCOME", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                        Text(gross.formattedINR(), fontWeight = FontWeight.Bold, fontSize = 24.sp, color = AppTheme.Profit)
                    }
                    Button(onClick = { showAddInterest = true }, enabled = state.bankAccounts.isNotEmpty()) { Text("+ Add Interest") }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column { Text("TDS Deducted", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(tds.formattedINR(), fontWeight = FontWeight.SemiBold, color = AppTheme.Warning) }
                    Column(horizontalAlignment = Alignment.End) { Text("Net Credited", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant); Text(net.formattedINR(), fontWeight = FontWeight.Bold) }
                }
                Spacer(Modifier.height(8.dp))
                Divider()
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownSelector("Financial Year", selectedFY, fYs, { it }, Modifier.weight(1f)) { selectedFY = it }
                    DropdownSelector("Income Type", selectedTypeFilter, listOf("All Types", "Savings Interest", "FD Interest"), { it }, Modifier.weight(1f)) { selectedTypeFilter = it }
                }
            }
        }
        if (pendingPayouts.isNotEmpty()) {
            item {
                AppCard(containerColor = AppTheme.Warning.copy(alpha = 0.08f)) {
                    Text("Due Scheduled FD Interest Payouts (${pendingPayouts.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = AppTheme.Warning)
                    Spacer(Modifier.height(6.dp))
                    pendingPayouts.forEach { (fd, sched) ->
                        val acct = fd.bankAccountPk?.let { state.bankAccountsByPk[it] }
                        val bankName = acct?.let { state.bankNameFor(it) } ?: "Bank"
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(fd.displayName(bankName), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text("Due ${Formatters.formatDateAbbreviated(sched.dueDateMillis)} • ${sched.projectedGrossAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Button(onClick = {
                                try {
                                    bankingService.recordFDInterestPayout(fd, acct, bankName, state.interestTransactionsForFD(fd.pk), sched.projectedGrossAmount, BigDecimal.ZERO, sched.dueDateMillis, true, sched.periodKey, isAutoGenerated = true)
                                    alertMessage = "Credited ${sched.projectedGrossAmount.formattedINR()} to ${acct?.let { state.displayTitleFor(it) } ?: "bank account"}."
                                } catch (e: Exception) {
                                    alertMessage = e.message ?: "Unable to record payout."
                                }
                            }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("Credit", fontSize = 11.sp) }
                        }
                    }
                }
            }
        }
        if (filtered.isEmpty()) {
            item {
                AppCard {
                    Text("No bank or FD interest entries found for this filter.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(filtered, key = { it.pk }) { entry ->
                AppCard(contentPadding = PaddingValues(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${entry.bankName} – ${entry.incomeType.rawValue}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text("${Formatters.formatDateAbbreviated(entry.creditDateMillis)} • FY ${entry.financialYear} • Gross: ${entry.grossAmount.formattedINR()} • TDS: ${entry.tdsAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("+${entry.netAmount.formattedINR()}", color = AppTheme.Profit, fontWeight = FontWeight.Bold)
                    }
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
        var notes by remember { mutableStateOf("") }
        var intErr by remember { mutableStateOf<String?>(null) }

        val gVal = parseBigDec(grossStr) ?: BigDecimal.ZERO
        val tVal = parseBigDec(tdsStr) ?: BigDecimal.ZERO
        val netPreview = maxOf(BigDecimal.ZERO, gVal.subtract(minOf(tVal, gVal)))

        AlertDialog(
            onDismissRequest = { showAddInterest = false },
            title = { Text("Record Savings Bank Interest") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownSelector("Bank Account", acctPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Select", activeBanks, { state.displayTitleFor(it) }) { acctPk = it.pk }
                    OutlinedTextField(grossStr, { grossStr = it }, label = { Text("Gross Interest (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    OutlinedTextField(tdsStr, { tdsStr = it }, label = { Text("TDS Deducted (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    if (gVal > BigDecimal.ZERO) {
                        Text("Net Interest Credited: ${netPreview.formattedINR()}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Profit)
                    }
                    DatePickerRow("Credit Date", dtMillis, { dtMillis = it })
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                    intErr?.let { Text(it, color = AppTheme.Loss, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val acct = acctPk?.let { state.bankAccountsByPk[it] } ?: return@Button
                    if (gVal <= BigDecimal.ZERO) { intErr = "Enter positive gross interest"; return@Button }
                    try {
                        bankingService.recordSavingsInterest(acct, state.displayTitleFor(acct), state.bankNameFor(acct), gVal, tVal, dtMillis, notes = notes.ifBlank { null })
                        showAddInterest = false
                    } catch (e: Exception) { intErr = e.message }
                }) { Text("Record") }
            },
            dismissButton = { TextButton(onClick = { showAddInterest = false }) { Text("Cancel") } }
        )
    }
    alertMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { alertMessage = null },
            title = { Text("Interest Payout") },
            text = { Text(msg) },
            confirmButton = { Button(onClick = { alertMessage = null }) { Text("OK") } }
        )
    }
}

@Composable
private fun BankTransactionLedgerView(state: PortfolioState, bankingService: BankingService) {
    var search by remember { mutableStateOf("") }
    var selectedAccountPk by remember { mutableStateOf<Long?>(null) }
    var selectedTypeFilter by remember { mutableStateOf<BankTransactionType?>(null) }
    var txToEdit by remember { mutableStateOf<BankTransactionEntity?>(null) }

    val filtered = remember(state.bankTransactions, search, selectedAccountPk, selectedTypeFilter) {
        val q = search.trim().lowercase()
        state.bankTransactions.filter { tx ->
            if (selectedAccountPk != null && tx.accountPk != selectedAccountPk) return@filter false
            if (selectedTypeFilter != null && tx.transactionType != selectedTypeFilter) return@filter false
            if (q.isEmpty()) true
            else tx.txDescription.lowercase().contains(q) ||
                tx.transactionType.rawValue.lowercase().contains(q) ||
                (tx.referenceNumber?.lowercase()?.contains(q) == true)
        }.sortedByDescending { it.transactionDateMillis }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            search,
            { search = it },
            label = { Text("Search bank ledger...") },
            leadingIcon = { Icon(Icons.Default.Search, null, modifier = Modifier.size(18.dp)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DropdownSelector(
                "Account",
                selectedAccountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "All Accounts",
                listOf<BankAccountEntity?>(null) + state.bankAccounts,
                { it?.let { a -> state.displayTitleFor(a) } ?: "All Accounts" },
                Modifier.weight(1f)
            ) { selectedAccountPk = it?.pk }
            DropdownSelector(
                "Type",
                selectedTypeFilter?.rawValue ?: "All Types",
                listOf<BankTransactionType?>(null) + BankTransactionType.values().toList(),
                { it?.rawValue ?: "All Types" },
                Modifier.weight(1f)
            ) { selectedTypeFilter = it }
        }
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(filtered, key = { it.pk }) { tx ->
                val isCredit = tx.entrySide == LedgerEntrySide.CREDIT
                val acctName = tx.accountPk?.let { state.bankAccountsByPk[it]?.let { a -> state.displayTitleFor(a) } } ?: "Account"
                AppCard(modifier = Modifier.clickable { txToEdit = tx }, contentPadding = PaddingValues(12.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tx.txDescription.ifBlank { tx.transactionType.rawValue }, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("$acctName • ${tx.transactionType.rawValue} • ${Formatters.formatDateAbbreviated(tx.transactionDateMillis)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${if (isCredit) "+" else "-"}${tx.amount.formattedINR()}", color = if (isCredit) AppTheme.Profit else AppTheme.Loss, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    txToEdit?.let { EditBankTransactionDialog(state, it, bankingService) { txToEdit = null } }
}

@Composable
private fun BankingDiagnosticsDialog(onDismiss: () -> Unit) {
    var runSeq by remember { mutableStateOf(0) }
    val bankingReports = remember(runSeq) { BankingModuleTests.runAllTests() }
    val cmpReports = remember(runSeq) { CmpAutoUpdaterTests.runAllTests() }
    val bPassed = bankingReports.count { it.passed }
    val cPassed = cmpReports.count { it.passed }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Diagnostics (${bPassed + cPassed}/${bankingReports.size + cmpReports.size} Passed)") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Banking & Portfolio Integration ($bPassed/${bankingReports.size} Passed)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = AppTheme.Accent)
                bankingReports.forEach { rep ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (rep.passed) Icons.Default.CheckCircle else Icons.Default.Error, null, tint = if (rep.passed) AppTheme.Profit else AppTheme.Loss, modifier = Modifier.size(16.dp))
                        Column {
                            Text(rep.name, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(rep.message, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Divider()
                Text("CMP Auto Updater Suite ($cPassed/${cmpReports.size} Passed)", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = AppTheme.AccentSecondary)
                cmpReports.forEach { rep ->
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
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { runSeq++ }) { Text("Re-run Tests") }
                Button(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}
