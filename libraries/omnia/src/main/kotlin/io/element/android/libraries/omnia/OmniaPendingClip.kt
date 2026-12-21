/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import timber.log.Timber

/**
 * Omnia: the newest clip Clipboard Sync couldn't send, kept to be sent again once the server answers
 * ([OmniaClipboardRelay.recover]). Only in memory, as clipboard contents aren't written to the disk (a bundle's temporary
 * file aside), and not for longer than [MAX_AGE_MS], so an old clip doesn't replace what the other devices copied since.
 */
internal class OmniaPendingClip(private val now: () -> Long = System::currentTimeMillis) {
    /** [generation] is the clip's place in the order clips were copied; [failedAt] is when it first failed. */
    data class Held(val payload: OmniaClipboardPayload, val userId: String, val generation: Int, val failedAt: Long)

    private var held: Held? = null
    private var generation = 0

    val isHolding: Boolean
        @Synchronized get() = current() != null

    /** A newer clip is being sent: forgets the kept one. Returns the new clip's generation. */
    @Synchronized
    fun startNew(): Int {
        drop()
        return generation
    }

    /** Forgets the kept clip, and any being sent now won't be kept. */
    @Synchronized
    fun drop() {
        generation++
        held?.payload?.deleteTemporaryFile()
        held = null
    }

    /** Keeps [clip], unless there's been a newer one since or it's too old. */
    @Synchronized
    fun hold(clip: Held): Boolean {
        if (clip.generation != generation || isExpired(clip)) return false
        held = clip
        return true
    }

    /** Hands over the kept clip to be sent again (put it back with [hold]), if it was copied while signed in as [userId]. */
    @Synchronized
    fun take(userId: String): Held? {
        val clip = current() ?: return null
        if (clip.userId != userId) {
            drop()
            return null
        }
        held = null
        return clip
    }

    private fun current(): Held? {
        if (held?.let(::isExpired) == true) drop()
        return held
    }

    private fun isExpired(clip: Held) = now() - clip.failedAt !in 0..MAX_AGE_MS

    companion object {
        /** Shorter than [OmniaClipboardRelay.STALE_ZIP_MS], after which a bundle's file may be gone. */
        const val MAX_AGE_MS = 20 * 60_000L
    }
}

/** Deletes the temporary file of a bundle packed on the disk, if [this] is one. */
internal fun OmniaClipboardPayload.deleteTemporaryFile() {
    val file = (this as? OmniaClipboardPayload.FilePayload)?.file ?: return
    if (!file.delete() && file.exists()) Timber.w("Omnia relay: couldn't delete a bundle's temporary file")
}
