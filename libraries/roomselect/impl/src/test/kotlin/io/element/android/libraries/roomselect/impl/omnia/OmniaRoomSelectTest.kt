/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.roomselect.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.test.room.aRoomInfo
import io.element.android.libraries.matrix.ui.model.toSelectRoomInfo
import io.element.android.libraries.omnia.OmniaChatOverride
import io.element.android.libraries.omnia.OmniaFolder
import io.element.android.libraries.omnia.OmniaHiddenItems
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaRoomFacts
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class OmniaRoomSelectTest {
    private val waRoom = RoomId("!wa:example.com")
    private val tgRoom = RoomId("!tg:example.com")
    private val hiddenRoom = RoomId("!hidden:example.com")
    private val folderRoom = RoomId("!folder:example.com")
    private val statusRoom = RoomId("!status:example.com")
    private val matrixRoom = RoomId("!matrix:example.com")

    @Test
    fun `hidden chats, hidden folder rooms, merged hidden siblings, and WhatsApp status room are excluded`() {
        val data = OmniaRoomSelectData(
            hidden = OmniaHiddenItems(rooms = setOf(hiddenRoom), folders = setOf("secret")),
            folders = listOf(OmniaFolder(id = "secret", name = "Secret", rooms = listOf(folderRoom))),
            mergedChats = listOf(listOf(hiddenRoom, tgRoom)),
            roomIndex = mapOf(
                statusRoom to OmniaRoomFacts(OmniaNetwork.WhatsApp, 100L),
                waRoom to OmniaRoomFacts(OmniaNetwork.WhatsApp, 200L),
            ),
        )
        assertThat(data.isExcluded(aRoomInfo(id = hiddenRoom))).isTrue()
        assertThat(data.isExcluded(aRoomInfo(id = tgRoom))).isTrue()
        assertThat(data.isExcluded(aRoomInfo(id = folderRoom))).isTrue()
        assertThat(data.isExcluded(aRoomInfo(id = statusRoom, name = "WhatsApp Status Broadcast"))).isTrue()
        assertThat(data.isExcluded(aRoomInfo(id = waRoom, name = "Alice"))).isFalse()
        assertThat(data.isExcluded(aRoomInfo(id = matrixRoom, name = "WhatsApp Status Broadcast"))).isFalse()
    }

    @Test
    fun `custom overrides apply to direct rooms and merged siblings and extend search filters`() {
        val data = OmniaRoomSelectData(
            mergedChats = listOf(listOf(waRoom, tgRoom)),
            chatOverrides = mapOf(waRoom to OmniaChatOverride(name = "Café Mum", avatar = "mxc://s/photo")),
        )
        val overriddenWa = data.applyOverride(aRoomInfo(id = waRoom, name = "Original").toSelectRoomInfo())
        val overriddenTg = data.applyOverride(aRoomInfo(id = tgRoom, name = "Original TG").toSelectRoomInfo())
        assertThat(overriddenWa.name).isEqualTo("Café Mum")
        assertThat(overriddenWa.avatarUrl).isEqualTo("mxc://s/photo")
        assertThat(overriddenTg.name).isEqualTo("Café Mum")
        assertThat(overriddenTg.avatarUrl).isEqualTo("mxc://s/photo")

        val filter = data.nameFilter("cafe")
        assertThat(filter).isEqualTo(
            RoomListFilter.Any(
                listOf(
                    RoomListFilter.NormalizedMatchRoomName("cafe"),
                    RoomListFilter.Identifiers(listOf(waRoom, tgRoom)),
                )
            )
        )
    }

    @Test
    fun `meta provides network and clean subtitle for bridged rooms and null for plain Matrix rooms`() {
        val data = OmniaRoomSelectData(
            roomIndex = mapOf(
                waRoom to OmniaRoomFacts(OmniaNetwork.WhatsApp, 100L),
                tgRoom to OmniaRoomFacts(OmniaNetwork.Telegram, 200L),
            ),
        )
        val waMeta = data.metaFor(
            aRoomInfo(
                id = waRoom,
                isDirect = true,
                heroes = persistentListOf(MatrixUser(UserId("@whatsapp_61400123456:example.com"), "Alice")),
            )
        )
        val tgMeta = data.metaFor(aRoomInfo(id = tgRoom, isDirect = true))
        val matrixMeta = data.metaFor(aRoomInfo(id = matrixRoom, isDirect = true))

        assertThat(waMeta).isEqualTo(OmniaRoomSelectMeta(OmniaNetwork.WhatsApp, "WhatsApp · +61400123456"))
        assertThat(tgMeta).isEqualTo(OmniaRoomSelectMeta(OmniaNetwork.Telegram, "Telegram"))
        assertThat(matrixMeta).isNull()
    }
}
