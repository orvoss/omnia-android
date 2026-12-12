/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.messages.api.timeline.voicemessages.composer.VoiceMessageComposerEvent
import io.element.android.features.messages.api.timeline.voicemessages.composer.VoiceMessageComposerState
import io.element.android.features.messages.impl.messagecomposer.MessageComposerEvent
import io.element.android.features.messages.impl.messagecomposer.MessageComposerState
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.timeline.Timeline
import io.element.android.libraries.matrix.api.timeline.item.event.EventOrTransactionId
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaFilterChip
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.asMergedTimeline
import io.element.android.libraries.textcomposer.model.MessageComposerMode
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: in a merged chat, which of its rooms (networks) new messages are sent to. */
data class OmniaSendViaState(
    val options: ImmutableList<Option>,
    val selected: RoomId,
    val onSelect: (RoomId) -> Unit,
    /** Whether each message shows its network's badge, and the network of a loaded message. */
    val showNetworks: Boolean = true,
    val onToggleShowNetworks: () -> Unit = {},
    val networkOf: (EventOrTransactionId) -> OmniaNetwork? = { null },
    /** Whether the bar shows above the composer (the chat's ⋮ menu toggles it, for every merged chat). */
    val showBar: Boolean = true,
    val onToggleShowBar: () -> Unit = {},
    /** The room of the other person's newest message, or null before one has loaded. */
    val latestIncoming: RoomId? = null,
) {
    data class Option(val roomId: RoomId, val network: OmniaNetwork?, val name: String?)
}

/** The send-via state for [timeline], or null unless it is a merged chat's timeline with several rooms loaded. */
@Composable
fun presentOmniaSendVia(timeline: Timeline): OmniaSendViaState? {
    val merged = timeline.asMergedTimeline() ?: return null
    val members by merged.sendOptions.collectAsState()
    val selected by merged.sendRoomId.collectAsState()
    val latestIncoming by merged.latestIncomingRoom.collectAsState()
    val preferences = LocalContext.current.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    var showNetworks by remember { mutableStateOf(preferences.getBoolean(SHOW_NETWORKS_KEY, true)) }
    var showBar by remember { mutableStateOf(preferences.getBoolean(SHOW_BAR_KEY, true)) }
    if (members.size < 2) return null
    return OmniaSendViaState(
        options = members.map { OmniaSendViaState.Option(it.roomId, it.network, it.name) }.toImmutableList(),
        selected = selected,
        onSelect = merged::selectSendRoom,
        showNetworks = showNetworks,
        onToggleShowNetworks = {
            showNetworks = !showNetworks
            preferences.edit().putBoolean(SHOW_NETWORKS_KEY, showNetworks).apply()
        },
        networkOf = merged::networkOf,
        showBar = showBar,
        onToggleShowBar = {
            showBar = !showBar
            preferences.edit().putBoolean(SHOW_BAR_KEY, showBar).apply()
        },
        latestIncoming = latestIncoming,
    )
}

/**
 * Guards every send path in a merged chat (typed text, files/media attachments, voice messages, polls, location, GIFs):
 * sending on another network than the one the other person last wrote on asks first, offering their network. Replies go
 * to the replied message's network, so they aren't checked. Once sent anyway, it doesn't ask again for that pair of
 * networks while the chat is open.
 */
@Stable
internal class OmniaSendViaGuard(
    private val sendVia: OmniaSendViaState?,
    private val mode: MessageComposerMode,
) {
    internal data class PendingAction(
        val theirs: OmniaSendViaState.Option,
        val chosen: OmniaSendViaState.Option,
        val proceed: () -> Unit,
    )

    internal var asking by mutableStateOf<PendingAction?>(null)
        private set

    private var allowed by mutableStateOf(emptySet<Pair<RoomId, RoomId>>())

    private var currentSendVia: OmniaSendViaState? = sendVia
    private var currentMode: MessageComposerMode = mode

    internal fun update(sendVia: OmniaSendViaState?, mode: MessageComposerMode) {
        currentSendVia = sendVia
        currentMode = mode
    }

    /** Runs [proceed] immediately if safe, or shows the wrong-network confirmation dialog first. */
    fun check(proceed: () -> Unit) {
        val warning = currentSendVia?.warning(currentMode)?.takeIf { (theirs, chosen) -> theirs.roomId to chosen.roomId !in allowed }
        if (warning == null) {
            proceed()
        } else {
            asking = PendingAction(theirs = warning.first, chosen = warning.second, proceed = proceed)
        }
    }

    /** Wraps [composer] so sending text or picking media/file attachments is checked first. */
    fun wrapComposer(composer: MessageComposerState): MessageComposerState {
        return composer.copy(
            eventSink = { event ->
                val shouldCheck = when (event) {
                    is MessageComposerEvent.SendMessage -> composer.textEditorState.omniaComposerText().isNotBlank()
                    is MessageComposerEvent.SendUri,
                    is MessageComposerEvent.PickAttachmentSource.PhotoFromCamera,
                    is MessageComposerEvent.PickAttachmentSource.VideoFromCamera,
                    is MessageComposerEvent.PickAttachmentSource.FromGallery,
                    is MessageComposerEvent.PickAttachmentSource.FromFiles -> true
                    else -> false
                }
                if (shouldCheck) {
                    if (event is MessageComposerEvent.PickAttachmentSource) {
                        composer.eventSink(MessageComposerEvent.DismissAttachmentMenu)
                    }
                    check { composer.eventSink(event) }
                } else {
                    composer.eventSink(event)
                }
            }
        )
    }

    /** Wraps [voiceState] so sending a recorded voice message is checked first. */
    fun wrapVoiceComposer(voiceState: VoiceMessageComposerState): VoiceMessageComposerState {
        return voiceState.copy(
            eventSink = { event ->
                if (event is VoiceMessageComposerEvent.SendVoiceMessage) {
                    check { voiceState.eventSink(event) }
                } else {
                    voiceState.eventSink(event)
                }
            }
        )
    }

    internal fun confirmSendViaTheirs() {
        val pending = asking ?: return
        asking = null
        currentSendVia?.onSelect(pending.theirs.roomId)
        pending.proceed()
    }

    internal fun confirmSendAnyway() {
        val pending = asking ?: return
        asking = null
        allowed = allowed + (pending.theirs.roomId to pending.chosen.roomId)
        pending.proceed()
    }

    internal fun dismiss() {
        asking = null
    }
}

/**
 * Remembers an [OmniaSendViaGuard] for the open chat and draws its confirmation dialog when triggered by any send path.
 */
@Composable
internal fun rememberOmniaSendViaGuard(
    sendVia: OmniaSendViaState?,
    mode: MessageComposerMode,
): OmniaSendViaGuard {
    val guard = remember { OmniaSendViaGuard(sendVia, mode) }
    guard.update(sendVia, mode)
    guard.asking?.let { pending ->
        OmniaSendViaWarningDialog(
            theirs = pending.theirs,
            chosen = pending.chosen,
            onSendViaTheirs = guard::confirmSendViaTheirs,
            onSendAnyway = guard::confirmSendAnyway,
            onDismiss = guard::dismiss,
        )
    }
    return guard
}

/** The other person's network and the chosen one, when a new message would go on another network than theirs. */
internal fun OmniaSendViaState.warning(mode: MessageComposerMode): Pair<OmniaSendViaState.Option, OmniaSendViaState.Option>? {
    if (mode !is MessageComposerMode.Normal) return null
    val theirs = options.firstOrNull { it.roomId == latestIncoming } ?: return null
    val chosen = options.firstOrNull { it.roomId == selected } ?: return null
    if (theirs.roomId == chosen.roomId || theirs.network == chosen.network) return null
    return theirs to chosen
}

@Composable
private fun OmniaSendViaWarningDialog(
    theirs: OmniaSendViaState.Option,
    chosen: OmniaSendViaState.Option,
    onSendViaTheirs: () -> Unit,
    onSendAnyway: () -> Unit,
    onDismiss: () -> Unit,
) {
    val theirNetwork = theirs.label()
    val chosenNetwork = chosen.label()
    ConfirmationDialog(
        title = stringResource(OmniaR.string.omnia_send_via_warning_title, chosenNetwork),
        content = theirs.name?.takeIf { it.isNotBlank() }
            ?.let { stringResource(OmniaR.string.omnia_send_via_warning_named, it, theirNetwork, chosenNetwork) }
            ?: stringResource(OmniaR.string.omnia_send_via_warning, theirNetwork, chosenNetwork),
        submitText = stringResource(OmniaR.string.omnia_send_via_warning_switch, theirNetwork),
        onSubmitClick = onSendViaTheirs,
        thirdButtonText = stringResource(OmniaR.string.omnia_send_via_warning_anyway, chosenNetwork),
        onThirdButtonClick = onSendAnyway,
        onDismiss = onDismiss,
    )
}

private fun OmniaSendViaState.Option.label(): String = network?.displayName ?: name.orEmpty()

private const val PREFERENCES = "omnia"
private const val SHOW_NETWORKS_KEY = "merged_chat_show_networks"
private const val SHOW_BAR_KEY = "merged_chat_show_send_via"

/** In a merged chat with networks shown, gives the network of each message, to draw beside it. */
val LocalOmniaMessageNetwork = compositionLocalOf<((EventOrTransactionId) -> OmniaNetwork?)?> { null }

/** The badge beside a message of a merged chat, showing which network it was sent on. */
@Composable
fun OmniaMessageNetworkBadge(network: OmniaNetwork, modifier: Modifier = Modifier) {
    NetworkBadge(network = network, size = 18.dp, outlineColor = Color.Transparent, modifier = modifier)
}

/**
 * Always-visible merged-chat composer strip: shows the full chip bar when [OmniaSendViaState.showBar] is on, or a
 * compact tappable network pill when the bar is hidden so you always know which network a message will go on.
 * Also displays an inline 1-tap switch hint when the selected network differs from the other person's latest message.
 */
@Composable
fun OmniaSendViaComposerStrip(state: OmniaSendViaState, modifier: Modifier = Modifier) {
    val mismatch = remember(state.options, state.latestIncoming, state.selected) {
        val theirs = state.options.firstOrNull { it.roomId == state.latestIncoming } ?: return@remember null
        val chosen = state.options.firstOrNull { it.roomId == state.selected } ?: return@remember null
        if (theirs.roomId == chosen.roomId || theirs.network == chosen.network) null else theirs
    }
    Column(modifier = modifier.fillMaxWidth()) {
        if (mismatch != null) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 2.dp)
                    .clip(CircleShape)
                    .background(ElementTheme.colors.bgSubtleSecondary)
                    .border(0.5.dp, ElementTheme.colors.borderDisabled.copy(alpha = 0.6f), CircleShape)
                    .clickable { state.onSelect(mismatch.roomId) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                mismatch.network?.let { network ->
                    NetworkBadge(network = network, size = 16.dp, outlineColor = Color.Transparent)
                }
                Text(
                    text = stringResource(OmniaR.string.omnia_send_via_mismatch, mismatch.label()),
                    style = ElementTheme.typography.fontBodyXsMedium,
                    color = ElementTheme.colors.textActionAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (state.showBar) {
            OmniaSendViaBar(state = state)
        } else {
            OmniaCompactSendViaPill(state = state)
        }
    }
}

@Composable
private fun OmniaCompactSendViaPill(state: OmniaSendViaState, modifier: Modifier = Modifier) {
    val selected = state.options.firstOrNull { it.roomId == state.selected } ?: state.options.firstOrNull() ?: return
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier.padding(horizontal = 16.dp, vertical = 3.dp)) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(ElementTheme.colors.bgSubtleSecondary)
                .border(0.5.dp, ElementTheme.colors.borderDisabled.copy(alpha = 0.6f), CircleShape)
                .clickable { expanded = true }
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            selected.network?.let { network ->
                NetworkBadge(network = network, size = 16.dp, outlineColor = Color.Transparent)
            }
            Text(
                text = selected.label(),
                style = ElementTheme.typography.fontBodyXsMedium,
                color = ElementTheme.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = CompoundIcons.ChevronDown(),
                contentDescription = null,
                tint = ElementTheme.colors.iconSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            state.options.forEach { option ->
                val isSelected = option.roomId == state.selected
                DropdownMenuItem(
                    text = { Text(option.label()) },
                    leadingIcon = option.network?.let { network ->
                        { NetworkBadge(network = network, size = 20.dp, outlineColor = Color.Transparent) }
                    },
                    trailingIcon = if (isSelected) {
                        { Icon(imageVector = CompoundIcons.Check(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        state.onSelect(option.roomId)
                    },
                )
            }
        }
    }
}

/**
 * A row of chips above the composer, one per network of the merged chat. A scrolling [Row], not a LazyRow: the composer's
 * ExpandableBottomSheetLayout asks for intrinsic heights, which lazy layouts can't give (it crashed opening merged chats).
 */
@Composable
fun OmniaSendViaBar(state: OmniaSendViaState, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(OmniaR.string.omnia_send_via),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(end = 4.dp),
        )
        // Shows or hides each message's network.
        OmniaFilterChip(
            label = stringResource(OmniaR.string.omnia_show_networks),
            selected = state.showNetworks,
            onClick = state.onToggleShowNetworks,
        )
        state.options.forEach { option ->
            key(option.roomId.value) {
                OmniaFilterChip(
                    label = option.network?.displayName ?: option.name.orEmpty(),
                    selected = option.roomId == state.selected,
                    onClick = { state.onSelect(option.roomId) },
                    leadingIcon = option.network?.let { network ->
                        @Composable { NetworkBadge(network = network, size = 18.dp, outlineColor = Color.Transparent) }
                    },
                )
            }
        }
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaSendViaWarningDialogPreview() = ElementPreview {
    OmniaSendViaWarningDialog(
        theirs = OmniaSendViaState.Option(RoomId("!a:server"), OmniaNetwork.Instagram, "Leo"),
        chosen = OmniaSendViaState.Option(RoomId("!b:server"), OmniaNetwork.Meta, "Leo"),
        onSendViaTheirs = {},
        onSendAnyway = {},
        onDismiss = {},
    )
}

@PreviewsDayNight
@Composable
internal fun OmniaSendViaBarPreview() = ElementPreview {
    OmniaSendViaBar(
        state = OmniaSendViaState(
            options = persistentListOf(
                OmniaSendViaState.Option(RoomId("!a:server"), OmniaNetwork.WhatsApp, "Alice"),
                OmniaSendViaState.Option(RoomId("!b:server"), OmniaNetwork.Signal, "Alice"),
            ),
            selected = RoomId("!a:server"),
            onSelect = {},
        ),
    )
}
