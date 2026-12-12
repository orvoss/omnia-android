/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.annotation.StringRes
import java.text.DateFormat
import java.util.Calendar
import java.util.Date

/** Quick times offered for reminders and send later, like Beeper's. */
enum class OmniaQuickTime(@StringRes val label: Int) {
    InOneHour(R.string.omnia_remind_in_1_hour),
    InThreeHours(R.string.omnia_remind_in_3_hours),
    TomorrowMorning(R.string.omnia_remind_tomorrow),
    NextMonday(R.string.omnia_remind_next_week);

    /** When this reminder is due, from [now], in the phone's time zone. */
    fun at(now: Long = System.currentTimeMillis()): Long {
        val calendar = Calendar.getInstance().apply { timeInMillis = now }
        when (this) {
            InOneHour -> calendar.add(Calendar.HOUR_OF_DAY, 1)
            InThreeHours -> calendar.add(Calendar.HOUR_OF_DAY, 3)
            TomorrowMorning -> {
                calendar.add(Calendar.DAY_OF_YEAR, 1)
                calendar.atNineInTheMorning()
            }
            NextMonday -> {
                do {
                    calendar.add(Calendar.DAY_OF_YEAR, 1)
                } while (calendar.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY)
                calendar.atNineInTheMorning()
            }
        }
        return calendar.timeInMillis
    }
}

private fun Calendar.atNineInTheMorning() {
    set(Calendar.HOUR_OF_DAY, 9)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}

/** A reminder's or scheduled message's time, e.g. "19/10/26, 15:00". */
fun formatOmniaTime(at: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(at))
