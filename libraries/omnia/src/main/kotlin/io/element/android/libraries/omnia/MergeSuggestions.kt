/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import java.text.Normalizer

/**
 * Keys for the person behind a chat, for suggesting chats to merge: chats on different networks that share a key
 * are probably the same person.
 *
 * - The chat's name, normalised (case, accents, punctuation, and any "(…)" suffix ignored).
 * - A phone number, from a name that is one, or from a WhatsApp ghost's id (`@whatsapp_<number>`). Only the last
 *   9 digits are used, so `+61 400 000 000` and `0400 000 000` match.
 *
 * [userIds] are the chat's members as far as known (the room's heroes).
 */
fun mergeKeys(name: String?, userIds: List<String>): Set<String> = buildSet {
    if (name != null) {
        val phone = phoneKey(name)
        if (phone != null) {
            add(phone)
        } else {
            nameKey(name)?.let(::add)
        }
    }
    userIds.forEach { userId ->
        val localpart = userId.removePrefix("@").substringBefore(':')
        whatsAppGhost.matchEntire(localpart)?.let { match -> phoneKey(match.groupValues[1])?.let(::add) }
    }
}

/**
 * The chat's phone number as written, for showing on a contact: the name when it's a number, else a WhatsApp ghost's
 * (`@whatsapp_<number>`, shown with a `+`).
 */
fun phoneNumberIn(name: String?, userIds: List<String>): String? {
    if (name != null && phoneKey(name) != null) return name.trim()
    return userIds.firstNotNullOfOrNull { userId ->
        whatsAppGhost.matchEntire(userId.removePrefix("@").substringBefore(':'))?.let { "+" + it.groupValues[1] }
    }
}

private val whatsAppGhost = Regex("""whatsapp_(\d{7,15})""")
private val phoneLike = Regex("""\+?[\d\s().-]{7,}""")
private val suffix = Regex("""\s*\([^)]*\)\s*$""")
private val combiningMarks = Regex("""\p{M}+""")
private val notLetterOrDigit = Regex("""[^\p{L}\p{N}]+""")
private val genericNames = setOf("unknown user", "unknown", "whatsapp", "signal", "telegram", "instagram", "messenger", "discord", "linkedin")

private fun phoneKey(text: String): String? {
    if (!phoneLike.matches(text.trim())) return null
    val digits = text.filter { it.isDigit() }
    return if (digits.length >= 7) "phone:${digits.takeLast(9)}" else null
}

private fun nameKey(name: String): String? {
    val normalised = Normalizer.normalize(name.replace(suffix, ""), Normalizer.Form.NFD)
        .replace(combiningMarks, "")
        .lowercase()
        .replace(notLetterOrDigit, " ")
        .trim()
    return normalised.takeIf { it.isNotEmpty() && it !in genericNames }?.let { "name:$it" }
}
