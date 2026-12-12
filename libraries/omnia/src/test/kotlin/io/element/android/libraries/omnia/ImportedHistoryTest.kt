/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.MessageShield
import io.element.android.libraries.matrix.api.timeline.item.event.MessageShieldProvider
import io.element.android.libraries.matrix.api.timeline.item.event.TimelineItemDebugInfoProvider
import io.element.android.libraries.matrix.test.timeline.aTimelineItemDebugInfo
import io.element.android.libraries.matrix.test.timeline.anEventTimelineItem
import org.junit.Test

class ImportedHistoryTest {
    private val importedJson = """{"type":"m.room.message","content":{"msgtype":"m.text","body":"hi","$IMPORT_SOURCE_KEY":"messenger"}}"""
    private val normalJson = """{"type":"m.room.message","content":{"msgtype":"m.text","body":"\"$IMPORT_SOURCE_KEY\""}}"""

    @Test
    fun `imported events are recognised from their content`() {
        assertThat(isImportedHistory(importedJson)).isTrue()
        assertThat(isImportedHistory(normalJson)).isFalse()
        assertThat(isImportedHistory(null)).isFalse()
        assertThat(isImportedHistory("not json $IMPORT_SOURCE_KEY")).isFalse()
    }

    @Test
    fun `imported events lose only the not encrypted warning`() {
        assertThat(shieldOf(importedJson, MessageShield.SentInClear(isCritical = false))).isNull()
        assertThat(shieldOf(normalJson, MessageShield.SentInClear(isCritical = false))).isEqualTo(MessageShield.SentInClear(isCritical = false))
        assertThat(shieldOf(importedJson, MessageShield.UnknownDevice(isCritical = true))).isEqualTo(MessageShield.UnknownDevice(isCritical = true))
    }

    @Test
    fun `bridged messages lose device warnings, Matrix messages keep them`() {
        val mismatched = MessageShield.MismatchedSender(isCritical = true)
        val ghost = UserId("@whatsapp_61400000000:example.com")
        val person = UserId("@alice:example.com")
        val doublePuppetJson = """{"type":"m.room.message","content":{"body":"hi","$DOUBLE_PUPPET_SOURCE_KEY":"mautrix-whatsapp"}}"""
        assertThat(shieldOf(normalJson, mismatched, sender = ghost)).isNull()
        assertThat(shieldOf(normalJson, MessageShield.UnknownDevice(isCritical = false), sender = ghost)).isNull()
        assertThat(shieldOf(doublePuppetJson, mismatched, sender = person)).isNull()
        assertThat(shieldOf(normalJson, mismatched, sender = person)).isEqualTo(mismatched)
        assertThat(shieldOf(normalJson, MessageShield.SentInClear(isCritical = false), sender = ghost)).isEqualTo(MessageShield.SentInClear(isCritical = false))
    }

    @Test
    fun `the shield is worked out once per strictness`() {
        var shieldCalls = 0
        var debugInfoCalls = 0
        val event = anEventTimelineItem(
            sender = UserId("@alice:example.com"),
            debugInfoProvider = TimelineItemDebugInfoProvider {
                debugInfoCalls++
                aTimelineItemDebugInfo(originalJson = normalJson)
            },
            messageShieldProvider = MessageShieldProvider { strict ->
                shieldCalls++
                if (strict) MessageShield.UnknownDevice(isCritical = true) else null
            },
        )
        val provider = event.omniaMessageShieldProvider()
        repeat(3) {
            assertThat(provider(strict = false)).isNull()
            assertThat(provider(strict = true)).isEqualTo(MessageShield.UnknownDevice(isCritical = true))
        }
        assertThat(shieldCalls).isEqualTo(2)
        assertThat(debugInfoCalls).isEqualTo(1)
    }

    @Test
    fun `bridge ghost sender skips debugInfo lookup for device warnings`() {
        var debugInfoCalls = 0
        val event = anEventTimelineItem(
            sender = UserId("@instagram_12345:example.com"),
            debugInfoProvider = TimelineItemDebugInfoProvider {
                debugInfoCalls++
                aTimelineItemDebugInfo(originalJson = normalJson)
            },
            messageShieldProvider = MessageShieldProvider { MessageShield.AuthenticityNotGuaranteed(isCritical = false) },
        )
        assertThat(event.omniaMessageShieldProvider()(strict = false)).isNull()
        assertThat(debugInfoCalls).isEqualTo(0)
    }

    private fun shieldOf(json: String, shield: MessageShield, sender: UserId = UserId("@alice:example.com")): MessageShield? {
        val event = anEventTimelineItem(
            sender = sender,
            debugInfoProvider = TimelineItemDebugInfoProvider { aTimelineItemDebugInfo(originalJson = json) },
            messageShieldProvider = MessageShieldProvider { shield },
        )
        return event.omniaMessageShieldProvider()(strict = false)
    }
}
