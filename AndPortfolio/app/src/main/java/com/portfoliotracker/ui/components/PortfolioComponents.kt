package com.portfoliotracker.ui.components

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.portfoliotracker.data.*
import com.portfoliotracker.domain.*
import com.portfoliotracker.domain.Formatters.formatted0
import com.portfoliotracker.domain.Formatters.formatted1
import com.portfoliotracker.domain.Formatters.formatted2
import com.portfoliotracker.domain.Formatters.formattedComma
import com.portfoliotracker.domain.Formatters.formattedCompact
import com.portfoliotracker.domain.Formatters.formattedCurrencyCompact
import com.portfoliotracker.ui.theme.AppCard
import com.portfoliotracker.ui.theme.AppTheme
import com.portfoliotracker.ui.theme.PillBadge
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

// MARK: - Share & Date Helpers

object AndroidFileShare {
    fun shareTextFile(context: Context, filename: String, content: String, mimeType: String = "text/csv") {
        val file = File(context.cacheDir, filename)
        file.writeText(content)
        shareFile(context, file, mimeType)
    }

    fun shareFile(context: Context, file: File, mimeType: String = "*/*") {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
    }

    fun sharePlainText(context: Context, title: String, text: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, title))
    }
}

@Composable
fun DatePickerRow(
    label: String,
    dateMillis: Long,
    onDateSelected: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .clickable {
                val cal = Calendar.getInstance().apply { timeInMillis = dateMillis }
                DatePickerDialog(
                    context,
                    { _, y, m, d ->
                        val picked = Calendar.getInstance().apply {
                            timeInMillis = dateMillis
                            set(Calendar.YEAR, y)
                            set(Calendar.MONTH, m)
                            set(Calendar.DAY_OF_MONTH, d)
                        }
                        onDateSelected(picked.timeInMillis)
                    },
                    cal.get(Calendar.YEAR),
                    cal.get(Calendar.MONTH),
                    cal.get(Calendar.DAY_OF_MONTH)
                ).show()
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                Formatters.formatDateAbbreviated(dateMillis),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.Accent
            )
            Icon(Icons.Default.CalendarToday, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
fun DateTimePickerRow(
    label: String,
    dateMillis: Long,
    onDateSelected: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(AppTheme.Accent.copy(alpha = 0.12f))
                    .clickable {
                        val cal = Calendar.getInstance().apply { timeInMillis = dateMillis }
                        DatePickerDialog(
                            context,
                            { _, y, m, d ->
                                val picked = Calendar.getInstance().apply {
                                    timeInMillis = dateMillis
                                    set(Calendar.YEAR, y)
                                    set(Calendar.MONTH, m)
                                    set(Calendar.DAY_OF_MONTH, d)
                                }
                                onDateSelected(picked.timeInMillis)
                            },
                            cal.get(Calendar.YEAR),
                            cal.get(Calendar.MONTH),
                            cal.get(Calendar.DAY_OF_MONTH)
                        ).show()
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Default.CalendarToday, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(13.dp))
                Text(Formatters.formatDateAbbreviated(dateMillis), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent)
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(AppTheme.Accent.copy(alpha = 0.12f))
                    .clickable {
                        val cal = Calendar.getInstance().apply { timeInMillis = dateMillis }
                        TimePickerDialog(
                            context,
                            { _, h, min ->
                                val picked = Calendar.getInstance().apply {
                                    timeInMillis = dateMillis
                                    set(Calendar.HOUR_OF_DAY, h)
                                    set(Calendar.MINUTE, min)
                                    set(Calendar.SECOND, 0)
                                }
                                onDateSelected(picked.timeInMillis)
                            },
                            cal.get(Calendar.HOUR_OF_DAY),
                            cal.get(Calendar.MINUTE),
                            false
                        ).show()
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(Icons.Default.Schedule, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(13.dp))
                val timeStr = java.text.SimpleDateFormat("h:mm a", Locale.US).format(java.util.Date(dateMillis))
                Text(timeStr, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent)
            }
        }
    }
}

@Composable
fun <T> DropdownSelector(
    label: String,
    selectedLabel: String,
    options: List<Pair<String, T>>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    if (label.isNotEmpty()) {
                        Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(selectedLabel, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Default.ArrowDropDown, contentDescription = null)
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (text, value) ->
                DropdownMenuItem(
                    text = { Text(text, fontSize = 14.sp) },
                    onClick = {
                        expanded = false
                        onSelect(value)
                    }
                )
            }
        }
    }
}

@Composable
fun <T> DropdownSelector(
    label: String,
    selectedText: String,
    options: List<T>,
    optionLabel: (T) -> String,
    modifier: Modifier = Modifier,
    onSelect: (T) -> Unit
) {
    DropdownSelector(
        label = label,
        selectedLabel = selectedText,
        options = options.map { optionLabel(it) to it },
        onSelect = onSelect,
        modifier = modifier
    )
}

@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    modifier: Modifier = Modifier,
    onSelect: (Int) -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEachIndexed { idx, title ->
            val selected = idx == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(vertical = 7.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = title,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// MARK: - Pie Chart View & Allocation Chart/Table Card

data class PieSlice(val label: String, val value: Double)

enum class AllocationDisplayMode(val label: String) {
    CHART("Chart"),
    TABLE("Table")
}

@Composable
fun PieChartView(
    slices: List<PieSlice>,
    size: Dp = 120.dp,
    modifier: Modifier = Modifier,
    onSelectSlice: ((PieSlice) -> Unit)? = null
) {
    val validSlices = remember(slices) { slices.filter { it.value > 0 }.sortedByDescending { it.value } }
    val total = remember(validSlices) { validSlices.sumOf { it.value } }
    if (total <= 0.0) return

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(
            modifier = Modifier
                .size(size)
                .then(
                    if (onSelectSlice != null && validSlices.isNotEmpty()) {
                        Modifier.clickable { onSelectSlice(validSlices.first()) }
                    } else Modifier
                )
        ) {
            var startAngle = -90f
            validSlices.forEachIndexed { index, slice ->
                val sweep = ((slice.value / total) * 360.0).toFloat()
                drawArc(
                    color = AppTheme.ChartColors[index % AppTheme.ChartColors.size],
                    startAngle = startAngle,
                    sweepAngle = sweep,
                    useCenter = true,
                    size = Size(this.size.width, this.size.height)
                )
                startAngle += sweep
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            validSlices.forEachIndexed { index, slice ->
                val pct = (slice.value / total) * 100.0
                val color = AppTheme.ChartColors[index % AppTheme.ChartColors.size]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (onSelectSlice != null) {
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onSelectSlice(slice) }
                                    .padding(vertical = 2.dp)
                            } else Modifier
                        ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(color))
                    Text(
                        text = "${slice.label} (${pct.formatted1()}%)",
                        fontSize = 12.sp,
                        color = if (onSelectSlice != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (onSelectSlice != null) {
                        Spacer(Modifier.weight(1f))
                        Icon(
                            Icons.Default.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun AllocationChartOrTableCard(
    title: String,
    subtitle: String? = null,
    slices: List<PieSlice>,
    currencyCode: String = "INR",
    pieSize: Dp = 120.dp,
    onSelectSlice: ((PieSlice) -> Unit)? = null
) {
    val validSlices = remember(slices) { slices.filter { it.value > 0 }.sortedByDescending { it.value } }
    val totalValue = remember(validSlices) { validSlices.sumOf { it.value } }
    var displayMode by remember { mutableStateOf(AllocationDisplayMode.CHART) }
    val sym = Formatters.currencySymbol(currencyCode)

    if (validSlices.isNotEmpty()) {
        AppCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    AllocationDisplayMode.values().forEach { mode ->
                        val selected = displayMode == mode
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (selected) AppTheme.Accent else Color.Transparent)
                                .clickable { displayMode = mode }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (mode == AllocationDisplayMode.CHART) Icons.Default.PieChart else Icons.Default.TableChart,
                                contentDescription = mode.label,
                                modifier = Modifier.size(12.dp),
                                tint = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                mode.label,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.height(10.dp))

            if (displayMode == AllocationDisplayMode.CHART) {
                PieChartView(
                    slices = validSlices,
                    size = pieSize,
                    onSelectSlice = onSelectSlice
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text("ITEM", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        Text("VALUE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.width(88.dp))
                        Text("SHARE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.width(56.dp))
                    }
                    validSlices.forEachIndexed { index, slice ->
                        val pct = if (totalValue > 0.0) (slice.value / totalValue) * 100.0 else 0.0
                        val color = AppTheme.ChartColors[index % AppTheme.ChartColors.size]
                        val barFraction = (pct / 100.0).toFloat().coerceIn(0.02f, 1f)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (onSelectSlice != null) Modifier.clickable { onSelectSlice(slice) } else Modifier)
                                .padding(vertical = 3.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(color))
                                Text(slice.label, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                Text("$sym${slice.value.formattedCompact(currencyCode)}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.width(88.dp))
                                Row(modifier = Modifier.width(56.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                                    Text("${pct.formatted1()}%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = color)
                                    if (onSelectSlice != null) {
                                        Icon(Icons.Default.ChevronRight, contentDescription = null, modifier = Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(barFraction)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(50))
                                        .background(color)
                                )
                            }
                        }
                        if (index < validSlices.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("Total", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        Text("$sym${totalValue.formattedCompact(currencyCode)}", fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.width(88.dp))
                        Text("100.0%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.width(56.dp))
                    }
                }
            }
        }
    }
}

// MARK: - Timeline Line Chart View (Dual Series: Invested vs Value)

data class TimelinePoint(val dateMillis: Long, val invested: Double, val value: Double)

@Composable
fun TimelineChartView(
    assets: List<AssetEntity>,
    state: PortfolioState,
    currencyCode: String = "INR",
    title: String = "Growth Timeline"
) {
    val points = remember(assets, state.transactions, state.currencies, currencyCode) {
        val allTxs = assets.flatMap { state.transactionsForAsset(it.pk) }
        if (allTxs.isEmpty()) emptyList()
        else {
            val cal = Calendar.getInstance()
            val minTime = allTxs.minOf { it.dateMillis }
            val startCal = Calendar.getInstance().apply {
                timeInMillis = minTime
                set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
            }
            val now = System.currentTimeMillis()
            val dates = mutableListOf<Long>()
            while (startCal.timeInMillis <= now) {
                dates.add(startCal.timeInMillis)
                startCal.add(Calendar.MONTH, 1)
            }
            dates.add(now)
            dates.map { d ->
                var inv = 0.0
                var valSum = 0.0
                for (asset in assets) {
                    val cat = state.categoryFor(asset)
                    val txs = state.transactionsForAsset(asset.pk)
                    val rate = if (currencyCode == "INR" && cat != null) PortfolioMetrics.currentInrExchangeRate(cat, state.currencies) else 1.0
                    inv += PortfolioMetrics.investedValue(asset, cat, txs, d) * rate
                    val units = PortfolioMetrics.totalUnits(asset, cat, txs, d)
                    val hType = asset.holdingType(cat)
                    val latestTxPrice = txs.filter { it.dateMillis <= d && it.pricePerUnit > 0 }.maxByOrNull { it.dateMillis }?.pricePerUnit ?: asset.currentPrice
                    val v = if (hType.isNonUnitized) PortfolioMetrics.currentValue(asset, cat, txs, d)
                    else units * (if (d >= now - 86_400_000L) asset.currentPrice else latestTxPrice)
                    valSum += v * rate
                }
                TimelinePoint(d, inv, valSum)
            }
        }
    }
    if (points.size < 2) return

    val lastVal = points.last().value
    val lastInv = points.last().invested
    val valueColor = if (lastVal >= lastInv) AppTheme.Profit else AppTheme.Loss

    AppCard {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        DualLineChartCanvas(
            points = points.map { Triple(Formatters.formatMonthYear(it.dateMillis), it.invested, it.value) },
            series1Label = "Invested",
            series1Color = AppTheme.Accent,
            series2Label = "Portfolio Value",
            series2Color = valueColor,
            currencyCode = currencyCode
        )
    }
}

@Composable
fun DualLineChartCanvas(
    points: List<Triple<String, Double, Double>>,
    series1Label: String,
    series1Color: Color,
    series2Label: String,
    series2Color: Color,
    currencyCode: String = "INR"
) {
    if (points.size < 2) return
    val maxVal = max(1.0, points.maxOf { max(it.second, it.third) })
    val minVal = min(0.0, points.minOf { min(it.second, it.third) })
    val range = max(1.0, maxVal - minVal)
    val gridColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)

    Row(modifier = Modifier.fillMaxWidth().height(160.dp)) {
        Column(
            modifier = Modifier.fillMaxHeight().padding(end = 6.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(maxVal.formattedCurrencyCompact(currencyCode), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(((maxVal + minVal) / 2.0).formattedCurrencyCompact(currencyCode), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(minVal.formattedCurrencyCompact(currencyCode), fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Canvas(modifier = Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp)) {
            val w = size.width
            val h = size.height
            val stepX = w / max(1, points.size - 1)
            for (g in 0..2) {
                val y = h * g / 2f
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            val p1 = Path()
            val p2 = Path()
            points.forEachIndexed { idx, pt ->
                val x = idx * stepX
                val y1 = h - (((pt.second - minVal) / range) * h).toFloat()
                val y2 = h - (((pt.third - minVal) / range) * h).toFloat()
                if (idx == 0) {
                    p1.moveTo(x, y1)
                    p2.moveTo(x, y2)
                } else {
                    p1.lineTo(x, y1)
                    p2.lineTo(x, y2)
                }
            }
            drawPath(
                p1, color = series1Color,
                style = Stroke(width = 4f, cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            )
            drawPath(
                p2, color = series2Color,
                style = Stroke(width = 5f, cap = StrokeCap.Round)
            )
            points.forEachIndexed { idx, pt ->
                val x = idx * stepX
                val y2 = h - (((pt.third - minVal) / range) * h).toFloat()
                drawCircle(series2Color, radius = 5f, center = Offset(x, y2))
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(series1Color))
            Text(series1Label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(series2Color))
            Text(series2Label, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.weight(1f))
        Text("${points.first().first} → ${points.last().first}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

// MARK: - Simple Bar Chart View

@Composable
fun SimpleBarChartView(
    bars: List<Pair<String, Double>>,
    barColor: Color = AppTheme.Accent,
    currencyCode: String = "INR",
    height: Dp = 150.dp
) {
    if (bars.isEmpty()) return
    val maxVal = max(1.0, bars.maxOf { it.second })
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(height),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            bars.forEach { (label, valDouble) ->
                val frac = (max(0.0, valDouble) / maxVal).toFloat()
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom
                ) {
                    if (valDouble > 0) {
                        Text(
                            text = valDouble.formattedCurrencyCompact(currencyCode),
                            fontSize = 8.sp,
                            maxLines = 1,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.65f)
                            .fillMaxHeight(max(0.03f, frac * 0.78f))
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(barColor)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = label,
                        fontSize = 9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

// MARK: - Pagination View

@Composable
fun PaginationView(
    currentPage: Int,
    totalPages: Int,
    onPageChange: (Int) -> Unit
) {
    if (totalPages <= 1) return
    val skipCount = 5
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = { onPageChange(max(1, currentPage - skipCount)) }, enabled = currentPage > 1) {
            Icon(Icons.Default.FastRewind, contentDescription = "Skip back")
        }
        IconButton(onClick = { onPageChange(max(1, currentPage - 1)) }, enabled = currentPage > 1) {
            Icon(Icons.Default.ChevronLeft, contentDescription = "Previous")
        }
        Text(
            text = "Page $currentPage of $totalPages",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
        IconButton(onClick = { onPageChange(min(totalPages, currentPage + 1)) }, enabled = currentPage < totalPages) {
            Icon(Icons.Default.ChevronRight, contentDescription = "Next")
        }
        IconButton(onClick = { onPageChange(min(totalPages, currentPage + skipCount)) }, enabled = currentPage < totalPages) {
            Icon(Icons.Default.FastForward, contentDescription = "Skip forward")
        }
    }
}

// MARK: - Asset Last Updated Badge & Card

@Composable
fun AssetLastUpdatedBadge(asset: AssetEntity, prefix: String = "Updated:", compactPill: Boolean = false) {
    val text = Formatters.minimalFreshnessText(asset.lastUpdatedDateRawMillis)
    val color = when (Formatters.freshnessColorType(asset.lastUpdatedDateRawMillis)) {
        1 -> AppTheme.Profit
        2 -> AppTheme.Accent
        3 -> AppTheme.Warning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val label = if (prefix.isBlank()) text else "$prefix $text"
    Row(
        modifier = if (compactPill) {
            Modifier
                .clip(CircleShape)
                .background(color.copy(alpha = 0.12f))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        } else Modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = Icons.Default.History,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(11.dp)
        )
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun AssetLastUpdatedCard(
    asset: AssetEntity,
    onUpdateDate: (Long?) -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    var showCustomPicker by remember { mutableStateOf(false) }
    var customMillis by remember(asset.pk) { mutableStateOf(asset.lastUpdatedDateRawMillis ?: System.currentTimeMillis()) }

    val color = when (Formatters.freshnessColorType(asset.lastUpdatedDateRawMillis)) {
        1 -> AppTheme.Profit
        2 -> AppTheme.Accent
        3 -> AppTheme.Warning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    AppCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(color.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.History, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("LAST UPDATED", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = asset.lastUpdatedDateRawMillis?.let { Formatters.formatDateTimeAbbreviated(it) } ?: "Not set yet",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            Box {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(AppTheme.Accent.copy(alpha = 0.12f))
                        .clickable { showMenu = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text("Update Date", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent, maxLines = 1, softWrap = false)
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(14.dp))
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Mark Updated Today") },
                        onClick = { showMenu = false; onUpdateDate(System.currentTimeMillis()) }
                    )
                    DropdownMenuItem(
                        text = { Text("Choose Specific Date...") },
                        onClick = {
                            showMenu = false
                            customMillis = asset.lastUpdatedDateRawMillis ?: System.currentTimeMillis()
                            showCustomPicker = true
                        }
                    )
                    if (asset.lastUpdatedDateRawMillis != null) {
                        DropdownMenuItem(
                            text = { Text("Clear Updated Date", color = AppTheme.Loss) },
                            onClick = { showMenu = false; onUpdateDate(null) }
                        )
                    }
                }
            }
        }
    }

    if (showCustomPicker) {
        AlertDialog(
            onDismissRequest = { showCustomPicker = false },
            title = { Text("Update Asset Date") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DateTimePickerRow("Date & Time", customMillis, { customMillis = it })
                    TextButton(onClick = { customMillis = System.currentTimeMillis() }) {
                        Text("Set to Current Date & Time")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onUpdateDate(customMillis); showCustomPicker = false }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showCustomPicker = false }) { Text("Cancel") }
            }
        )
    }
}

// MARK: - FI Calculation Card & FI Settings Sheet

@Composable
fun FICalculationCard(
    currentNetWorth: Double,
    prefs: AppPreferences,
    onSaveSettings: (Double, Long, Double, Double, Double) -> Unit
) {
    var showSettings by remember { mutableStateOf(false) }
    var expandedMilestones by remember { mutableStateOf(false) }

    val projection = remember(currentNetWorth, prefs) {
        FICalculator.projectFI(
            currentNetWorth = currentNetWorth,
            targetGoal = prefs.fiTargetGoal,
            birthDateMillis = prefs.fiBirthDateMillis,
            monthlySIP = prefs.fiMonthlySIP,
            returnRate = prefs.fiReturnRate,
            inflationRate = prefs.fiInflationRate,
            safeWithdrawalRate = prefs.fiSafeWithdrawalRate
        )
    }

    AppCard {
        // Header Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.LocalFireDepartment,
                    contentDescription = null,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                        .drawWithCache {
                            val flameBrush = Brush.verticalGradient(
                                colors = listOf(Color(0xFFFF9F0A), Color(0xFFFF453A))
                            )
                            onDrawWithContent {
                                drawContent()
                                drawRect(brush = flameBrush, blendMode = BlendMode.SrcAtop)
                            }
                        },
                    tint = Color.White
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        "FINANCIAL INDEPENDENCE (FI)",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Freedom Projection & Goal Tracker",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 18.sp
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(AppTheme.Accent.copy(alpha = 0.14f))
                    .clickable { showSettings = true }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = null,
                    tint = AppTheme.Accent,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    "Edit Target",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = AppTheme.Accent,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(12.dp))

        // Goal Progress Bar & Metrics
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                .padding(12.dp)
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "Target: ${Formatters.formatTargetGoalINR(projection.targetGoal)}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "${projection.progressPercentage.formatted1()}% Achieved",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = AppTheme.Accent
                )
            }
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((projection.progressPercentage / 100.0).toFloat().coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(AppTheme.Accent, Color(0xFF2196F3))))
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "Current: ₹${currentNetWorth.formattedCompact("INR")}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                val rem = max(0.0, projection.targetGoal - currentNetWorth)
                Text(
                    "Remaining: ₹${rem.formattedCompact("INR")}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Primary FI Achievement Time Highlight Card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(AppTheme.Accent.copy(alpha = 0.08f))
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "TIME TO FI",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (projection.monthsNeeded == 0) {
                    Text(
                        "ACHIEVED! 🎉",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = AppTheme.Profit
                    )
                } else {
                    Text(
                        "${projection.monthsNeeded / 12} yrs ${projection.monthsNeeded % 12} mos",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 21.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(36.dp)
                    .background(MaterialTheme.colorScheme.outline)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "TARGET FI DATE",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    Formatters.formatMonthYear(projection.targetDateMillis),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 21.sp,
                    color = AppTheme.Accent
                )
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(36.dp)
                    .background(MaterialTheme.colorScheme.outline)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "AGE AT FI",
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "${projection.ageAtFI.formatted1()} yrs",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        // Statistics Grid (4 Key Stats)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FIStatTile(
                title = "Monthly SIP",
                value = "₹${projection.monthlySIP.formattedCompact("INR")}",
                subtitle = "Current Contribution",
                icon = Icons.Default.NorthEast,
                badgeShape = RoundedCornerShape(5.dp),
                modifier = Modifier.weight(1f)
            )
            FIStatTile(
                title = "Assumed Return",
                value = "${projection.returnRate.formatted1()}% p.a.",
                subtitle = "CAGR Growth Rate",
                icon = Icons.Default.ShowChart,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FIStatTile(
                title = "Passive Income (${projection.safeWithdrawalRate.formatted0()}% SWR)",
                value = "₹${(projection.annualPassiveIncomeAtFI / 100_000).formatted1()} Lakh/yr",
                subtitle = "₹${projection.monthlyPassiveIncomeAtFI.formattedCompact("INR")}/mo",
                icon = Icons.Default.CurrencyRupee,
                badgeShape = CircleShape,
                modifier = Modifier.weight(1f)
            )
            FIStatTile(
                title = "Current Age",
                value = "${projection.currentAge} Years",
                subtitle = "Date of Birth Setting",
                icon = Icons.Default.Person,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expandedMilestones = !expandedMilestones }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Milestone Roadmap", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    if (expandedMilestones) "Hide Details" else "Show Details",
                    fontSize = 12.sp,
                    color = AppTheme.Accent
                )
                Icon(
                    imageVector = if (expandedMilestones) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = null,
                    tint = AppTheme.Accent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        if (expandedMilestones) {
            Spacer(Modifier.height(4.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                projection.milestones.forEach { m ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (m.isAchieved) AppTheme.Profit.copy(alpha = 0.08f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            )
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(
                                if (m.isAchieved) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (m.isAchieved) AppTheme.Profit else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Column {
                                Text(m.label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text("Goal: ₹${m.targetAmount.formattedCompact("INR")}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            if (m.isAchieved) {
                                Text("Achieved", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Profit)
                            } else {
                                Text(Formatters.formatMonthYear(m.targetDateMillis), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = AppTheme.Accent)
                                Text("Age ${m.ageAtMilestone.formatted1()}", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        FISettingsDialog(
            prefs = prefs,
            onDismiss = { showSettings = false },
            onSave = { goal, dob, sip, ret, inf ->
                onSaveSettings(goal, dob, sip, ret, inf)
                showSettings = false
            }
        )
    }
}

@Composable
private fun FIStatTile(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    badgeShape: androidx.compose.ui.graphics.Shape? = null
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(AppTheme.Accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            if (badgeShape != null) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(badgeShape)
                        .background(AppTheme.Accent),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(13.dp)
                    )
                }
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = AppTheme.Accent,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                value,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                fontSize = 9.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun FISettingsDialog(
    prefs: AppPreferences,
    onDismiss: () -> Unit,
    onSave: (Double, Long, Double, Double, Double) -> Unit
) {
    var targetGoalStr by remember { mutableStateOf(prefs.fiTargetGoal.formatted0()) }
    var birthDateMillis by remember { mutableStateOf(prefs.fiBirthDateMillis) }
    var sipStr by remember { mutableStateOf(prefs.fiMonthlySIP.formatted0()) }
    var returnStr by remember { mutableStateOf(prefs.fiReturnRate.formatted1()) }
    var inflationStr by remember { mutableStateOf(prefs.fiInflationRate.formatted1()) }

    val presets = listOf(
        "₹3 Cr" to 30_000_000.0,
        "₹5 Cr" to 50_000_000.0,
        "₹7 Cr" to 70_000_000.0,
        "₹10 Cr" to 100_000_000.0,
        "₹15 Cr" to 150_000_000.0,
        "₹20 Cr" to 200_000_000.0
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("FI Calculation Settings") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Target Goal", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(presets) { (lbl, amt) ->
                        FilterChip(
                            selected = targetGoalStr.toDoubleOrNull() == amt,
                            onClick = { targetGoalStr = amt.toLong().toString() },
                            label = { Text(lbl, fontSize = 11.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = targetGoalStr,
                    onValueChange = { targetGoalStr = it },
                    label = { Text("Target Goal (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "Enter your freedom target amount in INR. Example: ₹7 Crore = 7,00,00,000.",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                DatePickerRow("Date of Birth", birthDateMillis, { birthDateMillis = it })
                Text("Current Calculated Age: ${FICalculator.calculateCurrentAge(birthDateMillis)} years", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = sipStr,
                    onValueChange = { sipStr = it },
                    label = { Text("Monthly SIP (₹)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Expected Return (p.a. %)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${(returnStr.toDoubleOrNull() ?: 0.0).formatted2()}%", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Expected Inflation (p.a. %)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${(inflationStr.toDoubleOrNull() ?: 0.0).formatted2()}%", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = returnStr,
                        onValueChange = { returnStr = it },
                        label = { Text("Expected Return %") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = inflationStr,
                        onValueChange = { inflationStr = it },
                        label = { Text("Inflation %") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Safe Withdrawal Rate (SWR)", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("${prefs.fiSafeWithdrawalRate.formatted2()}%", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val goal = targetGoalStr.toDoubleOrNull()?.takeIf { it > 0 } ?: prefs.fiTargetGoal
                val sip = sipStr.toDoubleOrNull()?.coerceAtLeast(0.0) ?: prefs.fiMonthlySIP
                val ret = returnStr.toDoubleOrNull()?.coerceAtLeast(0.0) ?: prefs.fiReturnRate
                val inf = inflationStr.toDoubleOrNull()?.coerceAtLeast(0.0) ?: prefs.fiInflationRate
                onSave(goal, birthDateMillis, sip, ret, inf)
            }) { Text("Save & Calculate") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

// MARK: - Holding Age Distribution Card

@Composable
fun HoldingAgeDistributionCard(
    assets: List<AssetEntity>,
    state: PortfolioState,
    title: String = "Holding Age Distribution",
    displayInINR: Boolean = true,
    currencyCode: String? = null
) {
    val unitizedAssets = remember(assets, state.categories) {
        assets.filter { !state.holdingTypeFor(it).isNonUnitized }
    }
    if (unitizedAssets.isEmpty()) return

    val resolvedCurrency = currencyCode ?: if (displayInINR) "INR" else (unitizedAssets.firstOrNull()?.let { state.categoryFor(it)?.currencyCode } ?: "INR")
    val fmtCode = if (displayInINR) "INR" else resolvedCurrency
    val sym = Formatters.currencySymbol(fmtCode)

    val bucketDefs = listOf(
        Triple("<1Y", "< 1 year", Color(0xFFFF453A)),
        Triple("1–2Y", "1–2 years", Color(0xFFFF9F0A)),
        Triple("2–3Y", "2–3 years", Color(0xFFFFD60A)),
        Triple("3–4Y", "3–4 years", Color(0xFF64D2FF)),
        Triple("4–5Y", "4–5 years", Color(0xFF0A84FF)),
        Triple("5–7Y", "5–7 years", Color(0xFF5E5CE6)),
        Triple("7–10Y", "7–10 years", Color(0xFFBF5AF2)),
        Triple("10Y+", "10+ years", Color(0xFF30D158))
    )

    val computed = remember(unitizedAssets, state.transactions, state.currencies, displayInINR) {
        val values = DoubleArray(8)
        val units = DoubleArray(8)
        for (asset in unitizedAssets) {
            val cat = state.categoryFor(asset)
            val txs = state.transactionsForAsset(asset.pk)
            val taxRes = FifoCalculator.calculateTax(asset, cat, txs, state.currencies, 0.30)
            for (lot in taxRes.activeLots) {
                val yrs = lot.holdingAgeDays / 365.25
                val idx = when {
                    yrs < 1.0 -> 0
                    yrs < 2.0 -> 1
                    yrs < 3.0 -> 2
                    yrs < 4.0 -> 3
                    yrs < 5.0 -> 4
                    yrs < 7.0 -> 5
                    yrs < 10.0 -> 6
                    else -> 7
                }
                val v = if (displayInINR) lot.remainingUnits * lot.currentPriceINR else lot.remainingUnits * lot.currentPrice
                values[idx] += v
                units[idx] += lot.remainingUnits
            }
        }
        values to units
    }

    val totalUnits = computed.second.sum()
    val totalVal = computed.first.sum()
    if (totalUnits <= 0.0001) return

    val fivePlusVal = computed.first[5] + computed.first[6] + computed.first[7]
    val fivePlusUnits = computed.second[5] + computed.second[6] + computed.second[7]
    val fivePlusPct = if (totalVal > 0.0) (fivePlusVal / totalVal) * 100.0 else 0.0
    val fivePlusCaption = when {
        fivePlusPct >= 50.0 -> "🏆 Strong long-term compounding core!"
        fivePlusPct > 0.0 -> "🌱 Growing long-term wealth foundation."
        else -> "⏳ Keep holding to build 5+ year compounding."
    }

    fun fmtUnits(u: Double): String {
        return if (kotlin.math.abs(u - kotlin.math.round(u)) < 0.005) u.formatted0() else u.formatted2()
    }

    AppCard {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
                "$sym${totalVal.formattedCompact(fmtCode)}",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = AppTheme.Accent
            )
            Text(
                "${fmtUnits(totalUnits)} units",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(10.dp))

        Text("HOLDING AGE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("5+ Years", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    "$sym${fivePlusVal.formattedCompact(fmtCode)} · ${fmtUnits(fivePlusUnits)} units",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                "${fivePlusPct.formatted0()}%",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = AppTheme.Profit
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(fivePlusCaption, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        if (totalVal > 0.0) {
            Spacer(Modifier.height(10.dp))
            val activeIndices = bucketDefs.indices.filter { computed.second[it] > 0.0001 && computed.first[it] > 0.0 }
            if (activeIndices.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    activeIndices.forEach { idx ->
                        val w = (computed.first[idx] / totalVal).toFloat().coerceAtLeast(0.02f)
                        Box(modifier = Modifier.weight(w).fillMaxHeight().background(bucketDefs[idx].third))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    activeIndices.forEach { idx ->
                        val w = (computed.first[idx] / totalVal).toFloat().coerceAtLeast(0.02f)
                        Box(modifier = Modifier.weight(w), contentAlignment = Alignment.Center) {
                            Text(
                                bucketDefs[idx].first,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("AGE DISTRIBUTION", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Cash (Units × CMP) & Units", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            bucketDefs.forEachIndexed { idx, (_, fullLbl, color) ->
                val valAmt = computed.first[idx]
                val uAmt = computed.second[idx]
                if (uAmt > 0.0001) {
                    val pct = if (totalVal > 0.0) (valAmt / totalVal) * 100.0 else 0.0
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(color))
                                Text(fullLbl, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                PillBadge("${pct.formatted1()}%", color)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("$sym${valAmt.formattedCompact(fmtCode)}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                                Text("${fmtUnits(uAmt)} units", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(5.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth((pct / 100.0).toFloat().coerceIn(0f, 1f))
                                    .fillMaxHeight()
                                    .clip(CircleShape)
                                    .background(color)
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                }
            }
        }
    }
}

// MARK: - Asset Notes & Reminders Section Cards

@Composable
fun AssetNotesSectionCard(
    notes: List<AssetNoteEntity>,
    onAddNote: () -> Unit,
    onEditNote: (AssetNoteEntity) -> Unit,
    onDeleteNote: (AssetNoteEntity) -> Unit
) {
    val sorted = remember(notes) { notes.sortedByDescending { it.dateMillis } }
    AppCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Description, contentDescription = null, tint = AppTheme.Warning, modifier = Modifier.size(18.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("INVESTMENT THESIS & NOTES", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (sorted.isNotEmpty()) PillBadge("${sorted.size}", AppTheme.Accent)
                    }
                    Text("Revisit your thought process and rationale over time.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                "Add Note",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.Accent,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(AppTheme.Accent.copy(alpha = 0.12f))
                    .clickable(onClick = onAddNote)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        if (sorted.isEmpty()) {
            Text("No notes recorded for this asset yet.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                sorted.forEach { note ->
                    var menuOpen by remember { mutableStateOf(false) }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(10.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(note.title, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(Formatters.formatDateAbbreviated(note.dateMillis), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Box {
                                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.MoreHoriz, contentDescription = "Options", modifier = Modifier.size(18.dp))
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                    DropdownMenuItem(text = { Text("Edit Note") }, onClick = { menuOpen = false; onEditNote(note) })
                                    DropdownMenuItem(text = { Text("Delete Note", color = AppTheme.Loss) }, onClick = { menuOpen = false; onDeleteNote(note) })
                                }
                            }
                        }
                        if (note.noteDescription.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(note.noteDescription, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AssetRemindersSectionCard(
    reminders: List<AssetReminderEntity>,
    onAddReminder: () -> Unit,
    onToggleComplete: (AssetReminderEntity) -> Unit,
    onEditReminder: (AssetReminderEntity) -> Unit,
    onDeleteReminder: (AssetReminderEntity) -> Unit
) {
    val sorted = remember(reminders) { reminders.sortedBy { it.eventDateMillis } }
    val activeCount = sorted.count { !it.isCompleted }
    val now = System.currentTimeMillis()
    AppCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Notifications, contentDescription = null, tint = AppTheme.Accent, modifier = Modifier.size(18.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("REMINDERS & WATCH EVENTS", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        PillBadge("$activeCount Active", if (activeCount > 0) AppTheme.Accent else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("Schedule earnings watch, policy renewal, or review dates.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                "Add",
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = AppTheme.Accent,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(AppTheme.Accent.copy(alpha = 0.12f))
                    .clickable(onClick = onAddReminder)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        if (sorted.isEmpty()) {
            Text("No watch events or reminders scheduled.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sorted.forEach { rem ->
                    var menuOpen by remember { mutableStateOf(false) }
                    val overdue = !rem.isCompleted && rem.eventDateMillis < now
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(onClick = { onToggleComplete(rem) }, modifier = Modifier.size(28.dp)) {
                            Icon(
                                if (rem.isCompleted) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (rem.isCompleted) AppTheme.Profit else AppTheme.Accent
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    rem.title,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textDecoration = if (rem.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                                )
                                if (overdue) Icon(Icons.Default.Warning, contentDescription = null, tint = AppTheme.Loss, modifier = Modifier.size(13.dp))
                            }
                            Text(
                                Formatters.formatDateTimeAbbreviated(rem.eventDateMillis),
                                fontSize = 11.sp,
                                color = if (overdue) AppTheme.Loss else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (rem.notes.isNotEmpty()) Text(rem.notes, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                                Icon(Icons.Default.MoreHoriz, contentDescription = "Options", modifier = Modifier.size(18.dp))
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(text = { Text("Edit Reminder") }, onClick = { menuOpen = false; onEditReminder(rem) })
                                DropdownMenuItem(text = { Text("Delete Reminder", color = AppTheme.Loss) }, onClick = { menuOpen = false; onDeleteReminder(rem) })
                            }
                        }
                    }
                }
            }
        }
    }
}

// MARK: - Asset Inflows View

enum class InflowPeriodType(val rawValue: String) {
    MONTHLY("Monthly"), YEARLY("Yearly"), LIFETIME("Lifetime"), CUSTOM("Custom")
}

@Composable
fun AssetInflowsView(
    asset: AssetEntity,
    category: CategoryEntity?,
    transactions: List<AssetTransactionEntity>,
    currencies: List<CurrencyEntity>,
    state: PortfolioState,
    displayInINR: Boolean,
    onSetReinvested: (Long, Boolean) -> Unit
) {
    var periodType by remember { mutableStateOf(InflowPeriodType.MONTHLY) }
    val cal = Calendar.getInstance()
    var selectedYear by remember { mutableStateOf(cal.get(Calendar.YEAR)) }
    var selectedMonth by remember { mutableStateOf(cal.get(Calendar.MONTH) + 1) }
    var customStartMillis by remember {
        mutableStateOf(Calendar.getInstance().apply { add(Calendar.MONTH, -1) }.timeInMillis)
    }
    var customEndMillis by remember { mutableStateOf(System.currentTimeMillis()) }

    val availableYears = remember(transactions) {
        val years = transactions.map {
            Calendar.getInstance().apply { timeInMillis = it.dateMillis }.get(Calendar.YEAR)
        }.toMutableSet()
        years.add(Calendar.getInstance().get(Calendar.YEAR))
        years.sortedDescending()
    }

    val filtered = remember(transactions, periodType, selectedYear, selectedMonth, customStartMillis, customEndMillis) {
        val c = Calendar.getInstance()
        val sDay = Formatters.startOfDayMillis(customStartMillis)
        val eDay = Formatters.endOfDayMillis(customEndMillis)
        transactions.filter { tx ->
            c.timeInMillis = tx.dateMillis
            when (periodType) {
                InflowPeriodType.MONTHLY -> c.get(Calendar.YEAR) == selectedYear && (c.get(Calendar.MONTH) + 1) == selectedMonth
                InflowPeriodType.YEARLY -> c.get(Calendar.YEAR) == selectedYear
                InflowPeriodType.LIFETIME -> true
                InflowPeriodType.CUSTOM -> tx.dateMillis in sDay..eDay
            }
        }.sortedByDescending { it.dateMillis }
    }

    val rate = category?.let { PortfolioMetrics.currentInrExchangeRate(it, currencies) } ?: 1.0
    val useInr = displayInINR && category?.currencyCode != "INR"
    val fmtCode = if (displayInINR) "INR" else (category?.currencyCode ?: "INR")
    val sym = Formatters.currencySymbol(fmtCode)
    val summary = remember(filtered, state, useInr, rate) {
        PortfolioMetrics.calculateFlowSummary(filtered, state) { tx ->
            if (useInr) (tx.inrExchangeRate ?: rate) else 1.0
        }
    }
    val hType = asset.holdingType(category)
    val monthNames = java.text.DateFormatSymbols(Locale.US).months

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        AppCard {
            SegmentedControl(
                options = InflowPeriodType.values().map { it.rawValue },
                selectedIndex = periodType.ordinal,
                onSelect = { periodType = InflowPeriodType.values()[it] }
            )
            Spacer(Modifier.height(10.dp))
            when (periodType) {
                InflowPeriodType.MONTHLY -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownSelector(
                        label = "Month",
                        selectedLabel = monthNames[selectedMonth - 1],
                        options = (1..12).map { monthNames[it - 1] to it },
                        onSelect = { selectedMonth = it },
                        modifier = Modifier.weight(1f)
                    )
                    DropdownSelector(
                        label = "Year",
                        selectedLabel = selectedYear.toString(),
                        options = availableYears.map { it.toString() to it },
                        onSelect = { selectedYear = it },
                        modifier = Modifier.weight(1f)
                    )
                }
                InflowPeriodType.YEARLY -> DropdownSelector(
                    label = "Year",
                    selectedLabel = selectedYear.toString(),
                    options = availableYears.map { it.toString() to it },
                    onSelect = { selectedYear = it }
                )
                InflowPeriodType.CUSTOM -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DatePickerRow("From", customStartMillis, { customStartMillis = it })
                    DatePickerRow("To", customEndMillis, { customEndMillis = it })
                }
                InflowPeriodType.LIFETIME -> Unit
            }
        }

        AppCard {
            Text("INFLOWS & OUTFLOWS SUMMARY", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column {
                    Text("New Inflows", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("$sym${summary.newInvestmentInflow.formattedCompact(fmtCode)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.Accent)
                }
                if (summary.rebalancedVolume > 0) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Rebalanced", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("$sym${summary.rebalancedVolume.formattedCompact(fmtCode)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.AccentSecondary)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("Withdrawn", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("$sym${summary.cashedOutSellVolume.formattedCompact(fmtCode)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = AppTheme.Loss)
                }
            }
            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Net Cash Flow (Excl. Rebalanced)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "$sym${summary.netCashFlow.formattedCompact(fmtCode)}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (summary.netCashFlow >= 0) AppTheme.Profit else AppTheme.Loss
                )
            }
        }

        AppCard {
            Text("Period Transactions (${filtered.size})", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            if (filtered.isEmpty()) {
                Text("No transactions in this period.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    filtered.forEach { tx ->
                        val amt = tx.amount(hType) * (if (useInr) (tx.inrExchangeRate ?: rate) else 1.0)
                        val isSell = tx.isSellOrWithdrawal(hType)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
                                .padding(10.dp)
                        ) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column {
                                    Text(tx.config(hType).displayName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(Formatters.formatDateAbbreviated(tx.dateMillis), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text("$sym${amt.formattedComma()}", fontSize = 13.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                            }
                            if (isSell) {
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (tx.isReinvested == null) {
                                        OutlinedButton(
                                            onClick = { onSetReinvested(tx.pk, true) },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                            modifier = Modifier.height(28.dp)
                                        ) { Text("Reinvest", fontSize = 11.sp) }
                                        OutlinedButton(
                                            onClick = { onSetReinvested(tx.pk, false) },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                            modifier = Modifier.height(28.dp)
                                        ) { Text("Cash Out", fontSize = 11.sp) }
                                    } else {
                                        PillBadge(
                                            if (tx.isReinvested) "REBALANCED" else "CASHED OUT",
                                            if (tx.isReinvested) AppTheme.AccentSecondary else AppTheme.Loss
                                        )
                                        TextButton(
                                            onClick = { onSetReinvested(tx.pk, !tx.isReinvested) },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                            modifier = Modifier.height(26.dp)
                                        ) {
                                            Text(if (tx.isReinvested) "Switch to Cashed Out" else "Switch to Rebalanced", fontSize = 10.sp)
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
