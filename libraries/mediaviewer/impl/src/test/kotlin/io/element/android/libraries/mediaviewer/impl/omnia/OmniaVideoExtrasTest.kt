/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.mediaviewer.impl.omnia

import androidx.media3.common.Player
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.lang.reflect.Proxy

class OmniaVideoExtrasTest {
    private class FakePlayer {
        var playing = true
        val speedsSet = mutableListOf<Float>()
        val proxy: Player = Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java),
        ) { _, method, args ->
            when (method.name) {
                "setPlaybackSpeed" -> {
                    speedsSet += args[0] as Float
                    Unit
                }
                "isPlaying" -> playing
                "toString" -> "FakePlayer"
                "hashCode" -> System.identityHashCode(this)
                "equals" -> false
                else -> null
            }
        } as Player
    }

    @Test
    fun `initial saved speed is applied to the player`() {
        val player = FakePlayer()
        val extras = OmniaVideoExtras(player = player.proxy, activity = null, initialSpeed = 1.5f)
        assertThat(extras.speed).isEqualTo(1.5f)
        assertThat(player.speedsSet).containsExactly(1.5f)
    }

    @Test
    fun `invalid initial speed falls back to 1x without changing player speed`() {
        val player = FakePlayer()
        val extras = OmniaVideoExtras(player = player.proxy, activity = null, initialSpeed = 3.0f)
        assertThat(extras.speed).isEqualTo(1f)
        assertThat(player.speedsSet).isEmpty()
    }

    @Test
    fun `cycling speed persists each selected speed and wraps around`() {
        val player = FakePlayer()
        val persisted = mutableListOf<Float>()
        val extras = OmniaVideoExtras(
            player = player.proxy,
            activity = null,
            initialSpeed = 1f,
            onSpeedChanged = { persisted += it },
        )
        repeat(OMNIA_VIDEO_SPEEDS.size) { extras.cycleSpeed() }
        assertThat(persisted).containsExactly(1.25f, 1.5f, 2f, 0.5f, 1f).inOrder()
        assertThat(player.speedsSet).containsExactly(1.25f, 1.5f, 2f, 0.5f, 1f).inOrder()
    }

    @Test
    fun `a parse error restarts the video once`() {
        assertThat(shouldRetryPlayback(isParserError = true, attempts = 0)).isTrue()
        assertThat(shouldRetryPlayback(isParserError = true, attempts = 1)).isFalse()
        assertThat(shouldRetryPlayback(isParserError = true, attempts = 5)).isFalse()
    }

    @Test
    fun `other errors never restart the video by themselves`() {
        assertThat(shouldRetryPlayback(isParserError = false, attempts = 0)).isFalse()
        assertThat(shouldRetryPlayback(isParserError = false, attempts = 1)).isFalse()
    }

    @Test
    fun `a file that always fails to parse stops being retried`() {
        var attempts = 0
        // Every start fails the same way: the loop must end after the allowed restarts.
        while (shouldRetryPlayback(isParserError = true, attempts = attempts)) {
            attempts++
            assertThat(attempts).isAtMost(OMNIA_MAX_PARSER_RETRIES)
        }
        assertThat(attempts).isEqualTo(OMNIA_MAX_PARSER_RETRIES)
    }

    @Test
    fun `holding for 2x restores the remembered speed when released`() {
        val player = FakePlayer()
        val extras = OmniaVideoExtras(player = player.proxy, activity = null, initialSpeed = 1.25f)
        extras.startHold()
        assertThat(extras.isHoldingFast).isTrue()
        extras.endHold()
        assertThat(extras.isHoldingFast).isFalse()
        assertThat(player.speedsSet).containsExactly(1.25f, 2f, 1.25f).inOrder()
    }
}
