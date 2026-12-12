/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

/**
 * The WhatsApp bridge names its people "Alice (WA)" by default. omnia's chats already show the network (badge,
 * notifications), so the suffix is dropped from every name the app gets from the SDK: people, chats named after them
 * ("Alice (WA), Bob (WA)") and notification senders.
 */
object OmniaDisplayNames {
    private val whatsAppSuffix = Regex("""\s*\(WA\)""")

    /** [name] without the bridge's "(WA)" suffix; a name that is only the suffix is left as it is. */
    fun clean(name: String): String {
        if (!name.contains("(WA)")) return name
        return whatsAppSuffix.replace(name, "").trim().ifEmpty { name }
    }

    @JvmName("cleanOrNull")
    fun clean(name: String?): String? = name?.let { clean(it) }
}
