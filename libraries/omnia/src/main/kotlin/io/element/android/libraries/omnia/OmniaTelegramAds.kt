/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.EmoteMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.GalleryMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.MessageContent
import io.element.android.libraries.matrix.api.timeline.item.event.MessageTypeWithAttachment
import io.element.android.libraries.matrix.api.timeline.item.event.NoticeMessageType
import io.element.android.libraries.matrix.api.timeline.item.event.TextMessageType

/**
 * Ads posted in Telegram groups and channels, which omnia hides from chats, chat previews and notifications.
 *
 * A post is an ad when it carries a marking channels put on ads ([markerIn]):
 * - one of the hashtags Telegram channels mark ads with, the list of VChet's "Telegram Ad Filter"
 *   (https://github.com/VChet/telegram-ad-filter, MIT), plus a few more;
 * - the "erid" token Russian law puts on ads, or the word "реклама" with the advertiser's tax id (ИНН, ОГРН), which the
 *   law also asks for; a channel's own "Реклама: @manager" footer has neither, so its other posts stay;
 * - a phrase that says so: "на правах рекламы", "партнёрский пост", "sponsored post"…
 * Only Telegram people's messages are checked, so nobody else's "#ad" is hidden. The Telegram bridge bot's copies of
 * Telegram's own sponsored messages ("Ad: <channel> … Sponsored message - VIEW CHANNEL") are ads too ([sponsoredIn]).
 * omnia-server's status service turns the same lists into push rules (`TELEGRAM_AD_TAGS`, `TELEGRAM_AD_PHRASES`,
 * `TELEGRAM_AD_LEGAL`): change both together. [OmniaAdFilter] applies them, with the user's reported ads and exceptions.
 */
object OmniaTelegramAds {
    fun isAd(senderId: UserId, content: MessageContent): Boolean = markerIn(senderId, content) != null

    /** The marking that makes [content] an ad ("#реклама", "erid", a phrase), or null. */
    fun markerIn(senderId: UserId, content: MessageContent): String? = markerIn(senderId, content.texts())

    /** [markerIn] for a notification, which only has the message's [body]. */
    fun markerInNotification(senderId: UserId, body: String?): String? = markerIn(senderId, listOfNotNull(body))

    /** For a notification, which only has the message's [body]. */
    fun isAdNotification(senderId: UserId, body: String?): Boolean = markerInNotification(senderId, body) != null

    private fun markerIn(senderId: UserId, texts: List<String>): String? = when {
        OmniaNetwork.ofUser(senderId) != OmniaNetwork.Telegram -> null
        OmniaNetwork.isBridgeBot(senderId) -> texts.firstNotNullOfOrNull(::sponsoredIn)
        else -> texts.firstNotNullOfOrNull(::markerIn)
    }

    /** "sponsored message" when [text] is the Telegram bridge's copy of a Telegram sponsored message, or null. */
    internal fun sponsoredIn(text: String): String? = SPONSORED_MARK.takeIf { sponsoredRegex.containsMatchIn(text) }

    internal fun isAdText(text: String): Boolean = markerIn(text) != null

    /** The ad marking in [text], as written in the lists below, or null. */
    internal fun markerIn(text: String): String? {
        val lower = text.lowercase()
        if (eridRegex.containsMatchIn(lower)) return "erid"
        hashtagRegex.findAll(lower).forEach { match ->
            val tag = match.value
            adTags.firstOrNull { ad -> tag == ad || (ad.length >= MIN_STEM_LENGTH && tag.startsWith(ad)) }?.let { return it }
        }
        phraseRegexes.firstOrNull { (_, regex) -> regex.containsMatchIn(lower) }?.let { return it.first }
        if (hasWord(lower, LEGAL_AD_WORD)) legalIds.firstOrNull { hasWord(lower, it) }?.let { return "$LEGAL_AD_WORD + $it" }
        return null
    }

    private fun hasWord(lower: String, word: String): Boolean {
        var from = 0
        while (true) {
            val index = lower.indexOf(word, from)
            if (index < 0) return false
            val before = lower.getOrNull(index - 1)
            val after = lower.getOrNull(index + word.length)
            if ((before == null || !before.isLetterOrDigit()) && (after == null || !after.isLetterOrDigit())) return true
            from = index + 1
        }
    }

    internal fun MessageContent.texts(): List<String> = when (val type = type) {
        is TextMessageType -> listOfNotNull(type.body, type.formatted?.body)
        is NoticeMessageType -> listOfNotNull(type.body, type.formatted?.body)
        is EmoteMessageType -> listOfNotNull(type.body, type.formatted?.body)
        is GalleryMessageType -> listOfNotNull(type.body, type.formatted?.body)
        is MessageTypeWithAttachment -> listOfNotNull(type.caption, type.formattedCaption?.body)
        else -> emptyList()
    }

    // Matched whole, except the longer ones, which are stems ("#реклам" for "#реклама"; "#promo" for "#promotion").
    // Short ones like "#ad" must match exactly, or "#adidas" would be an ad.
    private val adTags = listOf(
        "#ad",
        "#ads",
        "#advert",
        "#affiliate",
        "#collab",
        "#paid",
        "#partnership",
        "#promo",
        "#sponsor",
        "#sponsored",
        "#акция",
        "#взаимопиар",
        "#интеграция",
        "#партнерский",
        "#продвижение",
        "#промо",
        "#реклам",
        "#спонсор",
        "#免费红包",
        "#商务合作",
        "#好卡推荐",
        "#广告",
        "#推广",
        "#赞助",
    )
    private const val MIN_STEM_LENGTH = 6

    // Said only of ads; matched as whole words, any spacing.
    private val adPhrases = listOf(
        "на правах рекламы",
        "рекламный пост",
        "партнерский пост",
        "партнёрский пост",
        "партнерский материал",
        "партнёрский материал",
        "спонсор поста",
        "спонсорский пост",
        "sponsored post",
        "paid partnership",
        "paid promotion",
        "this post is sponsored",
        "promoted post",
    )
    private val phraseRegexes = adPhrases.map { phrase ->
        phrase to Regex("""(?<![\p{L}\p{N}_])""" + phrase.split(' ').joinToString("""\s+""") { Regex.escape(it) } + """(?![\p{L}\p{N}_])""")
    }

    // The bridge's sponsored message ends "Sponsored message - VIEW CHANNEL" (or another button), under "Ad: <title>".
    private const val SPONSORED_MARK = "sponsored message"
    private val sponsoredRegex = Regex("""(?im)^\W*sponsored\s+message\b""")

    // Russia's ad law: "Реклама." with the advertiser and their tax id.
    private const val LEGAL_AD_WORD = "реклама"
    private val legalIds = listOf("инн", "огрн", "огрнип")
    private val hashtagRegex = Regex("""#[\p{L}\p{N}_]+""")

    // "erid: 2VtzqvWgxEU" or "erid=…" (Russian ad registry id), on its own, not inside a word.
    private val eridRegex = Regex("""(?<![\p{L}\p{N}])erid\s*[:=]?\s*[\p{L}\p{N}]{6,}""")
}
