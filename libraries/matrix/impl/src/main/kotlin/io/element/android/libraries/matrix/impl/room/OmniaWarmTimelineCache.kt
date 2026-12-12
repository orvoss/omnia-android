/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.room

import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.join.JoinRule
import io.element.android.services.toolbox.api.systemclock.SystemClock
import org.matrix.rustcomponents.sdk.Timeline as InnerTimeline

/**
 * Omnia: short-lived LRU pool of live Rust [InnerTimeline]s for recently closed chats.
 *
 * Closing a chat normally destroys its Rust timeline immediately, forcing a full SQLite/EventCache reload, decryption
 * and relation aggregation when the user reopens the same chat seconds later. Keeping a small bounded pool lets
 * reopening a recent chat reuse its live timeline (which stays up-to-date via EventCache in the background) without
 * ever sharing one [InnerTimeline] between two open room instances.
 */
internal class OmniaWarmTimelineCache(
    private val systemClock: SystemClock,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
) {
    data class ConfigKey(
        val hideThreadedEvents: Boolean,
        val isEncrypted: Boolean?,
        val joinRule: JoinRule?,
    )

    private class Entry(
        val configKey: ConfigKey,
        val timeline: InnerTimeline,
        val storedAtMillis: Long,
    )

    private val entries = LinkedHashMap<RoomId, Entry>(maxEntries + 1, 0.75f, true)
    private var destroyed = false

    /**
     * Checks out (removes) a warm timeline for [roomId] matching [configKey], or returns null if absent, expired, or
     * built with a different configuration. Any expired or mismatched entry is closed outside the lock.
     */
    fun take(roomId: RoomId, configKey: ConfigKey): InnerTimeline? {
        val now = systemClock.epochMillis()
        val toClose = ArrayList<InnerTimeline>()
        var result: InnerTimeline? = null
        synchronized(this) {
            pruneExpiredLocked(now, toClose)
            val entry = entries.remove(roomId)
            if (entry != null) {
                if (entry.configKey == configKey) {
                    result = entry.timeline
                } else {
                    toClose.add(entry.timeline)
                }
            }
        }
        toClose.forEach { it.closeQuietly() }
        return result
    }

    /**
     * Returns [timeline] to the warm pool for [roomId], or closes it immediately if the pool is destroyed.
     * Evicts and closes any replaced, expired, or LRU-overflow entries outside the lock.
     */
    fun put(roomId: RoomId, configKey: ConfigKey, timeline: InnerTimeline) {
        val now = systemClock.epochMillis()
        val toClose = ArrayList<InnerTimeline>()
        synchronized(this) {
            if (destroyed || maxEntries <= 0) {
                toClose.add(timeline)
            } else {
                pruneExpiredLocked(now, toClose)
                entries.put(roomId, Entry(configKey, timeline, now))?.let { previous ->
                    if (previous.timeline !== timeline) {
                        toClose.add(previous.timeline)
                    }
                }
                while (entries.size > maxEntries) {
                    val eldestKey = entries.entries.first().key
                    entries.remove(eldestKey)?.let { toClose.add(it.timeline) }
                }
            }
        }
        toClose.forEach { it.closeQuietly() }
    }

    /** Removes and closes any cached timeline for [roomId] (e.g. when leaving or forgetting the room). */
    fun evict(roomId: RoomId) {
        val removed = synchronized(this) { entries.remove(roomId) }
        removed?.timeline?.closeQuietly()
    }

    /** Closes all cached timelines and rejects any future [put] calls. */
    fun destroy() {
        val toClose = synchronized(this) {
            destroyed = true
            entries.values.map { it.timeline }.also { entries.clear() }
        }
        toClose.forEach { it.closeQuietly() }
    }

    internal fun size(): Int = synchronized(this) { entries.size }

    private fun pruneExpiredLocked(now: Long, toClose: MutableList<InnerTimeline>) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (now - entry.storedAtMillis >= ttlMillis) {
                iterator.remove()
                toClose.add(entry.timeline)
            }
        }
    }

    private fun InnerTimeline.closeQuietly() {
        runCatching { close() }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 8
        const val DEFAULT_TTL_MILLIS = 5 * 60 * 1000L
    }
}
