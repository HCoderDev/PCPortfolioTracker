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
    val fiSafeWithdrawalRate: Double = 4.0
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
            fiSafeWithdrawalRate = getDouble(KEY_FI_SWR, 4.0)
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
    }
}
