/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaCallLogsTest {
    @Test
    fun `reads the patched bridge's call`() {
        val json = """
            {"type": "m.room.message", "content": {"msgtype": "m.notice", "body": "Missed video call · 17:11",
            "fi.mau.meta.call": {"media": "video", "missed": true, "group": false, "ongoing": false,
            "title": "Missed video call", "subtitle": "17:11"}}}
        """.trimIndent()
        assertThat(omniaCallLogIn(json)).isEqualTo(
            OmniaCallLog(video = true, missed = true, group = false, ongoing = false, title = "Missed video call", subtitle = "17:11")
        )
    }

    @Test
    fun `falls back to the body without a title`() {
        val json = """{"content": {"msgtype": "m.notice", "body": "You missed a video chat", "fi.mau.meta.call": {"media": "audio"}}}"""
        assertThat(omniaCallLogIn(json)?.title).isEqualTo("You missed a video chat")
        assertThat(omniaCallLogIn(json)?.video).isFalse()
    }

    @Test
    fun `other events aren't calls`() {
        assertThat(omniaCallLogIn("""{"content": {"msgtype": "m.notice", "body": "Unsupported message"}}""")).isNull()
        assertThat(omniaCallLogIn(null)).isNull()
        assertThat(omniaCallLogIn("""{"content": {"fi.mau.meta.call": "broken"}}""")).isNull()
    }

    @Test
    fun `reads Instagram's own call texts`() {
        assertThat(omniaCallLogFromText("alex started an audio call")).isEqualTo(
            OmniaCallLog(video = false, missed = false, group = false, ongoing = false, title = "alex started an audio call", subtitle = "")
        )
        assertThat(omniaCallLogFromText("Video call ended")?.video).isTrue()
        assertThat(omniaCallLogFromText("You missed a video chat")?.missed).isTrue()
        assertThat(omniaCallLogFromText("the video call was fun lol")).isNull()
        assertThat(omniaCallLogFromText("audio call?")).isNull()
    }

    @Test
    fun `a started call isn't ongoing`() {
        val json = """{"content": {"msgtype": "m.notice", "body": "x started an audio call",
            "fi.mau.meta.call": {"media": "audio", "ongoing": true, "title": "x started an audio call"}}}"""
        assertThat(omniaCallLogIn(json)?.ongoing).isFalse()
    }

    @Test
    fun `reads v26_12 action_message calls`() {
        val ended = """
            {"type": "m.room.message", "content": {"msgtype": "m.text", "body": "Audio call (1:23)",
            "com.beeper.action_message": {"type": "call", "call_type": "voice"}}}
        """.trimIndent()
        assertThat(omniaCallLogIn(ended)).isEqualTo(
            OmniaCallLog(video = false, missed = false, group = false, ongoing = false, title = "Audio call", subtitle = "1:23")
        )

        val missed = """
            {"type": "m.room.message", "content": {"msgtype": "m.text", "body": "Missed video call",
            "com.beeper.action_message": {"type": "call", "call_type": "video"}}}
        """.trimIndent()
        assertThat(omniaCallLogIn(missed)).isEqualTo(
            OmniaCallLog(video = true, missed = true, group = false, ongoing = false, title = "Missed video call", subtitle = "")
        )

        val timer = """
            {"type": "m.room.message", "content": {"msgtype": "m.notice", "body": "Disappearing messages set to 1 day",
            "com.beeper.action_message": {"type": "disappearing_timer"}}}
        """.trimIndent()
        assertThat(omniaCallLogIn(timer)).isNull()
    }
}
