/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

/**
 * Remembers what a server said isn't there, so it isn't asked again, without a hiccup blanking it for good.
 *
 * - [markMissing]: the server answered that there's nothing (a real 404 or an empty body). Kept until the key is
 *   evicted or the cache is dropped.
 * - [markFailed]: the server couldn't be asked (no network, a timeout, a 5xx). Kept only for [failureTtlMs], so the next
 *   request after that tries again.
 *
 * Thread-safe, and bounded: past [maxEntries] the least recently used key is forgotten.
 */
internal class OmniaNegativeCache(
    private val failureTtlMs: Long = DEFAULT_FAILURE_TTL_MS,
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // Key to the time its entry stops counting ([PERMANENT] for a real "missing").
    private val entries = OmniaLruCache<String, Long>(maxEntries)

    /** Whether [key] is known to be missing right now (a failed one stops counting after [failureTtlMs]). */
    @Synchronized
    fun isMissing(key: String): Boolean {
        val until = entries.get(key) ?: return false
        if (clock() < until) return true
        entries.remove(key)
        return false
    }

    /** The server said [key] isn't there. */
    @Synchronized
    fun markMissing(key: String) {
        entries.put(key, PERMANENT)
    }

    /** Asking for [key] failed for a reason that may pass: not asked again for [failureTtlMs]. */
    @Synchronized
    fun markFailed(key: String) {
        // Never downgrades a real "missing".
        if (entries.get(key) == PERMANENT) return
        entries.put(key, clock() + failureTtlMs)
    }

    /**
     * Records what asking for [key] gave and returns the bytes to use, or null: a body is kept by the caller (and any
     * earlier miss forgotten); a 404 (`success(null)`) or an empty body is a permanent miss; a failure a short one.
     */
    @Synchronized
    fun record(key: String, result: Result<ByteArray?>): ByteArray? {
        val bytes = result.getOrElse {
            markFailed(key)
            return null
        }
        if (bytes == null || bytes.isEmpty()) {
            markMissing(key)
            return null
        }
        entries.remove(key)
        return bytes
    }

    val size: Int get() = entries.size

    companion object {
        const val DEFAULT_FAILURE_TTL_MS = 60_000L
        const val DEFAULT_MAX_ENTRIES = 1_000
        private const val PERMANENT = Long.MAX_VALUE
    }
}
