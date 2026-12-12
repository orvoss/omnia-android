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
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.designsystem.utils.CommonDrawables
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.SessionId
import io.element.android.libraries.omnia.OmniaReminder
import io.element.android.libraries.omnia.OmniaReminderScheduler
import io.element.android.libraries.push.impl.intent.IntentProvider
import timber.log.Timber
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: schedules each reminder as an Android alarm, which [OmniaReminderReceiver] turns into a notification. A
 * reminder that came due while the app wasn't running (the phone was off, or it was set on another device) is shown
 * as soon as it's scheduled, if it's less than a day old and hasn't been shown on this phone. The reminders are kept so
 * [OmniaReminderBootReceiver] can set the alarms again after the phone restarts (Android clears them).
 */
@ContributesBinding(AppScope::class)
class AndroidOmniaReminderScheduler(
    @ApplicationContext private val context: Context,
) : OmniaReminderScheduler {
    override fun schedule(sessionId: SessionId, reminders: List<OmniaReminder>) = scheduleReminders(context, sessionId, reminders)
}

/** Sets the reminders' alarms after a reboot or app update, from what [AndroidOmniaReminderScheduler] last scheduled. */
class OmniaReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        preferences.all.keys.filter { it.startsWith(REMINDERS_KEY_PREFIX) }.forEach { key ->
            val sessionId = SessionId(key.removePrefix(REMINDERS_KEY_PREFIX))
            val reminders = preferences.getStringSet(key, emptySet()).orEmpty().mapNotNull(::decodeReminder)
            scheduleReminders(context, sessionId, reminders)
        }
    }
}

private fun scheduleReminders(context: Context, sessionId: SessionId, reminders: List<OmniaReminder>) {
    val alarmManager = context.getSystemService(AlarmManager::class.java)
    val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    val scheduledKey = "scheduled_${sessionId.value}"
    // Cancel alarms for reminders that were cleared.
    val roomIds = reminders.map { it.roomId.value }.toSet()
    preferences.getStringSet(scheduledKey, emptySet()).orEmpty().filterNot { it in roomIds }.forEach { roomId ->
        alarmManager.cancel(reminderPendingIntent(context, sessionId, OmniaReminder(RoomId(roomId), 0, null)))
    }
    reminders.forEach { reminder ->
        when {
            reminder.at > now -> alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                reminder.at,
                reminderPendingIntent(context, sessionId, reminder),
            )
            now - reminder.at < DAY_MS && !wasShown(context, sessionId, reminder) -> showReminder(context, sessionId, reminder)
        }
    }
    val editor = preferences.edit()
        .putStringSet(scheduledKey, roomIds)
        .putStringSet(REMINDERS_KEY_PREFIX + sessionId.value, reminders.map(::encodeReminder).toSet())
    // Prune old "shown_..." flags so SharedPreferences doesn't grow forever.
    val cutoff = now - 2 * DAY_MS
    preferences.all.keys
        .filter { it.startsWith(SHOWN_KEY_PREFIX) }
        .filter { key -> (key.substringAfterLast('_').toLongOrNull() ?: 0L) < cutoff }
        .forEach { editor.remove(it) }
    editor.apply()
}

// A snooze's time ends in "s".
private fun encodeReminder(reminder: OmniaReminder) =
    listOfNotNull(reminder.roomId.value, reminder.at.toString() + if (reminder.isSnooze) "s" else "", reminder.name).joinToString("\t")

private fun decodeReminder(encoded: String): OmniaReminder? {
    val parts = encoded.split("\t", limit = 3)
    val roomId = parts.getOrNull(0)?.let { runCatching { RoomId(it) }.getOrNull() } ?: return null
    val atText = parts.getOrNull(1) ?: return null
    val at = atText.removeSuffix("s").toLongOrNull() ?: return null
    return OmniaReminder(roomId, at, parts.getOrNull(2), snoozedAt = 0L.takeIf { atText.endsWith("s") })
}

internal fun reminderAlarmUri(sessionId: SessionId, roomId: RoomId): android.net.Uri =
    android.net.Uri.Builder().scheme("omnia-reminder").authority("chat").appendPath(sessionId.value).appendPath(roomId.value).build()

private fun reminderPendingIntent(context: Context, sessionId: SessionId, reminder: OmniaReminder): PendingIntent {
    val intent = Intent(context, OmniaReminderReceiver::class.java).apply {
        // The data makes the intent, and so the alarm, unique per chat.
        data = reminderAlarmUri(sessionId, reminder.roomId)
        putExtra(EXTRA_SESSION_ID, sessionId.value)
        putExtra(EXTRA_ROOM_ID, reminder.roomId.value)
        putExtra(EXTRA_AT, reminder.at)
        putExtra(EXTRA_NAME, reminder.name)
        putExtra(EXTRA_SNOOZE, reminder.isSnooze)
    }
    return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

/** Shows a reminder's notification when its alarm goes off. */
class OmniaReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)?.let(::SessionId) ?: return
        val roomId = intent.getStringExtra(EXTRA_ROOM_ID)?.let { runCatching { RoomId(it) }.getOrNull() } ?: return
        val reminder = OmniaReminder(
            roomId = roomId,
            at = intent.getLongExtra(EXTRA_AT, 0),
            name = intent.getStringExtra(EXTRA_NAME),
            snoozedAt = 0L.takeIf { intent.getBooleanExtra(EXTRA_SNOOZE, false) },
        )
        if (!wasShown(context, sessionId, reminder)) showReminder(context, sessionId, reminder)
    }
}

@ContributesTo(AppScope::class)
interface OmniaReminderBindings {
    fun intentProvider(): IntentProvider
}

private fun showReminder(context: Context, sessionId: SessionId, reminder: OmniaReminder) {
    val notificationManager = NotificationManagerCompat.from(context)
    notificationManager.createNotificationChannel(
        NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(context.getString(OmniaR.string.omnia_reminders))
            .build()
    )
    val openIntent = context.bindings<OmniaReminderBindings>().intentProvider()
        .getViewRoomIntent(sessionId = sessionId, roomId = reminder.roomId, threadId = null, eventId = null)
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(CommonDrawables.ic_notification)
        .setContentTitle(context.getString(if (reminder.isSnooze) OmniaR.string.omnia_snooze_back else OmniaR.string.omnia_reminder_title))
        .setContentText(reminder.name ?: reminder.roomId.value)
        .setCategory(NotificationCompat.CATEGORY_REMINDER)
        .setAutoCancel(true)
        .setContentIntent(
            PendingIntent.getActivity(
                context,
                reminder.roomId.value.hashCode(),
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        )
        .build()
    try {
        notificationManager.notify("omnia_reminder_${reminder.roomId.value}", 0, notification)
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit()
            .putBoolean(shownKey(sessionId, reminder), true)
            .apply()
    } catch (e: SecurityException) {
        Timber.w(e, "No permission to show a reminder")
    }
}

private fun wasShown(context: Context, sessionId: SessionId, reminder: OmniaReminder): Boolean {
    return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getBoolean(shownKey(sessionId, reminder), false)
}

private fun shownKey(sessionId: SessionId, reminder: OmniaReminder) = "$SHOWN_KEY_PREFIX${sessionId.value}_${reminder.roomId.value}_${reminder.at}"

private const val PREFERENCES = "omnia_reminders"
private const val REMINDERS_KEY_PREFIX = "reminders_"
private const val SHOWN_KEY_PREFIX = "shown_"
private const val CHANNEL_ID = "omnia_reminders"
private const val DAY_MS = 24 * 60 * 60 * 1000L
private const val EXTRA_SESSION_ID = "session_id"
private const val EXTRA_ROOM_ID = "room_id"
private const val EXTRA_AT = "at"
private const val EXTRA_NAME = "name"
private const val EXTRA_SNOOZE = "snooze"
