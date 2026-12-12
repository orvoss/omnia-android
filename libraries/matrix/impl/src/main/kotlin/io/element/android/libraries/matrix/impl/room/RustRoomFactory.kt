/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2024, 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.impl.room

import io.element.android.appconfig.TimelineConfig
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.matrix.api.core.DeviceId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.notificationsettings.NotificationSettingsService
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.matrix.api.room.RoomMembershipObserver
import io.element.android.libraries.matrix.api.roomlist.RoomListService
import io.element.android.libraries.matrix.api.roomlist.awaitLoaded
import io.element.android.libraries.matrix.impl.room.join.map
import io.element.android.libraries.matrix.impl.room.preview.RoomPreviewInfoMapper
import io.element.android.libraries.matrix.impl.roomlist.roomOrNull
import io.element.android.services.analytics.api.AnalyticsLongRunningTransaction
import io.element.android.services.analytics.api.AnalyticsService
import io.element.android.services.analytics.api.recordTransaction
import io.element.android.services.analyticsproviders.api.recordChildTransaction
import io.element.android.services.toolbox.api.systemclock.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.matrix.rustcomponents.sdk.DateDividerMode
import org.matrix.rustcomponents.sdk.Membership
import org.matrix.rustcomponents.sdk.Room
import org.matrix.rustcomponents.sdk.RoomInfo
import org.matrix.rustcomponents.sdk.TimelineConfiguration
import org.matrix.rustcomponents.sdk.TimelineFilter
import org.matrix.rustcomponents.sdk.TimelineFocus
import timber.log.Timber
import uniffi.matrix_sdk_base.EncryptionState
import uniffi.matrix_sdk_ui.TimelineReadReceiptTracking
import java.util.concurrent.atomic.AtomicBoolean
import org.matrix.rustcomponents.sdk.RoomListService as InnerRoomListService

class RustRoomFactory(
    private val sessionId: SessionId,
    private val deviceId: DeviceId,
    private val notificationSettingsService: NotificationSettingsService,
    private val sessionCoroutineScope: CoroutineScope,
    private val dispatchers: CoroutineDispatchers,
    private val systemClock: SystemClock,
    private val roomContentForwarder: RoomContentForwarder,
    private val roomListService: RoomListService,
    private val innerRoomListService: InnerRoomListService,
    private val roomSyncSubscriber: RoomSyncSubscriber,
    private val timelineEventFilterFactory: TimelineEventFilterFactory,
    private val featureFlagService: FeatureFlagService,
    private val roomMembershipObserver: RoomMembershipObserver,
    private val roomInfoMapper: RoomInfoMapper,
    private val analyticsService: AnalyticsService,
) {
    // Omnia: allow concurrent room opens across different rooms instead of serializing behind a single thread/mutex,
    // while still tracking in-flight work so destroy() cleans up safely and reusing warm live timelines on quick reopen.
    private val dispatcher = dispatchers.io.limitedParallelism(8)
    private val stateLock = Any()
    private val inFlightJobs = HashSet<Job>()
    private val isDestroyed: AtomicBoolean = AtomicBoolean(false)
    private val warmTimelines = OmniaWarmTimelineCache(systemClock)

    init {
        roomMembershipObserver.updates
            .onEach { update ->
                if (!update.isUserInRoom) {
                    warmTimelines.evict(update.roomId)
                }
            }
            .launchIn(sessionCoroutineScope)
    }

    suspend fun destroy() {
        withContext(NonCancellable + dispatcher) {
            Timber.d("Destroying room factory")
            val activeJobs = synchronized(stateLock) {
                isDestroyed.set(true)
                inFlightJobs.toList()
            }
            warmTimelines.destroy()
            activeJobs.forEach { it.join() }
            warmTimelines.destroy()
        }
    }

    private suspend inline fun <T> withActiveFactory(
        roomId: RoomId,
        crossinline onDestroyedAfterWork: (T) -> Unit = {},
        crossinline block: suspend () -> T?,
    ): T? = withContext(dispatcher) {
        val job = coroutineContext.job
        val registered = synchronized(stateLock) {
            if (isDestroyed.get()) {
                false
            } else {
                inFlightJobs.add(job)
                true
            }
        }
        if (!registered) {
            Timber.d("Room factory is destroyed, returning null for $roomId")
            return@withContext null
        }
        try {
            val result = block()
            if (isDestroyed.get()) {
                if (result != null) onDestroyedAfterWork(result)
                null
            } else {
                result
            }
        } finally {
            synchronized(stateLock) {
                inFlightJobs.remove(job)
            }
        }
    }

    suspend fun getBaseRoom(roomId: RoomId): RustBaseRoom? = withActiveFactory(
        roomId = roomId,
        onDestroyedAfterWork = { it.destroy() },
    ) {
        val room = awaitRoomInRoomList(roomId) ?: return@withActiveFactory null
        getBaseRoom(sdkRoom = room, roomInfo = room.roomInfo())
    }

    private fun getBaseRoom(sdkRoom: Room, roomInfo: RoomInfo) = RustBaseRoom(
        sessionId = sessionId,
        deviceId = deviceId,
        innerRoom = sdkRoom,
        coroutineDispatchers = dispatchers,
        roomSyncSubscriber = roomSyncSubscriber,
        roomMembershipObserver = roomMembershipObserver,
        roomInfoMapper = roomInfoMapper,
        initialRoomInfo = roomInfoMapper.map(roomInfo),
        sessionCoroutineScope = sessionCoroutineScope,
    )

    suspend fun getJoinedRoomOrPreview(roomId: RoomId, serverNames: List<String>): GetRoomResult? = withActiveFactory(
        roomId = roomId,
        onDestroyedAfterWork = { it.room?.destroy() },
    ) {
        val sdkRoom = awaitRoomInRoomList(roomId) ?: return@withActiveFactory null
        val roomInfo = sdkRoom.roomInfo()

        val parentTransaction = analyticsService.getLongRunningTransaction(AnalyticsLongRunningTransaction.OpenRoom)

        if (roomInfo.membership == Membership.JOINED) {
            analyticsService.recordTransaction(
                name = "Get joined room",
                operation = "RustRoomFactory.getJoinedRoomOrPreview",
                parentTransaction = parentTransaction,
            ) { transaction ->
                val hideThreadedEvents = featureFlagService.isFeatureEnabled(FeatureFlags.Threads)
                val isEncrypted = when (roomInfo.encryptionState) {
                    EncryptionState.ENCRYPTED -> true
                    EncryptionState.NOT_ENCRYPTED -> false
                    EncryptionState.UNKNOWN -> null
                }
                val joinRule = roomInfo.joinRule?.map()
                val configKey = OmniaWarmTimelineCache.ConfigKey(
                    hideThreadedEvents = hideThreadedEvents,
                    isEncrypted = isEncrypted,
                    joinRule = joinRule,
                )
                // Omnia: reuse a warm live timeline when reopening a recently closed chat instead of rebuilding from SQLite.
                val timeline = warmTimelines.take(roomId, configKey) ?: transaction.recordChildTransaction(
                    operation = "sdkRoom.timelineWithConfiguration",
                    description = "Get timeline from the SDK",
                ) {
                    val timelineFilter = timelineEventFilterFactory.create(
                        joinRule = joinRule,
                        isEncrypted = isEncrypted,
                        excludedStateTypes = TimelineConfig.excludedEvents,
                    )
                    sdkRoom.timelineWithConfiguration(
                        TimelineConfiguration(
                            focus = TimelineFocus.Live(hideThreadedEvents = hideThreadedEvents),
                            filter = timelineFilter?.let(TimelineFilter::EventFilter) ?: TimelineFilter.All,
                            internalIdPrefix = "live",
                            dateDividerMode = DateDividerMode.DAILY,
                            trackReadReceipts = TimelineReadReceiptTracking.MESSAGE_LIKE_EVENTS,
                            reportUtds = true,
                        )
                    )
                }

                GetRoomResult.Joined(
                    JoinedRustRoom(
                        baseRoom = getBaseRoom(sdkRoom, roomInfo),
                        notificationSettingsService = notificationSettingsService,
                        roomContentForwarder = roomContentForwarder,
                        liveInnerTimeline = timeline,
                        coroutineDispatchers = dispatchers,
                        systemClock = systemClock,
                        featureFlagService = featureFlagService,
                        onReleaseLiveTimeline = { released ->
                            warmTimelines.put(roomId, configKey, released)
                        },
                    )
                )
            }
        } else {
            analyticsService.recordTransaction(
                name = "Get preview of room",
                operation = "RustRoomFactory.getJoinedRoomOrPreview",
                parentTransaction = parentTransaction,
            ) {
                val preview = try {
                    sdkRoom.previewRoom(via = serverNames)
                } catch (e: Exception) {
                    Timber.e(e, "Failed to get room preview for $roomId")
                    return@recordTransaction null
                }

                GetRoomResult.NotJoined(
                    NotJoinedRustRoom(
                        sessionId = sessionId,
                        localRoom = getBaseRoom(sdkRoom, roomInfo),
                        previewInfo = RoomPreviewInfoMapper.map(preview.info()),
                        dispatcher = dispatcher,
                    )
                )
            }
        }
    }

    /**
     * Get the Rust room for a room, retrying after the room list is loaded if necessary.
     */
    private suspend fun awaitRoomInRoomList(roomId: RoomId): Room? {
        var sdkRoom = innerRoomListService.roomOrNull(roomId)
        if (sdkRoom == null) {
            // ... otherwise, lets wait for the SS to load all rooms and check again.
            roomListService.allRooms.awaitLoaded()
            sdkRoom = innerRoomListService.roomOrNull(roomId)
        }

        if (sdkRoom == null) {
            Timber.d("Room not found for $roomId")
            return null
        }

        return sdkRoom
    }
}

sealed interface GetRoomResult {
    data class Joined(val joinedRoom: JoinedRoom) : GetRoomResult
    data class NotJoined(val notJoinedRoom: NotJoinedRustRoom) : GetRoomResult

    val room: BaseRoom?
        get() = when (this) {
            is Joined -> joinedRoom
            is NotJoined -> notJoinedRoom.localRoom
        }
}
