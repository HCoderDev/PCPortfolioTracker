package com.portfoliotracker.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar

data class AppPreferences(
    val useClassicTabBarLayout: Boolean = false,
    val colorSchemeOption: String = "system", // "system", "light", "dark"
    val fdAlertWindowDays: Int = 30,
    val fiTargetGoal: Double = 70_000_000.0,
    val fiBirthDateMillis: Long = defaultBirthDateMillis(),
    val fiMonthlySIP: Double = 50_000.0,
    val fiReturnRate: Double = 12.0,
    val fiInflationRate: Double = 6.0,
    val fiSafeWithdrawalRate: Double = 4.0,
    val passiveIncludeDividends: Boolean = true,
    val passiveIncludeInterest: Boolean = true,
    val passiveIncludeEpfIncome: Boolean = true,
    val passiveIncludeBenefitsAndOther: Boolean = true,
    val passiveIncludeBankSavingsInterest: Boolean = true,
    val passiveIncludeBankPeriodicFdInterest: Boolean = true,
    val passiveIncludeBankMaturityFdInterest: Boolean = true
) {
    companion object {
        fun defaultBirthDateMillis(): Long {
            val cal = Calendar.getInstance()
            cal.add(Calendar.YEAR, -30)
            return cal.timeInMillis
        }
    }
}

class PrefsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("portfolio_tracker_prefs", Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(load())
    val state: StateFlow<AppPreferences> = _state.asStateFlow()

    private fun load(): AppPreferences {
        val defaultBirthSeconds = AppPreferences.defaultBirthDateMillis() / 1000.0
        val birthSeconds = java.lang.Double.longBitsToDouble(
            prefs.getLong(KEY_FI_BIRTH_TS, java.lang.Double.doubleToRawLongBits(defaultBirthSeconds))
        )
        return AppPreferences(
            useClassicTabBarLayout = prefs.getBoolean(KEY_CLASSIC_TAB, false),
            colorSchemeOption = prefs.getString(KEY_COLOR_SCHEME, "system") ?: "system",
            fdAlertWindowDays = prefs.getInt(KEY_FD_ALERT_DAYS, 30),
            fiTargetGoal = getDouble(KEY_FI_TARGET_GOAL, 70_000_000.0),
            fiBirthDateMillis = (birthSeconds * 1000.0).toLong(),
            fiMonthlySIP = getDouble(KEY_FI_MONTHLY_SIP, 50_000.0),
            fiReturnRate = getDouble(KEY_FI_RETURN_RATE, 12.0),
            fiInflationRate = getDouble(KEY_FI_INFLATION_RATE, 6.0),
            fiSafeWithdrawalRate = getDouble(KEY_FI_SWR, 4.0),
            passiveIncludeDividends = prefs.getBoolean(KEY_PASSIVE_DIVIDENDS, true),
            passiveIncludeInterest = prefs.getBoolean(KEY_PASSIVE_INTEREST, true),
            passiveIncludeEpfIncome = prefs.getBoolean(KEY_PASSIVE_EPF, true),
            passiveIncludeBenefitsAndOther = prefs.getBoolean(KEY_PASSIVE_BENEFITS, true),
            passiveIncludeBankSavingsInterest = prefs.getBoolean(KEY_PASSIVE_BANK_SAVINGS, true),
            passiveIncludeBankPeriodicFdInterest = prefs.getBoolean(KEY_PASSIVE_BANK_PERIODIC_FD, true),
            passiveIncludeBankMaturityFdInterest = prefs.getBoolean(KEY_PASSIVE_BANK_MATURITY_FD, true)
        )
    }

    private fun getDouble(key: String, default: Double): Double {
        if (!prefs.contains(key)) return default
        return java.lang.Double.longBitsToDouble(prefs.getLong(key, java.lang.Double.doubleToRawLongBits(default)))
    }

    private fun SharedPreferences.Editor.putDouble(key: String, value: Double): SharedPreferences.Editor {
        return putLong(key, java.lang.Double.doubleToRawLongBits(value))
    }

    fun setUseClassicTabBarLayout(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CLASSIC_TAB, enabled).apply()
        _state.value = _state.value.copy(useClassicTabBarLayout = enabled)
    }

    fun setColorSchemeOption(option: String) {
        prefs.edit().putString(KEY_COLOR_SCHEME, option).apply()
        _state.value = _state.value.copy(colorSchemeOption = option)
    }

    fun setFdAlertWindowDays(days: Int) {
        prefs.edit().putInt(KEY_FD_ALERT_DAYS, days).apply()
        _state.value = _state.value.copy(fdAlertWindowDays = days)
    }

    fun setPassiveIncomePreferences(
        includeDividends: Boolean = _state.value.passiveIncludeDividends,
        includeInterest: Boolean = _state.value.passiveIncludeInterest,
        includeEpfIncome: Boolean = _state.value.passiveIncludeEpfIncome,
        includeBenefitsAndOther: Boolean = _state.value.passiveIncludeBenefitsAndOther,
        includeBankSavingsInterest: Boolean = _state.value.passiveIncludeBankSavingsInterest,
        includeBankPeriodicFdInterest: Boolean = _state.value.passiveIncludeBankPeriodicFdInterest,
        includeBankMaturityFdInterest: Boolean = _state.value.passiveIncludeBankMaturityFdInterest
    ) {
        prefs.edit()
            .putBoolean(KEY_PASSIVE_DIVIDENDS, includeDividends)
            .putBoolean(KEY_PASSIVE_INTEREST, includeInterest)
            .putBoolean(KEY_PASSIVE_EPF, includeEpfIncome)
            .putBoolean(KEY_PASSIVE_BENEFITS, includeBenefitsAndOther)
            .putBoolean(KEY_PASSIVE_BANK_SAVINGS, includeBankSavingsInterest)
            .putBoolean(KEY_PASSIVE_BANK_PERIODIC_FD, includeBankPeriodicFdInterest)
            .putBoolean(KEY_PASSIVE_BANK_MATURITY_FD, includeBankMaturityFdInterest)
            .apply()
        _state.value = _state.value.copy(
            passiveIncludeDividends = includeDividends,
            passiveIncludeInterest = includeInterest,
            passiveIncludeEpfIncome = includeEpfIncome,
            passiveIncludeBenefitsAndOther = includeBenefitsAndOther,
            passiveIncludeBankSavingsInterest = includeBankSavingsInterest,
            passiveIncludeBankPeriodicFdInterest = includeBankPeriodicFdInterest,
            passiveIncludeBankMaturityFdInterest = includeBankMaturityFdInterest
        )
    }

    fun resetPassiveIncomePreferences() {
        setPassiveIncomePreferences(
            includeDividends = true,
            includeInterest = true,
            includeEpfIncome = true,
            includeBenefitsAndOther = true,
            includeBankSavingsInterest = true,
            includeBankPeriodicFdInterest = true,
            includeBankMaturityFdInterest = true
        )
    }

    fun hasSavedBirthDate(): Boolean = prefs.contains(KEY_FI_BIRTH_TS)

    fun updateFISettings(
        targetGoal: Double,
        birthDateMillis: Long,
        monthlySIP: Double,
        returnRate: Double,
        inflationRate: Double,
        safeWithdrawalRate: Double = _state.value.fiSafeWithdrawalRate
    ) {
        prefs.edit()
            .putDouble(KEY_FI_TARGET_GOAL, targetGoal)
            .putDouble(KEY_FI_BIRTH_TS, birthDateMillis / 1000.0)
            .putDouble(KEY_FI_MONTHLY_SIP, monthlySIP)
            .putDouble(KEY_FI_RETURN_RATE, returnRate)
            .putDouble(KEY_FI_INFLATION_RATE, inflationRate)
            .putDouble(KEY_FI_SWR, safeWithdrawalRate)
            .apply()
        _state.value = _state.value.copy(
            fiTargetGoal = targetGoal,
            fiBirthDateMillis = birthDateMillis,
            fiMonthlySIP = monthlySIP,
            fiReturnRate = returnRate,
            fiInflationRate = inflationRate,
            fiSafeWithdrawalRate = safeWithdrawalRate
        )
    }

    companion object {
        private const val KEY_CLASSIC_TAB = "useClassicTabBarLayout"
        private const val KEY_COLOR_SCHEME = "colorSchemeOption"
        private const val KEY_FD_ALERT_DAYS = "fdAlertWindowDays"
        private const val KEY_FI_TARGET_GOAL = "fiTargetGoal"
        private const val KEY_FI_BIRTH_TS = "fiBirthDateTimeInterval"
        private const val KEY_FI_MONTHLY_SIP = "fiMonthlySIP"
        private const val KEY_FI_RETURN_RATE = "fiReturnRate"
        private const val KEY_FI_INFLATION_RATE = "fiInflationRate"
        private const val KEY_FI_SWR = "fiSafeWithdrawalRate"
        private const val KEY_PASSIVE_DIVIDENDS = "passiveIncludeDividends"
        private const val KEY_PASSIVE_INTEREST = "passiveIncludeInterest"
        private const val KEY_PASSIVE_EPF = "passiveIncludeEpfIncome"
        private const val KEY_PASSIVE_BENEFITS = "passiveIncludeBenefitsAndOther"
        private const val KEY_PASSIVE_BANK_SAVINGS = "passiveIncludeBankSavingsInterest"
        private const val KEY_PASSIVE_BANK_PERIODIC_FD = "passiveIncludeBankPeriodicFdInterest"
        private const val KEY_PASSIVE_BANK_MATURITY_FD = "passiveIncludeBankMaturityFdInterest"
    }
}
