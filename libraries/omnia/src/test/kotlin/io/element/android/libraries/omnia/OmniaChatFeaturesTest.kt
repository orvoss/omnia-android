/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Test

class OmniaChatFeaturesTest {
    private val instagramRoom = RoomId("!ig:example.com")
    private val smsRoom = RoomId("!sms:example.com")
    private val content = """
        {"features": {
            "0": {"id": "instagram", "edit": 2, "edit_max_age": 900, "delete": 2, "reaction": 1, "allowed_reactions": ["❤️"],
                  "reply": 2, "poll": -2, "location_message": -1, "max_text_length": 1000,
                  "file": {"m.image": {"mime_types": {"image/jpeg": 2}, "caption": -1}, "m.video": {"mime_types": {}},
                           "m.file": {"mime_types": {"*/*": 1, "application/x-msdownload": -2}, "max_size": 1000},
                           "m.audio": {"mime_types": {"audio/*": 2}}}},
            "1": {"id": "gmessages-sms", "reply": 0, "delete": -1}
         },
         "rooms": {"!ig:example.com": "0", "!sms:example.com": "1", "!other:example.com": "9", "bad": "0"}}
    """.trimIndent()

    @Test
    fun `each room gets its feature set`() {
        val rooms = AccountDataOmniaChatFeatures.parse(content)
        assertThat(rooms.keys).containsExactly(instagramRoom, smsRoom)
        val instagram = rooms.getValue(instagramRoom)
        assertThat(instagram.allowedReactions).containsExactly("❤️")
        assertThat(instagram.maxTextLength).isEqualTo(1000)
        assertThat(instagram.canPoll).isFalse()
        assertThat(instagram.canShareLocation).isFalse()
        assertThat(instagram.canReact).isTrue()
    }

    @Test
    fun `edits and unsend respect the network's support and time limit`() {
        val rooms = AccountDataOmniaChatFeatures.parse(content)
        val instagram = rooms.getValue(instagramRoom)
        assertThat(instagram.canEdit(sentAt = 0, now = 899_000)).isTrue()
        assertThat(instagram.canEdit(sentAt = 0, now = 901_000)).isFalse()
        assertThat(instagram.canDelete(sentAt = 0, now = 10_000_000)).isTrue()
        val sms = rooms.getValue(smsRoom)
        assertThat(sms.canEdit(sentAt = 0, now = 0)).isFalse()
        assertThat(sms.canDelete(sentAt = 0, now = 0)).isFalse()
        assertThat(sms.canReact).isFalse()
        assertThat(sms.canReply).isTrue()
        assertThat(sms.canThread).isFalse()
    }

    @Test
    fun `a caption the network drops is known per file type`() {
        val instagram = AccountDataOmniaChatFeatures.parse(content).getValue(instagramRoom)
        assertThat(instagram.dropsCaption("m.image")).isTrue()
        assertThat(instagram.dropsCaption("m.video")).isFalse()
        assertThat(instagram.dropsCaption("m.file")).isFalse()
    }

    @Test
    fun `files the network refuses are known before sending`() {
        val rooms = AccountDataOmniaChatFeatures.parse(content)
        val instagram = rooms.getValue(instagramRoom)
        assertThat(instagram.fileProblem("m.image", "image/jpeg", 5000)).isNull()
        assertThat(instagram.fileProblem("m.image", "image/png", 5000)).isEqualTo(OmniaFileProblem.UnsupportedType)
        assertThat(instagram.fileProblem("m.video", "video/mp4", 5000)).isEqualTo(OmniaFileProblem.UnsupportedType)
        assertThat(instagram.fileProblem("m.audio", "audio/ogg; codecs=opus", null)).isNull()
        assertThat(instagram.fileProblem("m.file", "application/pdf", 999)).isNull()
        assertThat(instagram.fileProblem("m.file", "application/pdf", 1001)).isEqualTo(OmniaFileProblem.TooLarge(1000))
        assertThat(instagram.fileProblem("m.file", "application/x-msdownload", 10)).isEqualTo(OmniaFileProblem.UnsupportedType)
        assertThat(instagram.fileProblem("m.file", null, null)).isNull()
        // A network that doesn't list files has no file limits.
        assertThat(rooms.getValue(smsRoom).fileProblem("m.video", "video/mp4", Long.MAX_VALUE)).isNull()
    }

    @Test
    fun `bad data gives no limits`() {
        assertThat(AccountDataOmniaChatFeatures.parse("not json")).isEmpty()
    }

    @Test
    fun `a Google Messages chat says whether it is RCS or SMS`() {
        fun protocolOf(id: String) = OmniaChatFeatures.parse(buildJsonObject { put("id", id) }).textingProtocol
        assertThat(protocolOf("fi.mau.gmessages.capabilities.2026_10_01.rcs+ffmpeg+dm")).isEqualTo(OmniaTextingProtocol.Rcs)
        assertThat(protocolOf("fi.mau.gmessages.capabilities.2026_10_01.rcs")).isEqualTo(OmniaTextingProtocol.Rcs)
        assertThat(protocolOf("fi.mau.gmessages.capabilities.2026_10_01.sms+dm")).isEqualTo(OmniaTextingProtocol.Sms)
        assertThat(protocolOf("fi.mau.whatsapp.capabilities.2026_10_01.dm")).isNull()
        assertThat(OmniaChatFeatures().textingProtocol).isNull()
    }
}
