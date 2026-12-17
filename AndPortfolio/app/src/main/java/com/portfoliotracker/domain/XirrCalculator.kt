package com.portfoliotracker.domain

import java.util.Calendar
import kotlin.math.abs
import kotlin.math.pow

data class CashFlow(val amount: Double, val dateMillis: Long)

object XirrCalculator {
    private const val MAX_ITERATIONS = 100
    private const val TOLERANCE = 0.0000001
    private val guesses = doubleArrayOf(0.1, 0.05, -0.05, 0.2, -0.2, 0.5, -0.5, 1.0, -0.8)

    private fun startOfDayMillis(millis: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = millis
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun daysBetween(startDayMillis: Long, endDayMillis: Long): Double {
        return kotlin.math.round((endDayMillis - startDayMillis) / 86_400_000.0)
    }

    fun calculateXirr(cashFlows: List<CashFlow>): Double? {
        if (cashFlows.isEmpty()) return null
        val sorted = cashFlows.sortedBy { it.dateMillis }
        val startDay = startOfDayMillis(sorted.first().dateMillis)

        val mapped = sorted.map { cf ->
            val cfDay = startOfDayMillis(cf.dateMillis)
            daysBetween(startDay, cfDay) to cf.amount
        }

        val hasPositive = mapped.any { it.second > 0 }
        val hasNegative = mapped.any { it.second < 0 }
        if (!hasPositive || !hasNegative) return null

        for (guess in guesses) {
            solveXirr(mapped, guess)?.let { return it * 100.0 }
        }
        return null
    }

    private fun solveXirr(cashFlows: List<Pair<Double, Double>>, guess: Double): Double? {
        var rate = guess
        for (i in 0 until MAX_ITERATIONS) {
            if (1.0 + rate <= 0.0001) return null
            val f = calculateNpv(cashFlows, rate)
            val df = calculateDerivativeNpv(cashFlows, rate)
            if (df == 0.0 || df.isNaN() || f.isNaN()) return null

            var newRate = rate - f / df
            if (newRate <= -0.9999) newRate = -0.99
            if (abs(newRate - rate) < TOLERANCE) return newRate
            rate = newRate
        }
        return null
    }

    private fun calculateNpv(cashFlows: List<Pair<Double, Double>>, rate: Double): Double {
        if (1.0 + rate <= 0.0001) return Double.NaN
        var npv = 0.0
        for ((days, amount) in cashFlows) {
            val years = days / 365.0
            npv += amount / (1.0 + rate).pow(years)
        }
        return npv
    }

    private fun calculateDerivativeNpv(cashFlows: List<Pair<Double, Double>>, rate: Double): Double {
        if (1.0 + rate <= 0.0001) return Double.NaN
        var df = 0.0
        for ((days, amount) in cashFlows) {
            val years = days / 365.0
            if (years != 0.0) {
                df -= years * amount / (1.0 + rate).pow(years + 1.0)
            }
        }
        return df
    }
}
