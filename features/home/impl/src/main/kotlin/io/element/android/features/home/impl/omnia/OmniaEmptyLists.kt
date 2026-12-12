/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.annotation.StringRes
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: what an empty list says, a title and one line on how chats get there. Null: the inbox, which has Element's own. */
data class OmniaEmptyListText(@StringRes val title: Int, @StringRes val hint: Int)

fun omniaEmptyListText(view: OmniaView, inFolder: Boolean): OmniaEmptyListText? = when {
    inFolder -> OmniaEmptyListText(OmniaR.string.omnia_empty_folder_title, OmniaR.string.omnia_empty_folder_hint)
    else -> when (view) {
        OmniaView.Inbox -> null
        OmniaView.Archive -> OmniaEmptyListText(OmniaR.string.omnia_empty_archive_title, OmniaR.string.omnia_empty_archive_hint)
        OmniaView.Reminders -> OmniaEmptyListText(OmniaR.string.omnia_empty_reminders_title, OmniaR.string.omnia_empty_reminders_hint)
        OmniaView.SendLater -> OmniaEmptyListText(OmniaR.string.omnia_empty_send_later_title, OmniaR.string.omnia_empty_send_later_hint)
        OmniaView.Requests -> OmniaEmptyListText(OmniaR.string.omnia_empty_requests_title, OmniaR.string.omnia_empty_requests_hint)
        OmniaView.LowPriority -> OmniaEmptyListText(OmniaR.string.omnia_empty_low_priority_title, OmniaR.string.omnia_empty_low_priority_hint)
        OmniaView.Hidden -> OmniaEmptyListText(OmniaR.string.omnia_empty_hidden_title, OmniaR.string.omnia_empty_hidden_hint)
        OmniaView.Codes -> OmniaEmptyListText(OmniaR.string.omnia_empty_codes_title, OmniaR.string.omnia_empty_codes_hint)
        OmniaView.People -> OmniaEmptyListText(OmniaR.string.omnia_empty_people_title, OmniaR.string.omnia_empty_people_hint)
    }
}
