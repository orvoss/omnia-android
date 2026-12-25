/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.core.extensions.runCatchingExceptions
import io.element.android.libraries.designsystem.theme.OmniaAppearance
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.omnia.AccountDataOmniaAppearanceSync
import io.element.android.libraries.omnia.AccountDataOmniaChatFeatures
import io.element.android.libraries.omnia.AccountDataOmniaReactionFavourites
import io.element.android.libraries.omnia.AccountDataOmniaRoomIndex
import io.element.android.libraries.omnia.OmniaAppearanceSync
import io.element.android.libraries.omnia.OmniaBottomBarLayout
import io.element.android.libraries.omnia.OmniaChatFeaturesProvider
import io.element.android.libraries.omnia.OmniaChatOverrides
import io.element.android.libraries.omnia.OmniaChatThemes
import io.element.android.libraries.omnia.OmniaContacts
import io.element.android.libraries.omnia.OmniaEncryptedReactionWatcher
import io.element.android.libraries.omnia.OmniaFolders
import io.element.android.libraries.omnia.OmniaHidden
import io.element.android.libraries.omnia.OmniaMergedChats
import io.element.android.libraries.omnia.OmniaMessageScheduler
import io.element.android.libraries.omnia.OmniaMutedUntil
import io.element.android.libraries.omnia.OmniaNamespace
import io.element.android.libraries.omnia.OmniaNetworkNotifications
import io.element.android.libraries.omnia.OmniaNoteToSelf
import io.element.android.libraries.omnia.OmniaPlaybackSettings
import io.element.android.libraries.omnia.OmniaReactionFavouritesProvider
import io.element.android.libraries.omnia.OmniaRelay
import io.element.android.libraries.omnia.OmniaRelayReceiver
import io.element.android.libraries.omnia.OmniaReminders
import io.element.android.libraries.omnia.OmniaReportedAds
import io.element.android.libraries.omnia.OmniaRoomIndex
import io.element.android.libraries.omnia.OmniaServiceStatus
import io.element.android.libraries.omnia.OmniaSyncedThemes
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.services.appnavstate.api.AppForegroundStateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Omnia: keeps the archive, folders, hidden chats, merged chats, reminders, appearance and the rest of omnia's account data up
 * to date with changes made by other omnia clients and the server. The SDK can't observe custom account data, so omnia's
 * server (omnia-server `scripts/omnia-status.py`) sends every device a [POKE_TYPE] to-device message naming the type that
 * changed, and the matching store re-reads it at once. That arrives through the SDK's encryption
 * sync, which can be a moment ahead of the sync that brings the account data itself, but the stores read from the server
 * first, so one read is enough. Everything is also re-read every [FALLBACK_INTERVAL] while the app is on screen ([INTERVAL] until the
 * first poke, in case the server doesn't send them). In the background sync stops; back on screen, everything is
 * re-read once sync has had [RESUME_DELAY] to catch up. It also makes the note to self.
 */
@Inject
@SingleIn(SessionScope::class)
class OmniaLiveSync(
    private val archive: OmniaArchive,
    private val folders: OmniaFolders,
    private val hidden: OmniaHidden,
    private val contacts: OmniaContacts,
    private val chatOverrides: OmniaChatOverrides,
    private val chatThemes: OmniaChatThemes,
    private val syncedThemes: OmniaSyncedThemes,
    private val mergedChats: OmniaMergedChats,
    private val reminders: OmniaReminders,
    private val mutedUntil: OmniaMutedUntil,
    private val noteToSelf: OmniaNoteToSelf,
    private val networkNotifications: OmniaNetworkNotifications,
    private val serviceStatus: OmniaServiceStatus,
    private val appearanceSync: OmniaAppearanceSync,
    chatFeatures: OmniaChatFeaturesProvider,
    reactionFavourites: OmniaReactionFavouritesProvider,
    roomIndex: OmniaRoomIndex,
    reportedAds: OmniaReportedAds,
    messageScheduler: OmniaMessageScheduler,
    telegramExtras: OmniaTelegramExtras,
    /** The bottom bar's synced lists; kept here so the home screen reaches it through the room list's state. */
    val bottomBarLayout: OmniaBottomBarLayout,
    playbackSettings: OmniaPlaybackSettings,
    private val relayReceiver: OmniaRelayReceiver,
    encryptedReactionWatcher: OmniaEncryptedReactionWatcher,
    private val client: MatrixClient,
    appForegroundStateService: AppForegroundStateService,
    @SessionCoroutineScope
    sessionCoroutineScope: CoroutineScope,
    private val coroutineDispatchers: CoroutineDispatchers,
) {
    @Volatile
    private var pokedOnce = false

    private fun refreshers(): Map<String, suspend () -> Unit> = mapOf(
        OmniaArchive.EVENT_TYPE to archive::refresh,
        OmniaFolders.EVENT_TYPE to folders::refresh,
        OmniaHidden.EVENT_TYPE to hidden::refresh,
        OmniaContacts.EVENT_TYPE to contacts::refresh,
        OmniaChatOverrides.EVENT_TYPE to chatOverrides::refresh,
        OmniaChatThemes.EVENT_TYPE to chatThemes::refresh,
        OmniaSyncedThemes.EVENT_TYPE to syncedThemes::refresh,
        OmniaMergedChats.EVENT_TYPE to mergedChats::refresh,
        OmniaReminders.EVENT_TYPE to reminders::refresh,
        // Also ends the timed mutes that are due.
        OmniaMutedUntil.EVENT_TYPE to mutedUntil::refresh,
        OmniaNetworkNotifications.EVENT_TYPE to networkNotifications::refresh,
        OmniaServiceStatus.EVENT_TYPE to serviceStatus::refresh,
        AccountDataOmniaAppearanceSync.EVENT_TYPE to appearanceSync::refresh,
        AccountDataOmniaChatFeatures.EVENT_TYPE to chatFeatures::refresh,
        AccountDataOmniaReactionFavourites.EVENT_TYPE to reactionFavourites::refresh,
        AccountDataOmniaRoomIndex.EVENT_TYPE to roomIndex::refresh,
        OmniaReportedAds.EVENT_TYPE to reportedAds::refresh,
        OmniaBottomBarLayout.EVENT_TYPE to bottomBarLayout::refresh,
        OmniaPlaybackSettings.EVENT_TYPE to playbackSettings::refresh,
        // Not account data (nothing pokes it): the server's held send-later messages, from any device.
        SEND_LATER_KEY to { messageScheduler.refresh(client.sessionId) },
        // Nor this: Telegram channels and their discussion groups, which the chat list shows as one.
        TELEGRAM_PAIRS_KEY to telegramExtras::refreshLinkedPairs,
    )

    private val chatFeatures = chatFeatures
    private val reactionFavourites = reactionFavourites
    private val roomIndex = roomIndex
    private val reportedAds = reportedAds
    private val messageScheduler = messageScheduler
    private val telegramExtras = telegramExtras
    private val playbackSettings = playbackSettings

    init {
        encryptedReactionWatcher.watch(client)
        // Not on the session scope's main dispatcher: parsing the account data would block the UI.
        sessionCoroutineScope.launch(coroutineDispatchers.computation) {
            var refreshedOnce = false
            appForegroundStateService.isInForeground.collectLatest { inForeground ->
                if (!inForeground) return@collectLatest
                // The first time, a full interval: a newly signed-in phone must have synced the account data first.
                delay(if (refreshedOnce) RESUME_DELAY else INTERVAL)
                while (true) {
                    refreshAll(refreshers())
                    // Only after the first wait, so a newly signed-in phone has synced the account data naming it.
                    runCatchingExceptions { noteToSelf.ensure() }.onFailure { Timber.w(it, "Could not ensure note to self") }
                    refreshedOnce = true
                    delay(if (pokedOnce) FALLBACK_INTERVAL else INTERVAL)
                }
            }
        }
        sessionCoroutineScope.launch(coroutineDispatchers.computation) {
            // Re-subscribe when the runtime namespace updates from client-config (e.g. first fetch after upgrade).
            OmniaNamespace.flow.collectLatest {
                val pokeType = POKE_TYPE
                val relayType = OmniaRelay.TO_DEVICE_TYPE
                val pokeJobs = mutableMapOf<String, Job>()
                client.customToDeviceMessages(listOf(pokeType, relayType))
                    // Only the server or another of this user's own devices sends these; anyone else's message is ignored.
                    .filter { it.senderId == client.sessionId }
                    .collect { message ->
                        when (message.eventType) {
                            relayType -> {
                                val announcement = OmniaRelay.parseAnnouncement(message.content) ?: return@collect
                                if (announcement.device.isNotEmpty() && announcement.device == client.deviceId.value) return@collect
                                launch(coroutineDispatchers.io) {
                                    runCatchingExceptions {
                                        relayReceiver.handleRelayItem(
                                            userId = client.sessionId.value,
                                            itemId = announcement.id,
                                            senderDeviceId = announcement.device.ifEmpty { null },
                                        )
                                    }.onFailure { Timber.w(it, "Could not handle relayed item from to-device") }
                                }
                            }
                            pokeType -> {
                                val type = runCatching { Json.parseToJsonElement(message.content).jsonObject["type"]?.jsonPrimitive?.content }.getOrNull()
                                val refresh = type?.let { refreshers()[it] } ?: return@collect
                                pokedOnce = true
                                // Coalesce bursts of pokes for the same type instead of stacking overlapping reads.
                                pokeJobs[type]?.cancel()
                                pokeJobs[type] = launch {
                                    // Pokes that queued up while offline arrive together, and cancelling can't stop a read that
                                    // has already reached the server: wait for the last of them.
                                    delay(POKE_DEBOUNCE)
                                    // Every poked store reads from the server first (`getLatestOmniaAccountData`), so one read
                                    // gets the new value; the SDK's local copy (the fallback) only matters when the server can't
                                    // be reached, and the periodic refresh catches that up.
                                    runCatchingExceptions { refresh() }.onFailure { Timber.w(it, "Could not refresh $type") }
                                }
                            }
                        }
                    }
            }
        }
        // Refresh all stores immediately if the runtime namespace changes after startup.
        sessionCoroutineScope.launch(coroutineDispatchers.computation) {
            OmniaNamespace.flow.drop(1).collectLatest {
                refreshAll(refreshers())
            }
        }
        // Upload local appearance changes right away (debounced) instead of waiting up to 5 minutes for the next poll.
        sessionCoroutineScope.launch(coroutineDispatchers.computation) {
            OmniaAppearance.localChangedAt
                .drop(1)
                .collectLatest {
                    delay(APPEARANCE_PUSH_DEBOUNCE)
                    runCatchingExceptions { appearanceSync.refresh() }.onFailure { Timber.w(it, "Could not sync omnia's appearance") }
                }
        }
    }

    /**
     * Pull to refresh on the chat list: restarts the sync, so a stuck or slow one starts a fresh request at once, waits
     * (up to [FORCE_SYNC_WAIT]) until it's running again, then re-reads omnia's account data and the server's status.
     */
    suspend fun forceSync() {
        val syncService = client.syncService
        syncService.stopSync()
        syncService.startSync()
        withTimeoutOrNull(FORCE_SYNC_WAIT) { syncService.syncState.first { it == SyncState.Running } }
        withContext(coroutineDispatchers.computation) { refreshAll(refreshers()) }
    }

    private companion object {
        val POKE_TYPE: String get() = OmniaNamespace.type("account_data")
        const val SEND_LATER_KEY = "omnia.send_later"
        const val TELEGRAM_PAIRS_KEY = "omnia.telegram_pairs"
        val INTERVAL = 30.seconds
        val FALLBACK_INTERVAL = 5.minutes
        val RESUME_DELAY = 3.seconds
        val POKE_DEBOUNCE = 250.milliseconds
        val APPEARANCE_PUSH_DEBOUNCE = 500.milliseconds
        val FORCE_SYNC_WAIT = 10.seconds
    }
}

/** How many stores are read from the server at once: all 21 in a row stalled for minutes when it was unreachable. */
internal const val REFRESH_CONCURRENCY = 6

/** Runs every refresher, at most [concurrency] at a time; one failing doesn't stop the others. */
internal suspend fun refreshAll(refreshers: Map<String, suspend () -> Unit>, concurrency: Int = REFRESH_CONCURRENCY) {
    val permits = Semaphore(concurrency)
    coroutineScope {
        refreshers.map { (type, refresh) ->
            async {
                permits.withPermit {
                    runCatchingExceptions { refresh() }.onFailure { Timber.w(it, "Could not refresh $type") }
                }
            }
        }.awaitAll()
    }
}
