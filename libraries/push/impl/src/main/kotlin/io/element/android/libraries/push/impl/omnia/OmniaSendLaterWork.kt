/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.content.Context
import android.content.SharedPreferences
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.element.android.libraries.di.annotations.AppCoroutineScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.matrix.api.core.TransactionId
import io.element.android.libraries.matrix.api.timeline.item.SendTarget
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.omnia.OMNIA_UNKNOWN_TRANSACTION
import io.element.android.libraries.omnia.OmniaHomeserverApi
import io.element.android.libraries.omnia.OmniaMessageScheduler
import io.element.android.libraries.omnia.OmniaScheduledMessage
import io.element.android.libraries.omnia.SERVER_SCHEDULED_PREFIX
import io.element.android.libraries.omnia.mergeServerScheduled
import io.element.android.libraries.omnia.parseServerScheduled
import io.element.android.libraries.sessionstorage.api.SessionStore
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import timber.log.Timber
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Omnia: send later. In an unencrypted chat the message goes to the server at once as a Synapse delayed event
 * (MSC4140), which sends it when it's due even with the phone off. Otherwise (an encrypted chat, or the server refused)
 * each scheduled message is a one-off work request delayed until it's due and waiting for a network connection;
 * [OmniaSendLaterWorker] sends it. Server-held messages are shared with the account's other devices through the
 * server's list ([refresh]); the phone's own are kept on this phone only.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class WorkManagerOmniaMessageScheduler(
    @ApplicationContext private val context: Context,
    private val matrixClientProvider: MatrixClientProvider,
    private val sessionStore: SessionStore,
    @AppCoroutineScope
    private val appCoroutineScope: CoroutineScope,
) : OmniaMessageScheduler {
    // Opening it doesn't wait for the file (Android reads it in the background); its first read does, so that's on IO.
    private val preferences: SharedPreferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    // Empty until the list has been read on Dispatchers.IO, not in the constructor (on the main thread, the app's start).
    private val _scheduled = MutableStateFlow<List<OmniaScheduledMessage>>(emptyList())
    override val scheduled: StateFlow<List<OmniaScheduledMessage>> = _scheduled

    // Kept as a field: SharedPreferences only holds listeners weakly.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ -> _scheduled.value = readScheduled(prefs) }

    init {
        appCoroutineScope.launch(Dispatchers.IO) {
            // Listening first, then reading: a change made before this (schedule, cancel) is in the read, and one after
            // it reaches the listener.
            preferences.registerOnSharedPreferenceChangeListener(listener)
            // Under the store's lock, so a write can't land between the read and setting it (its listener comes after).
            val loaded = synchronized(storeLock) { readScheduled(preferences).also { _scheduled.value = it } }
            // Recover any local (non-server) messages whose WorkManager job was lost if the process died mid-schedule.
            loaded.filter { it.delayId == null }.forEach { enqueueWork(it, ExistingWorkPolicy.KEEP) }
        }
        // The server sends its messages itself: each leaves the list a little after it's due.
        appCoroutineScope.launch {
            _scheduled.collectLatest { messages ->
                val next = messages.filter { it.delayId != null }.minOfOrNull { it.at } ?: return@collectLatest
                delay((next - System.currentTimeMillis()).coerceAtLeast(0) + SERVER_SENT_GRACE_MS)
                val now = System.currentTimeMillis()
                updateScheduled(preferences) { current ->
                    current.filterNot { it.delayId != null && it.at + SERVER_SENT_GRACE_MS <= now }
                }
            }
        }
    }

    override fun schedule(sessionId: SessionId, roomId: RoomId, body: String, at: Long, replyTo: EventId?) {
        val message = OmniaScheduledMessage(UUID.randomUUID().toString(), sessionId.value, roomId.value, body, at, replyTo?.value)
        updateScheduled(preferences) { it + message }
        appCoroutineScope.launch {
            val delayId = runCatching { sendDelayed(message) }
                .onFailure { Timber.w(it, "The server can't hold a scheduled message; the phone will send it") }
                .getOrNull()
            var stillScheduled = false
            updateScheduled(preferences) { current ->
                stillScheduled = current.any { it.id == message.id }
                if (delayId != null && stillScheduled) {
                    current
                        // A refresh may have brought it in from the server's list already.
                        .filterNot { it.delayId == delayId && it.id.startsWith(SERVER_SCHEDULED_PREFIX) }
                        .map { if (it.id == message.id) it.copy(delayId = delayId) else it }
                } else {
                    current
                }
            }
            when {
                // Cancelled while the server was being asked.
                delayId != null && !stillScheduled -> cancelDelayed(message.copy(delayId = delayId))
                delayId == null && stillScheduled -> enqueueWork(message, ExistingWorkPolicy.REPLACE)
            }
        }
    }

    /** Hands [message] to the server as a delayed event, if its chat isn't encrypted; its delay ID, or null. */
    private suspend fun sendDelayed(message: OmniaScheduledMessage): String? {
        val sessionId = SessionId(message.sessionId)
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return null
        val isEncrypted = client.getJoinedRoom(RoomId(message.roomId))?.use { it.info().isEncrypted } ?: return null
        if (isEncrypted != false) return null
        val session = sessionStore.getSession(sessionId.value) ?: return null
        // Plain text: the server holds the event as given, and Markdown is only formatted by the SDK's send path
        // (KNOWN_GAPS.md). The phone's own sends (OmniaScheduledSend) format it.
        val content = buildJsonObject {
            put("msgtype", "m.text")
            put("body", message.body)
            putJsonObject("m.mentions") {}
            message.replyTo?.let { replyTo ->
                putJsonObject("m.relates_to") { putJsonObject("m.in_reply_to") { put("event_id", replyTo) } }
            }
        }
        val delay = (message.at - System.currentTimeMillis()).coerceAtLeast(MIN_SERVER_DELAY_MS)
        val path = "/_matrix/client/v3/rooms/${message.roomId.urlEncoded()}/send/m.room.message/${("omnia-later-" + message.id).urlEncoded()}" +
            "?org.matrix.msc4140.delay=$delay"
        val response = OmniaHomeserverApi.request(session, "PUT", path, content)
        if (!response.isSuccess) error("the server answered ${response.code}")
        return response.body?.get("delay_id")?.jsonPrimitive?.contentOrNull ?: error("no delay_id")
    }

    private suspend fun cancelDelayed(message: OmniaScheduledMessage) {
        val delayId = message.delayId ?: return
        runCatching {
            val session = sessionStore.getSession(message.sessionId) ?: return
            val response = OmniaHomeserverApi.request(
                session,
                "POST",
                "/_matrix/client/unstable/org.matrix.msc4140/delayed_events/${delayId.urlEncoded()}",
                buildJsonObject { put("action", "cancel") },
            )
            if (!response.isSuccess) error("the server answered ${response.code}")
        }.onFailure { Timber.w(it, "Could not cancel a scheduled message on the server") }
    }

    private fun enqueueWork(message: OmniaScheduledMessage, policy: ExistingWorkPolicy = ExistingWorkPolicy.REPLACE) {
        val at = message.at
        val request = OneTimeWorkRequestBuilder<OmniaSendLaterWorker>()
            .setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .setInputData(workDataOf(OmniaSendLaterWorker.MESSAGE_ID to message.id))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(workName(message.id), policy, request)
    }

    override suspend fun refresh(sessionId: SessionId) {
        val session = sessionStore.getSession(sessionId.value) ?: return
        val answer = runCatching {
            OmniaHomeserverApi.request(session, "GET", "/_matrix/client/unstable/org.matrix.msc4140/delayed_events")
        }.onFailure { Timber.w(it, "Could not read the server's scheduled messages") }.getOrNull() ?: return
        // Only a good answer may drop anything from the list.
        val server = answer.body?.takeIf { answer.isSuccess }?.let { parseServerScheduled(it, sessionId.value) } ?: return
        refreshLock.withLock {
            updateScheduled(preferences) { local -> mergeServerScheduled(local, sessionId.value, server) }
        }
    }

    private val refreshLock = Mutex()

    override fun cancel(id: String) {
        var cancelled: OmniaScheduledMessage? = null
        updateScheduled(preferences) { current ->
            cancelled = current.firstOrNull { it.id == id }
            current.filterNot { it.id == id }
        }
        WorkManager.getInstance(context).cancelUniqueWork(workName(id))
        val message = cancelled ?: return
        when {
            message.delayId != null -> appCoroutineScope.launch { cancelDelayed(message) }
            // Already handed to the SDK but maybe not sent yet (no network, or it failed): take it out of the send queue.
            message.transactionId != null -> appCoroutineScope.launch { abortQueued(message) }
        }
    }

    private suspend fun abortQueued(message: OmniaScheduledMessage) {
        val transactionId = message.transactionId?.takeIf { it != OMNIA_UNKNOWN_TRANSACTION } ?: return
        runCatching {
            val client = matrixClientProvider.getOrRestore(SessionId(message.sessionId)).getOrThrow()
            client.getJoinedRoom(RoomId(message.roomId))?.use { room ->
                room.liveTimeline.abortSend(EventOrTransactionId.Transaction(TransactionId(transactionId)), SendTarget.Event).getOrThrow()
            }
        }.onFailure { Timber.w(it, "Could not take a cancelled scheduled message out of the send queue") }
    }
}

/**
 * Sends one scheduled message ([OmniaScheduledSend]), waiting (up to a few minutes) until the SDK has sent it. The
 * message leaves the list only once it's sent (or cancelled): when it can't be sent yet, the work is retried with an
 * increasing wait, and after [MAX_SEND_ATTEMPTS] it stays in the list (shown in its chat, past its time) and is tried
 * again the next time omnia starts ([WorkManagerOmniaMessageScheduler]'s recovery).
 */
@AssistedInject
class OmniaSendLaterWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext private val context: Context,
    private val matrixClientProvider: MatrixClientProvider,
) : CoroutineWorker(context, params) {
    companion object {
        const val MESSAGE_ID = "message_id"
    }

    override suspend fun doWork(): Result {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val id = inputData.getString(MESSAGE_ID) ?: return Result.failure()
        // Gone: sent, or cancelled.
        val message = readScheduled(preferences).firstOrNull { it.id == id } ?: return Result.success()
        // Held by the server, which sends it itself.
        if (message.delayId != null) return Result.success()
        return when (val outcome = send(preferences, message)) {
            OmniaSendOutcome.Sent -> {
                updateScheduled(preferences) { it.filterNot { m -> m.id == id } }
                Result.success()
            }
            else -> if (runAttemptCount + 1 >= MAX_SEND_ATTEMPTS) {
                Timber.w("A scheduled message isn't sent after ${runAttemptCount + 1} attempts ($outcome); kept, to try again when omnia starts")
                Result.failure()
            } else {
                Result.retry()
            }
        }
    }

    private suspend fun send(preferences: SharedPreferences, message: OmniaScheduledMessage): OmniaSendOutcome {
        val client = matrixClientProvider.getOrRestore(SessionId(message.sessionId)).getOrNull() ?: return OmniaSendOutcome.NotQueued
        val room = client.getJoinedRoom(RoomId(message.roomId)) ?: run {
            Timber.w("Scheduled message's room ${message.roomId} isn't joined")
            return OmniaSendOutcome.NotQueued
        }
        return try {
            OmniaScheduledSend().send(room, message) { transactionId ->
                updateScheduled(preferences) { current -> current.map { if (it.id == message.id) it.copy(transactionId = transactionId) else it } }
            }
        } finally {
            room.destroy()
        }
    }

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(OmniaSendLaterWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<OmniaSendLaterWorker>
}

/** Work attempts for one scheduled message (retried after 1, 2, 4... minutes) before waiting for omnia's next start. */
internal const val MAX_SEND_ATTEMPTS = 10

private const val PREFERENCES = "omnia_send_later"

// Synapse wants a delay; one already due goes out a second later.
private const val MIN_SERVER_DELAY_MS = 1_000L
private const val SERVER_SENT_GRACE_MS = 30_000L

private fun String.urlEncoded(): String = URLEncoder.encode(this, "UTF-8").replace("+", "%20")
private const val KEY = "scheduled"

private fun workName(id: String) = "omnia_send_later_$id"

private val storeLock = Any()

private inline fun updateScheduled(
    preferences: SharedPreferences,
    change: (List<OmniaScheduledMessage>) -> List<OmniaScheduledMessage>,
) = synchronized(storeLock) {
    val current = readScheduled(preferences)
    val updated = change(current)
    if (updated != current) writeScheduled(preferences, updated)
}

private fun readScheduled(preferences: SharedPreferences): List<OmniaScheduledMessage> {
    val json = preferences.getString(KEY, null) ?: return emptyList()
    val array = runCatching { Json.parseToJsonElement(json) as? JsonArray }.getOrNull() ?: return emptyList()
    return array.mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        fun string(key: String) = runCatching { item[key]?.jsonPrimitive?.contentOrNull }.getOrNull()
        OmniaScheduledMessage(
            id = string("id") ?: return@mapNotNull null,
            sessionId = string("session") ?: return@mapNotNull null,
            roomId = string("room") ?: return@mapNotNull null,
            body = string("body") ?: return@mapNotNull null,
            at = runCatching { item["at"]?.jsonPrimitive?.longOrNull }.getOrNull() ?: return@mapNotNull null,
            replyTo = string("reply_to"),
            delayId = string("delay_id"),
            transactionId = string("transaction_id"),
        )
    }.sortedBy { it.at }
}

private fun writeScheduled(preferences: SharedPreferences, messages: List<OmniaScheduledMessage>) {
    val json = buildJsonArray {
        messages.forEach { message ->
            addJsonObject {
                put("id", message.id)
                put("session", message.sessionId)
                put("room", message.roomId)
                put("body", message.body)
                put("at", message.at)
                message.replyTo?.let { put("reply_to", it) }
                message.delayId?.let { put("delay_id", it) }
                message.transactionId?.let { put("transaction_id", it) }
            }
        }
    }
    preferences.edit().putString(KEY, json.toString()).apply()
}
