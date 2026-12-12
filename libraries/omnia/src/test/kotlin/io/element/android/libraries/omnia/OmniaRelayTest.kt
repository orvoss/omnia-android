/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OmniaRelayTest {
    @Test
    fun `parseAnnouncement reads valid relay to-device content and rejects malformed payloads`() {
        assertThat(OmniaRelay.parseAnnouncement("""{"id":"abc123","kind":"clipboard","device":"WIN_DEV"}"""))
            .isEqualTo(OmniaRelayAnnouncement(id = "abc123", kind = "clipboard", device = "WIN_DEV"))
        assertThat(OmniaRelay.parseAnnouncement("""{"id":"abc123","kind":"call"}"""))
            .isEqualTo(OmniaRelayAnnouncement(id = "abc123", kind = "call", device = ""))
        assertThat(OmniaRelay.parseAnnouncement("""{"id":"","kind":"clipboard"}""")).isNull()
        assertThat(OmniaRelay.parseAnnouncement("""{"id":"abc123"}""")).isNull()
        assertThat(OmniaRelay.parseAnnouncement("not-json")).isNull()
    }

    @Test
    fun `deduplicator blocks concurrent and handled items, allows retry after release, and evicts oldest`() {
        val dedup = OmniaRelayDeduplicator(maxHandled = 2)

        assertThat(dedup.tryStart("")).isFalse()
        assertThat(dedup.tryStart("item-1")).isTrue()
        // Concurrent second delivery (e.g. push + to-device racing) is dropped while in flight.
        assertThat(dedup.tryStart("item-1")).isFalse()

        // Transient fetch failure releases the ID so the alternate delivery path can still fetch it.
        dedup.release("item-1")
        assertThat(dedup.tryStart("item-1")).isTrue()

        // Once marked handled, subsequent deliveries are deduplicated.
        dedup.markHandled("item-1")
        assertThat(dedup.tryStart("item-1")).isFalse()

        // Bounded capacity evicts the oldest handled entry.
        assertThat(dedup.tryStart("item-2")).isTrue()
        dedup.markHandled("item-2")
        assertThat(dedup.tryStart("item-3")).isTrue()
        dedup.markHandled("item-3")
        assertThat(dedup.tryStart("item-1")).isTrue()
    }
}
