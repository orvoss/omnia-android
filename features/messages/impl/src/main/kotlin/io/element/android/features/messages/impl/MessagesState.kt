/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl

import io.element.android.features.messages.api.timeline.voicemessages.composer.VoiceMessageComposerState
import io.element.android.features.messages.impl.actionlist.ActionListState
import io.element.android.features.messages.impl.crypto.identity.IdentityChangeState
import io.element.android.features.messages.impl.link.LinkState
import io.element.android.features.messages.impl.messagecomposer.MessageComposerState
import io.element.android.features.messages.impl.omnia.OmniaChatSearchState
import io.element.android.features.messages.impl.omnia.OmniaChatThemeState
import io.element.android.features.messages.impl.omnia.OmniaGifPickerState
import io.element.android.features.messages.impl.omnia.OmniaLinkedChatState
import io.element.android.features.messages.impl.omnia.OmniaMessageSelectionState
import io.element.android.features.messages.impl.omnia.OmniaPersonChatTab
import io.element.android.features.messages.impl.omnia.OmniaReelsState
import io.element.android.features.messages.impl.omnia.OmniaSendLaterState
import io.element.android.features.messages.impl.omnia.OmniaSendViaState
import io.element.android.features.messages.impl.omnia.OmniaTelegramButtonsState
import io.element.android.features.messages.impl.omnia.OmniaTopMessagesState
import io.element.android.features.messages.impl.omnia.OmniaTranslationState
import io.element.android.features.messages.impl.pinned.banner.PinnedMessagesBannerState
import io.element.android.features.messages.impl.timeline.TimelineState
import io.element.android.features.messages.impl.timeline.components.customreaction.CustomReactionState
import io.element.android.features.messages.impl.timeline.components.reactionsummary.ReactionSummaryState
import io.element.android.features.messages.impl.timeline.components.receipt.bottomsheet.ReadReceiptBottomSheetState
import io.element.android.features.messages.impl.timeline.isSelectionModeActive
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.protection.TimelineProtectionState
import io.element.android.features.roomcall.api.RoomCallState
import io.element.android.features.roommembermoderation.api.RoomMemberModerationState
import io.element.android.libraries.architecture.AsyncAction
import io.element.android.libraries.architecture.AsyncData
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.encryption.identity.IdentityState
import io.element.android.libraries.matrix.api.room.tombstone.SuccessorRoom
import io.element.android.libraries.matrix.api.user.DisplayedStatus
import io.element.android.libraries.omnia.OmniaChatFeatures
import io.element.android.libraries.omnia.OmniaLinkPreviews
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaTelegramResolvedLink
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

data class MessagesState(
    val roomId: RoomId,
    val roomName: String?,
    val roomAvatar: AvatarData,
    val heroes: ImmutableList<AvatarData>,
    val userEventPermissions: UserEventPermissions,
    val composerState: MessageComposerState,
    val voiceMessageComposerState: VoiceMessageComposerState,
    val timelineState: TimelineState,
    val timelineProtectionState: TimelineProtectionState,
    val identityChangeState: IdentityChangeState,
    val linkState: LinkState,
    val actionListState: ActionListState,
    val customReactionState: CustomReactionState,
    val reactionSummaryState: ReactionSummaryState,
    val readReceiptBottomSheetState: ReadReceiptBottomSheetState,
    val snackbarMessage: SnackbarMessage?,
    val inviteProgress: AsyncData<Unit>,
    val showReinvitePrompt: Boolean,
    val enableTextFormatting: Boolean,
    val roomCallState: RoomCallState,
    val appName: String,
    val pinnedMessagesBannerState: PinnedMessagesBannerState,
    val dmUserVerificationState: IdentityState?,
    val dmUserStatus: DisplayedStatus?,
    val roomMemberModerationState: RoomMemberModerationState,
    /** Type of "shared history" icon to show in the top bar. */
    val topBarSharedHistoryIcon: SharedHistoryIcon,
    val successorRoom: SuccessorRoom?,
    val threads: Threads,
    val showLiveLocationShareBanner: Boolean,
    val redactEventAction: AsyncAction<Unit>,
    val eventSink: (MessagesEvent) -> Unit,
    // Omnia: the network picker of a merged chat.
    val omniaSendVia: OmniaSendViaState? = null,
    val omniaSendLater: OmniaSendLaterState? = null,
    val omniaTranslation: OmniaTranslationState? = null,
    val omniaTopMessages: OmniaTopMessagesState? = null,
    // Omnia: search inside the chat; `omniaChatSearch.eventSink(OmniaChatSearchEvent.Open)` opens it.
    val omniaChatSearch: OmniaChatSearchState? = null,
    // Omnia: what the chat's network supports (null: no limits known).
    val omniaChatFeatures: OmniaChatFeatures? = null,
    // Omnia: the Telegram link of a message ("Too large file" notices open it in Telegram).
    val omniaTelegramLinkOf: suspend (TimelineItem.Event) -> String? = { null },
    // Omnia: where a Telegram link (t.me...) leads in omnia, when its chat is bridged.
    // Omnia: the chat's networks, shown in the header.
    val omniaNetworks: ImmutableList<OmniaNetwork> = persistentListOf(),
    val omniaResolveTelegramLink: suspend (String) -> OmniaTelegramResolvedLink? = { null },
    // Omnia: the WhatsApp link of a message's chat (a DM's wa.me link; null for a group). WhatsApp polls open it.
    val omniaWhatsAppLinkOf: suspend (TimelineItem.Event) -> String? = { null },
    // Omnia: a matrix: link to a message (in a merged chat, in its own network's room), for "Make task".
    val omniaMessageLinkOf: (TimelineItem.Event) -> String? = { null },
    // Omnia: the m.me link of a message's Messenger DM (null otherwise). A Messenger or Instagram call opens it.
    val omniaMessengerLinkOf: suspend (TimelineItem.Event) -> String? = { null },
    // Omnia: Telegram bots' buttons under their messages.
    val omniaTelegramButtons: OmniaTelegramButtonsState? = null,
    /** A Telegram channel's discussion group, or a discussion group's channel. */
    val omniaLinkedChat: OmniaLinkedChatState? = null,
    // Omnia: Instagram reels being fetched as videos.
    val omniaReels: OmniaReelsState? = null,
    // Omnia: where link preview cards ask the server.
    val omniaLinkPreviews: OmniaLinkPreviews? = null,
    // Omnia: reports a message as an ad, hiding it and messages like it (or with one of the links).
    val omniaReportAd: (TimelineItem.Event, links: List<String>) -> Unit = { _, _ -> },
    // Omnia: the chat's theme (Google Messages' chat themes), from the ⋮ menu.
    val omniaChatTheme: OmniaChatThemeState? = null,
    // Omnia: the general selection (copy, forward, delete), null while the timeline isn't in it.
    val omniaMessageSelection: OmniaMessageSelectionState? = null,
    // Omnia: KLIPY GIF picker in the + menu.
    val omniaGifPicker: OmniaGifPickerState? = null,
    // Omnia: per-person network tabs in the chat header when the person has two or more chats.
    val omniaPersonNetworkTabs: ImmutableList<OmniaPersonChatTab> = persistentListOf(),
) {
    val isTombstoned = successorRoom != null

    data class Threads(
        val hasThreads: Boolean,
        val hasUnreadThreads: Boolean,
    )

    /** The user asked to remove [eventId] and has to confirm, optionally giving a reason. */
    data class ConfirmingRedaction(
        val eventId: EventId,
    ) : AsyncAction.Confirming
}

/** Whether the pinned messages banner should be shown. Selection mode takes over the screen, so no banner competes with it. */
val MessagesState.showPinnedMessagesBanner: Boolean
    get() = pinnedMessagesBannerState is PinnedMessagesBannerState.Visible && !timelineState.isSelectionModeActive

/** Type of "shared history" icon to show in the top bar. */
enum class SharedHistoryIcon {
    /** Show no icon at all. */
    NONE,

    /** history_visibility: shared. */
    SHARED,

    /** history_visibility: world_readable. */
    WORLD_READABLE
}
