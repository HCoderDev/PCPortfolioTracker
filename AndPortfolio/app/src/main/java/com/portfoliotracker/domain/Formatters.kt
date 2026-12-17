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

        val startNow = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val startTarget = Calendar.getInstance().apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val days = ((startNow.timeInMillis - startTarget.timeInMillis) / 86_400_000L).toInt()
        return when {
            days < 0 -> formatDateAbbreviated(millis)
            days < 7 -> "$days d ago"
            days < 30 -> "${days / 7} w ago"
            days < 365 -> "${days / 30} mo ago"
            else -> "${days / 365} yr ago"
        }
    }

    fun freshnessColorType(millis: Long?): Int {
        // 0 = neutral, 1 = profit (<= 7d), 2 = warning (<= 30d), 3 = loss (> 30d)
        if (millis == null) return 0
        val days = ((System.currentTimeMillis() - millis) / 86_400_000L).toInt()
        return when {
            days <= 7 -> 1
            days <= 30 -> 2
            else -> 3
        }
    }
}
