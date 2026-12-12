/*
 * Copyright (c) 2026 Element Creations Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.preferences.impl.account

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.preferences.impl.R
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureNeverCalled
import io.element.android.tests.testutils.EnsureNeverCalledWithParam
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.ensureCalledOnce
import io.element.android.tests.testutils.ensureCalledOnceWithParam
import io.element.android.tests.testutils.robolectric.RobolectricTest
import org.junit.Test
import io.element.android.libraries.omnia.R as OmniaR

class PreferencesAccountViewTest : RobolectricTest() {
    @Test
    fun `click on Manage account invokes the expected callback`() = runAndroidComposeUiTest {
        ensureCalledOnceWithParam("aUrl") { callback ->
            setView(
                aPreferencesAccountState(accountManagementUrl = "aUrl"),
                onManageAccountClick = callback,
            )
            clickOn(OmniaR.string.omnia_settings_manage_account_title)
        }
    }

    @Test
    fun `when accountManagementUrl is null, item is not shown`() = runAndroidComposeUiTest {
        setView(aPreferencesAccountState(accountManagementUrl = null))
        onNodeWithText(activity!!.getString(OmniaR.string.omnia_settings_manage_account_title)).assertDoesNotExist()
    }

    @Test
    fun `click on Link new devices invokes the expected callback`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(
                aPreferencesAccountState(showLinkNewDevice = true),
                onLinkNewDeviceClick = callback,
            )
            clickOn(OmniaR.string.omnia_settings_link_device_title)
        }
    }

    @Test
    fun `when showLinkNewDevice is false, item is not shown`() = runAndroidComposeUiTest {
        setView(aPreferencesAccountState(showLinkNewDevice = false))
        onNodeWithText(activity!!.getString(OmniaR.string.omnia_settings_link_device_title)).assertDoesNotExist()
    }

    @Test
    fun `click on Notification invokes the expected callback`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(
                aPreferencesAccountState(),
                onOpenNotificationSettings = callback,
            )
            clickOn(R.string.screen_notification_settings_title)
        }
    }

    @Test
    fun `click on Encryption invokes the expected callback`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(
                aPreferencesAccountState(showSecureBackup = true),
                onSecureBackupClick = callback,
            )
            val text = activity!!.getString(CommonStrings.common_encryption)
            onNode(hasText(text) and hasClickAction()).performClick()
        }
    }

    @Test
    fun `when showSecureBackup is false, item is not shown`() = runAndroidComposeUiTest {
        setView(aPreferencesAccountState(showSecureBackup = false))
        onNodeWithText(activity!!.getString(CommonStrings.common_encryption)).assertDoesNotExist()
    }

    @Test
    fun `click on Moderation and safety invokes the expected callback`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(
                aPreferencesAccountState(),
                onModerationAndSafetyClick = callback,
            )
            val text = activity!!.getString(OmniaR.string.omnia_settings_moderation_title)
            onNode(hasText(text) and hasClickAction()).performClick()
        }
    }

    @Test
    fun `click on Report a problem invokes the expected callback`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(
                aPreferencesAccountState(canReportBug = true),
                onOpenRageShake = callback,
            )
            val text = activity!!.getString(OmniaR.string.omnia_settings_report_title)
            onNode(hasText(text) and hasClickAction()).performClick()
        }
    }

    @Test
    fun `when canReportBug is false, item is not shown`() = runAndroidComposeUiTest {
        setView(aPreferencesAccountState(canReportBug = false))
        onNodeWithText(activity!!.getString(OmniaR.string.omnia_settings_report_title)).assertDoesNotExist()
    }

    @Test
    fun `click on Remove this device invokes the expected callback`() = runAndroidComposeUiTest {
        ensureCalledOnce { callback ->
            setView(
                aPreferencesAccountState(),
                onSignOutClick = callback,
            )
            val text = activity!!.getString(OmniaR.string.omnia_settings_signout_title)
            onNode(hasText(text) and hasClickAction()).performClick()
        }
    }

    // Omnia: "Delete account" is never shown (OMNIA_HIDES_DELETE_ACCOUNT), even when the server allows it.
    @Test
    fun `Delete account is not shown even when the account can be deactivated`() = runAndroidComposeUiTest {
        setView(aPreferencesAccountState(canDeactivateAccount = true))
        onNodeWithText(activity!!.getString(OmniaR.string.omnia_settings_delete_account_title)).assertDoesNotExist()
    }

    @Test
    fun `when canDeactivateAccount is false, item is not shown`() = runAndroidComposeUiTest {
        setView(aPreferencesAccountState(canDeactivateAccount = false))
        onNodeWithText(activity!!.getString(OmniaR.string.omnia_settings_delete_account_title)).assertDoesNotExist()
    }
}

private fun AndroidComposeUiTest<ComponentActivity>.setView(
    state: PreferencesAccountState,
    onSecureBackupClick: () -> Unit = EnsureNeverCalled(),
    onManageAccountClick: (url: String) -> Unit = EnsureNeverCalledWithParam(),
    onLinkNewDeviceClick: () -> Unit = EnsureNeverCalled(),
    onOpenRageShake: () -> Unit = EnsureNeverCalled(),
    onModerationAndSafetyClick: () -> Unit = EnsureNeverCalled(),
    onOpenNotificationSettings: () -> Unit = EnsureNeverCalled(),
    onSignOutClick: () -> Unit = EnsureNeverCalled(),
    onDeactivateClick: () -> Unit = EnsureNeverCalled(),
) {
    setContent {
        PreferencesAccountView(
            state = state,
            onSecureBackupClick = onSecureBackupClick,
            onManageAccountClick = onManageAccountClick,
            onLinkNewDeviceClick = onLinkNewDeviceClick,
            onOpenRageShake = onOpenRageShake,
            onModerationAndSafetyClick = onModerationAndSafetyClick,
            onOpenNotificationSettings = onOpenNotificationSettings,
            onSignOutClick = onSignOutClick,
            onDeactivateClick = onDeactivateClick,
        )
    }
}
