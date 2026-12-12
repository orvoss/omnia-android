/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import dev.zacsweers.metro.binding
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClientProvider
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.omnia.OmniaMuteExpiry
import io.element.android.libraries.omnia.OmniaMuteScheduler
import io.element.android.libraries.workmanager.api.di.MetroWorkerFactory
import io.element.android.libraries.workmanager.api.di.WorkerKey

/**
 * Omnia: sets an Android alarm for each timed mute. When it goes off, [OmniaMuteReceiver] queues [OmniaMuteExpiryWorker]
 * (with a network constraint, so an offline phone retries once back online without risking a BroadcastReceiver ANR) to
 * restore each due chat's default notification mode. The mutes are kept so [OmniaMuteBootReceiver] can set the alarms
 * again after the phone restarts or the app updates (Android clears them).
 */
@ContributesBinding(AppScope::class)
class AndroidOmniaMuteScheduler(
    @ApplicationContext private val context: Context,
) : OmniaMuteScheduler {
    override fun schedule(sessionId: SessionId, mutes: Map<RoomId, Long>) {
        scheduleMuteEndings(context, sessionId, mutes)
    }
}

/** Sets the mutes' alarms after a reboot or app update, from what [AndroidOmniaMuteScheduler] last scheduled; ends those due. */
class OmniaMuteBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val dueSessions = mutableListOf<SessionId>()
        preferences.all.keys.filter { it.startsWith(MUTES_KEY_PREFIX) }.forEach { key ->
            val sessionId = SessionId(key.removePrefix(MUTES_KEY_PREFIX))
            val mutes = preferences.getStringSet(key, emptySet()).orEmpty().mapNotNull(::decodeMute).toMap()
            scheduleMuteEndings(context, sessionId, mutes)
            if (mutes.values.any { it <= now }) dueSessions += sessionId
        }
        if (dueSessions.isNotEmpty()) enqueueMuteExpiry(context, dueSessions)
    }
}

/** Queues [OmniaMuteExpiryWorker] to end a session's due mutes when its alarm goes off. */
class OmniaMuteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)?.let(::SessionId) ?: return
        enqueueMuteExpiry(context, listOf(sessionId))
    }
}

/** Restores the default notification mode for a session's due timed mutes, retrying automatically if offline. */
@AssistedInject
class OmniaMuteExpiryWorker(
    @Assisted params: WorkerParameters,
    @ApplicationContext private val context: Context,
    private val matrixClientProvider: MatrixClientProvider,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sessionId = inputData.getString(EXTRA_SESSION_ID)?.let(::SessionId) ?: return Result.failure()
        val client = matrixClientProvider.getOrRestore(sessionId).getOrNull() ?: return Result.retry()
        val now = System.currentTimeMillis()
        val remaining = OmniaMuteExpiry.expire(client, now) ?: return Result.retry()
        scheduleMuteEndings(context, sessionId, remaining)
        return if (remaining.values.any { it <= now }) Result.retry() else Result.success()
    }

    @ContributesIntoMap(AppScope::class, binding = binding<MetroWorkerFactory.WorkerInstanceFactory<*>>())
    @WorkerKey(OmniaMuteExpiryWorker::class)
    @AssistedFactory
    interface Factory : MetroWorkerFactory.WorkerInstanceFactory<OmniaMuteExpiryWorker>
}

private fun enqueueMuteExpiry(context: Context, sessionIds: List<SessionId>) {
    val workManager = WorkManager.getInstance(context)
    val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    sessionIds.forEach { sessionId ->
        val request = OneTimeWorkRequestBuilder<OmniaMuteExpiryWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(EXTRA_SESSION_ID to sessionId.value))
            .build()
        workManager.enqueueUniqueWork("omnia_mute_expiry_${sessionId.value}", ExistingWorkPolicy.REPLACE, request)
    }
}

private fun scheduleMuteEndings(context: Context, sessionId: SessionId, mutes: Map<RoomId, Long>) {
    val alarmManager = context.getSystemService(AlarmManager::class.java)
    val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    val scheduledKey = "scheduled_${sessionId.value}"
    // Cancel the alarms of mutes that were cleared.
    val roomIds = mutes.keys.map { it.value }.toSet()
    preferences.getStringSet(scheduledKey, emptySet()).orEmpty().filterNot { it in roomIds }.forEach { roomId ->
        alarmManager.cancel(mutePendingIntent(context, sessionId, RoomId(roomId)))
    }
    // One alarm per chat; one already due is ended by the app (OmniaMutedUntil.expireDue) or the boot receiver.
    mutes.filterValues { it > now }.forEach { (roomId, until) ->
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, until, mutePendingIntent(context, sessionId, roomId))
    }
    preferences.edit()
        .putStringSet(scheduledKey, roomIds)
        .putStringSet(MUTES_KEY_PREFIX + sessionId.value, mutes.map { (roomId, until) -> "${roomId.value}\t$until" }.toSet())
        .apply()
}

private fun decodeMute(encoded: String): Pair<RoomId, Long>? {
    val parts = encoded.split("\t", limit = 2)
    val roomId = parts.getOrNull(0)?.let { runCatching { RoomId(it) }.getOrNull() } ?: return null
    val until = parts.getOrNull(1)?.toLongOrNull() ?: return null
    return roomId to until
}

internal fun muteAlarmUri(sessionId: SessionId, roomId: RoomId): Uri =
    Uri.Builder().scheme("omnia-mute").authority("chat").appendPath(sessionId.value).appendPath(roomId.value).build()

private fun mutePendingIntent(context: Context, sessionId: SessionId, roomId: RoomId): PendingIntent {
    val intent = Intent(context, OmniaMuteReceiver::class.java).apply {
        // The data makes the intent, and so the alarm, unique per chat.
        data = muteAlarmUri(sessionId, roomId)
        putExtra(EXTRA_SESSION_ID, sessionId.value)
    }
    return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

private const val PREFERENCES = "omnia_mutes"
private const val MUTES_KEY_PREFIX = "mutes_"
private const val EXTRA_SESSION_ID = "session_id"
