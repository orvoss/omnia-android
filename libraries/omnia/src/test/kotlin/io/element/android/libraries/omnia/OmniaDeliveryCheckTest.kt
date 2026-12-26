/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test

class OmniaDeliveryCheckTest {
    @Before
    fun setUp() {
        OmniaDeliveryCheck.clearLocalDeliveriesForTest()
    }

    @After
    fun tearDown() {
        OmniaDeliveryCheck.clearLocalDeliveriesForTest()
    }

    @Test
    fun `parseWatchdogResult maps known and unknown server responses`() {
        assertThat(OmniaDeliveryCheck.parseWatchdogResult("delivered")).isEqualTo(OmniaDeliveryCheck.WatchdogResult.Delivered)
        assertThat(OmniaDeliveryCheck.parseWatchdogResult("watching")).isEqualTo(OmniaDeliveryCheck.WatchdogResult.Watching)
        assertThat(OmniaDeliveryCheck.parseWatchdogResult("ignored")).isEqualTo(OmniaDeliveryCheck.WatchdogResult.Ignored)
        assertThat(OmniaDeliveryCheck.parseWatchdogResult(null)).isEqualTo(OmniaDeliveryCheck.WatchdogResult.Unreachable)
        assertThat(OmniaDeliveryCheck.parseWatchdogResult("unexpected")).isEqualTo(OmniaDeliveryCheck.WatchdogResult.Unreachable)
    }

    @Test
    fun `noteLocalDelivery matches same network within slack and ignores other networks or stale times`() {
        val t = 1_800_000_000_000L
        OmniaDeliveryCheck.noteLocalDelivery(OmniaNetwork.Meta, t)

        assertThat(OmniaDeliveryCheck.wasDeliveredLocally(OmniaNetwork.Meta, t)).isTrue()
        assertThat(OmniaDeliveryCheck.wasDeliveredLocally(OmniaNetwork.Meta, t + 60_000L)).isTrue()
        assertThat(OmniaDeliveryCheck.wasDeliveredLocally(OmniaNetwork.Meta, t - 60_000L)).isTrue()
        assertThat(OmniaDeliveryCheck.wasDeliveredLocally(OmniaNetwork.Meta, t + 5 * 60_000L)).isFalse()
        assertThat(OmniaDeliveryCheck.wasDeliveredLocally(OmniaNetwork.WhatsApp, t)).isFalse()
    }
}
