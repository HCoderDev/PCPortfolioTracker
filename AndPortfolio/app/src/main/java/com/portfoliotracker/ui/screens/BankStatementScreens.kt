package com.portfoliotracker.ui.screens

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.portfoliotracker.data.*
import com.portfoliotracker.domain.*
import com.portfoliotracker.domain.Formatters.formattedINR
import com.portfoliotracker.domain.Formatters.rounded
import com.portfoliotracker.ui.components.AndroidFileShare
import com.portfoliotracker.ui.components.DatePickerRow
import com.portfoliotracker.ui.components.DropdownSelector
import com.portfoliotracker.ui.components.SegmentedControl
import com.portfoliotracker.ui.theme.AppCard
import com.portfoliotracker.ui.theme.AppTheme
import com.portfoliotracker.ui.theme.PillBadge
import java.io.File
import java.math.BigDecimal
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale
import java.util.UUID

private fun resolveDisplayName(context: android.content.Context, uri: Uri): String {
    var name = "statement.csv"
    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (idx >= 0 && cursor.moveToFirst()) {
            name = cursor.getString(idx) ?: name
        }
    }
    return name
}

private enum class BankImportStep(val stepNum: Int, val label: String) {
    SOURCE(1, "Prompt & File"),
    MAP_COLUMNS(2, "Map Columns"),
    REVIEW(3, "Review & Import")
}

// MARK: - Bank Statement Import & LLM Wizard Screen

@Composable
fun BankStatementImportScreen(
    initialAccountPk: Long?,
    state: PortfolioState,
    bankingService: BankingService,
    onDone: () -> Unit = {}
) {
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    val eligibleAccounts = remember(state.bankAccounts) {
        val nonCash = state.bankAccounts.filter { !it.isCashInHand && it.status != BankAccountStatus.ARCHIVED }
        nonCash.ifEmpty { state.bankAccounts.filter { it.status != BankAccountStatus.ARCHIVED } }
    }

    var selectedAccountPk by remember(eligibleAccounts, initialAccountPk) {
        mutableStateOf(
            initialAccountPk?.takeIf { pk -> eligibleAccounts.any { it.pk == pk } }
                ?: eligibleAccounts.firstOrNull()?.pk
        )
    }
    val selectedAccount = selectedAccountPk?.let { state.bankAccountsByPk[it] }
    val selectedBankName = selectedAccount?.let { state.bankNameFor(it) } ?: "Bank"
    val otherAccounts = remember(state.bankAccounts, selectedAccountPk) {
        state.bankAccounts.filter { it.pk != selectedAccountPk && it.status != BankAccountStatus.ARCHIVED }
    }
    val bankAccountsById = remember(state.bankAccounts) {
        state.bankAccounts.associateBy { it.id }
    }
    val existingTxs = remember(selectedAccountPk, state.bankTransactions) {
        selectedAccountPk?.let { state.transactionsForBankAccount(it) } ?: emptyList()
    }
    val currentBalance = remember(selectedAccount, existingTxs) {
        if (selectedAccount != null) BankingCalculator.accountBalance(selectedAccount, existingTxs)
        else BigDecimal.ZERO
    }

    var currentStep by remember { mutableStateOf(BankImportStep.SOURCE) }

    // Prompt generator date range (defaults to Last 1 Month)
    val defaultEnd = remember { Formatters.startOfDayMillis(System.currentTimeMillis()) }
    val defaultStart = remember {
        Calendar.getInstance().apply {
            timeInMillis = defaultEnd
            add(Calendar.MONTH, -1)
        }.timeInMillis
    }
    var promptStartMillis by remember { mutableStateOf(defaultStart) }
    var promptEndMillis by remember { mutableStateOf(defaultEnd) }
    var showPromptPreview by remember { mutableStateOf(false) }

    // File & Grid state
    var fileName by remember { mutableStateOf<String?>(null) }
    var fileBytes by remember { mutableStateOf<ByteArray?>(null) }
    var sheetNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedSheet by remember { mutableStateOf<String?>(null) }
    var grid by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    var headerOffset by remember { mutableStateOf(0) }
    var pastedCsvText by remember { mutableStateOf("") }
    var showPasteBox by remember { mutableStateOf(false) }
    var parseError by remember { mutableStateOf<String?>(null) }

    // Mapping state
    var columnMapping by remember { mutableStateOf<Map<Int, BankImportField>>(emptyMap()) }
    var rawTypeOverrides by remember { mutableStateOf<Map<String, BankTransactionType>>(emptyMap()) }

    // Review state
    var parsedRows by remember { mutableStateOf<List<ParsedBankImportRow>>(emptyList()) }
    var hideDuplicates by remember { mutableStateOf(false) }
    var editingRow by remember { mutableStateOf<ParsedBankImportRow?>(null) }
    var editingStartAsTransfer by remember { mutableStateOf(false) }
    var showConfirmDialog by remember { mutableStateOf(false) }
    var importError by remember { mutableStateOf<String?>(null) }
    var postImportReport by remember { mutableStateOf<BankPostImportReport?>(null) }

    fun applyParsedGrid(result: BankStatementParseResult) {
        sheetNames = result.sheetNames
        selectedSheet = result.selectedSheet
        grid = result.grid
        val detectedOffset = BankStatementImportEngine.detectInitialHeaderOffset(result.grid)
        headerOffset = detectedOffset
        val hdrRow = result.grid.getOrNull(detectedOffset) ?: emptyList()
        columnMapping = BankStatementImportEngine.autoDetectColumns(hdrRow)
        rawTypeOverrides = emptyMap()
        parseError = if (result.grid.isEmpty()) "No rows found in the selected statement." else null
    }

    val openStatementLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val name = resolveDisplayName(context, uri)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Unable to read selected file.")
            fileName = name
            fileBytes = bytes
            applyParsedGrid(BankStatementImportEngine.parseStatementFile(name, bytes, null))
        }.onFailure { err ->
            parseError = err.message ?: "Failed to parse statement file."
        }
    }

    val saveSampleCsvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(BankStatementImportEngine.sampleCSV().toByteArray())
            }
            Toast.makeText(context, "Sample CSV saved", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(context, "Save failed: ${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun recomputeColumnMappingsForOffset(newOffset: Int) {
        headerOffset = newOffset
        val hdrRow = grid.getOrNull(newOffset) ?: emptyList()
        columnMapping = BankStatementImportEngine.autoDetectColumns(hdrRow)
    }

    fun runParseAndDedup() {
        val built = BankStatementImportEngine.buildParsedRows(
            grid = grid,
            headerOffset = headerOffset,
            columnMapping = columnMapping,
            rawTypeOverrides = rawTypeOverrides,
            existingTransactions = existingTxs
        ).map { item ->
            if (item.isValid && item.transactionType.isTransfer) {
                val inferredCp = BankStatementImportEngine.inferCounterpartyAccount(
                    description = item.descriptionText,
                    notes = item.notes,
                    currentAccountId = selectedAccount?.id,
                    otherAccounts = otherAccounts,
                    institutionsByPk = state.institutionsByPk
                )
                if (inferredCp != null) {
                    val matches = BankStatementImportEngine.findMatchingUnlinkedCounterpartyTransactions(
                        item,
                        state.transactionsForBankAccount(inferredCp.pk)
                    )
                    if (matches.isNotEmpty()) {
                        return@map item.copy(
                            counterpartyAccountId = inferredCp.id,
                            linkedCounterpartyTransactionId = matches.first().id
                        )
                    }
                }
            }
            item
        }
        parsedRows = built
        currentStep = BankImportStep.REVIEW
    }

    if (eligibleAccounts.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            AppCard {
                Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No Active Bank Accounts", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("Create a Savings or Current bank account first before importing statements.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        // Account Selector & Step Indicator
        item {
            AppCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DropdownSelector(
                        label = "Target Bank Account",
                        selectedLabel = selectedAccount?.let { "${state.displayTitleFor(it)} (${currentBalance.formattedINR()})" } ?: "Select Account",
                        options = eligibleAccounts.map { acc ->
                            val bal = BankingCalculator.accountBalance(acc, state.transactionsForBankAccount(acc.pk))
                            "${state.displayTitleFor(acc)} (${bal.formattedINR()})" to acc.pk
                        },
                        onSelect = { pk ->
                            selectedAccountPk = pk
                            postImportReport = null
                            if (currentStep == BankImportStep.REVIEW && grid.isNotEmpty()) {
                                val nextExisting = state.transactionsForBankAccount(pk)
                                parsedRows = BankStatementImportEngine.detectDuplicates(parsedRows, nextExisting)
                            }
                        }
                    )

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        BankImportStep.values().forEach { step ->
                            val active = step == currentStep
                            val completed = step.stepNum < currentStep.stepNum
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                                color = when {
                                    active -> AppTheme.Accent
                                    completed -> AppTheme.Profit.copy(alpha = 0.16f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                                }
                            ) {
                                Text(
                                    text = "${step.stepNum}. ${step.label}",
                                    fontSize = 11.sp,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = when {
                                        active -> Color.White
                                        completed -> AppTheme.Profit
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Post-import report card (if import succeeded)
        val report = postImportReport
        if (report != null) {
            item {
                AppCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = AppTheme.Profit)
                            Text("Import Complete", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = AppTheme.Profit)
                        }
                        Text(
                            buildString {
                                append("Imported ${report.totalImportedCount} transactions into ${report.accountName} (${report.skippedDuplicateCount} skipped/duplicates).")
                                if (report.pairedTransferCount > 0) {
                                    append(" Includes ${report.pairedTransferCount} paired inter-bank transfer(s).")
                                }
                            },
                            fontSize = 13.sp
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Credits (${report.creditCount})", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(report.totalCreditAmount.formattedINR(), fontWeight = FontWeight.Bold, color = AppTheme.Profit, fontFamily = FontFamily.Monospace)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Debits (${report.debitCount})", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(report.totalDebitAmount.formattedINR(), fontWeight = FontWeight.Bold, color = AppTheme.Loss, fontFamily = FontFamily.Monospace)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("New Balance", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(report.updatedAccountBalance.formattedINR(), fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            }
                        }
                        if (report.typeTotals.isNotEmpty()) {
                            HorizontalDivider()
                            report.typeTotals.entries.sortedByDescending { it.value }.forEach { (typeName, total) ->
                                val cnt = report.typeCounts[typeName] ?: 0
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("$typeName ($cnt)", fontSize = 12.sp)
                                    Text(total.formattedINR(), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    runCatching { bankingService.unlinkExistingTransferLinks(report.linkedExistingTransfers) }
                                    report.insertedTransactionIds.forEach { txId ->
                                        runCatching { bankingService.deleteBankTransactionById(txId) }
                                    }
                                    postImportReport = null
                                    Toast.makeText(context, "Imported transactions undone", Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppTheme.Loss)
                            ) {
                                Icon(Icons.Default.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Undo Import")
                            }
                            Button(onClick = onDone, modifier = Modifier.weight(1f)) {
                                Text("Done")
                            }
                        }
                    }
                }
            }
        }

        // STEP 1: SOURCE & LLM PROMPT
        if (currentStep == BankImportStep.SOURCE) {
            item {
                AppCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Step 1A: Copy Tailored Prompt for LLM (Optional)", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text(
                            "Paste your bank PDF/text statement + this prompt into ChatGPT, Claude, or Gemini to convert any statement into PortfolioTracker's clean 8-column CSV format.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DatePickerRow("From", promptStartMillis, { promptStartMillis = it }, modifier = Modifier.weight(1f))
                            DatePickerRow("To", promptEndMillis, { promptEndMillis = it }, modifier = Modifier.weight(1f))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val latest = existingTxs.maxOfOrNull { it.transactionDateMillis }
                                    if (latest != null) promptStartMillis = Formatters.startOfDayMillis(latest)
                                    promptEndMillis = Formatters.startOfDayMillis(System.currentTimeMillis())
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("Since Last Tx", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    val end = Formatters.startOfDayMillis(System.currentTimeMillis())
                                    promptEndMillis = end
                                    promptStartMillis = Calendar.getInstance().apply { timeInMillis = end; add(Calendar.MONTH, -1) }.timeInMillis
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("Last 1M", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    val end = Formatters.startOfDayMillis(System.currentTimeMillis())
                                    promptEndMillis = end
                                    promptStartMillis = Calendar.getInstance().apply { timeInMillis = end; add(Calendar.MONTH, -3) }.timeInMillis
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("Last 3M", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    val now = System.currentTimeMillis()
                                    val fyStartYear = BankingCalculator.indianFYStartYear(now)
                                    val range = BankStatementExportEngine.yearDateRange(fyStartYear, BankYearlyBasis.FINANCIAL_YEAR)
                                    promptStartMillis = range.startMillis
                                    promptEndMillis = minOf(range.endMillis, Formatters.startOfDayMillis(now))
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("Current FY", fontSize = 11.sp) }
                        }

                        val promptText = remember(selectedAccount, selectedBankName, promptStartMillis, promptEndMillis, existingTxs) {
                            selectedAccount?.let {
                                BankStatementImportEngine.generateLLMPrompt(it, selectedBankName, promptStartMillis, promptEndMillis, existingTxs)
                            } ?: ""
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    clipboard.setText(AnnotatedString(promptText))
                                    Toast.makeText(context, "LLM Prompt copied to clipboard", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy Prompt", fontSize = 13.sp)
                            }
                            OutlinedButton(onClick = { showPromptPreview = !showPromptPreview }) {
                                Text(if (showPromptPreview) "Hide" else "Preview", fontSize = 13.sp)
                            }
                        }

                        if (showPromptPreview && promptText.isNotEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp)
                            ) {
                                Text(
                                    text = promptText,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            item {
                AppCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Step 1B: Upload CSV / Excel Statement", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    openStatementLauncher.launch(
                                        arrayOf(
                                            "text/*",
                                            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                                            "application/vnd.ms-excel",
                                            "*/*"
                                        )
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Choose File", fontSize = 13.sp)
                            }
                            OutlinedButton(onClick = { showPasteBox = !showPasteBox }) {
                                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Paste CSV", fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { saveSampleCsvLauncher.launch("PortfolioTracker_Bank_Sample.csv") }
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }

                        if (showPasteBox) {
                            OutlinedTextField(
                                value = pastedCsvText,
                                onValueChange = { pastedCsvText = it },
                                label = { Text("Paste CSV lines (starting with Date,Type,...)") },
                                modifier = Modifier.fillMaxWidth().height(120.dp),
                                textStyle = LocalTextStyle.current.copy(fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                            )
                            Button(
                                onClick = {
                                    val clean = pastedCsvText.trim()
                                    if (clean.isEmpty()) return@Button
                                    fileName = "Pasted_Statement.csv"
                                    val bytes = clean.toByteArray()
                                    fileBytes = bytes
                                    applyParsedGrid(BankStatementImportEngine.parseStatementFile("Pasted_Statement.csv", bytes, null))
                                    showPasteBox = false
                                }
                            ) { Text("Load Pasted CSV") }
                        }

                        if (fileName != null) {
                            Text("Loaded: $fileName (${grid.size} rows)", fontSize = 12.sp, color = AppTheme.Profit, fontWeight = FontWeight.SemiBold)
                        }
                        if (parseError != null) {
                            Text(parseError!!, fontSize = 12.sp, color = AppTheme.Loss)
                        }

                        if (sheetNames.size > 1 && fileBytes != null && fileName != null) {
                            DropdownSelector(
                                label = "Excel Worksheet",
                                selectedLabel = selectedSheet ?: sheetNames.first(),
                                options = sheetNames.map { it to it },
                                onSelect = { sheet ->
                                    selectedSheet = sheet
                                    applyParsedGrid(BankStatementImportEngine.parseStatementFile(fileName!!, fileBytes!!, sheet))
                                }
                            )
                        }

                        if (grid.isNotEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Header Row: Row ${headerOffset + 1}", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedButton(
                                        onClick = { if (headerOffset > 0) recomputeColumnMappingsForOffset(headerOffset - 1) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                    ) { Text("-") }
                                    OutlinedButton(
                                        onClick = { if (headerOffset + 1 < grid.size) recomputeColumnMappingsForOffset(headerOffset + 1) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                    ) { Text("+") }
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                grid.take(12).forEachIndexed { rIdx, row ->
                                    val isHdr = rIdx == headerOffset
                                    Row(
                                        modifier = Modifier
                                            .background(if (isHdr) AppTheme.Accent.copy(alpha = 0.18f) else Color.Transparent, RoundedCornerShape(4.dp))
                                            .padding(vertical = 2.dp, horizontal = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "R${rIdx + 1}",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isHdr) AppTheme.Accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.width(34.dp)
                                        )
                                        row.take(8).forEach { cell ->
                                            Text(
                                                text = cell.ifEmpty { "—" },
                                                fontSize = 11.sp,
                                                fontWeight = if (isHdr) FontWeight.Bold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.width(105.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Button(
                                onClick = { currentStep = BankImportStep.MAP_COLUMNS },
                                enabled = grid.size > headerOffset + 1,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Next: Map Columns")
                                Spacer(Modifier.width(6.dp))
                                Icon(Icons.Default.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        // STEP 2: MAP COLUMNS & RAW TYPE OVERRIDES
        if (currentStep == BankImportStep.MAP_COLUMNS) {
            val headerRow = grid.getOrNull(headerOffset) ?: emptyList()
            val sampleRow = grid.getOrNull(headerOffset + 1) ?: emptyList()
            val uniqueRawTypes = BankStatementImportEngine.collectUniqueRawTypes(grid, headerOffset, columnMapping)
            val hasDate = columnMapping.values.contains(BankImportField.DATE)
            val hasAnyAmt = columnMapping.values.any {
                it == BankImportField.AMOUNT || it == BankImportField.CREDIT_AMOUNT || it == BankImportField.DEBIT_AMOUNT
            }

            item {
                AppCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Step 2: Map File Columns", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        if (!hasDate || !hasAnyAmt) {
                            Text("Map at least Date and one Amount / Credit / Debit column.", fontSize = 12.sp, color = AppTheme.Warning)
                        }
                        headerRow.forEachIndexed { idx, colTitle ->
                            val currentField = columnMapping[idx] ?: BankImportField.IGNORE
                            val sampleVal = sampleRow.getOrNull(idx).orEmpty()
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                DropdownSelector(
                                    label = "Col ${idx + 1}: ${colTitle.ifBlank { "(blank)" }}${if (sampleVal.isNotBlank()) " — e.g. \"$sampleVal\"" else ""}",
                                    selectedLabel = currentField.rawValue,
                                    options = BankImportField.values().map { it.rawValue to it },
                                    onSelect = { chosen ->
                                        val next = columnMapping.toMutableMap()
                                        if (chosen == BankImportField.IGNORE) next.remove(idx) else next[idx] = chosen
                                        columnMapping = next
                                    }
                                )
                            }
                        }

                        if (uniqueRawTypes.isNotEmpty()) {
                            HorizontalDivider()
                            Text("Raw Transaction Type Overrides", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            uniqueRawTypes.forEach { rawLabel ->
                                val resolved = rawTypeOverrides[rawLabel]
                                    ?: BankStatementImportEngine.inferTransactionType(rawLabel, "", null)
                                DropdownSelector(
                                    label = "Raw value: \"$rawLabel\"",
                                    selectedLabel = resolved.rawValue,
                                    options = BankTransactionType.values()
                                        .filter { it != BankTransactionType.OPENING_BALANCE && it != BankTransactionType.FD_RENEWAL }
                                        .map { "${it.rawValue} (${it.defaultSide.rawValue})" to it },
                                    onSelect = { chosenType ->
                                        rawTypeOverrides = rawTypeOverrides + (rawLabel to chosenType)
                                    }
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { currentStep = BankImportStep.SOURCE }) {
                                Text("Back")
                            }
                            Button(
                                onClick = { runParseAndDedup() },
                                enabled = hasDate && hasAnyAmt,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Parse & Check Duplicates")
                                Spacer(Modifier.width(6.dp))
                                Icon(Icons.Default.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        // STEP 3: REVIEW & IMPORT
        if (currentStep == BankImportStep.REVIEW) {
            val newCount = parsedRows.count { it.isValid && !it.duplicateStatus.isDuplicate }
            val dupCount = parsedRows.count { it.duplicateStatus.isDuplicate }
            val invalidCount = parsedRows.count { !it.isValid }
            val selectedValid = parsedRows.filter { it.isSelected && it.isValid }
            val selCredits = selectedValid.filter { it.entrySide == LedgerEntrySide.CREDIT }.fold(BigDecimal.ZERO) { acc, r ->
                val amt = r.amount ?: BigDecimal.ZERO
                val eff = if (r.transactionType == BankTransactionType.INTEREST_CREDIT || r.transactionType == BankTransactionType.FD_INTEREST_PAYOUT) {
                    maxOf(BigDecimal.ZERO, amt.subtract(r.tdsAmount))
                } else amt
                acc.add(eff)
            }
            val selDebits = selectedValid.filter { it.entrySide == LedgerEntrySide.DEBIT }.fold(BigDecimal.ZERO) { acc, r ->
                acc.add(r.amount ?: BigDecimal.ZERO)
            }

            item {
                AppCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Step 3: Review & Confirm Import", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PillBadge("TOTAL ${parsedRows.size}", AppTheme.Accent)
                            PillBadge("NEW $newCount", AppTheme.Profit)
                            PillBadge("DUPS $dupCount", AppTheme.Warning)
                            if (invalidCount > 0) PillBadge("INVALID $invalidCount", AppTheme.Loss)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Selected: ${selectedValid.size} rows", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Net: ${(selCredits.subtract(selDebits)).formattedINR()}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = if (selCredits >= selDebits) AppTheme.Profit else AppTheme.Loss
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    parsedRows = parsedRows.map { it.copy(isSelected = it.isValid && !it.duplicateStatus.isDuplicate) }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("Select All New", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = {
                                    parsedRows = parsedRows.map { if (it.duplicateStatus.isDuplicate) it.copy(isSelected = false) else it }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("Deselect Dups", fontSize = 11.sp) }
                            OutlinedButton(
                                onClick = { parsedRows = parsedRows.map { it.copy(isSelected = false) } },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) { Text("Deselect All", fontSize = 11.sp) }
                            FilterChip(
                                selected = hideDuplicates,
                                onClick = { hideDuplicates = !hideDuplicates },
                                label = { Text("Hide Dups", fontSize = 11.sp) }
                            )
                        }
                        if (importError != null) {
                            Text(importError!!, fontSize = 12.sp, color = AppTheme.Loss)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { currentStep = BankImportStep.MAP_COLUMNS }) { Text("Back") }
                            Button(
                                onClick = { showConfirmDialog = true },
                                enabled = selectedValid.isNotEmpty() && selectedAccount != null,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Confirm & Import (${selectedValid.size})")
                            }
                        }
                    }
                }
            }

            val visibleRows = if (hideDuplicates) parsedRows.filter { !it.duplicateStatus.isDuplicate } else parsedRows
            items(visibleRows, key = { it.id }) { row ->
                val dupColor = when (row.duplicateStatus) {
                    BankDuplicateStatus.None -> AppTheme.Profit
                    is BankDuplicateStatus.ReferenceMatch, is BankDuplicateStatus.Exact -> AppTheme.Warning
                    is BankDuplicateStatus.FuzzyDateShift -> Color(0xFFFF9800)
                    is BankDuplicateStatus.InFileDuplicate -> Color(0xFF9C27B0)
                }
                AppCard {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Checkbox(
                            checked = row.isSelected,
                            enabled = row.isValid,
                            onCheckedChange = { checked ->
                                parsedRows = parsedRows.map { if (it.id == row.id) it.copy(isSelected = checked) else it }
                            }
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = row.dateMillis?.let { Formatters.formatDateAbbreviated(it) } ?: "Invalid Date",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (row.dateMillis == null) AppTheme.Loss else MaterialTheme.colorScheme.onSurface
                                )
                                PillBadge(row.duplicateStatus.badgeText, dupColor)
                            }
                            Text(
                                text = row.descriptionText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                PillBadge(row.transactionType.rawValue, AppTheme.Accent)
                                if (!row.referenceNumber.isNullOrBlank()) {
                                    Text("Ref: ${row.referenceNumber}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (row.isPairedTransfer) {
                                val cpAcc = row.counterpartyAccountId?.let { bankAccountsById[it] }
                                val cpTitle = cpAcc?.let { state.displayTitleFor(it) } ?: "Other Bank"
                                val arrowLabel = if (row.transactionType == BankTransactionType.BANK_TRANSFER_OUT) {
                                    "Transfer Out → $cpTitle"
                                } else {
                                    "Transfer In ← $cpTitle"
                                }
                                val modeLabel = if (row.linkedCounterpartyTransactionId != null) "Links Existing" else "Paired Both Banks"
                                PillBadge("$arrowLabel · $modeLabel", Color(0xFF6366F1))
                            }
                            if (row.validationError != null) {
                                Text(row.validationError, fontSize = 11.sp, color = AppTheme.Loss)
                            } else if (row.tdsAmount > BigDecimal.ZERO) {
                                Text("TDS: ${row.tdsAmount.formattedINR()}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val amtText = row.amount?.let {
                                val prefix = if (row.entrySide == LedgerEntrySide.CREDIT) "+" else "-"
                                "$prefix${it.formattedINR()}"
                            } ?: "—"
                            Text(
                                text = amtText,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = if (row.entrySide == LedgerEntrySide.CREDIT) AppTheme.Profit else AppTheme.Loss
                            )
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (otherAccounts.isNotEmpty()) {
                                    TextButton(
                                        onClick = {
                                            editingStartAsTransfer = true
                                            editingRow = row
                                        },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                        modifier = Modifier.height(26.dp)
                                    ) {
                                        Text(
                                            "Transfer",
                                            fontSize = 11.sp,
                                            color = if (row.isPairedTransfer) Color(0xFF6366F1) else AppTheme.Accent,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        editingStartAsTransfer = false
                                        editingRow = row
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit Row", modifier = Modifier.size(16.dp), tint = AppTheme.Accent)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Row Editor Dialog
    editingRow?.let { targetRow ->
        EditParsedBankImportRowDialog(
            row = targetRow,
            isCash = selectedAccount?.isCashInHand == true,
            currentAccountTitle = selectedAccount?.let { state.displayTitleFor(it) } ?: "This Account",
            otherAccounts = otherAccounts,
            state = state,
            startAsTransfer = editingStartAsTransfer,
            onDismiss = {
                editingRow = null
                editingStartAsTransfer = false
            },
            onSave = { updatedRow ->
                val replaced = parsedRows.map { if (it.id == updatedRow.id) updatedRow else it }
                parsedRows = BankStatementImportEngine.detectDuplicates(replaced, existingTxs)
                editingRow = null
                editingStartAsTransfer = false
            }
        )
    }

    // Final Confirmation AlertDialog
    if (showConfirmDialog && selectedAccount != null) {
        val selectedValid = parsedRows.filter { it.isSelected && it.isValid }
        val pairedCount = selectedValid.count { it.isPairedTransfer }
        val crTotal = selectedValid.filter { it.entrySide == LedgerEntrySide.CREDIT }.fold(BigDecimal.ZERO) { a, r ->
            val amt = r.amount ?: BigDecimal.ZERO
            val eff = if (r.transactionType == BankTransactionType.INTEREST_CREDIT || r.transactionType == BankTransactionType.FD_INTEREST_PAYOUT) {
                maxOf(BigDecimal.ZERO, amt.subtract(r.tdsAmount))
            } else amt
            a.add(eff)
        }
        val drTotal = selectedValid.filter { it.entrySide == LedgerEntrySide.DEBIT }.fold(BigDecimal.ZERO) { a, r ->
            a.add(r.amount ?: BigDecimal.ZERO)
        }
        val projectedBalance = currentBalance.add(crTotal).subtract(drTotal).rounded(2)

        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text("Confirm Bank Statement Import") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Account: ${state.displayTitleFor(selectedAccount)}", fontWeight = FontWeight.SemiBold)
                    Text("Transactions: ${selectedValid.size}")
                    if (pairedCount > 0) {
                        Text("Paired Inter-Bank Transfers: $pairedCount (updates/links counterparty accounts)", color = Color(0xFF6366F1), fontSize = 12.sp)
                    }
                    Text("Total Credits: ${crTotal.formattedINR()}", color = AppTheme.Profit)
                    Text("Total Debits: ${drTotal.formattedINR()}", color = AppTheme.Loss)
                    Text("Projected Balance: ${projectedBalance.formattedINR()}", fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        importError = null
                        val insertedIds = mutableListOf<UUID>()
                        val linkedExistingTransfers = mutableListOf<LinkedExistingTransferUndoRecord>()
                        val typeCounts = mutableMapOf<String, Int>()
                        val typeTotals = mutableMapOf<String, BigDecimal>()
                        var crCount = 0
                        var drCount = 0
                        var crAmt = BigDecimal.ZERO
                        var drAmt = BigDecimal.ZERO
                        var importedPairedCount = 0
                        val displayTitle = state.displayTitleFor(selectedAccount)

                        val execResult = runCatching {
                            selectedValid.forEach { row ->
                                val amt = row.amount ?: return@forEach
                                val dt = row.dateMillis ?: return@forEach
                                if (row.isPairedTransfer) {
                                    val cpId = row.counterpartyAccountId ?: throw BankingException("Missing counterparty account.")
                                    val cpAcc = bankAccountsById[cpId] ?: throw BankingException("Counterparty account not found.")
                                    val cpTitle = state.displayTitleFor(cpAcc)
                                    val isOut = row.transactionType == BankTransactionType.BANK_TRANSFER_OUT
                                    val cleanDesc = row.descriptionText.trim()
                                    val customDesc = if (
                                        cleanDesc.isNotEmpty() &&
                                        cleanDesc != BankTransactionType.BANK_TRANSFER_OUT.rawValue &&
                                        cleanDesc != BankTransactionType.BANK_TRANSFER_IN.rawValue
                                    ) cleanDesc else null

                                    val existingPeerId = row.linkedCounterpartyTransactionId
                                    if (existingPeerId != null) {
                                        val fallbackDesc = if (isOut) "Transfer to $cpTitle" else "Transfer from $cpTitle"
                                        val newId = bankingService.recordBankTransactionReturningId(
                                            account = selectedAccount,
                                            displayTitle = displayTitle,
                                            type = row.transactionType,
                                            amount = amt,
                                            dateMillis = dt,
                                            description = customDesc ?: fallbackDesc,
                                            referenceNumber = row.referenceNumber,
                                            notes = row.notes,
                                            entrySideOverride = if (isOut) LedgerEntrySide.DEBIT else LedgerEntrySide.CREDIT
                                        ) ?: throw BankingException("Failed to create transfer transaction.")
                                        insertedIds.add(newId)
                                        val linkRec = bankingService.linkExistingTransactionsAsTransfer(
                                            importedTxId = newId,
                                            existingPeerTxId = existingPeerId,
                                            importedAccount = selectedAccount,
                                            counterpartyAccount = cpAcc
                                        )
                                        linkedExistingTransfers.add(linkRec)
                                    } else {
                                        val src = if (isOut) selectedAccount else cpAcc
                                        val srcTitle = if (isOut) displayTitle else cpTitle
                                        val dst = if (isOut) cpAcc else selectedAccount
                                        val dstTitle = if (isOut) cpTitle else displayTitle
                                        val pairIds = bankingService.transferBetweenAccountsReturningPair(
                                            source = src,
                                            sourceDisplayTitle = srcTitle,
                                            destination = dst,
                                            destinationDisplayTitle = dstTitle,
                                            amount = amt,
                                            dateMillis = dt,
                                            referenceNumber = row.referenceNumber,
                                            notes = row.notes,
                                            customOutDescription = if (isOut) customDesc else null,
                                            customInDescription = if (!isOut) customDesc else null
                                        )
                                        insertedIds.add(if (isOut) pairIds.first else pairIds.second)
                                    }

                                    if (isOut) {
                                        drCount++; drAmt = drAmt.add(amt)
                                    } else {
                                        crCount++; crAmt = crAmt.add(amt)
                                    }
                                    typeCounts[row.transactionType.rawValue] = (typeCounts[row.transactionType.rawValue] ?: 0) + 1
                                    typeTotals[row.transactionType.rawValue] = (typeTotals[row.transactionType.rawValue] ?: BigDecimal.ZERO).add(amt)
                                    importedPairedCount++
                                } else if (row.transactionType == BankTransactionType.INTEREST_CREDIT && !selectedAccount.isCashInHand) {
                                    val newId = bankingService.recordSavingsInterestReturningId(
                                        account = selectedAccount,
                                        displayTitle = displayTitle,
                                        bankName = selectedBankName,
                                        grossInterest = amt,
                                        tdsAmount = row.tdsAmount,
                                        creditDateMillis = dt,
                                        incomeType = BankIncomeType.SAVINGS_INTEREST,
                                        referenceNumber = row.referenceNumber,
                                        notes = row.notes
                                    )
                                    insertedIds.add(newId)
                                    val net = maxOf(BigDecimal.ZERO, amt.subtract(row.tdsAmount)).rounded(2)
                                    crCount++
                                    crAmt = crAmt.add(net)
                                    typeCounts[row.transactionType.rawValue] = (typeCounts[row.transactionType.rawValue] ?: 0) + 1
                                    typeTotals[row.transactionType.rawValue] = (typeTotals[row.transactionType.rawValue] ?: BigDecimal.ZERO).add(net)
                                } else {
                                    val newId = bankingService.recordBankTransactionReturningId(
                                        account = selectedAccount,
                                        displayTitle = displayTitle,
                                        type = row.transactionType,
                                        amount = amt,
                                        dateMillis = dt,
                                        description = row.descriptionText,
                                        referenceNumber = row.referenceNumber,
                                        notes = row.notes,
                                        entrySideOverride = row.entrySide
                                    )
                                    if (newId != null) insertedIds.add(newId)
                                    if (row.entrySide == LedgerEntrySide.CREDIT) {
                                        crCount++; crAmt = crAmt.add(amt)
                                    } else {
                                        drCount++; drAmt = drAmt.add(amt)
                                    }
                                    typeCounts[row.transactionType.rawValue] = (typeCounts[row.transactionType.rawValue] ?: 0) + 1
                                    typeTotals[row.transactionType.rawValue] = (typeTotals[row.transactionType.rawValue] ?: BigDecimal.ZERO).add(amt)
                                }
                            }
                        }

                        if (execResult.isFailure) {
                            runCatching { bankingService.unlinkExistingTransferLinks(linkedExistingTransfers) }
                            insertedIds.forEach { id -> runCatching { bankingService.deleteBankTransactionById(id) } }
                            importError = "Import rolled back: ${execResult.exceptionOrNull()?.message ?: "Unknown error"}"
                        } else {
                            postImportReport = BankPostImportReport(
                                accountName = displayTitle,
                                totalImportedCount = insertedIds.size,
                                creditCount = crCount,
                                debitCount = drCount,
                                totalCreditAmount = crAmt.rounded(2),
                                totalDebitAmount = drAmt.rounded(2),
                                skippedDuplicateCount = parsedRows.size - selectedValid.size,
                                pairedTransferCount = importedPairedCount,
                                typeCounts = typeCounts,
                                typeTotals = typeTotals,
                                insertedTransactionIds = insertedIds,
                                linkedExistingTransfers = linkedExistingTransfers,
                                updatedAccountBalance = projectedBalance
                            )
                        }
                    }
                ) { Text("Import Now") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun EditParsedBankImportRowDialog(
    row: ParsedBankImportRow,
    isCash: Boolean,
    currentAccountTitle: String,
    otherAccounts: List<BankAccountEntity>,
    state: PortfolioState,
    startAsTransfer: Boolean = false,
    onDismiss: () -> Unit,
    onSave: (ParsedBankImportRow) -> Unit
) {
    var dateMillis by remember { mutableStateOf(row.dateMillis ?: System.currentTimeMillis()) }
    var txType by remember { mutableStateOf(row.transactionType) }
    var side by remember { mutableStateOf(row.entrySide) }
    var amountStr by remember { mutableStateOf(row.amount?.toPlainString() ?: "") }
    var tdsStr by remember { mutableStateOf(row.tdsAmount.toPlainString()) }
    var description by remember { mutableStateOf(row.descriptionText) }
    var reference by remember { mutableStateOf(row.referenceNumber ?: "") }
    var notes by remember { mutableStateOf(row.notes ?: "") }

    val initialIsTransfer = (startAsTransfer || row.isPairedTransfer) && otherAccounts.isNotEmpty()
    var isPairedTransfer by remember { mutableStateOf(initialIsTransfer) }
    val inferredInitialCp = remember(row.id, otherAccounts, state.institutionsByPk) {
        BankStatementImportEngine.inferCounterpartyAccount(
            description = row.descriptionText,
            notes = row.notes,
            currentAccountId = null,
            otherAccounts = otherAccounts,
            institutionsByPk = state.institutionsByPk
        )
    }
    var counterpartyId by remember {
        mutableStateOf(
            row.counterpartyAccountId?.takeIf { id -> otherAccounts.any { it.id == id } }
                ?: (if (startAsTransfer) inferredInitialCp?.id else null)
                ?: otherAccounts.firstOrNull()?.id
        )
    }
    val initialAutoPeerId = remember(initialIsTransfer, counterpartyId, row.linkedCounterpartyTransactionId) {
        if (row.linkedCounterpartyTransactionId != null) {
            row.linkedCounterpartyTransactionId
        } else if (initialIsTransfer && counterpartyId != null) {
            val cpAcc = otherAccounts.firstOrNull { it.id == counterpartyId }
            val parsedAmt = row.amount
            if (cpAcc != null && parsedAmt != null && parsedAmt > BigDecimal.ZERO) {
                val initIn = row.transactionType == BankTransactionType.BANK_TRANSFER_IN ||
                    (row.transactionType != BankTransactionType.BANK_TRANSFER_OUT && row.entrySide == LedgerEntrySide.CREDIT)
                val probe = row.copy(
                    dateMillis = Formatters.startOfDayMillis(row.dateMillis ?: System.currentTimeMillis()),
                    transactionType = if (initIn) BankTransactionType.BANK_TRANSFER_IN else BankTransactionType.BANK_TRANSFER_OUT,
                    entrySide = if (initIn) LedgerEntrySide.CREDIT else LedgerEntrySide.DEBIT
                )
                BankStatementImportEngine.findMatchingUnlinkedCounterpartyTransactions(
                    probe,
                    state.transactionsForBankAccount(cpAcc.pk)
                ).firstOrNull()?.id
            } else null
        } else null
    }
    var linkedPeerTxId by remember { mutableStateOf(initialAutoPeerId) }

    LaunchedEffect(initialIsTransfer) {
        if (initialIsTransfer) {
            val isIn = row.transactionType == BankTransactionType.BANK_TRANSFER_IN ||
                (row.transactionType != BankTransactionType.BANK_TRANSFER_OUT && row.entrySide == LedgerEntrySide.CREDIT)
            txType = if (isIn) BankTransactionType.BANK_TRANSFER_IN else BankTransactionType.BANK_TRANSFER_OUT
            side = if (isIn) LedgerEntrySide.CREDIT else LedgerEntrySide.DEBIT
            tdsStr = "0"
        }
    }

    val availableTypes = remember(isCash) {
        (BankTransactionType.manualCreditTypes(isCash) + BankTransactionType.manualDebitTypes(isCash) + listOf(
            BankTransactionType.BANK_TRANSFER_IN, BankTransactionType.BANK_TRANSFER_OUT,
            BankTransactionType.FD_INTEREST_PAYOUT, BankTransactionType.ADJUSTMENT
        )).distinct()
    }

    val selectedCounterparty = counterpartyId?.let { id -> otherAccounts.firstOrNull { it.id == id } }
    val matchingPeers = remember(isPairedTransfer, selectedCounterparty, dateMillis, amountStr, txType, side, state.bankTransactions) {
        if (!isPairedTransfer || selectedCounterparty == null) emptyList()
        else {
            val parsedAmt = BankStatementImportEngine.parseDecimal(amountStr)?.rounded(2)
            val previewRow = row.copy(
                dateMillis = Formatters.startOfDayMillis(dateMillis),
                transactionType = txType,
                entrySide = side,
                amount = parsedAmt
            )
            BankStatementImportEngine.findMatchingUnlinkedCounterpartyTransactions(
                previewRow,
                state.transactionsForBankAccount(selectedCounterparty.pk)
            )
        }
    }

    LaunchedEffect(matchingPeers) {
        if (linkedPeerTxId != null && matchingPeers.none { it.id == linkedPeerTxId }) {
            linkedPeerTxId = null
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Edit Row #${row.rowIndex}", fontSize = 16.sp, fontWeight = FontWeight.Bold)

                if (otherAccounts.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color(0xFF6366F1).copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, Color(0xFF6366F1).copy(alpha = 0.28f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Make Inter-Bank Transfer", fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = Color(0xFF6366F1))
                                    Text("Pairs with another bank/cash account", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Switch(
                                    checked = isPairedTransfer,
                                    onCheckedChange = { checked ->
                                        isPairedTransfer = checked
                                        if (checked) {
                                            val isIn = txType == BankTransactionType.BANK_TRANSFER_IN ||
                                                (txType != BankTransactionType.BANK_TRANSFER_OUT && side == LedgerEntrySide.CREDIT)
                                            txType = if (isIn) BankTransactionType.BANK_TRANSFER_IN else BankTransactionType.BANK_TRANSFER_OUT
                                            side = if (isIn) LedgerEntrySide.CREDIT else LedgerEntrySide.DEBIT
                                            tdsStr = "0"
                                            if (counterpartyId == null) {
                                                val inf = BankStatementImportEngine.inferCounterpartyAccount(
                                                    description = description,
                                                    notes = notes,
                                                    currentAccountId = null,
                                                    otherAccounts = otherAccounts,
                                                    institutionsByPk = state.institutionsByPk
                                                )
                                                counterpartyId = inf?.id ?: otherAccounts.firstOrNull()?.id
                                            }
                                            val cpAcc = counterpartyId?.let { id -> otherAccounts.firstOrNull { it.id == id } }
                                            if (linkedPeerTxId == null && cpAcc != null) {
                                                val parsedAmt = BankStatementImportEngine.parseDecimal(amountStr)?.rounded(2)
                                                if (parsedAmt != null && parsedAmt > BigDecimal.ZERO) {
                                                    val probe = row.copy(
                                                        dateMillis = Formatters.startOfDayMillis(dateMillis),
                                                        transactionType = txType,
                                                        entrySide = side,
                                                        amount = parsedAmt
                                                    )
                                                    linkedPeerTxId = BankStatementImportEngine.findMatchingUnlinkedCounterpartyTransactions(
                                                        probe,
                                                        state.transactionsForBankAccount(cpAcc.pk)
                                                    ).firstOrNull()?.id
                                                }
                                            }
                                        } else {
                                            if (txType == BankTransactionType.BANK_TRANSFER_OUT || txType == BankTransactionType.BANK_TRANSFER_IN) {
                                                txType = if (side == LedgerEntrySide.DEBIT) BankTransactionType.UPI_TRANSFER else BankTransactionType.DEPOSIT
                                            }
                                            linkedPeerTxId = null
                                        }
                                    }
                                )
                            }

                            if (isPairedTransfer) {
                                SegmentedControl(
                                    options = listOf("Transfer Out", "Transfer In"),
                                    selectedIndex = if (txType == BankTransactionType.BANK_TRANSFER_OUT) 0 else 1,
                                    onSelect = { idx ->
                                        txType = if (idx == 0) BankTransactionType.BANK_TRANSFER_OUT else BankTransactionType.BANK_TRANSFER_IN
                                        side = if (idx == 0) LedgerEntrySide.DEBIT else LedgerEntrySide.CREDIT
                                    }
                                )
                                DropdownSelector(
                                    label = "Other Account",
                                    selectedLabel = selectedCounterparty?.let { state.displayTitleFor(it) } ?: "Select Account",
                                    options = otherAccounts.map { state.displayTitleFor(it) to it.id },
                                    onSelect = { pickedId ->
                                        counterpartyId = pickedId
                                        val cpAcc = otherAccounts.firstOrNull { it.id == pickedId }
                                        val parsedAmt = BankStatementImportEngine.parseDecimal(amountStr)?.rounded(2)
                                        linkedPeerTxId = if (cpAcc != null && parsedAmt != null && parsedAmt > BigDecimal.ZERO) {
                                            val probe = row.copy(
                                                dateMillis = Formatters.startOfDayMillis(dateMillis),
                                                transactionType = txType,
                                                entrySide = side,
                                                amount = parsedAmt
                                            )
                                            BankStatementImportEngine.findMatchingUnlinkedCounterpartyTransactions(
                                                probe,
                                                state.transactionsForBankAccount(cpAcc.pk)
                                            ).firstOrNull()?.id
                                        } else null
                                    }
                                )
                                selectedCounterparty?.let { cpAcc ->
                                    val cpTitle = state.displayTitleFor(cpAcc)
                                    val previewMsg = if (txType == BankTransactionType.BANK_TRANSFER_OUT) {
                                        "Debits $currentAccountTitle and credits $cpTitle."
                                    } else {
                                        "Debits $cpTitle and credits $currentAccountTitle."
                                    }
                                    Text(previewMsg, fontSize = 11.sp, color = Color(0xFF6366F1), fontWeight = FontWeight.Medium)

                                    val peerOptions: List<Pair<String, UUID?>> = listOf(
                                        "Create New Entry in $cpTitle" to null
                                    ) + matchingPeers.map { peer ->
                                        "Link Existing: ${Formatters.formatDateAbbreviated(peer.transactionDateMillis)} · ${peer.txDescription} (${peer.amount.formattedINR()})" to peer.id
                                    }
                                    val selectedPeerLabel = peerOptions.firstOrNull { it.second == linkedPeerTxId }?.first
                                        ?: "Create New Entry in $cpTitle"
                                    DropdownSelector(
                                        label = "Counterparty Handling",
                                        selectedLabel = selectedPeerLabel,
                                        options = peerOptions,
                                        onSelect = { pickedPeerId -> linkedPeerTxId = pickedPeerId }
                                    )
                                }
                            }
                        }
                    }
                }

                DatePickerRow("Date", dateMillis, { dateMillis = it })
                if (!isPairedTransfer) {
                    DropdownSelector(
                        label = "Transaction Type",
                        selectedLabel = txType.rawValue,
                        options = availableTypes.map { it.rawValue to it },
                        onSelect = { chosen ->
                            txType = chosen
                            if (chosen != BankTransactionType.ADJUSTMENT) side = chosen.defaultSide
                        }
                    )
                    SegmentedControl(
                        options = listOf("Credit", "Debit"),
                        selectedIndex = if (side == LedgerEntrySide.CREDIT) 0 else 1,
                        onSelect = { idx -> side = if (idx == 0) LedgerEntrySide.CREDIT else LedgerEntrySide.DEBIT }
                    )
                }
                OutlinedTextField(
                    value = amountStr,
                    onValueChange = { amountStr = it },
                    label = { Text("Amount (INR)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!isPairedTransfer && (txType == BankTransactionType.INTEREST_CREDIT || txType == BankTransactionType.FD_INTEREST_PAYOUT)) {
                    OutlinedTextField(
                        value = tdsStr,
                        onValueChange = { tdsStr = it },
                        label = { Text("TDS Deducted (INR)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = reference,
                    onValueChange = { reference = it },
                    label = { Text("Reference / UTR") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Notes") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = !isPairedTransfer || counterpartyId != null,
                        onClick = {
                            val parsedAmt = BankStatementImportEngine.parseDecimal(amountStr)?.rounded(2)
                            val parsedTds = if (isPairedTransfer) BigDecimal.ZERO
                            else maxOf(BigDecimal.ZERO, BankStatementImportEngine.parseDecimal(tdsStr) ?: BigDecimal.ZERO).rounded(2)
                            val err = when {
                                parsedAmt == null || parsedAmt <= BigDecimal.ZERO -> "Invalid amount"
                                isPairedTransfer && counterpartyId == null -> "Counterparty account required"
                                else -> null
                            }
                            val finalType = txType
                            val finalSide = if (isPairedTransfer) {
                                if (finalType == BankTransactionType.BANK_TRANSFER_OUT) LedgerEntrySide.DEBIT else LedgerEntrySide.CREDIT
                            } else side
                            onSave(
                                row.copy(
                                    dateMillis = Formatters.startOfDayMillis(dateMillis),
                                    transactionType = finalType,
                                    entrySide = finalSide,
                                    amount = parsedAmt,
                                    tdsAmount = parsedTds,
                                    descriptionText = description.trim().ifEmpty { finalType.rawValue },
                                    referenceNumber = reference.trim().takeIf { it.isNotEmpty() },
                                    notes = notes.trim().takeIf { it.isNotEmpty() },
                                    counterpartyAccountId = if (isPairedTransfer) counterpartyId else null,
                                    linkedCounterpartyTransactionId = if (isPairedTransfer) linkedPeerTxId else null,
                                    validationError = err,
                                    isSelected = err == null && row.isSelected
                                )
                            )
                        }
                    ) { Text("Save Row") }
                }
            }
        }
    }
}

// MARK: - Bank Statement XLSX Export & LLM Reconciliation Screen

@Composable
fun BankStatementExportScreen(
    initialAccountPk: Long?,
    state: PortfolioState
) {
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    val activeAccounts = remember(state.bankAccounts) {
        state.bankAccounts.filter { it.status != BankAccountStatus.ARCHIVED }
    }
    var selectedAccountPk by remember(activeAccounts, initialAccountPk) {
        mutableStateOf(
            initialAccountPk?.takeIf { pk -> activeAccounts.any { it.pk == pk } }
                ?: activeAccounts.firstOrNull()?.pk
        )
    }
    val selectedAccount = selectedAccountPk?.let { state.bankAccountsByPk[it] }
    val selectedBankName = selectedAccount?.let { state.bankNameFor(it) } ?: "Bank"
    val allAccountTxs = remember(selectedAccountPk, state.bankTransactions) {
        selectedAccountPk?.let { state.transactionsForBankAccount(it) } ?: emptyList()
    }
    val currentAccountBalance = remember(selectedAccount, allAccountTxs) {
        if (selectedAccount != null) BankingCalculator.accountBalance(selectedAccount, allAccountTxs) else BigDecimal.ZERO
    }

    val nowCal = remember { Calendar.getInstance() }
    var periodMode by remember { mutableStateOf(BankExportPeriodMode.MONTHLY) }
    var selectedYear by remember { mutableStateOf(nowCal.get(Calendar.YEAR)) }
    var selectedMonth by remember { mutableStateOf(nowCal.get(Calendar.MONTH) + 1) }
    var yearlyBasis by remember { mutableStateOf(BankYearlyBasis.FINANCIAL_YEAR) }
    var fyStartYear by remember { mutableStateOf(BankingCalculator.indianFYStartYear(System.currentTimeMillis())) }
    var cyYear by remember { mutableStateOf(nowCal.get(Calendar.YEAR)) }
    var customStartMillis by remember {
        mutableStateOf(
            Calendar.getInstance().apply { add(Calendar.MONTH, -1) }.timeInMillis
        )
    }
    var customEndMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var showPromptPreview by remember { mutableStateOf(false) }

    val periodRange = remember(periodMode, selectedYear, selectedMonth, yearlyBasis, fyStartYear, cyYear, customStartMillis, customEndMillis) {
        when (periodMode) {
            BankExportPeriodMode.MONTHLY -> BankStatementExportEngine.monthDateRange(selectedYear, selectedMonth)
            BankExportPeriodMode.YEARLY -> BankStatementExportEngine.yearDateRange(
                year = if (yearlyBasis == BankYearlyBasis.FINANCIAL_YEAR) fyStartYear else cyYear,
                basis = yearlyBasis
            )
            BankExportPeriodMode.CUSTOM -> BankStatementExportEngine.customDateRange(customStartMillis, customEndMillis)
        }
    }

    val snapshot = remember(selectedAccount, selectedBankName, allAccountTxs, currentAccountBalance, periodMode, periodRange) {
        selectedAccount?.let { acc ->
            BankStatementExportEngine.buildSnapshot(
                account = acc,
                bankName = selectedBankName,
                accountTransactions = allAccountTxs,
                currentAccountBalance = currentAccountBalance,
                periodMode = periodMode,
                periodLabel = periodRange.label,
                filenameSlug = periodRange.slug,
                startMillis = periodRange.startMillis,
                endMillis = periodRange.endMillis
            )
        }
    }

    val saveXlsxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
    ) { uri ->
        val snap = snapshot ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val bytes = BankStatementExportEngine.generateXLSXData(snap)
            context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: error("Unable to open output stream")
            Toast.makeText(context, "Exported ${snap.rows.size} transactions to XLSX", Toast.LENGTH_SHORT).show()
        }.onFailure { err ->
            Toast.makeText(context, "Export failed: ${err.message}", Toast.LENGTH_LONG).show()
        }
    }

    if (activeAccounts.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            AppCard {
                Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No Active Bank Accounts", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.height(6.dp))
                    Text("Create a bank account first to export statements.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        return
    }

    val monthNames = remember { DateFormatSymbols(Locale.US).months.take(12) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        // Account & Period Picker
        item {
            AppCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DropdownSelector(
                        label = "Account to Export",
                        selectedLabel = selectedAccount?.let { "${state.displayTitleFor(it)} (${currentAccountBalance.formattedINR()})" } ?: "Select Account",
                        options = activeAccounts.map { acc ->
                            val bal = BankingCalculator.accountBalance(acc, state.transactionsForBankAccount(acc.pk))
                            "${state.displayTitleFor(acc)} (${bal.formattedINR()})" to acc.pk
                        },
                        onSelect = { selectedAccountPk = it }
                    )

                    SegmentedControl(
                        options = BankExportPeriodMode.values().map { it.rawValue },
                        selectedIndex = BankExportPeriodMode.values().indexOf(periodMode),
                        onSelect = { periodMode = BankExportPeriodMode.values()[it] }
                    )

                    when (periodMode) {
                        BankExportPeriodMode.MONTHLY -> {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DropdownSelector(
                                    label = "Month",
                                    selectedLabel = monthNames[(selectedMonth - 1).coerceIn(0, 11)],
                                    options = monthNames.mapIndexed { i, m -> m to (i + 1) },
                                    onSelect = { selectedMonth = it },
                                    modifier = Modifier.weight(1.4f)
                                )
                                val currentYr = nowCal.get(Calendar.YEAR)
                                DropdownSelector(
                                    label = "Year",
                                    selectedLabel = selectedYear.toString(),
                                    options = ((currentYr - 10)..(currentYr + 1)).reversed().map { it.toString() to it },
                                    onSelect = { selectedYear = it },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = {
                                    val c = Calendar.getInstance()
                                    selectedYear = c.get(Calendar.YEAR)
                                    selectedMonth = c.get(Calendar.MONTH) + 1
                                }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                    Text("This Month", fontSize = 11.sp)
                                }
                                OutlinedButton(onClick = {
                                    val c = Calendar.getInstance().apply { add(Calendar.MONTH, -1) }
                                    selectedYear = c.get(Calendar.YEAR)
                                    selectedMonth = c.get(Calendar.MONTH) + 1
                                }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                    Text("Last Month", fontSize = 11.sp)
                                }
                            }
                        }

                        BankExportPeriodMode.YEARLY -> {
                            SegmentedControl(
                                options = BankYearlyBasis.values().map { it.rawValue },
                                selectedIndex = BankYearlyBasis.values().indexOf(yearlyBasis),
                                onSelect = { yearlyBasis = BankYearlyBasis.values()[it] }
                            )
                            val currentYr = nowCal.get(Calendar.YEAR)
                            val yrOptions = ((currentYr - 10)..(currentYr + 1)).reversed().toList()
                            if (yearlyBasis == BankYearlyBasis.FINANCIAL_YEAR) {
                                DropdownSelector(
                                    label = "Financial Year",
                                    selectedLabel = "FY $fyStartYear-${String.format(Locale.US, "%02d", (fyStartYear + 1) % 100)}",
                                    options = yrOptions.map { "FY $it-${String.format(Locale.US, "%02d", (it + 1) % 100)}" to it },
                                    onSelect = { fyStartYear = it }
                                )
                            } else {
                                DropdownSelector(
                                    label = "Calendar Year",
                                    selectedLabel = "CY $cyYear",
                                    options = yrOptions.map { "Calendar Year $it" to it },
                                    onSelect = { cyYear = it }
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val curFy = BankingCalculator.indianFYStartYear(System.currentTimeMillis())
                                OutlinedButton(onClick = {
                                    yearlyBasis = BankYearlyBasis.FINANCIAL_YEAR
                                    fyStartYear = curFy
                                }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("Current FY", fontSize = 11.sp) }
                                OutlinedButton(onClick = {
                                    yearlyBasis = BankYearlyBasis.FINANCIAL_YEAR
                                    fyStartYear = curFy - 1
                                }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("Previous FY", fontSize = 11.sp) }
                                OutlinedButton(onClick = {
                                    yearlyBasis = BankYearlyBasis.CALENDAR_YEAR
                                    cyYear = nowCal.get(Calendar.YEAR)
                                }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("This CY", fontSize = 11.sp) }
                            }
                        }

                        BankExportPeriodMode.CUSTOM -> {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                DatePickerRow("From", customStartMillis, { customStartMillis = it }, modifier = Modifier.weight(1f))
                                DatePickerRow("To", customEndMillis, { customEndMillis = it }, modifier = Modifier.weight(1f))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(onClick = {
                                    val now = System.currentTimeMillis()
                                    customEndMillis = now
                                    customStartMillis = Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, -30) }.timeInMillis
                                }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("Last 30d", fontSize = 11.sp) }
                                OutlinedButton(onClick = {
                                    val now = System.currentTimeMillis()
                                    customEndMillis = now
                                    customStartMillis = Calendar.getInstance().apply { add(Calendar.MONTH, -3) }.timeInMillis
                                }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("Last 3m", fontSize = 11.sp) }
                                OutlinedButton(onClick = {
                                    val now = System.currentTimeMillis()
                                    customEndMillis = now
                                    customStartMillis = Calendar.getInstance().apply { add(Calendar.MONTH, -6) }.timeInMillis
                                }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("Last 6m", fontSize = 11.sp) }
                                OutlinedButton(onClick = {
                                    val now = System.currentTimeMillis()
                                    val earliestTx = allAccountTxs.minOfOrNull { it.transactionDateMillis }
                                    val earliestOpen = selectedAccount?.openingBalanceDateMillis
                                    customStartMillis = listOfNotNull(earliestTx, earliestOpen).minOrNull() ?: now
                                    customEndMillis = maxOf(now, allAccountTxs.maxOfOrNull { it.transactionDateMillis } ?: now)
                                }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text("All History", fontSize = 11.sp) }
                            }
                        }
                    }
                }
            }
        }

        val snap = snapshot
        if (snap != null) {
            // Reconciliation Summary Card
            item {
                AppCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Statement Summary", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            PillBadge(snap.periodLabel, AppTheme.Accent)
                        }
                        SummaryBalanceRow("Opening Balance", snap.openingBalance.formattedINR())
                        if (snap.implicitOpeningInPeriod.compareTo(BigDecimal.ZERO) != 0) {
                            SummaryBalanceRow("Account Opening in Period", snap.implicitOpeningInPeriod.formattedINR())
                        }
                        SummaryBalanceRow("Total Credits (${snap.creditCount})", "+${snap.totalCredits.formattedINR()}", AppTheme.Profit)
                        SummaryBalanceRow("Total Debits (${snap.debitCount})", "-${snap.totalDebits.formattedINR()}", AppTheme.Loss)
                        HorizontalDivider()
                        SummaryBalanceRow(
                            "Net Movement",
                            "${if (snap.netMovement >= BigDecimal.ZERO) "+" else ""}${snap.netMovement.formattedINR()}",
                            if (snap.netMovement >= BigDecimal.ZERO) AppTheme.Profit else AppTheme.Loss
                        )
                        SummaryBalanceRow("Closing Balance (${snap.rows.size} txs)", snap.closingBalance.formattedINR())
                        SummaryBalanceRow("Current Account Balance", snap.currentTotalAccountBalance.formattedINR(), MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Export & LLM Reconciliation Actions
            item {
                AppCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Export .xlsx & Reconcile with LLM", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { saveXlsxLauncher.launch(BankStatementExportEngine.defaultFilename(snap)) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Save .xlsx", fontSize = 13.sp)
                            }
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        val bytes = BankStatementExportEngine.generateXLSXData(snap)
                                        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                                        val file = File(dir, BankStatementExportEngine.defaultFilename(snap))
                                        file.writeBytes(bytes)
                                        AndroidFileShare.shareFile(
                                            context = context,
                                            file = file,
                                            mimeType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                                        )
                                    }.onFailure { err ->
                                        Toast.makeText(context, "Share failed: ${err.message}", Toast.LENGTH_LONG).show()
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Share .xlsx", fontSize = 13.sp)
                            }
                        }

                        val promptText = remember(snap) { BankStatementExportEngine.generateLLMReconciliationPrompt(snap) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(promptText))
                                    Toast.makeText(context, "LLM comparison prompt copied", Toast.LENGTH_SHORT).show()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Copy LLM Comparison Prompt", fontSize = 12.sp)
                            }
                            OutlinedButton(onClick = { showPromptPreview = !showPromptPreview }) {
                                Text(if (showPromptPreview) "Hide" else "Preview", fontSize = 12.sp)
                            }
                        }

                        if (showPromptPreview) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)
                            ) {
                                Text(
                                    text = promptText,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Type Breakdown
            if (snap.typeBreakdown.isNotEmpty()) {
                item {
                    AppCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Type Breakdown", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            snap.typeBreakdown.forEach { b ->
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("${b.type.rawValue} (${b.count})", fontSize = 12.sp)
                                    Text(
                                        text = "${if (b.side == LedgerEntrySide.CREDIT) "+" else "-"}${b.total.formattedINR()}",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (b.side == LedgerEntrySide.CREDIT) AppTheme.Profit else AppTheme.Loss
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Statement Preview (up to 40 rows)
            item {
                Text(
                    "Statement Preview (${minOf(snap.rows.size, 40)} of ${snap.rows.size} rows)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            items(snap.rows.take(40), key = { it.id }) { row ->
                val tx = row.transaction
                val isCr = tx.entrySide == LedgerEntrySide.CREDIT
                AppCard {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(tx.txDescription, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${Formatters.formatDateAbbreviated(tx.transactionDateMillis)} • ${tx.transactionType.rawValue}",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "${if (isCr) "+" else "-"}${tx.amount.formattedINR()}",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = if (isCr) AppTheme.Profit else AppTheme.Loss
                            )
                            Text(
                                "Bal ${row.runningBalance.formattedINR()}",
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryBalanceRow(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace, color = color)
    }
}
