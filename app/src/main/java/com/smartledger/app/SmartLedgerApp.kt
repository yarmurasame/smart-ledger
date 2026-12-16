package com.smartledger.app

import android.app.Application
import com.smartledger.app.data.local.LedgerDatabase
import com.smartledger.app.data.repository.LedgerRepository
import com.smartledger.app.domain.currency.ExchangeRateManager
import com.smartledger.app.security.SecurityPreferences
import com.smartledger.app.security.SensitiveFieldCipher
import com.smartledger.app.service.BudgetNotifier
import com.smartledger.app.service.NotificationDebugStore
import com.smartledger.app.update.AppUpdateManager

class SmartLedgerApp : Application() {
    lateinit var database: LedgerDatabase
        private set

    lateinit var budgetNotifier: BudgetNotifier
        private set

    lateinit var repository: LedgerRepository
        private set

    override fun onCreate() {
        super.onCreate()
        val sec = SecurityPreferences.init(this)
        SensitiveFieldCipher.init(this)
        NotificationDebugStore.setSanitizationEnabled(sec.debugSanitizationEnabled)
        AppUpdateManager.cleanupOldUpdateFiles(this)
        ExchangeRateManager.init(this)
        database = LedgerDatabase.getInstance(this)
        budgetNotifier = BudgetNotifier(this).apply { ensureChannel() }
        repository = LedgerRepository(
            transactionDao = database.transactionDao(),
            exclusionRuleDao = database.exclusionRuleDao(),
            budgetDao = database.budgetDao(),
            pendingDuplicateDao = database.pendingDuplicateDao(),
            categoryRuleDao = database.counterpartyCategoryRuleDao(),
            onBudgetAlert = { info -> budgetNotifier.notifyBudgetAlert(info) },
            onTransactionRecorded = { notice -> budgetNotifier.notifyTransactionRecorded(notice) },
            isMinimalRawStorage = { SecurityPreferences.isMinimalRawStorageEnabled(this) },
            protectRawText = { plain -> SensitiveFieldCipher.encrypt(plain) },
            revealRawText = { stored -> SensitiveFieldCipher.decrypt(stored) }
        )
    }
}
