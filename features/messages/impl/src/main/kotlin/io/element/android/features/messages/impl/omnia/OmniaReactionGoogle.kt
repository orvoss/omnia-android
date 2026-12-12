/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.content.Context
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.airbnb.lottie.compose.LottieAnimation
import com.airbnb.lottie.compose.LottieCompositionSpec
import com.airbnb.lottie.compose.rememberLottieComposition

/**
 * The reaction animation in Google's style: Google's animated Noto Emoji (CC BY 4.0, see `assets/omnia_reactions/NOTICE.md`),
 * bundled as Lottie files named by their codepoints, as Noto names them (`1f602.json`, `2764_fe0f.json`).
 * Used for the big emoji when [OmniaReactionBurst.googleAsset] is set; the bubble moves as the Classic style does.
 */
internal const val OMNIA_GOOGLE_BURST_DURATION_MILLIS = 2000

private const val ASSET_DIRECTORY = "omnia_reactions"

/**
 * The names (without `.json`) of Google's file for [emoji], most likely first. Skin tones and the emoji presentation
 * selector don't change the name, as Noto names its files without skin tones and only keeps the selector where it's
 * part of the emoji's usual form (the red heart is `2764_fe0f`).
 */
internal fun omniaGoogleAnimationNames(emoji: String): List<String> {
    val codepoints = buildList {
        var i = 0
        while (i < emoji.length) {
            val cp = emoji.codePointAt(i)
            if (cp != 0xFE0F && cp !in 0x1F3FB..0x1F3FF) add(cp)
            i += Character.charCount(cp)
        }
    }
    if (codepoints.isEmpty()) return emptyList()
    val plain = codepoints.joinToString("_") { Integer.toHexString(it) }
    val withSelector = listOf(codepoints.first(), 0xFE0F).plus(codepoints.drop(1))
        .joinToString("_") { Integer.toHexString(it) }
    return listOf(plain, withSelector).distinct()
}

/** The asset path of Google's animation for [emoji], or null when none of the bundled files is for it. */
internal fun omniaGoogleAnimationAsset(emoji: String, available: Set<String>): String? =
    omniaGoogleAnimationNames(emoji).firstOrNull { it in available }?.let { "$ASSET_DIRECTORY/$it.json" }

/** The bundled animation names, listed from the assets once per process. */
internal object OmniaGoogleAnimations {
    @Volatile private var names: Set<String>? = null

    fun available(context: Context): Set<String> = names ?: synchronized(this) {
        names ?: (context.assets.list(ASSET_DIRECTORY)?.map { it.removeSuffix(".json") }?.toSet().orEmpty()).also { names = it }
    }
}

/** Plays Google's animation for the reaction, its progress following the burst's. */
@Composable
internal fun OmniaGoogleReactionOverlay(assetPath: String, burst: OmniaReactionBurst, modifier: Modifier = Modifier) {
    val composition = rememberLottieComposition(LottieCompositionSpec.Asset(assetPath)).value
    LottieAnimation(
        composition = composition,
        progress = { burst.t },
        modifier = modifier.clearAndSetSemantics {}.size(72.dp),
    )
}
