/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.test.timeline.aMessageContent
import org.junit.Test

class OmniaTelegramAdsTest {
    private val telegramPerson = UserId("@telegram_123456:example.com")
    private val whatsappPerson = UserId("@whatsapp_61400000000:example.com")

    @Test
    fun `posts with an ad hashtag are ads`() {
        assertThat(OmniaTelegramAds.isAdText("Best VPN, 50% off! #ad")).isTrue()
        assertThat(OmniaTelegramAds.isAdText("#Реклама\nКупите наш курс")).isTrue()
        assertThat(OmniaTelegramAds.isAdText("New cards in stock #promotion")).isTrue()
        assertThat(OmniaTelegramAds.isAdText("限时优惠 #广告")).isTrue()
    }

    @Test
    fun `posts with an erid are ads`() {
        assertThat(OmniaTelegramAds.isAdText("Реклама. ООО «Ромашка», ИНН 7700000000. erid: 2VtzqvWgxEU")).isTrue()
        assertThat(OmniaTelegramAds.isAdText("Erid=LjN8KbX2y")).isTrue()
    }

    @Test
    fun `posts with the law's ad marking or a sponsor's note are ads`() {
        assertThat(OmniaTelegramAds.markerIn("Курс со скидкой.\n\nРеклама. ООО «Ромашка», ИНН 7700000000")).isEqualTo("реклама + инн")
        assertThat(OmniaTelegramAds.markerIn("РЕКЛАМА ИП Иванов, ОГРНИП 300000000000000")).isEqualTo("реклама + огрнип")
        assertThat(OmniaTelegramAds.markerIn("Публикуется на  правах\nрекламы")).isEqualTo("на правах рекламы")
        assertThat(OmniaTelegramAds.markerIn("Партнёрский пост от банка")).isEqualTo("партнёрский пост")
        assertThat(OmniaTelegramAds.markerIn("This post is sponsored by NordVPN")).isEqualTo("this post is sponsored")
        assertThat(OmniaTelegramAds.markerIn("Best deals #advertising")).isEqualTo("#advert")
    }

    @Test
    fun `a channel's ad contact footer doesn't make every post an ad`() {
        assertThat(OmniaTelegramAds.isAdText("Новости дня.\n\nРеклама: @ads_manager | Предложить новость")).isFalse()
        assertThat(OmniaTelegramAds.isAdText("ФНС проверит ИНН всех самозанятых")).isFalse()
        assertThat(OmniaTelegramAds.isAdText("Рекламный бюджет вырос")).isFalse()
        assertThat(OmniaTelegramAds.isAdText("Our sponsored posts policy changed")).isFalse()
    }

    @Test
    fun `other posts are not ads`() {
        assertThat(OmniaTelegramAds.isAdText("Got new #adidas shoes")).isFalse()
        assertThat(OmniaTelegramAds.isAdText("Let's add this to the plan")).isFalse()
        assertThat(OmniaTelegramAds.isAdText("The ad was annoying")).isFalse()
        assertThat(OmniaTelegramAds.isAdText("Sherida: see you soon")).isFalse()
    }

    @Test
    fun `only Telegram messages are checked`() {
        assertThat(OmniaTelegramAds.isAd(telegramPerson, aMessageContent(body = "Sale today #ad"))).isTrue()
        assertThat(OmniaTelegramAds.isAd(whatsappPerson, aMessageContent(body = "Sale today #ad"))).isFalse()
        assertThat(isBridgeNoise(telegramPerson, aMessageContent(body = "Sale today #ad"))).isTrue()
        assertThat(isBridgeNoiseNotification(telegramPerson, "Sale today #ad")).isTrue()
        assertThat(isBridgeNoiseNotification(whatsappPerson, "Sale today #ad")).isFalse()
    }

    @Test
    fun `the bridge bot's copies of Telegram's sponsored messages are ads`() {
        val bot = UserId("@telegrambot:example.com")
        val sponsored = "Ad: 安易加密娱乐官方频道\n\n> 宋100U，U存U提\n\nSponsored message - VIEW CHANNEL"
        assertThat(OmniaTelegramAds.markerIn(bot, aMessageContent(body = sponsored))).isEqualTo("sponsored message")
        assertThat(OmniaTelegramAds.isAdNotification(bot, sponsored)).isTrue()
        // The bot's own notices, and a person merely saying it, aren't.
        assertThat(OmniaTelegramAds.isAd(bot, aMessageContent(body = "Successfully logged in as @me"))).isFalse()
        assertThat(OmniaTelegramAds.isAd(bot, aMessageContent(body = "That was a sponsored message, wasn't it?"))).isFalse()
        assertThat(OmniaTelegramAds.isAd(UserId("@whatsappbot:example.com"), aMessageContent(body = sponsored))).isFalse()
        assertThat(OmniaNetwork.isReportableAdSender(bot)).isTrue()
        assertThat(OmniaNetwork.isReportableAdSender(UserId("@whatsappbot:example.com"))).isFalse()
    }
}
