package com.portfoliotracker.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.portfoliotracker.data.*
import com.portfoliotracker.domain.Formatters
import com.portfoliotracker.domain.PortfolioService
import com.portfoliotracker.ui.components.DropdownSelector
import com.portfoliotracker.ui.components.SegmentedControl
import com.portfoliotracker.ui.theme.AppCard
import com.portfoliotracker.ui.theme.AppTheme
import com.portfoliotracker.ui.theme.PillBadge

private val IndigoAccent = Color(0xFF6366F1)

private fun AppIdeaStatus.badgeColor(): Color = when (this) {
    AppIdeaStatus.IDEA -> IndigoAccent
    AppIdeaStatus.PLANNED -> AppTheme.Warning
    AppIdeaStatus.IN_PROGRESS -> AppTheme.Accent
    AppIdeaStatus.IMPLEMENTED -> AppTheme.Profit
}

private fun AppIdeaPriority.badgeColor(): Color = when (this) {
    AppIdeaPriority.HIGH -> AppTheme.Loss
    AppIdeaPriority.MEDIUM -> AppTheme.Warning
    AppIdeaPriority.LOW -> Color(0xFF8E8E93)
}

@Composable
fun AppIdeasScreen(state: PortfolioState, portfolioService: PortfolioService) {
    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    var searchText by remember { mutableStateOf("") }
    var selectedStatus by remember { mutableStateOf<AppIdeaStatus?>(null) }
    var selectedArea by remember { mutableStateOf<String?>(null) }
    var showAddForm by remember { mutableStateOf(false) }
    var ideaToEdit by remember { mutableStateOf<AppIdeaNoteEntity?>(null) }
    var ideaToDelete by remember { mutableStateOf<AppIdeaNoteEntity?>(null) }

    val availableAreas = remember(state.appIdeaNotes) {
        state.appIdeaNotes.map { it.area }.filter { it.isNotBlank() }.distinct().sorted()
    }

    val filteredIdeas = remember(state.appIdeaNotes, searchText, selectedStatus, selectedArea) {
        val q = searchText.trim().lowercase()
        state.appIdeaNotes
            .filter { note ->
                if (selectedStatus != null && note.status != selectedStatus) return@filter false
                if (selectedArea != null && note.area != selectedArea) return@filter false
                if (q.isNotEmpty()) {
                    val matchTitle = note.title.lowercase().contains(q)
                    val matchDetails = note.details.lowercase().contains(q)
                    val matchArea = note.area.lowercase().contains(q)
                    if (!matchTitle && !matchDetails && !matchArea) return@filter false
                }
                true
            }
            .sortedWith(
                compareByDescending<AppIdeaNoteEntity> { it.isPinned }
                    .thenBy { it.status == AppIdeaStatus.IMPLEMENTED }
                    .thenBy { it.priority.sortRank }
                    .thenByDescending { it.updatedAtMillis }
            )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            AppCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("APP BUILD BACKLOG", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp, color = IndigoAccent)
                            Text("Feature Ideas & Notes", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                        Button(
                            onClick = { showAddForm = true },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = IndigoAccent),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.AddCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("New Idea", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { searchText = it },
                            placeholder = { Text("Search ideas, details, or area...", fontSize = 12.sp) },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            trailingIcon = {
                                if (searchText.isNotEmpty()) {
                                    IconButton(onClick = { searchText = "" }) {
                                        Icon(Icons.Default.Clear, contentDescription = "Clear", modifier = Modifier.size(16.dp))
                                    }
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        if (availableAreas.isNotEmpty()) {
                            DropdownSelector(
                                label = "",
                                selectedLabel = selectedArea ?: "All Areas",
                                options = listOf("All Areas" to null) + availableAreas.map { it to it },
                                onSelect = { selectedArea = it },
                                modifier = Modifier.widthIn(min = 110.dp, max = 140.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IdeaStatusChip(
                            title = "All",
                            count = state.appIdeaNotes.size,
                            selected = selectedStatus == null,
                            color = AppTheme.Accent,
                            onClick = { selectedStatus = null }
                        )
                        AppIdeaStatus.values().forEach { st ->
                            val cnt = state.appIdeaNotes.count { it.status == st }
                            IdeaStatusChip(
                                title = st.rawValue,
                                count = cnt,
                                selected = selectedStatus == st,
                                color = st.badgeColor(),
                                onClick = { selectedStatus = st }
                            )
                        }
                    }
                }
            }
        }

        if (filteredIdeas.isEmpty()) {
            item {
                AppCard {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Lightbulb, contentDescription = null, tint = IndigoAccent, modifier = Modifier.size(36.dp))
                        Text(
                            if (state.appIdeaNotes.isEmpty()) "No App Ideas Yet" else "No Matching Ideas",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (state.appIdeaNotes.isEmpty()) {
                                "Jot down new features, UI improvements, or bug ideas you want to build in PortfolioTracker so nothing gets forgotten."
                            } else {
                                "Try clearing your search or status filter."
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(filteredIdeas, key = { it.pk }) { idea ->
                AppIdeaCard(
                    idea = idea,
                    onEdit = { ideaToEdit = idea },
                    onTogglePin = { portfolioService.toggleAppIdeaPin(idea.pk) },
                    onSetStatus = { st -> portfolioService.setAppIdeaStatus(idea.pk, st) },
                    onCopy = {
                        val lines = buildList {
                            add("[${idea.area} · ${idea.priority.rawValue} · ${idea.status.rawValue}] ${idea.title}")
                            if (idea.details.isNotBlank()) add(idea.details)
                        }
                        clipboard.setText(AnnotatedString(lines.joinToString("\n\n")))
                        Toast.makeText(context, "Idea Copied to Clipboard!", Toast.LENGTH_SHORT).show()
                    },
                    onDelete = { ideaToDelete = idea }
                )
            }
        }
    }

    if (showAddForm) {
        AppIdeaFormDialog(
            ideaToEdit = null,
            portfolioService = portfolioService,
            onDismiss = { showAddForm = false }
        )
    }

    ideaToEdit?.let { target ->
        AppIdeaFormDialog(
            ideaToEdit = target,
            portfolioService = portfolioService,
            onDismiss = { ideaToEdit = null }
        )
    }

    ideaToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { ideaToDelete = null },
            title = { Text("Delete Idea Note?") },
            text = { Text("Delete \"${target.title}\"? This cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        portfolioService.deleteAppIdeaNote(target.pk)
                        ideaToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Loss)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { ideaToDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun IdeaStatusChip(
    title: String,
    count: Int,
    selected: Boolean,
    color: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = if (selected) color else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        modifier = Modifier.clip(CircleShape).clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                title,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
            )
            Text(
                count.toString(),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) Color.White else color,
                modifier = Modifier
                    .background(if (selected) Color.White.copy(alpha = 0.25f) else color.copy(alpha = 0.15f), CircleShape)
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }
    }
}

@Composable
private fun AppIdeaCard(
    idea: AppIdeaNoteEntity,
    onEdit: () -> Unit,
    onTogglePin: () -> Unit,
    onSetStatus: (AppIdeaStatus) -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var statusSubMenuExpanded by remember { mutableStateOf(false) }

    AppCard(modifier = Modifier.clickable(onClick = onEdit)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (idea.isPinned) {
                            Icon(Icons.Default.PushPin, contentDescription = "Pinned", tint = IndigoAccent, modifier = Modifier.size(13.dp))
                        }
                        PillBadge(idea.status.rawValue, idea.status.badgeColor())
                        PillBadge(idea.priority.rawValue, idea.priority.badgeColor())
                        PillBadge(idea.area, MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        text = idea.title,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        textDecoration = if (idea.status == AppIdeaStatus.IMPLEMENTED) TextDecoration.LineThrough else null,
                        color = if (idea.status == AppIdeaStatus.IMPLEMENTED) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Default.MoreVert, contentDescription = "Options", modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        DropdownMenuItem(
                            text = { Text("Edit Idea") },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = { menuExpanded = false; onEdit() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (idea.isPinned) "Unpin" else "Pin to Top") },
                            leadingIcon = { Icon(Icons.Default.PushPin, contentDescription = null) },
                            onClick = { menuExpanded = false; onTogglePin() }
                        )
                        DropdownMenuItem(
                            text = { Text("Set Status...") },
                            leadingIcon = { Icon(Icons.Default.Flag, contentDescription = null) },
                            onClick = { menuExpanded = false; statusSubMenuExpanded = true }
                        )
                        DropdownMenuItem(
                            text = { Text("Copy Idea Text") },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                            onClick = { menuExpanded = false; onCopy() }
                        )
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Delete", color = AppTheme.Loss) },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = AppTheme.Loss) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
                    }
                    DropdownMenu(expanded = statusSubMenuExpanded, onDismissRequest = { statusSubMenuExpanded = false }) {
                        AppIdeaStatus.values().forEach { st ->
                            DropdownMenuItem(
                                text = { Text(st.rawValue) },
                                trailingIcon = if (idea.status == st) {
                                    { Icon(Icons.Default.Check, contentDescription = null, tint = AppTheme.Profit) }
                                } else null,
                                onClick = { statusSubMenuExpanded = false; onSetStatus(st) }
                            )
                        }
                    }
                }
            }

            if (idea.details.isNotBlank()) {
                Text(
                    text = idea.details,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Updated ${Formatters.formatDateTimeAbbreviated(idea.updatedAtMillis)}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (idea.status != AppIdeaStatus.IMPLEMENTED) {
                    OutlinedButton(
                        onClick = { onSetStatus(AppIdeaStatus.IMPLEMENTED) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = AppTheme.Profit, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Mark Done", fontSize = 11.sp, color = AppTheme.Profit, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIdeaFormDialog(
    ideaToEdit: AppIdeaNoteEntity?,
    portfolioService: PortfolioService,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf(ideaToEdit?.title ?: "") }
    var details by remember { mutableStateOf(ideaToEdit?.details ?: "") }
    var area by remember { mutableStateOf(ideaToEdit?.area ?: "General") }
    var status by remember { mutableStateOf(ideaToEdit?.status ?: AppIdeaStatus.IDEA) }
    var priority by remember { mutableStateOf(ideaToEdit?.priority ?: AppIdeaPriority.MEDIUM) }
    var isPinned by remember { mutableStateOf(ideaToEdit?.isPinned ?: false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val suggestedAreas = listOf(
        "General", "Dashboard", "Banking & FDs", "Assets",
        "Transactions", "CMP Updater", "Import / Export", "UI / UX"
    )

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.94f).fillMaxHeight(0.88f),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (ideaToEdit == null) "New App Idea" else "Edit App Idea",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("What do you want to build or fix? *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = details,
                        onValueChange = { details = it },
                        label = { Text("Details, user flow, edge cases, or prompt notes...") },
                        minLines = 3,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("Module / Area", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        suggestedAreas.forEach { tag ->
                            val selected = area.trim().equals(tag, ignoreCase = true)
                            Surface(
                                shape = CircleShape,
                                color = if (selected) IndigoAccent else MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.clip(CircleShape).clickable { area = tag }
                            ) {
                                Text(
                                    tag,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = area,
                        onValueChange = { area = it },
                        label = { Text("Custom Area / Screen") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Text("Priority", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SegmentedControl(
                        options = AppIdeaPriority.values().map { it.rawValue },
                        selectedIndex = AppIdeaPriority.values().indexOf(priority)
                    ) { idx -> priority = AppIdeaPriority.values()[idx] }

                    DropdownSelector(
                        label = "Status",
                        selectedLabel = status.rawValue,
                        options = AppIdeaStatus.values().map { it.rawValue to it },
                        onSelect = { status = it }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Pin Idea to Top", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Switch(checked = isPinned, onCheckedChange = { isPinned = it })
                    }

                    if (ideaToEdit != null) {
                        OutlinedButton(
                            onClick = { showDeleteConfirm = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AppTheme.Loss),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Delete Idea Note")
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(
                        onClick = {
                            portfolioService.saveAppIdeaNote(
                                existingPk = ideaToEdit?.pk,
                                title = title,
                                details = details,
                                area = area,
                                status = status,
                                priority = priority,
                                isPinned = isPinned
                            )
                            onDismiss()
                        },
                        enabled = title.trim().isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) { Text("Save") }
                }
            }
        }
    }

    if (showDeleteConfirm && ideaToEdit != null) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Idea Note?") },
            text = { Text("Delete \"${ideaToEdit.title}\"? This cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        portfolioService.deleteAppIdeaNote(ideaToEdit.pk)
                        showDeleteConfirm = false
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AppTheme.Loss)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }
}
