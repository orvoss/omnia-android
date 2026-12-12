/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.features.messages.api.timeline.voicemessages.composer.VoiceMessageComposerEvent
import io.element.android.features.messages.api.timeline.voicemessages.composer.VoiceMessageComposerState
import io.element.android.features.messages.impl.messagecomposer.MessageComposerEvent
import io.element.android.features.messages.impl.messagecomposer.aMessageComposerState
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.textcomposer.model.MessageComposerMode
import io.element.android.libraries.textcomposer.model.VoiceMessageState
import kotlinx.collections.immutable.persistentListOf
import org.junit.Test

class OmniaSendViaWarningTest {
    private val instagram = OmniaSendViaState.Option(RoomId("!ig:example.com"), OmniaNetwork.Instagram, "Leo")
    private val messenger = OmniaSendViaState.Option(RoomId("!fb:example.com"), OmniaNetwork.Meta, "Leo")

    private fun state(selected: RoomId, latestIncoming: RoomId?, onSelect: (RoomId) -> Unit = {}) = OmniaSendViaState(
        options = persistentListOf(instagram, messenger),
        selected = selected,
        onSelect = onSelect,
        latestIncoming = latestIncoming,
    )

    @Test
    fun `sending on another network than theirs warns`() {
        assertThat(state(messenger.roomId, instagram.roomId).warning(MessageComposerMode.Normal)).isEqualTo(instagram to messenger)
    }

    @Test
    fun `sending on their network doesn't warn`() {
        assertThat(state(instagram.roomId, instagram.roomId).warning(MessageComposerMode.Normal)).isNull()
    }

    @Test
    fun `no incoming message yet doesn't warn`() {
        assertThat(state(messenger.roomId, null).warning(MessageComposerMode.Normal)).isNull()
    }

    @Test
    fun `editing doesn't warn`() {
        val edit = MessageComposerMode.Edit(eventOrTransactionId = EventOrTransactionId.Event(EventId("\$e:example.com")), content = "x")
        assertThat(state(messenger.roomId, instagram.roomId).warning(edit)).isNull()
    }

    @Test
    fun `guard warns on attachments, voice messages, and polls and switches network on confirm`() {
        var selected = messenger.roomId
        val sendVia = state(selected, instagram.roomId, onSelect = { selected = it })
        val guard = OmniaSendViaGuard(sendVia, MessageComposerMode.Normal)

        val composerEvents = mutableListOf<MessageComposerEvent>()
        val wrappedComposer = guard.wrapComposer(
            aMessageComposerState(
                eventSink = { composerEvents += it },
            )
        )

        // Attachment pickers dismiss the sheet, warn, and wait for confirmation.
        wrappedComposer.eventSink(MessageComposerEvent.PickAttachmentSource.FromGallery)
        assertThat(composerEvents).containsExactly(MessageComposerEvent.DismissAttachmentMenu)
        assertThat(guard.asking).isNotNull()

        guard.confirmSendViaTheirs()
        assertThat(selected).isEqualTo(instagram.roomId)
        assertThat(composerEvents).containsExactly(
            MessageComposerEvent.DismissAttachmentMenu,
            MessageComposerEvent.PickAttachmentSource.FromGallery,
        ).inOrder()

        // Voice message send warns when still on the wrong network.
        selected = messenger.roomId
        val voiceEvents = mutableListOf<VoiceMessageComposerEvent>()
        val wrappedVoice = guard.wrapVoiceComposer(
            VoiceMessageComposerState(
                voiceMessageState = VoiceMessageState.Idle,
                showPermissionRationaleDialog = false,
                showSendFailureDialog = false,
                keepScreenOn = false,
                eventSink = { voiceEvents += it },
            )
        )
        wrappedVoice.eventSink(VoiceMessageComposerEvent.SendVoiceMessage)
        assertThat(voiceEvents).isEmpty()
        assertThat(guard.asking).isNotNull()
        guard.dismiss()
        assertThat(voiceEvents).isEmpty()

        // Polls / locations / GIFs via check() also warn, and "Send anyway" remembers the pair across all message types.
        var pollOpened = false
        guard.check { pollOpened = true }
        assertThat(pollOpened).isFalse()
        assertThat(guard.asking).isNotNull()
        guard.confirmSendAnyway()
        assertThat(pollOpened).isTrue()

        // Subsequent file / voice / text sends for the same (theirs, chosen) pair proceed immediately without asking again.
        wrappedComposer.eventSink(MessageComposerEvent.PickAttachmentSource.FromFiles)
        wrappedVoice.eventSink(VoiceMessageComposerEvent.SendVoiceMessage)
        assertThat(composerEvents).contains(MessageComposerEvent.PickAttachmentSource.FromFiles)
        assertThat(voiceEvents).containsExactly(VoiceMessageComposerEvent.SendVoiceMessage)
        assertThat(guard.asking).isNull()
    }
}
