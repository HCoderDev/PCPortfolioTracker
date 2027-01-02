package com.portfoliotracker.domain

import com.portfoliotracker.data.*
import com.portfoliotracker.domain.Formatters.rounded
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class FDScheduledPayout(
    val id: String,
    val periodKey: String,
    val dueDateMillis: Long,
    val daysInPeriod: Int,
    val projectedGrossAmount: BigDecimal,
    val isPaid: Boolean,
    val matchedTransaction: FDInterestTransactionEntity?
)

data class FDMaturityQuote(
    val principalAmount: BigDecimal,
    val grossInterestEarned: BigDecimal,
    val alreadyRecognizedGrossInterest: BigDecimal,
    val unrecognizedGrossInterest: BigDecimal,
    val tdsAmount: BigDecimal,
    val netUnpaidInterest: BigDecimal,
    val totalGrossMaturityAmount: BigDecimal,
    val totalNetPayoutIfClosed: BigDecimal,
    val elapsedDays: Int,
    val effectiveAnnualRate: BigDecimal,
    val penaltyApplied: BigDecimal
)

object BankingCalculator {

    private fun startOfDayMillis(millis: Long): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun indianFYStartYear(millis: Long): Int {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        val year = cal.get(Calendar.YEAR)
        val month = cal.get(Calendar.MONTH) + 1
        return if (month >= 4) year else year - 1
    }

    fun indianFinancialYear(millis: Long): String {
        val startYear = indianFYStartYear(millis)
        val endShort = (startYear + 1) % 100
        return String.format(Locale.US, "FY %d-%02d", startYear, endShort)
    }

    fun isLeapYear(year: Int): Boolean =
        (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

    fun daysInYear(year: Int): Int = if (isLeapYear(year)) 366 else 365

    fun daysBetween(startMillis: Long, endMillis: Long): Int {
        val s = startOfDayMillis(startMillis)
        val e = startOfDayMillis(endMillis)
        return kotlin.math.round((e - s) / 86_400_000.0).toInt()
    }

    fun calculateMaturityDate(bookingDateMillis: Long, years: Int, months: Int, days: Int): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = startOfDayMillis(bookingDateMillis)
            add(Calendar.YEAR, years)
            add(Calendar.MONTH, months)
            add(Calendar.DAY_OF_MONTH, days)
        }
        return cal.timeInMillis
    }

    fun accountBalance(
        account: BankAccountEntity,
        transactions: List<BankTransactionEntity>,
        asOfMillis: Long? = null
    ): BigDecimal {
        val txs = if (asOfMillis != null) transactions.filter { it.transactionDateMillis <= asOfMillis } else transactions
        val hasOpeningTx = transactions.any { it.transactionType == BankTransactionType.OPENING_BALANCE }
        var balance = BigDecimal.ZERO
        if (!hasOpeningTx) {
            if (asOfMillis == null || account.openingBalanceDateMillis <= asOfMillis) {
                balance = balance.add(account.openingBalance)
            }
        }
        for (tx in txs) {
            balance = balance.add(tx.signedAmount)
        }
        return balance.rounded(2)
    }

    fun balanceHistory(
        account: BankAccountEntity,
        transactions: List<BankTransactionEntity>
    ): List<Pair<Long, BigDecimal>> {
        val sorted = transactions.sortedWith(
            compareBy<BankTransactionEntity> { it.transactionDateMillis }.thenBy { it.createdAtMillis }
        )
        val hasOpeningTx = sorted.any { it.transactionType == BankTransactionType.OPENING_BALANCE }
        val dailyNetDeltas = sortedMapOf<Long, BigDecimal>()
        if (!hasOpeningTx && (account.openingBalance.compareTo(BigDecimal.ZERO) != 0 || sorted.isEmpty())) {
            val openDay = Formatters.startOfDayMillis(account.openingBalanceDateMillis)
            dailyNetDeltas[openDay] = (dailyNetDeltas[openDay] ?: BigDecimal.ZERO).add(account.openingBalance)
        }
        for (tx in sorted) {
            val day = Formatters.startOfDayMillis(tx.transactionDateMillis)
            dailyNetDeltas[day] = (dailyNetDeltas[day] ?: BigDecimal.ZERO).add(tx.signedAmount)
        }
        var running = BigDecimal.ZERO
        val points = mutableListOf<Pair<Long, BigDecimal>>()
        for ((day, delta) in dailyNetDeltas) {
            running = running.add(delta)
            points.add(day to running.rounded(2))
        }
        return points
    }

    fun outstandingBalance(
        card: CreditCardEntity,
        transactions: List<CreditCardTransactionEntity>,
        asOfMillis: Long? = null
    ): BigDecimal {
        var total = BigDecimal.ZERO
        if (asOfMillis == null || card.openingDateMillis <= asOfMillis) {
            total = total.add(card.openingOutstanding)
        }
        for (tx in transactions) {
            if (asOfMillis != null && tx.transactionDateMillis > asOfMillis) continue
            total = total.add(tx.amount.multiply(tx.transactionType.outstandingSign))
        }
        return max(BigDecimal.ZERO, total).rounded(2)
    }

    private fun max(a: BigDecimal, b: BigDecimal): BigDecimal = if (a >= b) a else b

    fun decimalPow(base: BigDecimal, exponent: Int): BigDecimal {
        if (exponent <= 0) return BigDecimal.ONE
        var result = BigDecimal.ONE
        var b = base
        var e = exponent
        while (e > 0) {
            if ((e and 1) == 1) result = result.multiply(b)
            b = b.multiply(b)
            e = e shr 1
        }
        return result
    }

    fun decimalPowFractional(base: BigDecimal, exponent: Double): BigDecimal {
        if (exponent == 0.0) return BigDecimal.ONE
        val floorExp = floor(exponent).toInt()
        val fracExp = exponent - floorExp
        val intPart = decimalPow(base, max(0, floorExp))
        if (abs(fracExp) < 1e-12) return intPart
        val fracPart = BigDecimal.valueOf(base.toDouble().pow(fracExp))
        return intPart.multiply(fracPart)
    }

    fun calculateCumulativeMaturity(
        principal: BigDecimal,
        annualRatePercent: BigDecimal,
        bookingDateMillis: Long,
        maturityDateMillis: Long,
        compounding: InterestFrequency,
        convention: FDCalculationConvention
    ): BigDecimal {
        if (principal <= BigDecimal.ZERO || annualRatePercent <= BigDecimal.ZERO) return principal.rounded(2)
        val start = startOfDayMillis(bookingDateMillis)
        val end = startOfDayMillis(maturityDateMillis)
        val totalDays = max(0, daysBetween(start, end))
        if (totalDays <= 0) return principal.rounded(2)

        val r = annualRatePercent.divide(BigDecimal(100), 12, RoundingMode.HALF_UP)

        return when (convention) {
            FDCalculationConvention.SIMPLE_INTEREST -> {
                val interest = principal.multiply(r).multiply(BigDecimal(totalDays)).divide(BigDecimal(365), 12, RoundingMode.HALF_UP)
                principal.add(interest).rounded(2)
            }
            FDCalculationConvention.COMPOUND_ACTUAL_365 -> {
                val n = BigDecimal(compounding.periodsPerYear)
                val ratePerPeriod = r.divide(n, 12, RoundingMode.HALF_UP)
                val periods = compounding.periodsPerYear.toDouble() * (totalDays.toDouble() / 365.0)
                val factor = decimalPowFractional(BigDecimal.ONE.add(ratePerPeriod), periods)
                principal.multiply(factor).rounded(2)
            }
            FDCalculationConvention.COMPOUND_ACTUAL_ACTUAL -> {
                val yearsEq = yearFractionActualActual(start, end)
                val n = BigDecimal(compounding.periodsPerYear)
                val ratePerPeriod = r.divide(n, 12, RoundingMode.HALF_UP)
                val periods = compounding.periodsPerYear.toDouble() * yearsEq
                val factor = decimalPowFractional(BigDecimal.ONE.add(ratePerPeriod), periods)
                principal.multiply(factor).rounded(2)
            }
            FDCalculationConvention.INDIAN_QUARTERLY -> {
                val stepMonths = compounding.monthsPerPeriod
                val cursorCal = Calendar.getInstance().apply { timeInMillis = start }
                var completedPeriods = 0
                while (true) {
                    val nextCal = (cursorCal.clone() as Calendar).apply { add(Calendar.MONTH, stepMonths) }
                    if (nextCal.timeInMillis <= end) {
                        completedPeriods++
                        cursorCal.timeInMillis = nextCal.timeInMillis
                    } else {
                        break
                    }
                }
                val n = BigDecimal(compounding.periodsPerYear)
                val ratePerPeriod = r.divide(n, 12, RoundingMode.HALF_UP)
                val compoundedAmount = principal.multiply(decimalPow(BigDecimal.ONE.add(ratePerPeriod), completedPeriods))
                val stubDays = max(0, daysBetween(cursorCal.timeInMillis, end))
                if (stubDays == 0) compoundedAmount.rounded(2)
                else {
                    val stubInt = compoundedAmount.multiply(r).multiply(BigDecimal(stubDays)).divide(BigDecimal(365), 12, RoundingMode.HALF_UP)
                    compoundedAmount.add(stubInt).rounded(2)
                }
            }
        }
    }

    fun yearFractionActualActual(startMillis: Long, endMillis: Long): Double {
        val s = startOfDayMillis(startMillis)
        val e = startOfDayMillis(endMillis)
        if (e <= s) return 0.0
        val calS = Calendar.getInstance().apply { timeInMillis = s }
        val calE = Calendar.getInstance().apply { timeInMillis = e }
        val startYear = calS.get(Calendar.YEAR)
        val endYear = calE.get(Calendar.YEAR)
        if (startYear == endYear) {
            return daysBetween(s, e).toDouble() / daysInYear(startYear).toDouble()
        }
        var total = 0.0
        for (yr in startYear..endYear) {
            val yrStart = if (yr == startYear) s else Calendar.getInstance().apply {
                set(yr, Calendar.JANUARY, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val yrEnd = if (yr == endYear) e else Calendar.getInstance().apply {
                set(yr + 1, Calendar.JANUARY, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val d = max(0, daysBetween(yrStart, yrEnd))
            total += d.toDouble() / daysInYear(yr).toDouble()
        }
        return total
    }

    fun projectedNonCumulativeTotalInterest(
        principal: BigDecimal,
        annualRatePercent: BigDecimal,
        bookingDateMillis: Long,
        maturityDateMillis: Long,
        convention: FDCalculationConvention
    ): BigDecimal {
        if (principal <= BigDecimal.ZERO || annualRatePercent <= BigDecimal.ZERO) return BigDecimal.ZERO
        val totalDays = max(0, daysBetween(bookingDateMillis, maturityDateMillis))
        val r = annualRatePercent.divide(BigDecimal(100), 12, RoundingMode.HALF_UP)
        return if (convention == FDCalculationConvention.COMPOUND_ACTUAL_ACTUAL) {
            val yf = BigDecimal.valueOf(yearFractionActualActual(bookingDateMillis, maturityDateMillis))
            principal.multiply(r).multiply(yf).rounded(2)
        } else {
            principal.multiply(r).multiply(BigDecimal(totalDays)).divide(BigDecimal(365), 12, RoundingMode.HALF_UP).rounded(2)
        }
    }

    fun calculateRDMaturity(
        monthlyInstallment: BigDecimal,
        annualRatePercent: BigDecimal,
        totalMonths: Int,
        compounding: InterestFrequency = InterestFrequency.QUARTERLY
    ): BigDecimal {
        if (monthlyInstallment <= BigDecimal.ZERO || totalMonths <= 0) return BigDecimal.ZERO
        if (annualRatePercent <= BigDecimal.ZERO) return monthlyInstallment.multiply(BigDecimal(totalMonths)).rounded(2)
        val r = annualRatePercent.divide(BigDecimal(100), 12, RoundingMode.HALF_UP)
        val n = BigDecimal(compounding.periodsPerYear)
        val ratePerPeriod = r.divide(n, 12, RoundingMode.HALF_UP)
        var totalMaturity = BigDecimal.ZERO
        for (monthIdx in 0 until totalMonths) {
            val remainingMonths = (totalMonths - monthIdx).toDouble()
            val periods = compounding.periodsPerYear.toDouble() * (remainingMonths / 12.0)
            val factor = decimalPowFractional(BigDecimal.ONE.add(ratePerPeriod), periods)
            totalMaturity = totalMaturity.add(monthlyInstallment.multiply(factor))
        }
        return totalMaturity.rounded(2)
    }

    fun calculateRDAccruedInterest(fd: FixedDepositEntity, asOfMillis: Long): BigDecimal {
        val instAmt = fd.monthlyInstallment ?: return BigDecimal.ZERO
        if (instAmt <= BigDecimal.ZERO) return BigDecimal.ZERO
        val paidCount = max(1, fd.installmentsPaidCount ?: 1)
        val start = startOfDayMillis(fd.bookingDateMillis)
        val evalDate = min(startOfDayMillis(asOfMillis), startOfDayMillis(fd.maturityDateMillis))
        if (evalDate <= start) return BigDecimal.ZERO

        val r = fd.interestRate.divide(BigDecimal(100), 12, RoundingMode.HALF_UP)
        val n = BigDecimal(fd.compoundingFrequency.periodsPerYear)
        val ratePerPeriod = r.divide(n, 12, RoundingMode.HALF_UP)
        var totalValue = BigDecimal.ZERO
        for (i in 0 until paidCount) {
            val instDate = Calendar.getInstance().apply {
                timeInMillis = start
                add(Calendar.MONTH, i)
            }.timeInMillis
            if (instDate > evalDate) continue
            val days = max(0, daysBetween(instDate, evalDate))
            val periods = fd.compoundingFrequency.periodsPerYear.toDouble() * (days.toDouble() / 365.0)
            val factor = decimalPowFractional(BigDecimal.ONE.add(ratePerPeriod), periods)
            totalValue = totalValue.add(instAmt.multiply(factor))
        }
        return max(BigDecimal.ZERO, totalValue.subtract(fd.principalAmount).subtract(fd.tdsDeductedTotal)).rounded(2)
    }

    fun expectedTotalInterest(fd: FixedDepositEntity): BigDecimal {
        if (fd.isRecurringDeposit) {
            val inst = fd.monthlyInstallment ?: BigDecimal.ZERO
            val totalMonths = fd.totalInstallmentsCount ?: max(1, fd.tenureYears * 12 + fd.tenureMonths)
            val totalInvestedProjected = inst.multiply(BigDecimal(totalMonths))
            return max(BigDecimal.ZERO, fd.effectiveExpectedMaturityAmount.subtract(totalInvestedProjected))
        }
        return if (fd.interestType == FDInterestType.CUMULATIVE) {
            max(BigDecimal.ZERO, fd.effectiveExpectedMaturityAmount.subtract(fd.principalAmount))
        } else {
            projectedNonCumulativeTotalInterest(
                fd.principalAmount, fd.interestRate,
                fd.bookingDateMillis, fd.maturityDateMillis,
                fd.calculationConvention
            )
        }
    }

    fun periodicPayoutSchedule(
        fd: FixedDepositEntity,
        interestTxs: List<FDInterestTransactionEntity>
    ): List<FDScheduledPayout> {
        val start = startOfDayMillis(fd.bookingDateMillis)
        val end = startOfDayMillis(fd.maturityDateMillis)
        if (end <= start) return emptyList()

        if (fd.interestType == FDInterestType.CUMULATIVE || fd.payoutFrequency == FDPayoutFrequency.AT_MATURITY) {
            val gross = expectedTotalInterest(fd)
            val key = "maturity-${fd.id}"
            val matched = interestTxs.firstOrNull {
                it.interestKind == FDInterestKind.MATURITY_INTEREST ||
                    it.interestKind == FDInterestKind.PREMATURE_CLOSURE_INTEREST ||
                    it.schedulePeriodKey == key
            }
            return listOf(
                FDScheduledPayout(
                    id = key,
                    periodKey = key,
                    dueDateMillis = end,
                    daysInPeriod = max(1, daysBetween(start, end)),
                    projectedGrossAmount = gross,
                    isPaid = matched != null,
                    matchedTransaction = matched
                )
            )
        }

        val stepMonths = max(1, fd.payoutFrequency.monthsPerPeriod)
        val schedule = mutableListOf<FDScheduledPayout>()
        var cursor = start
        var index = 1
        val r = fd.interestRate.divide(BigDecimal(100), 12, RoundingMode.HALF_UP)
        val sdfIso = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        while (cursor < end) {
            val candidateNext = Calendar.getInstance().apply {
                timeInMillis = cursor
                add(Calendar.MONTH, stepMonths)
            }.timeInMillis
            val due = min(candidateNext, end)
            val days = max(1, daysBetween(cursor, due))
            val periodKey = "period-$index-${sdfIso.format(Date(due))}"
            val gross = if (candidateNext <= end) {
                fd.principalAmount.multiply(r).divide(BigDecimal(fd.payoutFrequency.periodsPerYear), 12, RoundingMode.HALF_UP).rounded(2)
            } else {
                fd.principalAmount.multiply(r).multiply(BigDecimal(days)).divide(BigDecimal(365), 12, RoundingMode.HALF_UP).rounded(2)
            }
            val matched = interestTxs.firstOrNull { tx ->
                if (tx.schedulePeriodKey == periodKey) true
                else abs(daysBetween(tx.creditDateMillis, due)) <= 5 && tx.creditedToBankAccount
            }
            schedule.add(
                FDScheduledPayout(
                    id = periodKey,
                    periodKey = periodKey,
                    dueDateMillis = due,
                    daysInPeriod = days,
                    projectedGrossAmount = gross,
                    isPaid = matched != null,
                    matchedTransaction = matched
                )
            )
            cursor = due
            index++
        }
        return schedule
    }

    fun accruedInterest(
        fd: FixedDepositEntity,
        interestTxs: List<FDInterestTransactionEntity>,
        asOfMillis: Long = System.currentTimeMillis()
    ): BigDecimal {
        val evalDate = min(startOfDayMillis(asOfMillis), startOfDayMillis(fd.maturityDateMillis))
        val start = startOfDayMillis(fd.bookingDateMillis)
        if (evalDate < start) return BigDecimal.ZERO
        if (!fd.status.isOpen) return fd.actualInterestEarned ?: BigDecimal.ZERO
        if (fd.isRecurringDeposit) return calculateRDAccruedInterest(fd, evalDate)

        return if (fd.interestType == FDInterestType.CUMULATIVE) {
            val accruedVal = calculateCumulativeMaturity(
                fd.principalAmount, fd.interestRate, start, evalDate,
                fd.compoundingFrequency, fd.calculationConvention
            )
            var rawInterest = max(BigDecimal.ZERO, accruedVal.subtract(fd.principalAmount))
            val confirmed = fd.bankConfirmedMaturityAmount
            if (confirmed != null && confirmed > BigDecimal.ZERO) {
                val totalDays = max(1, daysBetween(fd.bookingDateMillis, fd.maturityDateMillis))
                val elapsed = min(totalDays, max(0, daysBetween(start, evalDate)))
                if (elapsed == totalDays) {
                    rawInterest = max(BigDecimal.ZERO, confirmed.subtract(fd.principalAmount))
                } else if (fd.projectedMaturityAmount > fd.principalAmount) {
                    val confirmedTotalInt = max(BigDecimal.ZERO, confirmed.subtract(fd.principalAmount))
                    val projectedTotalInt = max(BigDecimal.ZERO, fd.projectedMaturityAmount.subtract(fd.principalAmount))
                    rawInterest = if (projectedTotalInt > BigDecimal.ZERO) {
                        rawInterest.multiply(confirmedTotalInt.divide(projectedTotalInt, 12, RoundingMode.HALF_UP)).rounded(2)
                    } else {
                        confirmedTotalInt.multiply(BigDecimal(elapsed)).divide(BigDecimal(totalDays), 12, RoundingMode.HALF_UP).rounded(2)
                    }
                }
            }
            max(BigDecimal.ZERO, rawInterest.subtract(fd.tdsDeductedTotal)).rounded(2)
        } else {
            val lastPaidDate = interestTxs
                .filter { it.creditedToBankAccount && it.creditDateMillis <= evalDate }
                .maxOfOrNull { startOfDayMillis(it.creditDateMillis) } ?: start
            val unpaidDays = max(0, daysBetween(lastPaidDate, evalDate))
            if (unpaidDays <= 0) return BigDecimal.ZERO
            val r = fd.interestRate.divide(BigDecimal(100), 12, RoundingMode.HALF_UP)
            fd.principalAmount.multiply(r).multiply(BigDecimal(unpaidDays)).divide(BigDecimal(365), 12, RoundingMode.HALF_UP).rounded(2)
        }
    }

    fun currentFDValue(
        fd: FixedDepositEntity,
        interestTxs: List<FDInterestTransactionEntity>,
        asOfMillis: Long = System.currentTimeMillis()
    ): BigDecimal {
        if (!fd.status.isOpen) {
            val closedAt = fd.closedAtMillis
            if (closedAt != null && asOfMillis < closedAt && asOfMillis >= fd.bookingDateMillis) {
                val evalDate = min(startOfDayMillis(asOfMillis), startOfDayMillis(fd.maturityDateMillis))
                val start = startOfDayMillis(fd.bookingDateMillis)
                val histInt = if (evalDate > start && fd.interestType == FDInterestType.CUMULATIVE) {
                    val v = calculateCumulativeMaturity(fd.principalAmount, fd.interestRate, start, evalDate, fd.compoundingFrequency, fd.calculationConvention)
                    max(BigDecimal.ZERO, v.subtract(fd.principalAmount))
                } else BigDecimal.ZERO
                return fd.principalAmount.add(histInt).rounded(2)
            }
            return BigDecimal.ZERO
        }
        if (asOfMillis < startOfDayMillis(fd.bookingDateMillis)) return BigDecimal.ZERO
        return fd.principalAmount.add(accruedInterest(fd, interestTxs, asOfMillis)).rounded(2)
    }

    fun urgencyStatus(fd: FixedDepositEntity, asOfMillis: Long = System.currentTimeMillis()): FDAlertUrgency {
        if (!fd.status.isOpen) return FDAlertUrgency.CLOSED
        val startToday = startOfDayMillis(asOfMillis)
        val startMat = startOfDayMillis(fd.maturityDateMillis)
        if (fd.status == FDStatus.AWAITING_INSTRUCTIONS || startMat < startToday) return FDAlertUrgency.ACTION_REQUIRED
        val rem = max(0, daysBetween(startToday, fd.maturityDateMillis))
        return when {
            rem <= 7 -> FDAlertUrgency.NEAR_MATURITY
            rem <= 30 -> FDAlertUrgency.UPCOMING
            else -> FDAlertUrgency.NORMAL
        }
    }

    fun maturityQuote(
        fd: FixedDepositEntity,
        interestTxs: List<FDInterestTransactionEntity>,
        closureDateMillis: Long = System.currentTimeMillis(),
        isPremature: Boolean = false,
        penaltyRatePercent: BigDecimal = BigDecimal.ZERO,
        tdsAmount: BigDecimal = BigDecimal.ZERO,
        manualMaturityAmountOverride: BigDecimal? = null
    ): FDMaturityQuote {
        val start = startOfDayMillis(fd.bookingDateMillis)
        val mat = startOfDayMillis(fd.maturityDateMillis)
        val effectiveEnd = if (isPremature) min(startOfDayMillis(closureDateMillis), mat) else mat
        val elapsed = max(0, daysBetween(start, effectiveEnd))
        val effectiveRate = if (isPremature) max(BigDecimal.ZERO, fd.interestRate.subtract(penaltyRatePercent)) else fd.interestRate

        val alreadyRecognizedGross = interestTxs.fold(BigDecimal.ZERO) { acc, it -> acc.add(it.grossInterest) }
        val alreadyPaidToBankGross = interestTxs.filter { it.creditedToBankAccount }.fold(BigDecimal.ZERO) { acc, it -> acc.add(it.grossInterest) }

        val grossInterestEarned: BigDecimal = when {
            manualMaturityAmountOverride != null && manualMaturityAmountOverride >= fd.principalAmount -> {
                if (fd.interestType == FDInterestType.CUMULATIVE || fd.isRecurringDeposit) {
                    manualMaturityAmountOverride.subtract(fd.principalAmount).rounded(2)
                } else {
                    manualMaturityAmountOverride.subtract(fd.principalAmount).add(alreadyPaidToBankGross).rounded(2)
                }
            }
            fd.isRecurringDeposit -> {
                val paidCount = max(1, fd.installmentsPaidCount ?: 1)
                val instAmt = fd.monthlyInstallment ?: fd.principalAmount
                val confirmed = fd.bankConfirmedMaturityAmount
                if (!isPremature && confirmed != null && confirmed >= fd.principalAmount) {
                    confirmed.subtract(fd.principalAmount).rounded(2)
                } else {
                    val r = effectiveRate.divide(BigDecimal(100), 12, RoundingMode.HALF_UP)
                    val n = BigDecimal(fd.compoundingFrequency.periodsPerYear)
                    val ratePerPeriod = r.divide(n, 12, RoundingMode.HALF_UP)
                    var totalVal = BigDecimal.ZERO
                    for (i in 0 until paidCount) {
                        val instDate = Calendar.getInstance().apply { timeInMillis = start; add(Calendar.MONTH, i) }.timeInMillis
                        if (instDate > effectiveEnd) continue
                        val days = max(0, daysBetween(instDate, effectiveEnd))
                        val periods = fd.compoundingFrequency.periodsPerYear.toDouble() * (days.toDouble() / 365.0)
                        totalVal = totalVal.add(instAmt.multiply(decimalPowFractional(BigDecimal.ONE.add(ratePerPeriod), periods)))
                    }
                    max(BigDecimal.ZERO, totalVal.subtract(fd.principalAmount)).rounded(2)
                }
            }
            !isPremature && fd.interestType == FDInterestType.CUMULATIVE &&
                fd.bankConfirmedMaturityAmount != null && fd.bankConfirmedMaturityAmount >= fd.principalAmount -> {
                fd.bankConfirmedMaturityAmount.subtract(fd.principalAmount).rounded(2)
            }
            fd.interestType == FDInterestType.CUMULATIVE -> {
                val matVal = calculateCumulativeMaturity(
                    fd.principalAmount, effectiveRate, start, effectiveEnd,
                    fd.compoundingFrequency, fd.calculationConvention
                )
                max(BigDecimal.ZERO, matVal.subtract(fd.principalAmount)).rounded(2)
            }
            else -> {
                val r = effectiveRate.divide(BigDecimal(100), 12, RoundingMode.HALF_UP)
                val computedTotal = fd.principalAmount.multiply(r).multiply(BigDecimal(elapsed)).divide(BigDecimal(365), 12, RoundingMode.HALF_UP).rounded(2)
                max(computedTotal, alreadyPaidToBankGross)
            }
        }

        val unrecognizedGross = max(BigDecimal.ZERO, grossInterestEarned.subtract(alreadyRecognizedGross)).rounded(2)
        val unpaidGross = if (fd.interestType == FDInterestType.CUMULATIVE) grossInterestEarned
        else max(BigDecimal.ZERO, grossInterestEarned.subtract(alreadyPaidToBankGross)).rounded(2)
        val safeTDS = max(BigDecimal.ZERO, if (tdsAmount < unpaidGross) tdsAmount else unpaidGross).rounded(2)
        val netUnpaid = max(BigDecimal.ZERO, unpaidGross.subtract(safeTDS)).rounded(2)
        val totalGrossMat = fd.principalAmount.add(unpaidGross).rounded(2)
        val totalNetClose = fd.principalAmount.add(netUnpaid).rounded(2)

        return FDMaturityQuote(
            principalAmount = fd.principalAmount,
            grossInterestEarned = grossInterestEarned,
            alreadyRecognizedGrossInterest = alreadyRecognizedGross,
            unrecognizedGrossInterest = unrecognizedGross,
            tdsAmount = safeTDS,
            netUnpaidInterest = netUnpaid,
            totalGrossMaturityAmount = totalGrossMat,
            totalNetPayoutIfClosed = totalNetClose,
            elapsedDays = elapsed,
            effectiveAnnualRate = effectiveRate,
            penaltyApplied = if (isPremature) penaltyRatePercent else BigDecimal.ZERO
        )
    }
}
