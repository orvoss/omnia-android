/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl.roomlist

import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import io.element.android.features.home.impl.R
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaMuteDuration
import io.element.android.libraries.omnia.formatOmniaMuteEnd
import io.element.android.libraries.ui.strings.CommonStrings
import io.element.android.tests.testutils.EnsureCalledOnceWithParam
import io.element.android.tests.testutils.EnsureNeverCalledWithParam
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.clickOn
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.scrollToAndClickOn
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test
import io.element.android.libraries.omnia.R as OmniaR

class RoomListContextMenuTest : RobolectricTest() {
    @Test
    fun `clicking on Mark as read generates expected Events`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomListEvent>()
        val contextMenu = aContextMenuShown(hasNewContent = true)
        setRoomListContextMenu(
            contextMenu = contextMenu,
            eventSink = eventsRecorder,
        )
        clickOnTile(CommonStrings.action_mark_as_read)
        eventsRecorder.assertList(
            listOf(
                RoomListEvent.HideContextMenu,
                RoomListEvent.MarkAsRead(contextMenu.roomId),
            )
        )
    }

    @Test
    fun `clicking on Mark as unread generates expected Events`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomListEvent>()
        val contextMenu = aContextMenuShown(hasNewContent = false)
        setRoomListContextMenu(
            contextMenu = contextMenu,
            eventSink = eventsRecorder,
        )
        clickOnTile(R.string.screen_roomlist_mark_as_unread)
        eventsRecorder.assertList(
            listOf(
                RoomListEvent.HideContextMenu,
                RoomListEvent.MarkAsUnread(contextMenu.roomId),
            )
        )
    }

    @Test
    fun `clicking on Leave room generates expected Events`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomListEvent>()
        val contextMenu = aContextMenuShown(isDm = false)
        setRoomListContextMenu(
            contextMenu = contextMenu,
            eventSink = eventsRecorder,
        )
        scrollToAndClickOn(CommonStrings.action_leave_room)
        eventsRecorder.assertList(
            listOf(
                RoomListEvent.HideContextMenu,
                RoomListEvent.LeaveRoom(contextMenu.roomId, needsConfirmation = true),
            )
        )
    }

    @Test
    fun `clicking on Report room invokes the expected callback and generates expected Event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomListEvent>()
        val contextMenu = aContextMenuShown()
        val callback = EnsureCalledOnceWithParam(contextMenu.roomId, Unit)
        setRoomListContextMenu(
            contextMenu = contextMenu,
            canReportRoom = true,
            eventSink = eventsRecorder,
            onRoomSettingsClick = EnsureNeverCalledWithParam(),
            onReportRoomClick = callback,
        )
        scrollToAndClickOn(CommonStrings.action_report_room)
        eventsRecorder.assertSingle(RoomListEvent.HideContextMenu)
        callback.assertSuccess()
    }

    @Test
    fun `clicking on Settings invokes the expected callback and generates expected Event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomListEvent>()
        val contextMenu = aContextMenuShown()
        val callback = EnsureCalledOnceWithParam(contextMenu.roomId, Unit)
        setRoomListContextMenu(
            contextMenu = contextMenu,
            eventSink = eventsRecorder,
            onRoomSettingsClick = callback,
        )
        scrollToAndClickOn(CommonStrings.common_settings)
        eventsRecorder.assertSingle(RoomListEvent.HideContextMenu)
        callback.assertSuccess()
    }

    @Test
    fun `clicking on Favourites generates expected Event`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomListEvent>()
        val contextMenu = aContextMenuShown(isDm = false, isFavorite = false)
        val callback = EnsureNeverCalledWithParam<RoomId>()
        setRoomListContextMenu(
            contextMenu = contextMenu,
            eventSink = eventsRecorder,
            onRoomSettingsClick = callback,
        )
        clickOnTile(OmniaR.string.omnia_pin)
        eventsRecorder.assertList(
            listOf(
                RoomListEvent.SetRoomIsFavorite(contextMenu.roomId, true),
            )
        )
    }

    @Test
    fun `an unread chat offers Mark as read only`() = runAndroidComposeUiTest {
        setRoomListContextMenu(contextMenu = aContextMenuShown(hasNewContent = true), eventSink = EventsRecorder<RoomListEvent>(expectEvents = false))
        onNodeWithContentDescription(string(CommonStrings.action_mark_as_read)).assertExists()
        onNodeWithContentDescription(string(R.string.screen_roomlist_mark_as_unread)).assertDoesNotExist()
    }

    @Test
    fun `a read chat offers Mark as unread only`() = runAndroidComposeUiTest {
        setRoomListContextMenu(contextMenu = aContextMenuShown(hasNewContent = false), eventSink = EventsRecorder<RoomListEvent>(expectEvents = false))
        onNodeWithContentDescription(string(R.string.screen_roomlist_mark_as_unread)).assertExists()
        onNodeWithContentDescription(string(CommonStrings.action_mark_as_read)).assertDoesNotExist()
    }

    @Test
    fun `choosing a mute duration generates expected Events`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomListEvent>()
        val contextMenu = aContextMenuShown()
        setRoomListContextMenu(contextMenu = contextMenu, eventSink = eventsRecorder)
        clickOnTile(OmniaR.string.omnia_mute)
        clickOn(OmniaR.string.omnia_mute_8_hours)
        eventsRecorder.assertList(
            listOf(
                RoomListEvent.HideContextMenu,
                RoomListEvent.MuteChat(contextMenu.roomId, OmniaMuteDuration.EightHours),
            )
        )
    }

    @Test
    fun `a muted chat offers Unmute, not Mute`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomListEvent>()
        val contextMenu = aContextMenuShown(isMuted = true, mutedUntil = null)
        setRoomListContextMenu(contextMenu = contextMenu, eventSink = eventsRecorder)
        onNodeWithContentDescription(string(OmniaR.string.omnia_mute)).assertDoesNotExist()
        clickOnTile(OmniaR.string.omnia_unmute)
        eventsRecorder.assertList(
            listOf(
                RoomListEvent.HideContextMenu,
                RoomListEvent.UnmuteChat(contextMenu.roomId),
            )
        )
    }

    @Test
    fun `a timed mute says when it ends`() = runAndroidComposeUiTest {
        val until = System.currentTimeMillis() + 60 * 60 * 1000L
        setRoomListContextMenu(
            contextMenu = aContextMenuShown(isMuted = true, mutedUntil = until),
            eventSink = EventsRecorder<RoomListEvent>(expectEvents = false),
        )
        onNodeWithText(string(OmniaR.string.omnia_muted_until, formatOmniaMuteEnd(until))).assertExists()
    }

    @Test
    fun `a bridged chat can't be reported`() = runAndroidComposeUiTest {
        setRoomListContextMenu(
            contextMenu = aContextMenuShown(isBridged = true),
            canReportRoom = true,
            eventSink = EventsRecorder<RoomListEvent>(expectEvents = false),
        )
        onNodeWithText(string(CommonStrings.action_leave_room)).assertExists()
        onNodeWithText(string(CommonStrings.action_report_room)).assertDoesNotExist()
    }

    @Test
    fun `Remind me sets a reminder, or a snooze when the chat is hidden until then`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomListEvent>()
        setRoomListContextMenu(contextMenu = aContextMenuShown(), eventSink = eventsRecorder)
        onNodeWithText(string(OmniaR.string.omnia_snooze)).assertDoesNotExist()
        scrollToAndClickOn(OmniaR.string.omnia_remind_me)
        scrollToAndClickOn(OmniaR.string.omnia_remind_in_1_hour)
        scrollToAndClickOn(OmniaR.string.omnia_hide_until_then)
        scrollToAndClickOn(OmniaR.string.omnia_remind_in_1_hour)
        eventsRecorder.assertTrue(0) { it == RoomListEvent.HideContextMenu }
        eventsRecorder.assertTrue(1) { it is RoomListEvent.SetReminder && !it.snooze && it.at != null }
        eventsRecorder.assertTrue(2) { it == RoomListEvent.HideContextMenu }
        eventsRecorder.assertTrue(3) { it is RoomListEvent.SetReminder && it.snooze && it.at != null }
    }

    @Test
    fun `renaming and merging are under Customise`() = runAndroidComposeUiTest {
        val eventsRecorder = EventsRecorder<RoomListEvent>()
        val contextMenu = aContextMenuShown()
        setRoomListContextMenu(contextMenu = contextMenu, eventSink = eventsRecorder)
        onNodeWithText(string(OmniaR.string.omnia_action_merge)).assertDoesNotExist()
        scrollToAndClickOn(OmniaR.string.omnia_customise)
        onNodeWithText(string(OmniaR.string.omnia_chat_rename)).assertExists()
        scrollToAndClickOn(OmniaR.string.omnia_action_merge)
        eventsRecorder.assertList(listOf(RoomListEvent.HideContextMenu, RoomListEvent.MergeChat(contextMenu.roomId)))
    }

    private fun AndroidComposeUiTest<ComponentActivity>.clickOnTile(@StringRes res: Int) {
        onNodeWithContentDescription(string(res)).performClick()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.string(@StringRes res: Int, vararg args: Any): String {
        return activity!!.resources.getString(res, *args)
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setRoomListContextMenu(
        contextMenu: RoomListState.ContextMenu.Shown,
        canReportRoom: Boolean = false,
        eventSink: (RoomListEvent) -> Unit,
        onRoomSettingsClick: (RoomId) -> Unit = EnsureNeverCalledWithParam(),
        onReportRoomClick: (RoomId) -> Unit = EnsureNeverCalledWithParam(),
    ) {
        setSafeContent {
            RoomListContextMenu(
                contextMenu = contextMenu,
                canReportRoom = canReportRoom,
                onRoomSettingsClick = onRoomSettingsClick,
                onReportRoomClick = onReportRoomClick,
                eventSink = eventSink,
            )
        }
    }
}
