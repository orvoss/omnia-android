/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.push.impl.omnia

import android.app.Notification
import android.content.Context
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import io.element.android.libraries.architecture.bindings
import io.element.android.libraries.omnia.OmniaCallRelay
import io.element.android.libraries.omnia.OmniaDeliveryCheck
import io.element.android.libraries.omnia.OmniaRelay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Omnia: the call relay ([OmniaCallRelay]) for apps that run their calls themselves (owner, 2026-11-20: Messenger,
 * WhatsApp, Signal, Teams...). Such calls never reach the phone's call state or its call history, but the app shows a
 * call notification, which the notification listener ([OmniaDeliveryWatcher]) passes here:
 * - ringing: a call style notification (Android 12+), a full screen one in the call category, or one saying "incoming";
 * - answered: the app's ongoing call notification (call style, or a call with a running timer);
 * - missed: the ringing notification went away without one, or the app's own missed call notification.
 * The caller's name is the call style's person, else the title or text that isn't a phrase like "Incoming voice call".
 * Needs notification access (Settings → App settings → Delivery check). Calls on the phone's own calling (SIM, Teams
 * when it uses it) are [OmniaPhoneStateReceiver]'s and aren't sent twice.
 */
internal class OmniaAppCalls(private val context: Context, private val scope: CoroutineScope) {
    private class Call(val id: String, val packageName: String, val app: String, var name: String?, val ringingKey: String) {
        var ongoingKey: String? = null
        var answered = false
        var skipped = false
        val startedAt = System.currentTimeMillis()
    }

    private val lock = Any()

    /** The call going on in each app, by package. */
    private val calls = mutableMapOf<String, Call>()

    /** When each app's last missed call was sent, so its own missed call notification doesn't send it again. */
    private val missedAt = mutableMapOf<String, Long>()

    /** The missed call notifications already sent (key to its time), as apps post them again. */
    private val sentMissedNotices = mutableMapOf<String, Long>()

    /** Serialises outgoing call-state updates so "ringing", "answered" and "ended" never race out of order. */
    private val outgoing = Channel<JsonObject>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (data in outgoing) {
                val sessionStore = context.bindings<OmniaCallRelayBindings>().sessionStore()
                val session = sessionStore.getLatestSession() ?: continue
                OmniaRelay.send(session, OmniaRelay.KIND_CALL, data)
            }
        }
    }

    fun onPosted(sbn: StatusBarNotification) {
        val packageName = sbn.packageName
        if (!isCallingApp(packageName) || !OmniaCallRelay.isEnabled(context)) return
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        when (kindOf(notification, packageName)) {
            Kind.Ringing -> ringing(sbn)
            Kind.Ongoing -> ongoing(sbn)
            Kind.Missed -> missedNotice(sbn)
            null -> Unit
        }
    }

    fun onRemoved(sbn: StatusBarNotification) {
        val (call, isOngoing, isRinging) = synchronized(lock) {
            val call = calls[sbn.packageName] ?: return
            Triple(call, sbn.key == call.ongoingKey, sbn.key == call.ringingKey)
        }
        when {
            isOngoing -> finish(call, "ended")
            isRinging -> scope.launch {
                // Apps take the ringing notification away just before (or after) posting the ongoing one.
                delay(ANSWER_WAIT_MS)
                finish(call, "missed", onlyIfUnanswered = true)
            }
        }
    }

    private fun ringing(sbn: StatusBarNotification) {
        val name = callerName(sbn.notification, sbn.packageName)
        val call = synchronized(lock) {
            val current = calls[sbn.packageName]?.takeUnless {
                // One whose end omnia never saw (the app crashed, the listener restarted).
                System.currentTimeMillis() - it.startedAt > if (it.answered) STALE_ANSWERED_MS else STALE_RINGING_MS
            }
            if (current != null) {
                // The same notification again, now with the caller's name.
                if (current.ringingKey == sbn.key && current.name == null && name != null && !current.answered) {
                    current.name = name
                    if (!current.skipped) enqueueSendLocked(current, "ringing")
                }
                return
            }
            Call(UUID.randomUUID().toString(), sbn.packageName, callingAppName(context, sbn.packageName) ?: sbn.packageName, name, sbn.key)
                .also { calls[sbn.packageName] = it }
        }
        scope.launch {
            // A call on the phone's own calling also rings there: that one's sent by OmniaPhoneStateReceiver.
            delay(PHONE_STATE_WAIT_MS)
            synchronized(lock) {
                if (OmniaCallTracker.isActive(context)) call.skipped = true
                if (call.answered || call.skipped || calls[call.packageName] !== call) return@launch
                enqueueSendLocked(call, "ringing")
            }
        }
    }

    private fun ongoing(sbn: StatusBarNotification) {
        synchronized(lock) {
            val call = calls[sbn.packageName] ?: return // a call the user made, or one that rang before omnia saw it
            call.ongoingKey = sbn.key
            if (call.answered) return
            call.answered = true
            if (!call.skipped) enqueueSendLocked(call, "answered")
        }
    }

    private fun missedNotice(sbn: StatusBarNotification) {
        val notification = sbn.notification
        val now = System.currentTimeMillis()
        if (notification.`when` in 1 until now - MISSED_MAX_AGE_MS) return
        val name = callerName(notification, sbn.packageName)
        synchronized(lock) {
            if (sentMissedNotices[sbn.key] == notification.`when`) return
            sentMissedNotices[sbn.key] = notification.`when`
            if (sentMissedNotices.size > 50) sentMissedNotices.keys.firstOrNull()?.let(sentMissedNotices::remove)
            val ringing = calls[sbn.packageName]
            if (ringing != null) {
                if (name != null && ringing.name == null) ringing.name = name
                finishLocked(ringing, "missed", onlyIfUnanswered = true)
                return
            }
            if (now - (missedAt[sbn.packageName] ?: 0L) < MISSED_DEDUPE_MS) return
            if (OmniaCallTracker.isActive(context)) return
            val call = Call(UUID.randomUUID().toString(), sbn.packageName, callingAppName(context, sbn.packageName) ?: sbn.packageName, name, sbn.key)
            missedAt[sbn.packageName] = now
            enqueueSendLocked(call, "missed")
        }
    }

    private fun finish(call: Call, state: String, onlyIfUnanswered: Boolean = false) {
        synchronized(lock) { finishLocked(call, state, onlyIfUnanswered) }
    }

    private fun finishLocked(call: Call, state: String, onlyIfUnanswered: Boolean = false) {
        if (calls[call.packageName] !== call) return
        if (onlyIfUnanswered && call.answered) return
        calls.remove(call.packageName)
        if (state == "missed") missedAt[call.packageName] = System.currentTimeMillis()
        if (OmniaCallTracker.isActive(context)) call.skipped = true
        if (!call.skipped) enqueueSendLocked(call, state)
    }

    private fun enqueueSendLocked(call: Call, state: String) {
        val data = buildJsonObject {
            put("call", call.id)
            put("state", state)
            put(OmniaRelay.KEY_DEVICE_NAME, OmniaRelay.phoneName(context))
            call.name?.let { put("name", it) }
            put("app", call.app)
        }
        outgoing.trySend(data)
    }

    private enum class Kind { Ringing, Ongoing, Missed }

    private fun kindOf(notification: Notification, packageName: String): Kind? {
        val extras = notification.extras
        when (extras.getInt(EXTRA_CALL_TYPE, 0)) {
            CALL_TYPE_INCOMING, CALL_TYPE_SCREENING -> return Kind.Ringing
            CALL_TYPE_ONGOING -> return Kind.Ongoing
        }
        val words = listOfNotNull(extras.getCharSequence(Notification.EXTRA_TITLE), extras.getCharSequence(Notification.EXTRA_TEXT))
            .joinToString(" ").lowercase()
        if (notification.category == CATEGORY_MISSED_CALL) return Kind.Missed
        if (notification.category == Notification.CATEGORY_CALL) {
            val tracked = synchronized(lock) { calls[packageName] }
            return when {
                extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) -> Kind.Ongoing
                ONGOING_WORDS.any { it in words } -> Kind.Ongoing
                "missed" in words -> Kind.Missed
                notification.fullScreenIntent != null || "incoming" in words -> Kind.Ringing
                // Another call notification while one rings, or the ringing one turned into a plain one: answered.
                tracked != null -> Kind.Ongoing
                else -> null // e.g. a call the user is making
            }
        }
        // Apps that post their missed calls as plain notifications.
        val isMessage = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification) != null
        if ((packageName in KNOWN_CALLING_APPS || packageName in OmniaDeliveryCheck.networkOfPackage) && !isMessage && "missed" in words && "call" in words) return Kind.Missed
        return null
    }

    /** Any app's call notifications count, but not the phone's own (its calls are OmniaPhoneStateReceiver's) or omnia's. */
    private fun isCallingApp(packageName: String): Boolean = packageName != context.packageName && packageName !in TELEPHONY_PACKAGES

    /** The caller's name: the call style's person, else the title or text that isn't a phrase about the call. */
    private fun callerName(notification: Notification, packageName: String): String? {
        val extras = notification.extras
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            @Suppress("DEPRECATION")
            (extras.getParcelable(EXTRA_CALL_PERSON) as? android.app.Person)?.name?.toString()?.cleanName()?.let { return it }
        }
        val appName = callingAppName(context, packageName)?.lowercase()
        val texts = listOfNotNull(extras.getCharSequence(Notification.EXTRA_TITLE), extras.getCharSequence(Notification.EXTRA_TEXT))
            .mapNotNull { it.toString().cleanName() }
        texts.firstOrNull { text ->
            val lower = text.lowercase()
            lower != appName && GENERIC_WORDS.none { it in lower } && !lower.first().isDigit()
        }?.let { return it }
        // "Missed call from Jane"
        return texts.firstNotNullOfOrNull { FROM.find(it)?.groupValues?.get(1)?.cleanName() }
    }

    private fun String.cleanName(): String? = trim().trim('‎', '‏', '⁨', '⁩').take(80).takeIf { it.isNotBlank() }

    private companion object {
        // Notification.EXTRA_CALL_TYPE / EXTRA_CALL_PERSON and their values (Android 12), and CATEGORY_MISSED_CALL (11).
        const val EXTRA_CALL_TYPE = "android.callType"
        const val EXTRA_CALL_PERSON = "android.callPerson"
        const val CALL_TYPE_INCOMING = 1
        const val CALL_TYPE_ONGOING = 2
        const val CALL_TYPE_SCREENING = 3
        const val CATEGORY_MISSED_CALL = "missed_call"

        const val PHONE_STATE_WAIT_MS = 1_500L
        const val ANSWER_WAIT_MS = 2_500L
        const val MISSED_DEDUPE_MS = 2 * 60 * 1000L
        const val MISSED_MAX_AGE_MS = 15 * 60 * 1000L
        const val STALE_RINGING_MS = 5 * 60 * 1000L
        const val STALE_ANSWERED_MS = 12 * 60 * 60 * 1000L

        val ONGOING_WORDS = listOf("ongoing", "in call", "on call", "call in progress", "tap to return")
        val GENERIC_WORDS = listOf("call", "incoming", "missed", "ringing", "calling", "video", "audio", "voice")
        val FROM = Regex("""\bfrom\s+(.+)$""", RegexOption.IGNORE_CASE)
    }
}
