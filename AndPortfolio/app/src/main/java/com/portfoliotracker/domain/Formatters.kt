package com.portfoliotracker.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

object Formatters {
    private val inrLocale = Locale("en", "IN")
    private val usLocale = Locale.US

    fun Double.formatted0(): String = String.format(usLocale, "%.0f", this)
    fun Double.formatted1(): String = String.format(usLocale, "%.1f", this)
    fun Double.formatted2(): String = String.format(usLocale, "%.2f", this)
    fun Double.formattedPlain(): String {
        if (!isFinite()) return "0"
        return BigDecimal.valueOf(this).stripTrailingZeros().toPlainString()
    }

    fun Double.formattedComma(): String {
        val nf = NumberFormat.getNumberInstance(inrLocale).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        return nf.format(this)
    }

    fun Double.formattedIndianRupees(includeDecimal: Boolean = false): String {
        val nf = NumberFormat.getNumberInstance(inrLocale).apply {
            minimumFractionDigits = if (includeDecimal) 2 else 0
            maximumFractionDigits = if (includeDecimal) 2 else 0
        }
        return nf.format(this)
    }

    fun isInrCurrency(currencyCode: String): Boolean {
        val clean = currencyCode.trim().uppercase(usLocale)
        return clean.isEmpty() || clean == "INR" || clean == "₹" || clean == "RS" ||
            clean == "RS." || clean == "RUPEES" || clean == "RUPEE"
    }

    fun currencySymbol(currencyCode: String): String {
        val clean = currencyCode.trim().uppercase(usLocale)
        return when {
            isInrCurrency(clean) -> "₹"
            clean == "USD" -> "$"
            clean == "EUR" -> "€"
            clean == "GBP" -> "£"
            clean == "JPY" -> "¥"
            else -> "$clean "
        }
    }

    fun Double.formattedCompact(currencyCode: String = "INR"): String {
        if (this == 0.0) return "0.00"
        val sign = if (this < 0) "-" else ""
        val absVal = abs(this)
        val inr = isInrCurrency(currencyCode)
        val nf = DecimalFormat("#,##0.00", DecimalFormatSymbols(usLocale))

        return if (inr) {
            when {
                absVal >= 10_000_000.0 -> "$sign${nf.format(absVal / 10_000_000.0)} Cr"
                absVal >= 100_000.0 -> "$sign${nf.format(absVal / 100_000.0)} L"
                absVal >= 1_000.0 -> "$sign${nf.format(absVal / 1_000.0)} K"
                else -> "$sign${nf.format(absVal)}"
            }
        } else {
            when {
                absVal >= 1_000_000_000.0 -> "$sign${nf.format(absVal / 1_000_000_000.0)} B"
                absVal >= 1_000_000.0 -> "$sign${nf.format(absVal / 1_000_000.0)} M"
                absVal >= 1_000.0 -> "$sign${nf.format(absVal / 1_000.0)} K"
                else -> "$sign${nf.format(absVal)}"
            }
        }
    }

    fun Double.formattedCurrencyCompact(currencyCode: String = "INR", symbol: String? = null): String {
        val sym = symbol ?: currencySymbol(currencyCode)
        val compact = this.formattedCompact(currencyCode)
        return if (compact.startsWith("-")) {
            "-${sym}${compact.drop(1)}"
        } else {
            "${sym}${compact}"
        }
    }

    fun BigDecimal.rounded(scale: Int = 2): BigDecimal =
        this.setScale(scale, RoundingMode.HALF_UP)

    fun BigDecimal.formattedINR(showSymbol: Boolean = true): String {
        val nf = NumberFormat.getNumberInstance(inrLocale).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }
        val str = nf.format(this.rounded(2).toDouble())
        return if (showSymbol) "₹$str" else str
    }

    fun BigDecimal.formattedINRCompact(): String =
        this.toDouble().formattedCurrencyCompact("INR")

    fun formatDateAbbreviated(millis: Long): String {
        val sdf = SimpleDateFormat("dd MMM yyyy", usLocale)
        return sdf.format(Date(millis))
    }

    fun formatDateShort(millis: Long): String {
        val sdf = SimpleDateFormat("dd/MM/yy", usLocale)
        return sdf.format(Date(millis))
    }

    fun formatDateTimeAbbreviated(millis: Long): String {
        val sdf = SimpleDateFormat("dd MMM yyyy, h:mm a", usLocale)
        return sdf.format(Date(millis))
    }

    fun formatMonthYear(millis: Long): String {
        val sdf = SimpleDateFormat("MMM yyyy", usLocale)
        return sdf.format(Date(millis))
    }

    fun formatIsoDate(millis: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", usLocale)
        return sdf.format(Date(millis))
    }

    fun parseIsoDateMillis(raw: String?): Long? {
        val clean = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val patterns = listOf("yyyy-MM-dd", "dd-MM-yyyy", "yyyy/MM/dd", "dd/MM/yyyy")
        for (pat in patterns) {
            runCatching {
                val sdf = SimpleDateFormat(pat, usLocale).apply { isLenient = false }
                return sdf.parse(clean)?.time
            }
        }
        return null
    }

    fun formatTargetGoalINR(amount: Double): String {
        val inCr = amount / 10_000_000.0
        return if (inCr >= 1.0) {
            "₹${inCr.formatted2()} Cr"
        } else {
            val inLakh = amount / 100_000.0
            "₹${inLakh.formatted2()} Lakh"
        }
    }

    fun startOfDayMillis(millis: Long): Long {
        return Calendar.getInstance().apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    fun endOfDayMillis(millis: Long): Long {
        return Calendar.getInstance().apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis
    }

    fun calendarDaysBetween(startMillis: Long, endMillis: Long): Int {
        val s = startOfDayMillis(startMillis)
        val e = startOfDayMillis(endMillis)
        return kotlin.math.round((e - s) / 86_400_000.0).toInt()
    }

    fun minimalFreshnessText(millis: Long?): String {
        if (millis == null) return "Not set"
        val calNow = Calendar.getInstance()
        val calTarget = Calendar.getInstance().apply { timeInMillis = millis }

        fun isSameDay(c1: Calendar, c2: Calendar): Boolean =
            c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
                c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)

        if (isSameDay(calNow, calTarget)) return "Today"
        val calYesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        if (isSameDay(calYesterday, calTarget)) return "Yesterday"

        return if (calNow.get(Calendar.YEAR) == calTarget.get(Calendar.YEAR)) {
            SimpleDateFormat("d MMM", usLocale).format(Date(millis))
        } else {
            SimpleDateFormat("d MMM yy", usLocale).format(Date(millis))
        }
    }

    fun freshnessColorType(millis: Long?): Int {
        // 0 = neutral, 1 = profit (<= 7d), 2 = accent (<= 30d), 3 = warning (> 30d)
        if (millis == null) return 0
        val days = calendarDaysBetween(millis, System.currentTimeMillis()).coerceAtLeast(0)
        return when {
            days <= 7 -> 1
            days <= 30 -> 2
            else -> 3
        }
    }
}
