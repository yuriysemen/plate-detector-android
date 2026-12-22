package com.github.yuriysemen.resipark.gate

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * One plate that may open the gate. [validUntilMs] null = permanent (a resident). Otherwise access
 * ends at that moment, always the last millisecond of a local day, so "until 25.12" includes the
 * whole of the 25th (workers, short-term tenants, guests).
 */
data class AccessEntry(
    val id: String,
    /** As typed, for display. */
    val plate: String,
    /** Who it is: "Flat 12", "Plumber", "Tenant, room 3". May be empty. */
    val note: String,
    val validUntilMs: Long?,
) {
    val key: String get() = GateController.normalizePlate(plate)

    fun isActive(nowWallMs: Long): Boolean = validUntilMs == null || nowWallMs <= validUntilMs
}

/** Whether [plate] has active access on this list at [nowWallMs]. */
fun List<AccessEntry>.allows(plate: String, nowWallMs: Long): Boolean {
    val key = GateController.normalizePlate(plate)
    return key.isNotEmpty() && any { it.key == key && it.isActive(nowWallMs) }
}

object AccessDates {
    private fun fmt() = SimpleDateFormat("dd.MM.yyyy", Locale.getDefault())

    fun format(ms: Long): String = fmt().format(Date(ms))

    /** Last millisecond of the local day that contains [ms]. */
    fun endOfLocalDay(ms: Long): Long = Calendar.getInstance().run {
        timeInMillis = ms
        set(Calendar.HOUR_OF_DAY, 23)
        set(Calendar.MINUTE, 59)
        set(Calendar.SECOND, 59)
        set(Calendar.MILLISECOND, 999)
        timeInMillis
    }

    /** End of the local day [days] days after the day of [nowMs] (0 = today). */
    fun endOfDayPlus(nowMs: Long, days: Int): Long = Calendar.getInstance().run {
        timeInMillis = nowMs
        add(Calendar.DAY_OF_MONTH, days)
        endOfLocalDay(timeInMillis)
    }

    /** A Material DatePicker selection (UTC midnight of the chosen date) → end of that local day. */
    fun pickerToEndOfDay(utcMidnightMs: Long): Long {
        val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcMidnightMs }
        return Calendar.getInstance().run {
            clear()
            set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH), 23, 59, 59)
            set(Calendar.MILLISECOND, 999)
            timeInMillis
        }
    }

    /** The reverse of [pickerToEndOfDay]: local day of [ms] → UTC midnight, for the DatePicker. */
    fun toPickerMs(ms: Long): Long {
        val local = Calendar.getInstance().apply { timeInMillis = ms }
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).run {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
            timeInMillis
        }
    }

    /** Whole local days from today to the day of [untilMs] (0 = ends today, negative = past). */
    fun daysLeft(nowMs: Long, untilMs: Long): Int {
        val a = toPickerMs(nowMs)
        val b = toPickerMs(untilMs)
        return ((b - a) / 86_400_000L).toInt()
    }
}
