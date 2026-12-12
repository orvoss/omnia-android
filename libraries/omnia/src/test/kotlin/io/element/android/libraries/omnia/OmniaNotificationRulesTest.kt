/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaNotificationRulesTest {
    private val a = RoomId("!a:example.com")
    private val b = RoomId("!b:example.com")
    private val c = RoomId("!c:example.com")
    private val d = RoomId("!d:example.com")

    private val rules = OmniaNotificationRules(
        hidden = OmniaHiddenItems(rooms = setOf(c), folders = setOf("secret")),
        folders = listOf(OmniaFolder(id = "secret", name = "Secret", rooms = listOf(d))),
        mergedChats = listOf(listOf(a, b)),
    )

    @Test
    fun `hidden chats and chats in hidden folders are hidden`() {
        assertThat(rules.isHidden(c)).isTrue()
        assertThat(rules.isHidden(d)).isTrue()
        assertThat(rules.isHidden(a)).isFalse()
    }

    @Test
    fun `a merged chat notifies under its main room and is open if any of its rooms is`() {
        assertThat(rules.notificationRoom(b)).isEqualTo(a)
        assertThat(rules.notificationRoom(c)).isEqualTo(c)
        assertThat(rules.isInOpenChat(b, openRoomId = a)).isTrue()
        assertThat(rules.isInOpenChat(c, openRoomId = a)).isFalse()
        assertThat(rules.isInOpenChat(c, openRoomId = null)).isFalse()
    }

    @Test
    fun `bridge connection notices are noise, other messages are not`() {
        val bot = UserId("@whatsappbot:example.com")
        assertThat(isBridgeNoiseNotification(bot, "State update for +61400000000: CONNECTED")).isTrue()
        assertThat(isBridgeNoiseNotification(bot, "State update for +61400000000: LOGGED_OUT")).isFalse()
        assertThat(isBridgeNoiseNotification(UserId("@whatsapp_61400000000:example.com"), "State update for x: CONNECTED")).isFalse()
        assertThat(isBridgeNoiseNotification(bot, null)).isFalse()
    }

    @Test
    fun `loaded rules are reused until the account data changes`() = runTest {
        var reads = 0
        var hidden = """{"rooms": ["!a:example.org"]}"""
        val client = FakeMatrixClient(
            getAccountDataLambda = { type ->
                reads++
                Result.success(if (type == OmniaHidden.EVENT_TYPE) hidden else null)
            },
        )
        OmniaNotificationRules.invalidate()
        assertThat(OmniaNotificationRules.load(client).isHidden(RoomId("!a:example.org"))).isTrue()
        val readsForOneLoad = reads
        assertThat(OmniaNotificationRules.load(client).isHidden(RoomId("!a:example.org"))).isTrue()
        assertThat(reads).isEqualTo(readsForOneLoad)

        hidden = """{"rooms": []}"""
        OmniaNotificationRules.invalidate()
        assertThat(OmniaNotificationRules.load(client).isHidden(RoomId("!a:example.org"))).isFalse()
        OmniaNotificationRules.invalidate()
    }
}
