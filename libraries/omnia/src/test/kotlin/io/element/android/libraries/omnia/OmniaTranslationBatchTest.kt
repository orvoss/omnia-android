/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A batch's languages are identified once and passed to every engine, which only gets what the ones before didn't do. */
class OmniaTranslationBatchTest {
    @Test
    fun `languages are identified once for the whole batch`() = runTest {
        val identified = ArrayList<List<String>>()
        val seen = ArrayList<Pair<List<String>, List<String?>>>()
        val result = omniaTranslateBatch(
            texts = listOf("Bonjour", "Hello", "Hallo", "Ciao"),
            target = "en",
            identify = { texts ->
                identified += texts
                listOf("fr", "en", "de", null)
            },
            engines = listOf(
                { texts, sources ->
                    seen += texts to sources
                    // Telegram: only the French one.
                    texts.map { if (it == "Bonjour") OmniaTranslated("Good day", "fr") else null }
                },
                { _, _ -> null },
                { texts, sources ->
                    seen += texts to sources
                    texts.map { OmniaTranslated("[$it]", null) }
                },
            ),
        )
        assertThat(identified).containsExactly(listOf("Bonjour", "Hello", "Hallo", "Ciao"))
        // The one already in English is sent nowhere; each engine gets the languages found for the batch.
        assertThat(seen).containsExactly(
            listOf("Bonjour", "Hallo", "Ciao") to listOf("fr", "de", null),
            listOf("Hallo", "Ciao") to listOf("de", null),
        ).inOrder()
        assertThat(result.map { it?.text }).containsExactly("Good day", "Hello", "[Hallo]", "[Ciao]").inOrder()
        assertThat(result[1]?.sourceLanguage).isEqualTo("en")
    }

    @Test
    fun `engines stop once everything is translated`() = runTest {
        var later = 0
        omniaTranslateBatch(
            texts = listOf("Bonjour"),
            target = "en",
            identify = { listOf("fr") },
            engines = listOf(
                { texts, _ -> texts.map { OmniaTranslated("Hello", "fr") } },
                { texts, _ ->
                    later++
                    texts.map { null }
                },
            ),
        )
        assertThat(later).isEqualTo(0)
    }

    private val texts = listOf("a", "b", "c", "d", "e")
    private val sources = listOf("fr", "fr", "de", null, "es")

    private fun answer(vararg translations: String?) = TelegramBatchAnswer.Translations(translations.toList())

    @Test
    fun `when a later Telegram batch fails the earlier batches' translations are kept`() = runTest {
        val posted = ArrayList<List<String>>()
        val outcome = translateTelegramBatches(texts, sources, batchSize = 2, defaultPauseMs = 600_000L) { batch ->
            posted += batch
            if (posted.size == 1) answer("A", "B") else error("the server returned 502")
        }
        // The third batch isn't asked after the second failed.
        assertThat(posted).containsExactly(listOf("a", "b"), listOf("c", "d")).inOrder()
        assertThat(outcome.results.map { it?.text }).containsExactly("A", "B", null, null, null).inOrder()
        assertThat(outcome.results[0]).isEqualTo(OmniaTranslated("A", "fr", OmniaTranslationEngine.Telegram))
        assertThat(outcome.completedBatches).isEqualTo(1)
        assertThat(outcome.failure).hasMessageThat().contains("502")
        assertThat(outcome.pauseMs).isEqualTo(600_000L)
    }

    @Test
    fun `a Telegram request to wait keeps the earlier batches and sets the pause`() = runTest {
        var calls = 0
        val outcome = translateTelegramBatches(texts, sources, batchSize = 2, defaultPauseMs = 600_000L) {
            if (++calls == 1) answer("A", "B") else TelegramBatchAnswer.Wait(retryAfterMs = 42_000L)
        }
        assertThat(outcome.results.map { it?.text }).containsExactly("A", "B", null, null, null).inOrder()
        assertThat(outcome.completedBatches).isEqualTo(1)
        assertThat(outcome.pauseMs).isEqualTo(42_000L)
        assertThat(outcome.failure).isNotNull()
        assertThat(calls).isEqualTo(2)
    }

    @Test
    fun `a first batch that fails leaves nothing translated`() = runTest {
        val outcome = translateTelegramBatches(texts, sources, batchSize = 2, defaultPauseMs = 5_000L) {
            throw java.io.IOException("no network")
        }
        assertThat(outcome.results.filterNotNull()).isEmpty()
        assertThat(outcome.completedBatches).isEqualTo(0)
        assertThat(outcome.failure).isInstanceOf(java.io.IOException::class.java)
        assertThat(outcome.pauseMs).isEqualTo(5_000L)
    }

    @Test
    fun `batches that all succeed translate everything, and a short or oversized answer doesn't crash`() = runTest {
        val outcome = translateTelegramBatches(texts, sources, batchSize = 2, defaultPauseMs = 1L) { batch ->
            when (batch.first()) {
                // Short: one answer for two texts.
                "a" -> answer("A")
                // Telegram had none for the first.
                "c" -> answer(null, "D")
                // Too long: the extra is ignored.
                else -> answer("E", "extra", "more")
            }
        }
        assertThat(outcome.failure).isNull()
        assertThat(outcome.pauseMs).isNull()
        assertThat(outcome.completedBatches).isEqualTo(3)
        assertThat(outcome.results.map { it?.text }).containsExactly("A", null, null, "D", "E").inOrder()
        assertThat(outcome.results[3]?.sourceLanguage).isNull()
    }

    @Test
    fun `a Telegram answer's translations are read, nulls kept, and one without translations fails`() {
        assertThat(parseTelegramTranslations("""{"translations": ["Hi", null, 5, {"x": 1}, "Yo"]}"""))
            .containsExactly("Hi", null, "5", null, "Yo").inOrder()
        assertThat(parseTelegramTranslations("""{"translations": []}""")).isEmpty()
        runCatching { parseTelegramTranslations("""{"error": "x"}""") }.let { assertThat(it.isFailure).isTrue() }
    }

    @Test
    fun `what Telegram translated before a failure isn't sent to the next engines, only the rest`() = runTest {
        val seen = ArrayList<List<String>>()
        val result = omniaTranslateBatch(
            texts = texts,
            target = "en",
            identify = { sources },
            engines = listOf(
                { batchTexts, batchSources ->
                    val outcome = translateTelegramBatches(batchTexts, batchSources, batchSize = 2, defaultPauseMs = 1L) { batch ->
                        if (batch.first() == "a") answer("A", "B") else error("down")
                    }
                    outcome.results
                },
                { batchTexts, _ ->
                    seen += batchTexts
                    batchTexts.map { OmniaTranslated("[$it]", null) }
                },
            ),
        )
        assertThat(seen).containsExactly(listOf("c", "d", "e"))
        assertThat(result.map { it?.text }).containsExactly("A", "B", "[c]", "[d]", "[e]").inOrder()
    }

    @Test
    fun `the phone takes a text too short to tell to be in the usual language`() {
        assertThat(omniaPhoneSources(listOf("fr", null, "fr", "de"))).containsExactly("fr", "fr", "fr", "de").inOrder()
        assertThat(omniaPhoneSources(listOf(null, null))).containsExactly(null, null)
    }
}
