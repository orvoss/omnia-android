/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.random.Random

/** [OmniaAdFilter.Matcher.scan] gives exactly the answer of comparing with every reported ad, with far fewer comparisons. */
class OmniaAdFilterPrefilterTest {
    private fun matcher(ads: List<List<String>>) = OmniaAdFilter.Matcher(
        OmniaAdSettings(reported = ads.mapIndexed { i, words -> OmniaReportedAd(words.joinToString(" "), emptyList(), "\$ad$i", 1L) })
    )

    private fun Random.words(vocabulary: Int, count: Int) = List(count) { "w${nextInt(vocabulary)}" }

    @Test
    fun `the pre-filter agrees with comparing every ad, on random texts`() {
        val random = Random(42)
        repeat(40) { round ->
            // Small vocabularies make many near matches, large ones few: both edges of the threshold get tried.
            val vocabulary = listOf(8, 15, 40, 200)[round % 4]
            val ads = List(random.nextInt(1, 60)) { random.words(vocabulary, random.nextInt(OmniaAdFilter.MIN_SIMILAR_WORDS, 30)) }
            val matcher = matcher(ads)
            repeat(200) {
                val message = if (random.nextInt(3) == 0) {
                    // A changed copy of an ad: some words swapped, some added or dropped.
                    val ad = ads.random(random).toMutableList()
                    repeat(random.nextInt(0, 6)) {
                        when (random.nextInt(3)) {
                            0 -> if (ad.size > 1) ad.removeAt(random.nextInt(ad.size))
                            1 -> ad += "w${random.nextInt(vocabulary)}"
                            else -> ad[random.nextInt(ad.size)] = "x${random.nextInt(1000)}"
                        }
                    }
                    ad
                } else {
                    random.words(vocabulary, random.nextInt(OmniaAdFilter.MIN_SIMILAR_WORDS, 40))
                }
                val set = message.toSet()
                assertThat(matcher.isLikeAReportedText(set)).isEqualTo(matcher.isLikeAReportedTextByEveryAd(set))
            }
        }
    }

    @Test
    fun `exactly at the threshold counts, just below doesn't`() {
        // 6 shared of 10 in all: Jaccard 0.6.
        val ad = listOf("a", "b", "c", "d", "e", "f", "g", "h")
        val atThreshold = setOf("a", "b", "c", "d", "e", "f", "x", "y")
        val below = setOf("a", "b", "c", "d", "e", "x", "y", "z")
        val matcher = matcher(listOf(ad))
        assertThat(matcher.isLikeAReportedTextByEveryAd(atThreshold)).isTrue()
        assertThat(matcher.isLikeAReportedText(atThreshold)).isTrue()
        assertThat(matcher.isLikeAReportedTextByEveryAd(below)).isFalse()
        assertThat(matcher.isLikeAReportedText(below)).isFalse()
    }

    @Test
    fun `only ads sharing words and of a possible size are compared`() {
        val ads = List(1_000) { i -> List(8) { j -> "ad${i}_$j" } } +
            // Shares every word of the message, but is far longer: ruled out by size alone.
            listOf(listOf("m0", "m1", "m2", "m3", "m4", "m5") + List(30) { "long$it" })
        val matcher = matcher(ads)
        val message = setOf("m0", "m1", "m2", "m3", "m4", "m5", "ad7_0")
        val scan = matcher.scan(message)
        assertThat(scan.similar).isFalse()
        assertThat(scan.similar).isEqualTo(matcher.isLikeAReportedTextByEveryAd(message))
        // At most the one ad sharing a word (and of a possible size) out of 1,001; fewer if the scan stopped early.
        assertThat(scan.candidates).isAtMost(1)
    }

    @Test
    fun `a message sharing no word is compared with no ad`() {
        val matcher = matcher(List(100) { i -> List(10) { j -> "ad${i}_$j" } })
        val scan = matcher.scan(setOf("a", "b", "c", "d", "e", "f"))
        assertThat(scan).isEqualTo(OmniaAdScan(similar = false, candidates = 0))
    }
}
