/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

@file:OptIn(ExperimentalTestApi::class)

package io.element.android.features.home.impl.omnia

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.features.home.impl.model.RoomSummaryDisplayType
import io.element.android.features.home.impl.model.createRoomListRoomSummary
import io.element.android.features.home.impl.roomlist.RoomListEvent
import io.element.android.libraries.matrix.test.A_ROOM_ID
import io.element.android.tests.testutils.EventsRecorder
import io.element.android.tests.testutils.robolectric.RobolectricTest
import io.element.android.tests.testutils.setSafeContent
import org.junit.Test

class OmniaSwipeableRoomRowTest : RobolectricTest() {
    @Test
    fun `swiping right marks an unread chat read`() = runAndroidComposeUiTest {
        val events = EventsRecorder<RoomListEvent>()
        setRow(createRoomListRoomSummary(numberOfUnreadMessages = 2), events)
        onNodeWithText(ROW_TEXT).performTouchInput { swipeRight() }
        waitForIdle()
        events.assertSingle(RoomListEvent.MarkAsRead(A_ROOM_ID))
    }

    @Test
    fun `swiping right marks a read chat unread`() = runAndroidComposeUiTest {
        val events = EventsRecorder<RoomListEvent>()
        setRow(createRoomListRoomSummary(), events)
        onNodeWithText(ROW_TEXT).performTouchInput { swipeRight() }
        waitForIdle()
        events.assertSingle(RoomListEvent.MarkAsUnread(A_ROOM_ID))
    }

    @Test
    fun `swiping left archives a chat`() = runAndroidComposeUiTest {
        val events = EventsRecorder<RoomListEvent>()
        setRow(createRoomListRoomSummary(), events)
        onNodeWithText(ROW_TEXT).performTouchInput { swipeLeft() }
        waitForIdle()
        events.assertSingle(RoomListEvent.SetRoomIsArchived(A_ROOM_ID, true))
    }

    @Test
    fun `swiping left in the archive unarchives a chat`() = runAndroidComposeUiTest {
        val events = EventsRecorder<RoomListEvent>()
        setRow(createRoomListRoomSummary().copy(isArchived = true), events)
        onNodeWithText(ROW_TEXT).performTouchInput { swipeLeft() }
        waitForIdle()
        events.assertSingle(RoomListEvent.SetRoomIsArchived(A_ROOM_ID, false))
    }

    @Test
    fun `a short drag does nothing`() = runAndroidComposeUiTest {
        val events = EventsRecorder<RoomListEvent>(expectEvents = false)
        setRow(createRoomListRoomSummary(), events)
        onNodeWithText(ROW_TEXT).performTouchInput { swipeRight(startX = left, endX = left + 20f) }
        waitForIdle()
    }

    @Test
    fun `folders and invites don't swipe`() = runAndroidComposeUiTest {
        val events = EventsRecorder<RoomListEvent>(expectEvents = false)
        val folder = createRoomListRoomSummary().copy(omniaFolder = OmniaFolderRow(id = "folder", chatCount = 2))
        assertThat(folder.omniaCanSwipe()).isFalse()
        setRow(folder, events)
        onNodeWithText(ROW_TEXT).performTouchInput { swipeLeft() }
        waitForIdle()
        assertThat(createRoomListRoomSummary(displayType = RoomSummaryDisplayType.INVITE).omniaCanSwipe()).isFalse()
        assertThat(createRoomListRoomSummary(displayType = RoomSummaryDisplayType.PLACEHOLDER).omniaCanSwipe()).isFalse()
        assertThat(createRoomListRoomSummary(displayType = RoomSummaryDisplayType.KNOCKED).omniaCanSwipe()).isFalse()
        assertThat(createRoomListRoomSummary().omniaCanSwipe()).isTrue()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.setRow(room: RoomListRoomSummary, eventSink: (RoomListEvent) -> Unit) {
        setSafeContent {
            OmniaSwipeableRoomRow(room = room, eventSink = eventSink) {
                Text(ROW_TEXT, modifier = Modifier.fillMaxWidth().height(72.dp))
            }
        }
    }

    private companion object {
        const val ROW_TEXT = "a chat"
    }
}
