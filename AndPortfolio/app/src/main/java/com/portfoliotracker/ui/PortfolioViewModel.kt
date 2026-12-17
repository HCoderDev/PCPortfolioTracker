package com.portfoliotracker.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.portfoliotracker.data.AppPreferences
import com.portfoliotracker.data.PortfolioState
import com.portfoliotracker.data.PrefsStore
import com.portfoliotracker.data.SwiftDataSqliteStore
import com.portfoliotracker.domain.BankingService
import com.portfoliotracker.domain.BulkCmpProcessor
import com.portfoliotracker.domain.PortfolioService
import kotlinx.coroutines.flow.StateFlow

class PortfolioViewModel(application: Application) : AndroidViewModel(application) {
    val store = SwiftDataSqliteStore(application.applicationContext)
    val prefsStore = PrefsStore(application.applicationContext)
    val bankingService = BankingService(store)
    val portfolioService = PortfolioService(store, bankingService)

    val state: StateFlow<PortfolioState> = store.state
    val prefs: StateFlow<AppPreferences> = prefsStore.state

    fun newBulkCmpProcessor(): BulkCmpProcessor = BulkCmpProcessor(store)

    fun exportDatabaseBytes(): ByteArray = store.exportDatabaseBytes()

    fun importDatabaseBytes(bytes: ByteArray) {
        store.importDatabaseBytes(bytes)
    }
}
