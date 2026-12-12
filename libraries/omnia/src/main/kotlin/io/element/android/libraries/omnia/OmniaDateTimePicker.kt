/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import java.util.Calendar
import java.util.TimeZone

/**
 * Picks a date, then a time, in the phone's time zone, and gives the moment as ms since the epoch. Starts an hour from
 * now; dates in the past can't be picked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaDateTimePickerDialog(
    onPicked: (at: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val start = remember { Calendar.getInstance().apply { add(Calendar.HOUR_OF_DAY, 1) } }
    var pickedDateUtc by remember { mutableStateOf<Long?>(null) }
    val today = remember { utcMidnight(System.currentTimeMillis()) }
    val dateState = rememberDatePickerState(
        initialSelectedDateMillis = utcMidnight(start.timeInMillis),
        selectableDates = object : androidx.compose.material3.SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= today
        },
    )
    val timeState = rememberTimePickerState(
        initialHour = start.get(Calendar.HOUR_OF_DAY),
        initialMinute = start.get(Calendar.MINUTE),
    )
    val dateUtc = pickedDateUtc
    if (dateUtc == null) {
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    text = stringResource(R.string.omnia_picker_next),
                    enabled = dateState.selectedDateMillis != null,
                    onClick = { pickedDateUtc = dateState.selectedDateMillis },
                )
            },
            dismissButton = { TextButton(text = stringResource(android.R.string.cancel), onClick = onDismiss) },
        ) {
            DatePicker(state = dateState)
        }
    } else {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.omnia_picker_time)) },
            text = { TimePicker(state = timeState) },
            confirmButton = {
                TextButton(
                    text = stringResource(android.R.string.ok),
                    onClick = { onPicked(localMoment(dateUtc, timeState.hour, timeState.minute)) },
                )
            },
            dismissButton = { TextButton(text = stringResource(android.R.string.cancel), onClick = onDismiss) },
        )
    }
}

// The date picker works in UTC midnights.
private fun utcMidnight(at: Long): Long {
    val local = Calendar.getInstance().apply { timeInMillis = at }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}

private fun localMoment(dateUtcMidnight: Long, hour: Int, minute: Int): Long {
    val date = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = dateUtcMidnight }
    return Calendar.getInstance().apply {
        clear()
        set(date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH), hour, minute)
    }.timeInMillis
}
