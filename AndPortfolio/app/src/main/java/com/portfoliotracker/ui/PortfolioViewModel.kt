package com.portfoliotracker.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.portfoliotracker.data.AppPreferences
import com.portfoliotracker.data.PortfolioState
import com.portfoliotracker.data.PrefsStore
import com.portfoliotracker.data.SwiftDataSqliteStore
import com.portfoliotracker.domain.BankingService
import com.portfoliotracker.domain.BulkCmpProcessor
import com.portfoliotracker.domain.Formatters
import com.portfoliotracker.domain.PortfolioService
import kotlinx.coroutines.flow.StateFlow

class PortfolioViewModel(application: Application) : AndroidViewModel(application) {
    val store = SwiftDataSqliteStore(application.applicationContext)
    val prefsStore = PrefsStore(application.applicationContext)
    val bankingService = BankingService(store)
    val portfolioService = PortfolioService(store, bankingService)

    val state: StateFlow<PortfolioState> = store.state
    val prefs: StateFlow<AppPreferences> = prefsStore.state

    init {
        syncFISettingsFromDatabase(backfillIfMissingInDb = true)
    }

    fun newBulkCmpProcessor(): BulkCmpProcessor = BulkCmpProcessor(store)

    fun saveFISettings(
        targetGoal: Double,
        birthDateMillis: Long,
        monthlySIP: Double,
        returnRate: Double,
        inflationRate: Double,
        safeWithdrawalRate: Double = prefs.value.fiSafeWithdrawalRate
    ) {
        prefsStore.updateFISettings(
            targetGoal = targetGoal,
            birthDateMillis = birthDateMillis,
            monthlySIP = monthlySIP,
            returnRate = returnRate,
            inflationRate = inflationRate,
            safeWithdrawalRate = safeWithdrawalRate
        )
        portfolioService.updateUserFISettings(
            birthDateIso = Formatters.formatIsoDate(birthDateMillis),
            targetGoal = targetGoal,
            monthlySIP = monthlySIP,
            returnRate = returnRate,
            inflationRate = inflationRate,
            safeWithdrawalRate = safeWithdrawalRate
        )
    }

    fun syncFISettingsFromDatabase(backfillIfMissingInDb: Boolean = false) {
        val user = store.state.value.users.firstOrNull()
        val current = prefsStore.state.value

        val dbBirthMillis = Formatters.parseIsoDateMillis(user?.birthDateRaw)
        val dbGoal = user?.fiGoalRaw?.takeIf { it > 0.0 }
        val dbSip = user?.fiMonthlySIPRaw?.takeIf { it >= 0.0 }
        val dbRet = user?.fiReturnRateRaw?.takeIf { it >= 0.0 }
        val dbInf = user?.fiInflationRateRaw?.takeIf { it >= 0.0 }
        val dbSwr = user?.fiSwrRaw?.takeIf { it > 0.0 }

        if (dbBirthMillis != null || dbGoal != null || dbSip != null || dbRet != null || dbInf != null || dbSwr != null) {
            prefsStore.updateFISettings(
                targetGoal = dbGoal ?: current.fiTargetGoal,
                birthDateMillis = dbBirthMillis ?: current.fiBirthDateMillis,
                monthlySIP = dbSip ?: current.fiMonthlySIP,
                returnRate = dbRet ?: current.fiReturnRate,
                inflationRate = dbInf ?: current.fiInflationRate,
                safeWithdrawalRate = dbSwr ?: current.fiSafeWithdrawalRate
            )
        } else if (backfillIfMissingInDb && prefsStore.hasSavedBirthDate()) {
            portfolioService.updateUserFISettings(
                birthDateIso = Formatters.formatIsoDate(current.fiBirthDateMillis),
                targetGoal = current.fiTargetGoal,
                monthlySIP = current.fiMonthlySIP,
                returnRate = current.fiReturnRate,
                inflationRate = current.fiInflationRate,
                safeWithdrawalRate = current.fiSafeWithdrawalRate
            )
        }
    }

    fun exportDatabaseBytes(): ByteArray {
        val user = store.state.value.users.firstOrNull()
        if (user == null || user.birthDateRaw.isNullOrBlank()) {
            val current = prefsStore.state.value
            portfolioService.updateUserFISettings(
                birthDateIso = Formatters.formatIsoDate(current.fiBirthDateMillis),
                targetGoal = current.fiTargetGoal,
                monthlySIP = current.fiMonthlySIP,
                returnRate = current.fiReturnRate,
                inflationRate = current.fiInflationRate,
                safeWithdrawalRate = current.fiSafeWithdrawalRate
            )
        }
        return store.exportDatabaseBytes()
    }

    fun importDatabaseBytes(bytes: ByteArray) {
        store.importDatabaseBytes(bytes)
        syncFISettingsFromDatabase(backfillIfMissingInDb = false)
    }
}
