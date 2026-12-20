package com.portfoliotracker.domain

import java.util.Calendar
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class FIMilestone(
    val id: UUID = UUID.randomUUID(),
    val percentage: Double,
    val label: String,
    val targetAmount: Double,
    val monthsNeeded: Int,
    val targetDateMillis: Long,
    val ageAtMilestone: Double,
    val isAchieved: Boolean
)

data class FIProjectionResult(
    val currentNetWorth: Double,
    val targetGoal: Double,
    val progressPercentage: Double,
    val currentAge: Int,
    val monthsNeeded: Int,
    val yearsNeeded: Double,
    val targetDateMillis: Long,
    val ageAtFI: Double,
    val monthlySIP: Double,
    val returnRate: Double,
    val inflationRate: Double,
    val safeWithdrawalRate: Double,
    val annualPassiveIncomeAtFI: Double,
    val monthlyPassiveIncomeAtFI: Double,
    val milestones: List<FIMilestone>
)

object FICalculator {
    const val DEFAULT_TARGET_GOAL = 70_000_000.0
    const val DEFAULT_MONTHLY_SIP = 50_000.0
    const val DEFAULT_RETURN_RATE = 12.0
    const val DEFAULT_INFLATION_RATE = 6.0
    const val DEFAULT_SWR = 4.0

    fun calculateCurrentAge(birthDateMillis: Long, asOfMillis: Long = System.currentTimeMillis()): Int {
        val b = Calendar.getInstance().apply { timeInMillis = birthDateMillis }
        val c = Calendar.getInstance().apply { timeInMillis = asOfMillis }
        var age = c.get(Calendar.YEAR) - b.get(Calendar.YEAR)
        val cMonth = c.get(Calendar.MONTH)
        val bMonth = b.get(Calendar.MONTH)
        if (cMonth < bMonth || (cMonth == bMonth && c.get(Calendar.DAY_OF_MONTH) < b.get(Calendar.DAY_OF_MONTH))) {
            age--
        }
        return max(0, age)
    }

    fun projectFI(
        currentNetWorth: Double,
        targetGoal: Double,
        birthDateMillis: Long,
        monthlySIP: Double,
        returnRate: Double,
        inflationRate: Double,
        safeWithdrawalRate: Double = 4.0,
        asOfMillis: Long = System.currentTimeMillis()
    ): FIProjectionResult {
        val cleanTarget = max(1.0, targetGoal)
        val cleanSIP = max(0.0, monthlySIP)
        val cleanReturn = max(0.0, returnRate)
        val progressPct = min(100.0, (currentNetWorth / cleanTarget) * 100.0)
        val currentAgeYears = calculateCurrentAge(birthDateMillis, asOfMillis)

        val monthlyRate = if (cleanReturn > 0) (1.0 + cleanReturn / 100.0).pow(1.0 / 12.0) - 1.0 else 0.0

        var balance = currentNetWorth
        var monthsNeeded = 0
        val maxMonths = 1200
        if (balance < cleanTarget) {
            while (balance < cleanTarget && monthsNeeded < maxMonths) {
                balance = (balance * (1.0 + monthlyRate)) + cleanSIP
                monthsNeeded++
            }
        }

        val targetCal = Calendar.getInstance().apply {
            timeInMillis = asOfMillis
            add(Calendar.MONTH, monthsNeeded)
        }
        val exactBirthAge = (asOfMillis - birthDateMillis) / (365.25 * 86_400_000.0)
        val ageAtFI = exactBirthAge + monthsNeeded / 12.0
        val yearsNeeded = monthsNeeded / 12.0
        val annualPassive = cleanTarget * (safeWithdrawalRate / 100.0)
        val monthlyPassive = annualPassive / 12.0

        val milestoneDefs = listOf(
            25.0 to "25% FI (Quarter FI)",
            50.0 to "50% FI (Half FI)",
            75.0 to "75% FI (Three-Quarter FI)",
            100.0 to "100% FI (Full Freedom)"
        )

        val milestones = milestoneDefs.map { (pct, label) ->
            val mGoal = cleanTarget * (pct / 100.0)
            val achieved = currentNetWorth >= mGoal
            var mBal = currentNetWorth
            var mMonths = 0
            if (!achieved) {
                while (mBal < mGoal && mMonths < maxMonths) {
                    mBal = (mBal * (1.0 + monthlyRate)) + cleanSIP
                    mMonths++
                }
            }
            val mCal = Calendar.getInstance().apply {
                timeInMillis = asOfMillis
                add(Calendar.MONTH, mMonths)
            }
            FIMilestone(
                percentage = pct,
                label = label,
                targetAmount = mGoal,
                monthsNeeded = mMonths,
                targetDateMillis = mCal.timeInMillis,
                ageAtMilestone = exactBirthAge + mMonths / 12.0,
                isAchieved = achieved
            )
        }

        return FIProjectionResult(
            currentNetWorth = currentNetWorth,
            targetGoal = cleanTarget,
            progressPercentage = progressPct,
            currentAge = currentAgeYears,
            monthsNeeded = monthsNeeded,
            yearsNeeded = yearsNeeded,
            targetDateMillis = targetCal.timeInMillis,
            ageAtFI = ageAtFI,
            monthlySIP = cleanSIP,
            returnRate = cleanReturn,
            inflationRate = inflationRate,
            safeWithdrawalRate = safeWithdrawalRate,
            annualPassiveIncomeAtFI = annualPassive,
            monthlyPassiveIncomeAtFI = monthlyPassive,
            milestones = milestones
        )
    }
}
