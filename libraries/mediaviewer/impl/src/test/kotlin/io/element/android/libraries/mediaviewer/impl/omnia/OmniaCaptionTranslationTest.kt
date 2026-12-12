/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.omnia

import androidx.compose.runtime.mutableStateOf
import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.test.media.aMediaSource
import io.element.android.libraries.matrix.ui.media.contentvalidation.NoopContentValidationState
import io.element.android.libraries.mediaviewer.api.anImageMediaInfo
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPageData
import io.element.android.libraries.omnia.OmniaTranslated
import io.element.android.libraries.omnia.OmniaTranslationEngine
import io.element.android.libraries.omnia.OmniaTranslations
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Test

class OmniaCaptionTranslationTest {
    @Test
    fun `a translated caption replaces the original and its formatting`() {
        val page = aPage(caption = "你好", htmlCaption = "<b>你好</b>")
        val other = aPage(caption = "unchanged", htmlCaption = null)
        val result = listOf(page, other).withOmniaCaptions(mapOf("你好" to "Hello"))
        val translated = result[0] as MediaViewerPageData.MediaViewerData
        assertThat(translated.mediaInfo.caption).isEqualTo("Hello")
        assertThat(translated.mediaInfo.htmlCaption).isNull()
        assertThat(translated.formattedCaption).isNull()
        assertThat(result[1]).isSameInstanceAs(other)
    }

    @Test
    fun `no translations leaves the pages alone`() {
        val pages = listOf(aPage(caption = "你好", htmlCaption = null))
        assertThat(pages.withOmniaCaptions(emptyMap())).isSameInstanceAs(pages)
    }

    private fun aPage(caption: String, htmlCaption: String?) = MediaViewerPageData.MediaViewerData(
        eventId = EventId("\$event"),
        mediaInfo = anImageMediaInfo(caption = caption, htmlCaption = htmlCaption),
        mediaSource = aMediaSource(),
        thumbnailSource = null,
        downloadedMedia = mutableStateOf(AsyncData.Uninitialized),
        validationState = NoopContentValidationState(),
        pagerKey = 0L,
        formattedCaption = htmlCaption,
    )
}

/** Translates nothing, unless given [translatedRooms] and [cache]. */
class FakeOmniaTranslations(
    translatedRooms: Set<String> = emptySet(),
    private val cache: Map<String, String> = emptyMap(),
) : OmniaTranslations {
    override val translatedRooms: StateFlow<Set<String>> = MutableStateFlow(translatedRooms)
    override val lastEngine: StateFlow<OmniaTranslationEngine?> = MutableStateFlow(null)
    override var geminiKey: String? = null
    override val targetLanguage: String = "en"
    override fun setRoomTranslated(roomId: String, translated: Boolean) = Unit
    override suspend fun detectLanguage(texts: List<String>): String? = null
    override suspend fun translate(texts: List<String>, target: String): List<OmniaTranslated?> =
        texts.map { text -> cache[text]?.let { OmniaTranslated(it, null) } }
    override fun cachedTranslation(text: String): String? = cache[text]
    override fun outgoingLanguage(roomId: String): String? = null
    override fun setOutgoingLanguage(roomId: String, language: String?) = Unit
}
