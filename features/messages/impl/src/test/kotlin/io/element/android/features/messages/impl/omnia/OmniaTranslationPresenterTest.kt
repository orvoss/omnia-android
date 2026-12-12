/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.impl.timeline.aTimelineItemEvent
import io.element.android.features.messages.impl.timeline.model.event.aTimelineItemTextContent
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.omnia.OmniaTranslated
import io.element.android.libraries.omnia.OmniaTranslationEngine
import io.element.android.libraries.omnia.OmniaTranslations
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class OmniaTranslationPresenterTest {
    private val room = RoomId("!chat:server")

    private class FakeTranslations(translated: Set<String>) : OmniaTranslations {
        val asked = mutableListOf<List<String>>()
        override val translatedRooms = MutableStateFlow(translated)
        override val lastEngine = MutableStateFlow<OmniaTranslationEngine?>(null)
        override var geminiKey: String? = null
        override val targetLanguage = "en"
        override fun setRoomTranslated(roomId: String, translated: Boolean) {
            translatedRooms.value = if (translated) translatedRooms.value + roomId else translatedRooms.value - roomId
        }
        override suspend fun detectLanguage(texts: List<String>): String? = "zh"
        override suspend fun translate(texts: List<String>, target: String): List<OmniaTranslated?> {
            asked += texts
            return texts.map { OmniaTranslated("EN $it", "zh", OmniaTranslationEngine.Telegram) }
        }
        override fun cachedTranslation(text: String): String? = null
        override fun outgoingLanguage(roomId: String): String? = null
        override fun setOutgoingLanguage(roomId: String, language: String?) = Unit
        val dismissed = mutableSetOf<String>()
        override fun isOfferDismissed(roomId: String) = roomId in dismissed
        override fun dismissOffer(roomId: String) {
            dismissed += roomId
        }
    }

    private val items = persistentListOf(
        aTimelineItemEvent(content = aTimelineItemTextContent(body = "你好")),
        aTimelineItemEvent(content = aTimelineItemTextContent(body = "吃饭了吗")),
        aTimelineItemEvent(content = aTimelineItemTextContent(body = "我的消息"), isMine = true),
    )

    @Test
    fun `a translated chat's messages from others come back translated`() = runTest {
        val translator = FakeTranslations(setOf(room.value))
        moleculeFlow(RecompositionMode.Immediate) { presentOmniaTranslation(translator, room, items) }.test {
            var state = awaitItem()
            // The translations and the engine that made them are set one after the other.
            while (state.translations.size < 2 || state.engine == null) state = awaitItem()
            assertThat(state.translations).containsExactly("你好", "EN 你好", "吃饭了吗", "EN 吃饭了吗")
            assertThat(state.engine).isEqualTo(OmniaTranslationEngine.Telegram)
            assertThat(translator.asked.flatten()).doesNotContain("我的消息")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `the newest messages are translated first, in small batches then bigger ones`() = runTest {
        val translator = FakeTranslations(setOf(room.value))
        // Newest first, as the timeline's items are.
        val many = (1..15).map { aTimelineItemEvent(content = aTimelineItemTextContent(body = "消息$it")) }.toPersistentList()
        moleculeFlow(RecompositionMode.Immediate) { presentOmniaTranslation(translator, room, many) }.test {
            var state = awaitItem()
            while (state.translations.size < 15) state = awaitItem()
            assertThat(translator.asked.map { it.size }).containsExactly(3, 8, 4).inOrder()
            assertThat(translator.asked.first()).containsExactly("消息1", "消息2", "消息3").inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `turning translation on translates the chat`() = runTest {
        val translator = FakeTranslations(emptySet())
        moleculeFlow(RecompositionMode.Immediate) { presentOmniaTranslation(translator, room, items) }.test {
            var state = awaitItem()
            assertThat(state.isOn).isFalse()
            state.eventSink(OmniaTranslationEvent.Toggle)
            while (state.translations.isEmpty()) state = awaitItem()
            assertThat(state.isOn).isTrue()
            assertThat(state.translations).containsKey("你好")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `a chat in another language offers translation until the offer is closed`() = runTest {
        val translator = FakeTranslations(emptySet())
        val chinese = (1..3).map { aTimelineItemEvent(content = aTimelineItemTextContent(body = "消息$it")) }.toPersistentList()
        moleculeFlow(RecompositionMode.Immediate) { presentOmniaTranslation(translator, room, chinese) }.test {
            var state = awaitItem()
            while (!state.showBar) state = awaitItem()
            assertThat(state.isOn).isFalse()
            state.eventSink(OmniaTranslationEvent.Dismiss)
            while (state.showBar) state = awaitItem()
            assertThat(translator.isOfferDismissed(room.value)).isTrue()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `manually triggering translate chat works with fewer than 3 messages and detects chat language`() = runTest {
        val translator = FakeTranslations(emptySet())
        val singleMessage = persistentListOf(
            aTimelineItemEvent(content = aTimelineItemTextContent(body = "你好")),
        )
        moleculeFlow(RecompositionMode.Immediate) { presentOmniaTranslation(translator, room, singleMessage) }.test {
            var state = awaitItem()
            assertThat(state.isOn).isFalse()
            assertThat(state.showBar).isFalse()
            assertThat(state.chatLanguage).isNull()

            state.eventSink(OmniaTranslationEvent.Toggle)
            while (!state.isOn || state.translations.isEmpty() || state.chatLanguage == null) {
                state = awaitItem()
            }
            assertThat(state.showBar).isTrue()
            assertThat(state.translations).containsExactly("你好", "EN 你好")
            assertThat(state.chatLanguage).isEqualTo("zh")
            cancelAndIgnoreRemainingEvents()
        }
    }
}
