/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.actionlist

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.messages.impl.UserEventPermissions
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.features.messages.impl.actionlist.model.TimelineItemActionComparator
import io.element.android.features.messages.impl.actionlist.model.TimelineItemActionPostProcessor
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailure
import io.element.android.features.messages.impl.crypto.sendfailure.VerifiedUserSendFailureFactory
import io.element.android.features.messages.impl.omnia.omniaCanBeSelected
import io.element.android.features.messages.impl.omnia.omniaCanReportAd
import io.element.android.features.messages.impl.omnia.omniaTaskTextOf
import io.element.android.features.messages.impl.omnia.omniaTranslatableText
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.TimelineItemThreadInfo
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemAttachmentsContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEncryptedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemEventContentWithAttachment
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemGalleryContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLegacyCallInviteContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemLocationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemPollContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRedactedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemRtcNotificationContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemStateContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemUnknownContent
import io.element.android.features.messages.impl.timeline.model.event.canBeCopied
import io.element.android.features.messages.impl.timeline.model.event.canBeForwarded
import io.element.android.features.messages.impl.timeline.model.event.canReact
import io.element.android.features.messages.impl.timeline.model.event.captionOrNull
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.dateformatter.api.DateFormatter
import io.element.android.libraries.dateformatter.api.DateFormatterMode
import io.element.android.libraries.di.RoomScope
import io.element.android.libraries.emoji.api.recentemojis.GetRecentEmojis
import io.element.android.libraries.featureflag.api.FeatureFlagService
import io.element.android.libraries.featureflag.api.FeatureFlags
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.room.BaseRoom
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.omnia.OmniaChatFeatures
import io.element.android.libraries.omnia.OmniaChatFeaturesProvider
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaReactionFavouritesProvider
import io.element.android.libraries.omnia.OmniaTranslations
import io.element.android.libraries.omnia.messageRoomId
import io.element.android.libraries.preferences.api.store.AppPreferencesStore
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

interface ActionListPresenter : Presenter<ActionListState> {
    interface Factory {
        fun create(
            postProcessor: TimelineItemActionPostProcessor,
            timelineMode: Timeline.Mode,
        ): ActionListPresenter
    }
}

@AssistedInject
class DefaultActionListPresenter(
    @Assisted
    private val postProcessor: TimelineItemActionPostProcessor,
    @Assisted
    private val timelineMode: Timeline.Mode,
    private val appPreferencesStore: AppPreferencesStore,
    private val room: BaseRoom,
    private val userSendFailureFactory: VerifiedUserSendFailureFactory,
    private val dateFormatter: DateFormatter,
    private val featureFlagService: FeatureFlagService,
    private val getRecentEmojis: GetRecentEmojis,
    // Omnia: what the message's network supports.
    private val omniaChatFeatures: OmniaChatFeaturesProvider,
    // Omnia: "Translate" for one message.
    private val omniaTranslations: OmniaTranslations,
    // Omnia: the reactions shown first.
    private val omniaReactionFavourites: OmniaReactionFavouritesProvider,
) : ActionListPresenter {
    @AssistedFactory
    @ContributesBinding(RoomScope::class)
    interface Factory : ActionListPresenter.Factory {
        override fun create(
            postProcessor: TimelineItemActionPostProcessor,
            timelineMode: Timeline.Mode,
        ): DefaultActionListPresenter
    }

    private val comparator = TimelineItemActionComparator()

    // Not in the pinned messages list, which shows no translations.
    private fun omniaTranslateAction(item: TimelineItem.Event): TimelineItemAction? =
        if (timelineMode == Timeline.Mode.PinnedEvents) null else omniaTranslateActionFor(omniaTranslations, item)

    // "Open in Telegram" for a Telegram message (single menu entry per message; not in the pinned messages list).
    private fun omniaOpenInTelegramAction(item: TimelineItem.Event): TimelineItemAction? =
        TimelineItemAction.OmniaOpenInTelegram.takeIf {
            if (timelineMode == Timeline.Mode.PinnedEvents || item.eventId == null) return@takeIf false
            if (OmniaNetwork.ofUser(item.senderId) == OmniaNetwork.Telegram) return@takeIf true
            if (!item.isMine) return@takeIf false
            val info = room.roomInfoFlow.value
            OmniaNetwork.ofRoom(info.creators, info.heroes.map { h -> h.userId }) == OmniaNetwork.Telegram
        }

    // "Make task" for a message with text (not in the pinned messages list, whose view doesn't handle it).
    private fun omniaMakeTaskAction(item: TimelineItem.Event): TimelineItemAction? =
        TimelineItemAction.OmniaMakeTask.takeIf { timelineMode != Timeline.Mode.PinnedEvents && omniaTaskTextOf(item) != null }

    // "Report as ad" (not in the pinned messages list, whose view doesn't handle it).
    private fun omniaReportAdAction(item: TimelineItem.Event): TimelineItemAction? =
        TimelineItemAction.OmniaReportAd.takeIf { timelineMode != Timeline.Mode.PinnedEvents && omniaCanReportAd(item) }

    // "Select" starts selecting messages (not in the pinned messages list, which has no selection mode).
    private fun omniaSelectAction(item: TimelineItem.Event): TimelineItemAction? =
        TimelineItemAction.OmniaSelect.takeIf { timelineMode != Timeline.Mode.PinnedEvents && item.omniaCanBeSelected() && !item.omniaDeleted }

    private val suggestedEmojis = persistentListOf("👍️", "👎️", "🔥", "❤️", "👏")

    @Composable
    override fun present(): ActionListState {
        val localCoroutineScope = rememberCoroutineScope()

        val target: MutableState<ActionListState.Target> = remember {
            mutableStateOf(ActionListState.Target.None)
        }

        val isDeveloperModeEnabled by remember {
            appPreferencesStore.isDeveloperModeEnabledFlow()
        }.collectAsState(initial = false)
        val pinnedEventIds by remember {
            room.roomInfoFlow.map { it.pinnedEventIds }
        }.collectAsState(initial = persistentListOf())

        val isThreadsEnabled = featureFlagService.isFeatureEnabledFlow(FeatureFlags.Threads).collectAsState(false)

        fun handleEvent(event: ActionListEvent) {
            when (event) {
                ActionListEvent.Clear -> target.value = ActionListState.Target.None
                is ActionListEvent.ComputeForMessage -> localCoroutineScope.computeForMessage(
                    timelineItem = event.event,
                    usersEventPermissions = event.userEventPermissions,
                    isDeveloperModeEnabled = isDeveloperModeEnabled,
                    pinnedEventIds = pinnedEventIds,
                    target = target,
                    isThreadsEnabled = isThreadsEnabled.value,
                )
                is ActionListEvent.OmniaSetFavouriteReactions -> {
                    val emojis = event.emojis.distinct().toImmutableList()
                    (target.value as? ActionListState.Target.Success)?.takeIf { it.omniaFavourites != null }?.let {
                        target.value = it.copy(recentEmojis = emojis, omniaFavourites = emojis)
                    }
                    localCoroutineScope.launch { omniaReactionFavourites.set(emojis) }
                }
            }
        }

        return ActionListState(
            target = target.value,
            eventSink = ::handleEvent,
        )
    }

    private fun CoroutineScope.computeForMessage(
        timelineItem: TimelineItem.Event,
        usersEventPermissions: UserEventPermissions,
        isDeveloperModeEnabled: Boolean,
        pinnedEventIds: ImmutableList<EventId>,
        target: MutableState<ActionListState.Target>,
        isThreadsEnabled: Boolean,
    ) = launch {
        target.value = ActionListState.Target.Loading(timelineItem)

        // Omnia: leave out what the message's network can't do (edits, unsend, threads, reactions...).
        omniaChatFeatures.refresh()
        omniaReactionFavourites.refresh()
        val favourites = omniaReactionFavourites.favourites()?.toImmutableList()
        val features = omniaChatFeatures.featuresOf(messageRoomId(room, timelineItem.eventOrTransactionId))

        val actions = buildActions(
            timelineItem = timelineItem,
            usersEventPermissions = usersEventPermissions,
            isDeveloperModeEnabled = isDeveloperModeEnabled,
            isEventPinned = pinnedEventIds.contains(timelineItem.eventId),
            isThreadsEnabled = isThreadsEnabled,
        ).omniaSupported(features, timelineItem)
            .let { actions ->
                (actions + omniaTranslateAction(timelineItem) + omniaOpenInTelegramAction(timelineItem) + omniaMakeTaskAction(timelineItem) +
                    omniaReportAdAction(timelineItem) +
                    omniaSelectAction(timelineItem))
                    .filterNotNull()
                    .sortedWith(comparator)
            }

        val verifiedUserSendFailure = userSendFailureFactory.create(timelineItem.localSendState)
        val displayEmojiReactions = usersEventPermissions.canSendReaction && timelineItem.content.canReact() && features?.canReact != false &&
            !timelineItem.omniaDeleted

        if (actions.isNotEmpty() || displayEmojiReactions || verifiedUserSendFailure != VerifiedUserSendFailure.None) {
            val recentEmojis = getRecentEmojis().getOrNull()?.toImmutableList() ?: persistentListOf()
            target.value = ActionListState.Target.Success(
                event = timelineItem,
                sentTimeFull = dateFormatter.format(
                    timelineItem.sentTimeMillis,
                    DateFormatterMode.Full,
                    useRelative = true,
                ),
                displayEmojiReactions = displayEmojiReactions,
                verifiedUserSendFailure = verifiedUserSendFailure,
                actions = actions.toImmutableList(),
                // Merge suggested and recent emojis, removing duplicates and returning at most 100
                // Omnia: or the user's favourites, or only the reactions the network takes, if it limits them.
                recentEmojis = features?.allowedReactions?.toImmutableList() ?: favourites ?: (suggestedEmojis + recentEmojis).distinct()
                    .take(100)
                    .toImmutableList(),
                omniaOnlyListedReactions = features?.allowedReactions != null,
                omniaFavourites = favourites.takeIf { features?.allowedReactions == null },
            )
        } else {
            target.value = ActionListState.Target.None
        }
    }

    private fun buildActions(
        timelineItem: TimelineItem.Event,
        usersEventPermissions: UserEventPermissions,
        isDeveloperModeEnabled: Boolean,
        isEventPinned: Boolean,
        isThreadsEnabled: Boolean,
    ): List<TimelineItemAction> {
        val canRedact = canRedactEvent(timelineItem, usersEventPermissions)
        val actions = buildSet {
            if (timelineItem.canBeRepliedTo && usersEventPermissions.canSendMessage) {
                if (isThreadsEnabled && timelineMode !is Timeline.Mode.Thread && timelineItem.isRemote) {
                    // If threads are enabled, we can reply in thread if the item is remote
                    add(TimelineItemAction.ReplyInThread)
                    add(TimelineItemAction.Reply)
                } else {
                    if (!isThreadsEnabled && timelineItem.threadInfo is TimelineItemThreadInfo.ThreadResponse) {
                        // If threads are not enabled, we can reply in a thread if the item is already in the thread
                        add(TimelineItemAction.ReplyInThread)
                    } else {
                        // Otherwise, we can only reply in the room
                        add(TimelineItemAction.Reply)
                    }
                }
            }
            if (timelineItem.isRemote && timelineItem.content.canBeForwarded()) {
                add(TimelineItemAction.Forward)
            }
            if (timelineItem.isEditable && usersEventPermissions.canSendMessage) {
                if (timelineItem.content is TimelineItemEventContentWithAttachment ||
                    timelineItem.content is TimelineItemGalleryContent ||
                    timelineItem.content is TimelineItemAttachmentsContent) {
                    // Caption
                    val caption = timelineItem.content.captionOrNull()
                    if (caption == null) {
                        add(TimelineItemAction.AddCaption)
                    } else {
                        add(TimelineItemAction.EditCaption)
                        add(TimelineItemAction.RemoveCaption)
                    }
                } else if (timelineItem.content is TimelineItemPollContent) {
                    add(TimelineItemAction.EditPoll)
                } else {
                    add(TimelineItemAction.Edit)
                }
            }
            if (canRedact && timelineItem.content is TimelineItemPollContent && !timelineItem.content.isEnded) {
                add(TimelineItemAction.EndPoll)
            }
            val canPinUnpin = usersEventPermissions.canPinUnpin && timelineItem.isRemote
            if (canPinUnpin) {
                if (isEventPinned) {
                    add(TimelineItemAction.Unpin)
                } else {
                    add(TimelineItemAction.Pin)
                }
            }
            if (timelineItem.content.canBeCopied()) {
                add(TimelineItemAction.CopyText)
            } else if (timelineItem.content.captionOrNull().isNullOrBlank().not()) {
                add(TimelineItemAction.CopyCaption)
            }
            if (timelineItem.isRemote) {
                add(TimelineItemAction.CopyLink)
            }
            if (isDeveloperModeEnabled) {
                add(TimelineItemAction.ViewSource)
            }
            // Omnia: a report goes to omnia's own single-user server, which means nothing for a bridged person's message.
            if (!timelineItem.isMine && OmniaNetwork.ofUser(timelineItem.senderId) == null && !OmniaNetwork.isBridgeBot(timelineItem.senderId)) {
                add(TimelineItemAction.ReportContent)
            }
            if (canRedact) {
                add(TimelineItemAction.Redact)
            }
        }
            .postFilter(timelineItem.content)
            .omniaForDeleted(timelineItem)
            .sortedWith(comparator)
        return postProcessor.process(actions)
    }
}

/** Whether the user may remove [item] (before the message's content and network are taken into account). */
internal fun canRedactEvent(item: TimelineItem.Event, permissions: UserEventPermissions): Boolean =
    item.isMine && permissions.canRedactOwn || !item.isMine && permissions.canRedactOther

/**
 * Omnia: whether "Remove" is in the menu of [item], for removing several messages at once: the same rules as the menu's
 * (permissions, the content filters and the network's limits).
 */
internal fun omniaCanRemove(item: TimelineItem.Event, permissions: UserEventPermissions, features: OmniaChatFeatures?): Boolean {
    if (item.eventId == null || !canRedactEvent(item, permissions)) return false
    return listOf(TimelineItemAction.Redact)
        .postFilter(item.content)
        .omniaForDeleted(item)
        .toList()
        .omniaSupported(features, item)
        .isNotEmpty()
}

/** Omnia: "Translate" (or "Show original" once translated) for a text message, or a file's or album's caption. */
private fun omniaTranslateActionFor(
    translations: OmniaTranslations,
    item: TimelineItem.Event,
): TimelineItemAction? {
    if (!translations.offersMessageTranslation) return null
    val body = item.content.omniaTranslatableText() ?: return null
    return if (body in translations.translatedMessages.value) TimelineItemAction.OmniaShowOriginal else TimelineItemAction.OmniaTranslate
}

/** Omnia: without the actions the message's network doesn't support (no limits when [features] is null). */
private fun List<TimelineItemAction>.omniaSupported(features: OmniaChatFeatures?, item: TimelineItem.Event): List<TimelineItemAction> {
    if (features == null) return this
    return filter { action ->
        when (action) {
            TimelineItemAction.Edit,
            TimelineItemAction.EditCaption,
            TimelineItemAction.AddCaption,
            TimelineItemAction.RemoveCaption,
            TimelineItemAction.EditPoll -> features.canEdit(item.sentTimeMillis)
            TimelineItemAction.Redact -> features.canDelete(item.sentTimeMillis)
            TimelineItemAction.Reply -> features.canReply
            TimelineItemAction.ReplyInThread -> features.canThread
            TimelineItemAction.EndPoll -> features.canPoll
            else -> true
        }
    }
}

/** Omnia: a deleted message shown from the phone's copy can only be copied (or its source viewed, or unpinned). */
private fun Iterable<TimelineItemAction>.omniaForDeleted(item: TimelineItem.Event): Iterable<TimelineItemAction> {
    if (!item.omniaDeleted) return this
    return filter {
        it == TimelineItemAction.CopyText || it == TimelineItemAction.CopyCaption || it == TimelineItemAction.ViewSource || it == TimelineItemAction.Unpin
    }
}

/**
 * Post filter the actions based on the content of the event.
 */
private fun Iterable<TimelineItemAction>.postFilter(content: TimelineItemEventContent): Iterable<TimelineItemAction> {
    return filter { action ->
        when (content) {
            is TimelineItemRtcNotificationContent,
            is TimelineItemLegacyCallInviteContent,
            is TimelineItemStateContent -> action == TimelineItemAction.ViewSource
            is TimelineItemRedactedContent -> {
                action == TimelineItemAction.ViewSource || action == TimelineItemAction.Unpin
            }
            is TimelineItemTextBasedContent,
            is TimelineItemEventContentWithAttachment,
            is TimelineItemAttachmentsContent,
            is TimelineItemGalleryContent,
            is TimelineItemEncryptedContent,
            is TimelineItemLocationContent,
            is TimelineItemPollContent,
            TimelineItemUnknownContent -> true
        }
    }
}
