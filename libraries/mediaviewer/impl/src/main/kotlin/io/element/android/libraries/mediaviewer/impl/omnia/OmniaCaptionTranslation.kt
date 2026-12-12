/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import io.element.android.libraries.mediaviewer.impl.viewer.MediaViewerPageData
import io.element.android.libraries.omnia.OmniaTranslations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Pages either side of the shown one whose captions are translated ahead, so swiping shows them translated at once.
private const val PAGES_AHEAD = 2

/**
 * Omnia: the captions of a translated chat (or of messages translated one by one) translated, as the chat shows them, so
 * opening a photo or video doesn't bring back its original text. Original caption to translation.
 */
@Composable
internal fun presentOmniaCaptionTranslations(
    translations: OmniaTranslations,
    roomId: String,
    pages: List<MediaViewerPageData>,
    currentIndex: Int,
): Map<String, String> {
    val translatedRooms by translations.translatedRooms.collectAsState()
    val translatedMessages by translations.translatedMessages.collectAsState()
    val chatTranslated = roomId in translatedRooms
    val translated = remember { mutableStateMapOf<String, String>() }
    val wanted = remember(pages, currentIndex, chatTranslated, translatedMessages) {
        (currentIndex - PAGES_AHEAD..currentIndex + PAGES_AHEAD)
            .mapNotNull { index -> (pages.getOrNull(index) as? MediaViewerPageData.MediaViewerData)?.mediaInfo?.caption }
            .filter { it.isNotBlank() && (chatTranslated || it in translatedMessages) }
            .distinct()
    }
    LaunchedEffect(wanted) {
        val missing = wanted.filterNot { it in translated }
        if (missing.isEmpty()) return@LaunchedEffect
        // The chat has usually translated them already: those come from the cache (which may read the disk).
        val left = withContext(Dispatchers.IO) {
            missing.filter { text ->
                val cached = translations.cachedTranslation(text) ?: return@filter true
                translated[text] = cached
                false
            }
        }
        if (left.isEmpty()) return@LaunchedEffect
        // translate() never throws: a failure gives nulls, and the original caption stays.
        translations.translate(left).forEachIndexed { index, result ->
            result?.text?.let { translated[left[index]] = it }
        }
    }
    return translated.filterKeys { chatTranslated || it in translatedMessages }
}

/** [pages] with each caption [translations] has replaced by its translation (as plain text). */
internal fun List<MediaViewerPageData>.withOmniaCaptions(translations: Map<String, String>): List<MediaViewerPageData> {
    if (translations.isEmpty()) return this
    return map { page ->
        val caption = (page as? MediaViewerPageData.MediaViewerData)?.mediaInfo?.caption
        val translation = caption?.let(translations::get) ?: return@map page
        page.copy(
            mediaInfo = page.mediaInfo.copy(caption = translation, htmlCaption = null),
            formattedCaption = null,
            captionTree = null,
        )
    }
}
