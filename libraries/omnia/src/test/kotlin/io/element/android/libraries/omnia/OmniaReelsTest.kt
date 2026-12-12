/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaReelsTest {
    @Test
    fun `finds an instagram reel link in text`() {
        assertThat(reelUrlIn("look https://www.instagram.com/reel/Cabc_123/?igsh=xyz lol"))
            .isEqualTo("https://www.instagram.com/reel/Cabc_123/?igsh=xyz")
        assertThat(reelUrlIn("https://www.instagram.com/reels/Cabc123/")).isEqualTo("https://www.instagram.com/reels/Cabc123/")
        assertThat(reelUrlIn("https://www.instagram.com/someone/reel/Cabc123/")).isEqualTo("https://www.instagram.com/someone/reel/Cabc123/")
        assertThat(reelUrlIn("https://instagram.com/p/Cabc123/")).isEqualTo("https://instagram.com/p/Cabc123/")
    }

    @Test
    fun `finds a facebook reel or video link`() {
        assertThat(reelUrlIn("https://www.facebook.com/reel/123456789")).isEqualTo("https://www.facebook.com/reel/123456789")
        assertThat(reelUrlIn("see https://www.facebook.com/watch/?v=123.")).isEqualTo("https://www.facebook.com/watch/?v=123")
        assertThat(reelUrlIn("https://www.facebook.com/someone/videos/123/")).isEqualTo("https://www.facebook.com/someone/videos/123/")
    }

    @Test
    fun `other text and links are not reels`() {
        assertThat(reelUrlIn(null)).isNull()
        assertThat(reelUrlIn("")).isNull()
        assertThat(reelUrlIn("hello")).isNull()
        assertThat(reelUrlIn("https://www.instagram.com/someone/")).isNull()
        assertThat(reelUrlIn("https://example.com/reel/abc")).isNull()
        assertThat(reelUrlIn("https://www.facebook.com/someone")).isNull()
    }

    @Test
    fun `notification body says who sent a reel`() {
        val template = { name: String -> "$name sent you a reel" }
        assertThat(reelNotificationBody("https://www.instagram.com/reel/Cabc123/", "Sam", template)).isEqualTo("Sam sent you a reel")
        assertThat(reelNotificationBody("hello", "Sam", template)).isEqualTo("hello")
        assertThat(reelNotificationBody(null, "Sam", template)).isNull()
    }

    @Test
    fun `a caption of only the reel link hides, including the instagram bridge's form`() {
        assertThat(isOnlyReelLink("https://www.instagram.com/reel/Deuz27hhTDV/")).isTrue()
        assertThat(
            isOnlyReelLink("https://www.instagram.com/reel/Deuz27hhTDV/ (https://www.instagram.com/reel/Deuz27hhTDV/?igsh=abc123)")
        ).isTrue()
        assertThat(isOnlyReelLink("look at this https://www.instagram.com/reel/Deuz27hhTDV/")).isFalse()
        assertThat(isOnlyReelLink("just text")).isFalse()
        assertThat(isOnlyReelLink(null)).isFalse()
    }

    @Test
    fun `finds the bridge's unresolved media in an event`() {
        val json = """{"type":"m.room.message","content":{"msgtype":"m.image","body":"x",""" +
            """"com.beeper.unresolved_media":{"kind":"permanent","fi.mau.instagram.base_part":{"msgtype":"m.image"}}}}"""
        assertThat(unresolvedMediaIn(json)).isEqualTo("""{"kind":"permanent","fi.mau.instagram.base_part":{"msgtype":"m.image"}}""")
        assertThat(unresolvedMediaIn("""{"content":{"msgtype":"m.image"}}""")).isNull()
        assertThat(unresolvedMediaIn("not json com.beeper.unresolved_media")).isNull()
        assertThat(unresolvedMediaIn(null)).isNull()
    }
}
