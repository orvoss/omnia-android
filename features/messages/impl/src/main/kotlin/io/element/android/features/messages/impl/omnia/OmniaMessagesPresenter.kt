/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import dev.zacsweers.metro.Inject
import io.element.android.features.messages.impl.MessagesState
import io.element.android.features.messages.impl.actionlist.model.TimelineItemAction
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.libraries.core.coroutine.CoroutineDispatchers
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarDispatcher
import io.element.android.libraries.designsystem.utils.snackbar.SnackbarMessage
import io.element.android.libraries.di.annotations.SessionCoroutineScope
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.room.JoinedRoom
import io.element.android.libraries.omnia.OmniaBridgeLogins
import io.element.android.libraries.omnia.OmniaChatFeatures
import io.element.android.libraries.omnia.OmniaChatFeaturesProvider
import io.element.android.libraries.omnia.OmniaChatSearchLauncher
import io.element.android.libraries.omnia.OmniaChatThemes
import io.element.android.libraries.omnia.OmniaContacts
import io.element.android.libraries.omnia.OmniaFolders
import io.element.android.libraries.omnia.OmniaHidden
import io.element.android.libraries.omnia.OmniaLinkPreviews
import io.element.android.libraries.omnia.OmniaMergedChats
import io.element.android.libraries.omnia.OmniaMessageScheduler
import io.element.android.libraries.omnia.OmniaMetaChats
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaReportedAds
import io.element.android.libraries.omnia.OmniaRoomIndex
import io.element.android.libraries.omnia.OmniaServerSearch
import io.element.android.libraries.omnia.OmniaTelegramExtras
import io.element.android.libraries.omnia.OmniaTelegramReactions
import io.element.android.libraries.omnia.OmniaTelegramResolvedLink
import io.element.android.libraries.omnia.OmniaTranslations
import io.element.android.libraries.omnia.OmniaWhatsApp
import io.element.android.libraries.omnia.asMergedTimeline
import io.element.android.libraries.omnia.messageRoomId
import io.element.android.libraries.omnia.omniaChatMessageSearch
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber
import io.element.android.libraries.omnia.R as OmniaR

/** What omnia adds to a chat screen, put into [MessagesState] by [withOmnia]. */
data class OmniaMessagesParts(
    val sendVia: OmniaSendViaState?,
    val sendLater: OmniaSendLaterState,
    val translation: OmniaTranslationState,
    val chatFeatures: OmniaChatFeatures?,
    val topMessages: OmniaTopMessagesState,
    val chatSearch: OmniaChatSearchState,
    val telegramLinkOf: suspend (TimelineItem.Event) -> String?,
    /** The chat's networks, for the header (a merged chat's every one). */
    val networks: ImmutableList<OmniaNetwork>,
    val resolveTelegramLink: suspend (String) -> OmniaTelegramResolvedLink?,
    val whatsAppLinkOf: suspend (TimelineItem.Event) -> String?,
    val messengerLinkOf: suspend (TimelineItem.Event) -> String?,
    val messageLinkOf: (TimelineItem.Event) -> String?,
    val telegramButtons: OmniaTelegramButtonsState,
    val linkedChat: OmniaLinkedChatState?,
    val reels: OmniaReelsState,
    /** Null while Settings' Link Previews is off: no card is shown (bridge previews too) and no preview is asked of the server. */
    val linkPreviews: OmniaLinkPreviews?,
    val reportAd: (TimelineItem.Event, List<String>) -> Unit,
    val chatTheme: OmniaChatThemeState,
    val gifPicker: OmniaGifPickerState,
    val personNetworkTabs: ImmutableList<OmniaPersonChatTab>,
)

/** [this] with omnia's [parts]. */
fun MessagesState.withOmnia(parts: OmniaMessagesParts) = copy(
    omniaSendVia = parts.sendVia,
    omniaSendLater = parts.sendLater,
    omniaTranslation = parts.translation,
    omniaChatFeatures = parts.chatFeatures,
    omniaTopMessages = parts.topMessages,
    omniaChatSearch = parts.chatSearch,
    omniaTelegramLinkOf = parts.telegramLinkOf,
    omniaNetworks = parts.networks,
    omniaResolveTelegramLink = parts.resolveTelegramLink,
    omniaWhatsAppLinkOf = parts.whatsAppLinkOf,
    omniaMessengerLinkOf = parts.messengerLinkOf,
    omniaMessageLinkOf = parts.messageLinkOf,
    omniaTelegramButtons = parts.telegramButtons,
    omniaLinkedChat = parts.linkedChat,
    omniaReels = parts.reels,
    omniaLinkPreviews = parts.linkPreviews,
    omniaReportAd = parts.reportAd,
    omniaChatTheme = parts.chatTheme,
    omniaGifPicker = parts.gifPicker,
    omniaPersonNetworkTabs = parts.personNetworkTabs,
)

/**
 * Omnia's part of the chat screen's presenter, for `MessagesPresenter`'s hooks: Send via and Send later, translation,
 * the network's features, top messages, Telegram's and WhatsApp's links and buttons, reels and reporting ads.
 */
@Inject
class OmniaMessagesPresenter(
    private val messageScheduler: OmniaMessageScheduler,
    private val translations: OmniaTranslations,
    private val chatFeatures: OmniaChatFeaturesProvider,
    private val telegramReactions: OmniaTelegramReactions,
    private val serverSearch: OmniaServerSearch,
    private val chatSearchLauncher: OmniaChatSearchLauncher,
    private val client: MatrixClient,
    private val telegramExtras: OmniaTelegramExtras,
    private val bridgeLogins: OmniaBridgeLogins,
    private val linkPreviews: OmniaLinkPreviews,
    private val reportedAds: OmniaReportedAds,
    private val snackbarDispatcher: SnackbarDispatcher,
    private val chatThemes: OmniaChatThemes,
    private val contacts: OmniaContacts,
    private val mergedChats: OmniaMergedChats,
    private val roomIndex: OmniaRoomIndex,
    private val hidden: OmniaHidden,
    private val folders: OmniaFolders,
    @SessionCoroutineScope private val sessionCoroutineScope: CoroutineScope,
    private val coroutineDispatchers: CoroutineDispatchers,
) {
    @Composable
    fun present(room: JoinedRoom, timelineItems: ImmutableList<TimelineItem>): OmniaMessagesParts {
        val sendVia = presentOmniaSendVia(room.liveTimeline)
        val sendLater = presentOmniaSendLater(messageScheduler, room)
        // What the network messages go to (the Send via room in a merged chat) supports, for the + menu.
        val sendRoomId = sendVia?.selected ?: room.roomId
        // Not refreshed here: `OmniaLiveSync` keeps the features up to date (also when the server pokes), so opening a chat
        // or tapping Send via doesn't fetch them again.
        val features by produceState<OmniaChatFeatures?>(null, sendRoomId) {
            value = chatFeatures.featuresOf(sendRoomId)
        }
        val linkedChat = rememberOmniaLinkedChat(room, telegramExtras, client)
        val telegramButtons = rememberOmniaTelegramButtons(room, telegramExtras, translations, client, linkedChat)
        val buttonTexts = remember(timelineItems, telegramButtons.extras) {
            omniaButtonTexts(timelineItems, telegramButtons.extras)
        }
        val translation = presentOmniaTranslation(translations, room.roomId, timelineItems, buttonTexts)
        val telegramLinkOf = remember<suspend (TimelineItem.Event) -> String?>(room) {
            { event -> event.eventId?.let { telegramReactions.linkFor(messageRoomId(room, event.eventOrTransactionId), it) } }
        }
        val whatsAppLinkOf = remember<suspend (TimelineItem.Event) -> String?>(room) {
            { event ->
                val roomId = messageRoomId(room, event.eventOrTransactionId)
                val info = if (roomId == room.roomId) room.info() else client.getRoomInfo(roomId).getOrNull()
                info?.let(OmniaWhatsApp::chatLinkOf)
            }
        }
        val messengerLinkOf = remember<suspend (TimelineItem.Event) -> String?>(room) {
            { event ->
                val roomId = messageRoomId(room, event.eventOrTransactionId)
                val info = if (roomId == room.roomId) room.info() else client.getRoomInfo(roomId).getOrNull()
                info?.let(OmniaMetaChats::messengerLinkOf)
            }
        }
        val messageLinkOf = remember<(TimelineItem.Event) -> String?>(room) {
            { event -> event.eventId?.let { omniaMessageLink(messageRoomId(room, event.eventOrTransactionId), it) } }
        }
        val roomInfo by room.roomInfoFlow.collectAsState()
        val networks = remember(sendVia?.options, roomInfo.creators, roomInfo.heroes) {
            sendVia?.options?.mapNotNull { it.network }?.distinct()?.takeIf { it.isNotEmpty() }?.toImmutableList()
                ?: listOfNotNull(OmniaNetwork.ofRoom(roomInfo.creators, roomInfo.heroes.map { it.userId })).toImmutableList()
        }
        val resolveTelegramLink = remember<suspend (String) -> OmniaTelegramResolvedLink?> { { telegramReactions.resolveLink(it) } }
        val reels = rememberOmniaReels(bridgeLogins)
        val topMessages = presentOmniaTopMessages(room.liveTimeline, room.roomId, telegramReactions)
        // A merged chat is searched in every one of its rooms.
        val chatSearch = presentOmniaChatSearch(
            createSearch = { searchScope ->
                val rooms = (room.liveTimeline.asMergedTimeline()?.sendOptions?.value?.map { it.roomId }.orEmpty() + room.roomId).distinct()
                omniaChatMessageSearch(client.messageSearchService, client.isMessageSearchAvailable, serverSearch, searchScope, rooms)
            },
            isMe = client::isMe,
        )
        // Asked for by another screen (the chat info's Search button): see OmniaChatSearchLauncher.
        val searchRequested by chatSearchLauncher.requested.collectAsState()
        LaunchedEffect(searchRequested) {
            if (searchRequested == room.roomId) {
                chatSearch.eventSink(OmniaChatSearchEvent.Open)
                chatSearchLauncher.consume(room.roomId)
            }
        }
        // Worked out off the main thread, and only a changed result recomposes the chat: the room list changes all the time
        // (every sync of any chat), but the tabs of the open chat hardly ever.
        val personNetworkTabsFlow = remember(room.roomId) {
            omniaPersonChatTabsFlow(
                openRoomId = room.roomId,
                summaries = client.roomListService.allRooms.summaries,
                mergedChats = mergedChats.chats,
                contacts = contacts.book,
                roomIndex = roomIndex.rooms,
                hidden = hidden.hidden,
                folders = folders.folders,
                dispatcher = coroutineDispatchers.computation,
            )
        }
        val personNetworkTabs by personNetworkTabsFlow.collectAsState(initial = persistentListOf())
        val linkPreviewsEnabled by linkPreviews.enabled.collectAsState()
        return OmniaMessagesParts(
            sendVia = sendVia,
            sendLater = sendLater,
            translation = translation,
            chatFeatures = features,
            topMessages = topMessages,
            chatSearch = chatSearch,
            telegramLinkOf = telegramLinkOf,
            networks = networks,
            resolveTelegramLink = resolveTelegramLink,
            whatsAppLinkOf = whatsAppLinkOf,
            messengerLinkOf = messengerLinkOf,
            messageLinkOf = messageLinkOf,
            telegramButtons = telegramButtons,
            linkedChat = linkedChat,
            reels = reels,
            linkPreviews = linkPreviews.takeIf { linkPreviewsEnabled },
            reportAd = ::reportAd,
            // Keyed by the chat's room: a merged chat's main room.
            chatTheme = presentOmniaChatTheme(chatThemes, room.roomId, sessionCoroutineScope),
            gifPicker = rememberOmniaGifPicker(room, client, snackbarDispatcher, sessionCoroutineScope),
            personNetworkTabs = personNetworkTabs,
        )
    }

    /** What the network of the room [roomId] supports, for the selection's delete (null: no limits known). */
    fun featuresOf(roomId: RoomId): OmniaChatFeatures? = chatFeatures.featuresOf(roomId)

    suspend fun refreshFeatures() = chatFeatures.refresh()

    /** Omnia's actions from a message's menu. */
    fun handleAction(action: TimelineItemAction, targetEvent: TimelineItem.Event) {
        when (action) {
            // Translate one message, or show it untranslated again.
            TimelineItemAction.OmniaTranslate,
            TimelineItemAction.OmniaShowOriginal -> targetEvent.content.omniaTranslatableText()?.let { body ->
                translations.setMessageTranslated(body, translated = action == TimelineItemAction.OmniaTranslate)
            }
            // Opened by the view (it needs a Context), with omniaTelegramLinkOf; the view asks which links to hide
            // before reporting an ad, then calls omniaReportAd.
            else -> Unit
        }
    }

    // In the session's scope, so leaving the chat doesn't lose it.
    private fun reportAd(event: TimelineItem.Event, links: List<String>) {
        sessionCoroutineScope.launch {
            reportedAds.report(omniaAdTextOf(event), links, event.eventId)
                .onSuccess { snackbarDispatcher.post(SnackbarMessage(OmniaR.string.omnia_report_ad_done)) }
                .onFailure {
                    Timber.w(it, "Could not save the reported ad")
                    snackbarDispatcher.post(SnackbarMessage(OmniaR.string.omnia_report_ad_failed))
                }
        }
    }
}
