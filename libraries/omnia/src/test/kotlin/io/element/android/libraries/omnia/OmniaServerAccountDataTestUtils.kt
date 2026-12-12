/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

/** Runs [block] with [OmniaServerAccountData] answering from [server] (event type to its content, or a failure). */
internal suspend fun <T> withServerAccountData(server: (String) -> Result<String?>, block: suspend () -> T): T {
    val previous = OmniaServerAccountData.fetcher
    OmniaServerAccountData.fetcher = { _, type -> server(type) }
    return try {
        block()
    } finally {
        OmniaServerAccountData.fetcher = previous
    }
}
