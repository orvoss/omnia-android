/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import java.io.IOException

/** What kind of keyboard a network's "who to message" field wants. */
enum class OmniaIdentifierKind { Phone, Text }

/** Phone number networks (WhatsApp, Signal, Google Messages' SMS and RCS) take a number; the others a username or name. */
val OmniaNetwork.identifierKind: OmniaIdentifierKind
    get() = when (this) {
        OmniaNetwork.WhatsApp, OmniaNetwork.Signal, OmniaNetwork.GoogleMessages -> OmniaIdentifierKind.Phone
        else -> OmniaIdentifierKind.Text
    }

/**
 * The networks a new chat can be started on: those of [available] (the bridges the server's provision service has) that
 * the user is logged in to, in the enum's order. Discord is left out (its bridge is the older one without `v3`). With no
 * [status] yet, or a network it doesn't mention, the network is offered, as the bridge answers for itself.
 */
fun omniaNewChatNetworks(available: Set<String>?, status: OmniaServerStatus?): List<OmniaNetwork> {
    if (available == null) return emptyList()
    return OmniaNetwork.entries.filter { network ->
        val state = status?.networks?.get(network)?.state
        network != OmniaNetwork.Discord &&
            network.bridge in available &&
            state != OmniaLinkState.NotLoggedIn &&
            state != OmniaLinkState.NeedsLogin
    }
}

/** Why a new chat couldn't be looked up or started, in words the user can act on. */
sealed interface OmniaNewChatError {
    data object BridgeDown : OmniaNewChatError
    data object NotFound : OmniaNewChatError
    data object NotLoggedIn : OmniaNewChatError

    /** The bridge's own message. */
    data class Other(val message: String?) : OmniaNewChatError
}

fun omniaNewChatError(error: Throwable): OmniaNewChatError {
    val exception = error as? OmniaBridgeException
    val code = exception?.errcode.orEmpty().uppercase()
    val status = exception?.status
    return when {
        "NOT_LOGGED" in code -> OmniaNewChatError.NotLoggedIn
        code == "M_NOT_FOUND" || status == 404 -> OmniaNewChatError.NotFound
        status in listOf(502, 503, 504) || (status == null && (error.cause is IOException || error is IOException)) -> OmniaNewChatError.BridgeDown
        else -> OmniaNewChatError.Other(exception?.message)
    }
}

/**
 * What the user typed, as the bridge wants it: a phone number without spaces, dashes or brackets (a leading `+` stays),
 * a username without its `@`.
 */
fun OmniaNetwork.normalizeIdentifier(typed: String): String {
    val text = typed.trim()
    return when (identifierKind) {
        OmniaIdentifierKind.Phone -> text.filter { it.isDigit() || it == '+' }
        OmniaIdentifierKind.Text -> text.removePrefix("@")
    }
}

/** The contacts (and search results) that match [query] by name or identifier; all of them when it's blank. */
fun List<OmniaBridgeContact>.matching(query: String): List<OmniaBridgeContact> {
    val needle = query.trim()
    if (needle.isEmpty()) return this
    val digits = needle.filter { it.isDigit() }
    return filter { contact ->
        contact.name.orEmpty().contains(needle, ignoreCase = true) ||
            contact.id.orEmpty().contains(needle, ignoreCase = true) ||
            contact.identifiers.any {
                it.contains(needle, ignoreCase = true) || (digits.length >= 3 && it.filter(Char::isDigit).contains(digits))
            }
    }
}

/** [first]'s people, then those of [second] that aren't in it already (by id, else identifier). */
fun mergeContacts(first: List<OmniaBridgeContact>, second: List<OmniaBridgeContact>): List<OmniaBridgeContact> {
    fun key(contact: OmniaBridgeContact) = contact.id ?: contact.dmIdentifier ?: contact.mxid ?: contact.name.orEmpty()
    val seen = first.mapTo(mutableSetOf(), ::key)
    return first + second.filter { seen.add(key(it)) }
}
