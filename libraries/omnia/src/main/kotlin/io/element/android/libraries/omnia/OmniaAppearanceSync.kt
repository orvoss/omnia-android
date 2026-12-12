/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import io.element.android.libraries.designsystem.theme.OmniaAppearance
import io.element.android.libraries.designsystem.theme.OmniaAppearanceSettings
import io.element.android.libraries.designsystem.theme.OmniaMode
import io.element.android.libraries.designsystem.theme.OmniaVsCodeColors
import io.element.android.libraries.di.SessionScope
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.matrix.api.MatrixClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import timber.log.Timber

/**
 * Omnia: syncs the colours and chat style (Settings → Colours and chat style) between the account's devices, through
 * account data `app.omnia.appearance` (`{"accent": "#AARRGGBB", "my_bubble", "other_bubble",
 * "dark_background", "light_background", "show_message_times": false, "theme": {...}, "mode": "dark", "changed_at": <ms>}`; a missing
 * colour is omnia's default; `theme` is the selected VS Code theme, [OmniaVsCodeColors.toJson]'s format). The newest
 * change wins: [refresh] (every 30 s, from `OmniaLiveSync`) takes the account's if it's newer than this phone's, or
 * uploads this phone's if it's newer.
 */
interface OmniaAppearanceSync {
    suspend fun refresh()
}

@SingleIn(SessionScope::class)
@ContributesBinding(SessionScope::class)
class AccountDataOmniaAppearanceSync(
    private val client: MatrixClient,
    @ApplicationContext private val context: Context,
) : OmniaAppearanceSync {
    private val mutex = Mutex()

    override suspend fun refresh(): Unit = mutex.withLock {
        OmniaAppearance.load(context)
        val content = client.getServerOmniaAccountData(EVENT_TYPE)
            .recoverCatching { client.getAccountData(EVENT_TYPE).getOrThrow() }
            .getOrElse {
                Timber.w(it, "Could not read omnia's synced appearance")
                return@withLock
            }
        val remote = content?.let(::parse)
        val localChangedAt = OmniaAppearance.changedAt(context)
        when {
            // A device that doesn't sync light or dark yet leaves it out: keep this phone's.
            remote != null && remote.second > localChangedAt -> OmniaAppearance.save(
                context,
                remote.first.copy(mode = remote.first.mode ?: OmniaAppearance.current.mode),
                changedAt = remote.second,
                fromRemote = true,
            )
            localChangedAt > (remote?.second ?: 0) -> client.setOmniaAccountData(EVENT_TYPE, serialize(OmniaAppearance.current, localChangedAt), SHAPE)
                .onFailure { Timber.w(it, "Could not sync omnia's appearance") }
        }
    }

    companion object {
        val EVENT_TYPE: String get() = OmniaNamespace.type("appearance")

        /** What this app writes: anything else in the stored event is kept. */
        internal val SHAPE = OmniaJsonShape.Obj(
            "accent",
            "my_bubble",
            "other_bubble",
            "dark_background",
            "light_background",
            "show_message_times",
            "theme",
            "mode",
            "changed_at"
        )

        internal fun parse(content: String): Pair<OmniaAppearanceSettings, Long>? = runCatching {
            val json = Json.parseToJsonElement(content).jsonObject
            fun color(key: String) = json.string(key)?.let(::parseColor)
            val settings = OmniaAppearanceSettings(
                accent = color("accent"),
                myBubble = color("my_bubble"),
                otherBubble = color("other_bubble"),
                darkBackground = color("dark_background"),
                lightBackground = color("light_background"),
                showMessageTimes = json["show_message_times"]?.jsonPrimitive?.booleanOrNull ?: false,
                theme = (json["theme"] as? JsonObject)?.let(OmniaVsCodeColors::fromJsonObject),
                mode = json.string("mode")?.takeIf { it in setOf(OmniaMode.SYSTEM, OmniaMode.LIGHT, OmniaMode.DARK) },
            )
            settings to (json["changed_at"]?.jsonPrimitive?.longOrNull ?: 0L)
        }.getOrNull()

        internal fun serialize(settings: OmniaAppearanceSettings, changedAt: Long): String = buildJsonObject {
            settings.accent?.let { put("accent", formatColor(it)) }
            settings.myBubble?.let { put("my_bubble", formatColor(it)) }
            settings.otherBubble?.let { put("other_bubble", formatColor(it)) }
            settings.darkBackground?.let { put("dark_background", formatColor(it)) }
            settings.lightBackground?.let { put("light_background", formatColor(it)) }
            put("show_message_times", settings.showMessageTimes)
            settings.theme?.let { put("theme", it.toJsonObject()) }
            settings.mode?.let { put("mode", it) }
            put("changed_at", changedAt)
        }.toString()

        private fun JsonObject.string(key: String) = runCatching { this[key]?.jsonPrimitive?.contentOrNull }.getOrNull()

        private fun formatColor(color: Color) = "#%08X".format(color.toArgb())

        private fun parseColor(text: String): Color? = text.removePrefix("#").takeIf { it.length == 8 }
            ?.toLongOrNull(16)
            ?.let { Color(it.toInt()) }
    }
}
