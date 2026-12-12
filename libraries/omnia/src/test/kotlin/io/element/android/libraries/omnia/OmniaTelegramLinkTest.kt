/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import org.junit.Test

class OmniaTelegramLinkTest {
    @Test
    fun `Telegram chat links are recognised`() {
        listOf(
            "https://t.me/durov",
            "t.me/durov/123",
            "http://www.telegram.me/s/durov",
            "https://telegram.dog/c/12345/6",
            "https://T.ME/+AbCdEf",
            "tg://resolve?domain=durov&post=4",
            "tg://privatepost?channel=1&post=2",
        ).forEach { assertWithMessage(it).that(isOmniaTelegramLink(it)).isTrue() }
        listOf(
            "https://t.me/",
            "https://t.me",
            "https://example.com/t.me/durov",
            "https://nott.me/durov",
            "tg://settings",
            "https://matrix.to/#/!room:server",
        ).forEach { assertWithMessage(it).that(isOmniaTelegramLink(it)).isFalse() }
    }

    @Test
    fun `links to one message are told from links to a chat`() {
        listOf(
            "t.me/durov/123",
            "https://t.me/s/durov/123",
            "https://t.me/c/12345/6",
            "https://t.me/c/12345/100/6",
            "https://t.me/somegroup/100/6",
            "https://t.me/durov/123?comment=456",
            "https://t.me/c/12345/6?thread=5",
            "tg://resolve?domain=durov&post=4",
            "tg://privatepost?channel=1&post=2",
        ).forEach { assertWithMessage(it).that(omniaTelegramLinkNamesMessage(it)).isTrue() }
        listOf(
            "https://t.me/durov",
            "https://t.me/c/12345",
            "https://T.ME/+AbCdEf",
            "https://t.me/joinchat/123",
            "tg://resolve?domain=durov",
        ).forEach { assertWithMessage(it).that(omniaTelegramLinkNamesMessage(it)).isFalse() }
    }

    @Test
    fun `the server's answer gives the room and post`() {
        assertThat(OmniaServerTelegramReactions.parseResolvedLink("""{"telegram": true, "room": "!a:b.c", "event_id": "${'$'}e"}"""))
            .isEqualTo(OmniaTelegramResolvedLink(RoomId("!a:b.c"), EventId("${'$'}e")))
        assertThat(OmniaServerTelegramReactions.parseResolvedLink("""{"telegram": true, "room": null, "event_id": null}"""))
            .isEqualTo(OmniaTelegramResolvedLink(null, null))
        assertThat(OmniaServerTelegramReactions.parseResolvedLink("""{"telegram": false}""")).isEqualTo(OmniaTelegramResolvedLink(null, null))
    }
}
