/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.timeline.item.event.EventTimelineItem
import io.element.android.libraries.matrix.api.timeline.item.event.MessageShield
import io.element.android.libraries.matrix.api.timeline.item.event.MessageShieldProvider
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Content key that the server's import tools (`omnia import-messenger`) put on imported history. */
val IMPORT_SOURCE_KEY: String get() = OmniaNamespace.type("import_source")

/** Content key mautrix bridges put on your own messages that they copied in from the network (double puppeting). */
const val DOUBLE_PUPPET_SOURCE_KEY = "fi.mau.double_puppet_source"

/**
 * The event's [MessageShieldProvider], without warnings that every message of some kind would carry:
 *
 * - "Not encrypted" on imported history: the import tools can't encrypt.
 * - Device and identity warnings ("sender doesn't match the device's owner", unknown or unverified device) on
 *   messages that came through a bridge: the bridge encrypts them with its own device, which isn't the sender's.
 *   Messages between people on Matrix keep them.
 */
fun EventTimelineItem.omniaMessageShieldProvider(): MessageShieldProvider {
    val shieldProvider = messageShieldProvider
    val debugInfoProvider = timelineItemDebugInfoProvider
    // Worked out once per strictness: each timeline update copies every message, and each copy asked again (a Rust
    // call, and for bridged messages the event's JSON from Rust, parsed).
    val shields = arrayOfNulls<Any>(2)
    return MessageShieldProvider { strict ->
        val slot = if (strict) 1 else 0
        val known = shields[slot]
        if (known != null) return@MessageShieldProvider known as? MessageShield
        val shield = shieldProvider(strict)?.takeUnless { shield ->
            when (shield) {
                is MessageShield.SentInClear -> isImportedHistory(debugInfoProvider().originalJson)
                is MessageShield.MismatchedSender,
                is MessageShield.UnknownDevice,
                is MessageShield.UnsignedDevice,
                is MessageShield.UnverifiedIdentity,
                is MessageShield.AuthenticityNotGuaranteed ->
                    OmniaNetwork.ofUser(sender) != null || isBridged(sender, debugInfoProvider().originalJson)
                is MessageShield.VerificationViolation -> false
            }
        }
        shields[slot] = shield ?: NO_SHIELD
        shield
    }
}

private val NO_SHIELD = Any()

/** Whether an event from [sender] came through a bridge: sent by a bridge user, or copied in by double puppeting. */
fun isBridged(sender: UserId, eventJson: String?): Boolean {
    return OmniaNetwork.ofUser(sender) != null || hasContentKey(eventJson, DOUBLE_PUPPET_SOURCE_KEY)
}

/** Whether the event in [eventJson] was imported by the server's import tools. */
fun isImportedHistory(eventJson: String?): Boolean = hasContentKey(eventJson, IMPORT_SOURCE_KEY)

private fun hasContentKey(eventJson: String?, key: String): Boolean {
    if (eventJson == null || !eventJson.contains(key)) return false
    return runCatching {
        (Json.parseToJsonElement(eventJson).jsonObject["content"] as? JsonObject)?.containsKey(key) == true
    }.getOrDefault(false)
}
