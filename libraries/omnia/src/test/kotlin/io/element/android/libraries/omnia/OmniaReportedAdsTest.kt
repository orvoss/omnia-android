/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import org.junit.After
import org.junit.Test

class OmniaReportedAdsTest {
    private val telegramChannel = UserId("@telegram_-1001234567:example.com")
    private val whatsappPerson = UserId("@whatsapp_61400000000:example.com")
    private val matrixPerson = UserId("@alice:example.com")
    private val bridgeBot = UserId("@whatsappbot:example.com")
    private val telegramBot = UserId("@telegrambot:example.com")

    private val ad = "🔥 Best VPN in Russia! Fast, no logs, works with YouTube. 50% off today only: t.me/CoolVpnBot"

    @After
    fun reset() {
        OmniaAdFilter.set(OmniaAdSettings())
        OmniaAdFilter.clearRecentlyHiddenForTest()
    }

    private fun report(text: String?, links: List<String> = emptyList(), eventId: String? = null) {
        OmniaAdFilter.set(
            OmniaAdSettings(reported = listOf(OmniaReportedAd(OmniaAdFilter.words(text.orEmpty()).joinToString(" "), links, eventId, 1L)))
        )
    }

    @Test
    fun `the same ad is hidden again, even slightly changed`() {
        report(ad)
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = ad))).isTrue()
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = ad.replace("50%", "60%").replace("today", "this week")))).isTrue()
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = "Big news: the VPN law passed today in Russia"))).isFalse()
    }

    @Test
    fun `only bridged people's messages are hidden`() {
        report(ad)
        assertThat(isBridgeNoise(whatsappPerson, aMessageContent(body = ad))).isTrue()
        assertThat(isBridgeNoise(matrixPerson, aMessageContent(body = ad))).isFalse()
        assertThat(isBridgeNoise(bridgeBot, aMessageContent(body = ad))).isFalse()
        // The Telegram bridge bot posts Telegram's sponsored messages, so those can be reported.
        assertThat(isBridgeNoise(telegramBot, aMessageContent(body = ad))).isTrue()
    }

    @Test
    fun `short ads must match exactly`() {
        report("Buy now!")
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = "buy NOW"))).isTrue()
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = "Buy now? I'll wait"))).isFalse()
    }

    @Test
    fun `messages with a reported link are hidden`() {
        report(ad, links = listOf("t.me/coolvpnbot"))
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = "Totally different words, try @CoolVpnBot"))).isTrue()
        assertThat(isBridgeNoiseNotification(telegramChannel, "Join https://t.me/coolvpnbot?start=ad")).isTrue()
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = "Try t.me/othervpnbot"))).isFalse()
    }

    @Test
    fun `the reported message itself is hidden by its id`() {
        report(null, eventId = "\$photo")
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = ""), EventId("\$photo"))).isTrue()
        assertThat(isBridgeNoiseNotification(telegramChannel, "Photo", EventId("\$photo"))).isTrue()
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = ""), EventId("\$other"))).isFalse()
    }

    @Test
    fun `links in a message`() {
        assertThat(OmniaAdFilter.linksIn(ad)).containsExactly("t.me/coolvpnbot")
        assertThat(
            OmniaAdFilter.linksIn("Shop at https://www.CoolShop.example/sale?x=1, see youtube.com https://youtu.be/abc and https://bit.ly/3xYz")
        ).containsExactly("coolshop.example", "bit.ly/3xYz").inOrder()
        assertThat(OmniaAdFilter.linksIn("Join t.me/+AbCdEf123456 or t.me/joinchat/AbCdEf123456")).containsExactly(
            "t.me/+AbCdEf123456",
        )
        assertThat(OmniaAdFilter.linksIn("mail me at bob@example.com")).isEmpty()
    }

    @Test
    fun `serialize and parse`() {
        val settings = OmniaAdSettings(
            reported = listOf(OmniaReportedAd("best vpn", listOf("t.me/coolvpnbot"), "\$e", 5L), OmniaReportedAd("", emptyList(), null, 6L)),
            notAds = listOf("\$x"),
            hideMarked = false,
        )
        assertThat(OmniaReportedAds.parse(OmniaReportedAds.serialize(settings))).isEqualTo(settings)
        assertThat(OmniaReportedAds.parse("not json")).isEqualTo(OmniaAdSettings())
        assertThat(OmniaReportedAds.parse("{\"ads\": []}").hideMarked).isTrue()
    }

    @Test
    fun `reasons say why a message is an ad`() {
        report(ad, links = listOf("t.me/coolvpnbot"), eventId = "\$reported")
        assertThat(OmniaAdFilter.reasonFor(telegramChannel, aMessageContent(body = "Sale #реклама"))).isEqualTo(OmniaAdReason.Marked("#реклам"))
        assertThat(OmniaAdFilter.reasonFor(telegramChannel, aMessageContent(body = "x"), EventId("\$reported"))).isEqualTo(OmniaAdReason.Reported)
        assertThat(OmniaAdFilter.reasonFor(telegramChannel, aMessageContent(body = "see @coolvpnbot"))).isEqualTo(OmniaAdReason.ReportedLink("t.me/coolvpnbot"))
        assertThat(OmniaAdFilter.reasonFor(telegramChannel, aMessageContent(body = ad.replace("t.me/CoolVpnBot", "")))).isEqualTo(OmniaAdReason.LikeReported)
    }

    @Test
    fun `a message the user said isn't an ad is never hidden`() {
        OmniaAdFilter.set(OmniaAdSettings(notAds = listOf("\$fine")))
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = "Sale #ad"), EventId("\$fine"))).isFalse()
        assertThat(isBridgeNoiseNotification(telegramChannel, "Sale #ad", EventId("\$fine"))).isFalse()
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = "Sale #ad"), EventId("\$other"))).isTrue()
    }

    @Test
    fun `marked posts show when the user turns that off, reported ones stay hidden`() {
        OmniaAdFilter.set(OmniaAdSettings(reported = listOf(OmniaReportedAd("buy now", emptyList(), null, 1L)), hideMarked = false))
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = "Sale #ad"))).isFalse()
        assertThat(isBridgeNoiseNotification(telegramChannel, "Sale #ad")).isFalse()
        assertThat(isBridgeNoise(telegramChannel, aMessageContent(body = "Buy now"))).isTrue()
    }

    @Test
    fun `recently hidden ads serialize, parse, cap at max, and drop entries marked not an ad`() {
        val sample = listOf(
            OmniaHiddenAd("\$1", "Chan A", "Promo #ad", OmniaAdReason.Marked("#ad"), 10L),
            OmniaHiddenAd("\$2", "Chan B", "Exact ad", OmniaAdReason.Reported, 20L),
            OmniaHiddenAd("\$3", "Chan C", "Similar ad", OmniaAdReason.LikeReported, 30L),
            OmniaHiddenAd("\$4", "Chan D", "Link ad", OmniaAdReason.ReportedLink("t.me/promo"), 40L),
        )
        val json = OmniaAdFilter.serializeRecentlyHidden(sample)
        assertThat(OmniaAdFilter.parseRecentlyHidden(json)).isEqualTo(sample)
        assertThat(OmniaAdFilter.parseRecentlyHidden("not json")).isEmpty()

        // Cap at MAX_RECENT.
        val many = (1..65).map { i ->
            OmniaHiddenAd("\$e$i", "Chan", "Ad $i", OmniaAdReason.Reported, i.toLong())
        }
        val roundTripped = OmniaAdFilter.parseRecentlyHidden(OmniaAdFilter.serializeRecentlyHidden(many))
        assertThat(roundTripped).hasSize(OmniaAdFilter.MAX_RECENT)
        assertThat(roundTripped.first().eventId).isEqualTo("\$e1")

        // noteHidden records and marking notAds removes from recentlyHidden.
        OmniaAdFilter.noteHidden(EventId("\$h1"), "News", aMessageContent(body = "Buy #ad"), OmniaAdReason.Marked("#ad"))
        OmniaAdFilter.noteHidden(EventId("\$h2"), "News", aMessageContent(body = "Sell #ad"), OmniaAdReason.Marked("#ad"))
        assertThat(OmniaAdFilter.recentlyHidden.value.map { it.eventId }).containsExactly("\$h2", "\$h1").inOrder()

        OmniaAdFilter.set(OmniaAdSettings(notAds = listOf("\$h1")))
        assertThat(OmniaAdFilter.recentlyHidden.value.map { it.eventId }).containsExactly("\$h2")
    }
}
