/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.UserId
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import io.element.android.libraries.omnia.R as OmniaR

/** WhatsApp's green, for a status not seen yet. */
internal val OmniaStoryUnseenColor = Color(0xFF25D366)

private val storyAvatarSize = 56.dp
private val storyItemWidth = 76.dp

/** Omnia: the WhatsApp space's status circles, above its chats ([OmniaStoriesState]). Nothing when there are none. */
@Composable
fun OmniaStoriesRow(
    state: OmniaStoriesState,
    onOpenChat: (RoomListRoomSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.people.isEmpty()) return
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        itemsIndexed(state.people, key = { _, person -> person.userId.value }) { index, person ->
            OmniaStoryCircle(person = person, onClick = { state.eventSink(OmniaStoriesEvent.Open(index)) })
        }
    }
    state.viewing?.let { start ->
        OmniaStoryViewer(
            state = state,
            startPerson = start,
            onOpenChat = state.statusRoom?.let { room ->
                {
                    state.eventSink(OmniaStoriesEvent.Close)
                    onOpenChat(room)
                }
            },
        )
    }
}

@Composable
private fun OmniaStoryCircle(person: OmniaStoryPerson, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(storyItemWidth)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(storyAvatarSize + 10.dp)) {
            OmniaStoryRing(
                seen = person.stories.map { it.seen },
                seenColor = ElementTheme.colors.iconQuaternary,
                modifier = Modifier.matchParentSize(),
            )
            Avatar(
                avatarData = AvatarData(person.userId.value, person.name, person.avatarUrl, AvatarSize.RoomListItem),
                avatarType = AvatarType.User,
                forcedAvatarSize = storyAvatarSize,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (person.isOwn) stringResource(OmniaR.string.omnia_stories_mine) else person.name,
            style = ElementTheme.typography.fontBodySmRegular,
            color = if (person.allSeen) ElementTheme.colors.textSecondary else ElementTheme.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
    }
}

/** WhatsApp's ring: one arc per status, green until seen, with small gaps between them. */
@Composable
internal fun OmniaStoryRing(seen: List<Boolean>, seenColor: Color, modifier: Modifier = Modifier, width: Dp = 2.5.dp) {
    Canvas(modifier = modifier) {
        val stroke = width.toPx()
        val count = seen.size.coerceAtLeast(1)
        val gap = if (count > 1) 6f else 0f
        val sweep = 360f / count - gap
        val inset = stroke / 2
        seen.forEachIndexed { index, isSeen ->
            drawArc(
                color = if (isSeen) seenColor else OmniaStoryUnseenColor,
                startAngle = -90f + index * (sweep + gap) + gap / 2,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(inset, inset),
                size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = if (isSeen) stroke * 0.7f else stroke),
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaStoriesRowPreview() = ElementPreview {
    fun story(id: Int, seen: Boolean) = OmniaStory(EventId("\$e$id"), id.toLong(), OmniaStoryContent.Text("Hi"), null, seen)
    fun person(name: String, isOwn: Boolean = false, vararg seen: Boolean) = OmniaStoryPerson(
        userId = UserId("@whatsapp_${name.lowercase().replace(" ", "")}:server"),
        name = name,
        avatarUrl = null,
        isOwn = isOwn,
        stories = seen.mapIndexed { i, s -> story(i, s) }.toImmutableList(),
    )
    OmniaStoriesRow(
        state = OmniaStoriesState.None.copy(
            people = persistentListOf(
                person("Me", true, false),
                person("Alice", false, false, false, true),
                person("Bob", false, false),
                person("Charlotte Longname", false, true, true),
            ),
        ),
        onOpenChat = {},
    )
}
