package com.portfoliotracker.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowDropUp
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.portfoliotracker.domain.Formatters
import com.portfoliotracker.domain.Formatters.formatted2
import com.portfoliotracker.domain.Formatters.formattedCompact
import kotlin.math.abs

object AppTheme {
    val Accent = Color(0xFF0A84FF)
    val AccentSecondary = Color(0xFF5E5CE6)
    val Profit = Color(0xFF30D158)
    val Gain = Color(0xFF30D158)
    val Loss = Color(0xFFFF453A)
    val Warning = Color(0xFFFF9F0A)

    val HeroGradient = Brush.linearGradient(listOf(Accent, AccentSecondary))
    val ProfitGradient = Brush.horizontalGradient(listOf(Profit, Color(0xFF28CD41)))
    val LossGradient = Brush.horizontalGradient(listOf(Loss, Color(0xFFFF3B30)))

    val ChartColors = listOf(
        Color(0xFF0A84FF),
        Color(0xFF30D158),
        Color(0xFFFF9F0A),
        Color(0xFFBF5AF2),
        Color(0xFFFF453A),
        Color(0xFF64D2FF),
        Color(0xFFFFD60A),
        Color(0xFFAC8E68),
        Color(0xFF5E5CE6),
        Color(0xFFFF375F)
    )

    fun parseHexColor(hex: String, fallback: Color = Accent): Color {
        val clean = hex.trim().removePrefix("#")
        return runCatching {
            when (clean.length) {
                6 -> Color(("FF$clean").toLong(16))
                8 -> Color(clean.toLong(16))
                else -> fallback
            }
        }.getOrDefault(fallback)
    }
}

private val LightColorScheme = lightColorScheme(
    primary = AppTheme.Accent,
    onPrimary = Color.White,
    secondary = AppTheme.AccentSecondary,
    onSecondary = Color.White,
    background = Color(0xFFF2F2F7),
    onBackground = Color(0xFF1C1C1E),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFFE5E5EA),
    onSurfaceVariant = Color(0xFF636366),
    error = AppTheme.Loss,
    outline = Color(0x14000000)
)

private val DarkColorScheme = darkColorScheme(
    primary = AppTheme.Accent,
    onPrimary = Color.White,
    secondary = AppTheme.AccentSecondary,
    onSecondary = Color.White,
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF1C1C1E),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFFAEAEB2),
    error = AppTheme.Loss,
    outline = Color(0x1FFFFFFF)
)

@Composable
fun PortfolioTrackerTheme(
    colorSchemeOption: String = "system",
    content: @Composable () -> Unit
) {
    val darkTheme = when (colorSchemeOption) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        content = content
    )
}

@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = containerColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)),
        shadowElevation = 2.dp
    ) {
        Column(modifier = Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun GainLossBadge(
    value: Double,
    percentage: Double? = null,
    isCompact: Boolean = false,
    currencyCode: String = "INR"
) {
    val isPositive = value >= 0.0
    val color = if (isPositive) AppTheme.Profit else AppTheme.Loss
    val prefix = if (isPositive) "+" else ""
    val sym = Formatters.currencySymbol(currencyCode)
    val text = if (percentage != null) {
        "$prefix${percentage.formatted2()}%"
    } else {
        "$prefix$sym${abs(value).formattedCompact(if (Formatters.isInrCurrency(currencyCode)) "INR" else currencyCode)}"
    }

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = if (isCompact) 6.dp else 8.dp, vertical = if (isCompact) 2.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Icon(
            imageVector = if (isPositive) Icons.Default.ArrowDropUp else Icons.Default.ArrowDropDown,
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(if (isCompact) 14.dp else 16.dp)
        )
        Text(
            text = text,
            color = color,
            fontSize = if (isCompact) 11.sp else 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun PillBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        color = color,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}
