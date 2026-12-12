/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.test.FakeMatrixClient
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OmniaPlaybackSettingsTest {
    @Test
    fun `missing or malformed content reads as full and unmuted`() {
        val inputs = listOf(
            null,
            "",
            "null",
            "3",
            "{}",
            """{"volume":"loud","muted":1}""",
        )
        for (input in inputs) {
            assertThat(OmniaPlaybackSettings.parse(input)).isEqualTo(OmniaPlaybackState(volume = 1f, muted = false))
        }
    }

    @Test
    fun `volume clamps to 0 to 1 and string booleans are accepted`() {
        assertThat(OmniaPlaybackSettings.parse("""{"volume":1.7}""").volume).isEqualTo(1f)
        assertThat(OmniaPlaybackSettings.parse("""{"volume":-2}""").volume).isEqualTo(0f)
        assertThat(OmniaPlaybackSettings.parse("""{"volume":0.35,"muted":"true"}"""))
            .isEqualTo(OmniaPlaybackState(volume = 0.35f, muted = true))
    }

    @Test
    fun `audio stays audible when muted while video mutes`() {
        val muted = OmniaPlaybackState(volume = 0.6f, muted = true)
        assertThat(muted.videoVolume).isEqualTo(0f)
        assertThat(muted.audioVolume).isEqualTo(0.6f)
    }

    @Test
    fun `toggledMute preserves non-zero volume and restores 1f from zero`() {
        assertThat(OmniaPlaybackSettings.toggledMute(OmniaPlaybackState(volume = 0.6f, muted = false)))
            .isEqualTo(OmniaPlaybackState(volume = 0.6f, muted = true))
        assertThat(OmniaPlaybackSettings.toggledMute(OmniaPlaybackState(volume = 0.6f, muted = true)))
            .isEqualTo(OmniaPlaybackState(volume = 0.6f, muted = false))
        assertThat(OmniaPlaybackSettings.toggledMute(OmniaPlaybackState(volume = 0f, muted = true)))
            .isEqualTo(OmniaPlaybackState(volume = 1f, muted = false))
    }

    @Test
    fun `writing rounds volume to two decimals and keeps unknown keys`() = runTest {
        var stored: String? = """{"volume":0.5,"future":[1]}"""
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        )
        val settings = AccountDataOmniaPlaybackSettings(client, backgroundScope)
        settings.refresh()
        assertThat(settings.state.value).isEqualTo(OmniaPlaybackState(volume = 0.5f, muted = false))

        settings.set(volume = 0.333333f, muted = true)

        assertThat(settings.state.value).isEqualTo(OmniaPlaybackState(volume = 0.333333f, muted = true))
        val parsed = Json.parseToJsonElement(stored!!).jsonObject
        assertThat(parsed.toString()).isEqualTo("""{"volume":0.33,"muted":true,"future":[1]}""")
    }

    @Test
    fun `non-finite volume keeps previous volume`() = runTest {
        var stored: String? = """{"volume":0.4,"muted":false}"""
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        )
        val settings = AccountDataOmniaPlaybackSettings(client, backgroundScope)
        settings.refresh()

        settings.set(volume = Float.NaN, muted = true)

        assertThat(settings.state.value).isEqualTo(OmniaPlaybackState(volume = 0.4f, muted = true))
        assertThat(stored).isEqualTo("""{"volume":0.4,"muted":true}""")
    }

    @Test
    fun `mergedChange takes the other field from the server`() {
        val base = OmniaPlaybackState(volume = 0.5f, muted = false)
        val desktop = OmniaPlaybackState(volume = 0.2f, muted = false)
        // Muting on the phone keeps the volume the desktop just set.
        assertThat(OmniaPlaybackSettings.mergedChange(base, desktop, volume = 0.5f, muted = true))
            .isEqualTo(OmniaPlaybackState(volume = 0.2f, muted = true))
        // Changing the volume keeps the desktop's mute.
        assertThat(OmniaPlaybackSettings.mergedChange(base, desktop.copy(muted = true), volume = 0.9f, muted = false))
            .isEqualTo(OmniaPlaybackState(volume = 0.9f, muted = true))
        // Without the server's state, the request is taken as it is.
        assertThat(OmniaPlaybackSettings.mergedChange(base, null, volume = 0.5f, muted = true))
            .isEqualTo(OmniaPlaybackState(volume = 0.5f, muted = true))
    }

    @Test
    fun `a change on the phone keeps the desktop's concurrent change to the other field`() = runTest {
        var stored: String? = """{"volume":0.5,"muted":false}"""
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        )
        val settings = AccountDataOmniaPlaybackSettings(client, backgroundScope)
        settings.refresh()
        assertThat(settings.state.value).isEqualTo(OmniaPlaybackState(volume = 0.5f, muted = false))

        // The desktop lowers the volume; the phone hasn't seen it yet when the user mutes.
        val server = """{"volume":0.2,"muted":false,"future":true}"""
        withServerAccountData({ Result.success(server) }) {
            settings.set(muted = true)
        }

        assertThat(settings.state.value).isEqualTo(OmniaPlaybackState(volume = 0.2f, muted = true))
        assertThat(stored).isEqualTo("""{"volume":0.2,"muted":true,"future":true}""")
    }

    @Test
    fun `a volume-only change keeps the mute and unknown keys the server has`() = runTest {
        var stored: String? = """{"volume":0.5,"muted":false}"""
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        )
        val settings = AccountDataOmniaPlaybackSettings(client, backgroundScope)
        settings.refresh()

        // The desktop muted since the phone last looked; the user then drags the phone's volume slider.
        withServerAccountData({ Result.success("""{"volume":0.5,"muted":true,"future":1}""") }) {
            settings.set(volume = 0.8f)
        }

        assertThat(settings.state.value).isEqualTo(OmniaPlaybackState(volume = 0.8f, muted = true))
        assertThat(stored).isEqualTo("""{"volume":0.8,"muted":true,"future":1}""")
    }

    @Test
    fun `dragging the volume to a new value and letting go unmutes it`() {
        val base = OmniaPlaybackState(volume = 0.5f, muted = true)
        // The video's slider saves volume and muted = false together when let go above 0.
        assertThat(OmniaPlaybackSettings.mergedChange(base, latest = base, volume = 0.8f, muted = false))
            .isEqualTo(OmniaPlaybackState(volume = 0.8f, muted = false))
    }

    @Test
    fun `update writes the change even though it shows it at once`() = runTest {
        var stored: String? = """{"volume":0.5,"muted":false}"""
        val client = FakeMatrixClient(
            getAccountDataLambda = { Result.success(stored) },
            setAccountDataLambda = { _, content ->
                stored = content
                Result.success(Unit)
            },
        )
        val settings = AccountDataOmniaPlaybackSettings(client, backgroundScope)
        settings.refresh()
        withServerAccountData({ Result.success("""{"volume":0.5,"muted":false}""") }) {
            settings.update(muted = true)
            assertThat(settings.state.value.muted).isTrue()
            // The write runs on the session scope (backgroundScope), which advanceUntilIdle doesn't drain.
            advanceTimeBy(1_000)
            runCurrent()
        }
        assertThat(settings.state.value).isEqualTo(OmniaPlaybackState(volume = 0.5f, muted = true))
        assertThat(stored).isEqualTo("""{"volume":0.5,"muted":true}""")
    }
}
