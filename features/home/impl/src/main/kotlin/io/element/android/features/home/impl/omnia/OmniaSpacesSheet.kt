/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.ButtonSize
import io.element.android.libraries.designsystem.theme.components.Checkbox
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.spaces.SpaceRoom
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.omniaCleanLayout
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import io.element.android.libraries.omnia.R as OmniaR

/** Whether the Spaces sheet opens to pick a list or to choose the bottom bar's lists. */
enum class OmniaSpacesSheetMode { Browse, Edit }

/**
 * Omnia: Beeper's Spaces sheet, opened from the bottom bar's Spaces button: every list (Inbox, Archive, Reminders, Send
 * later, Requests, Low priority; not Hidden, opened by holding the title) and each network with chats (shows the inbox for that network). Edit chooses
 * the lists in the bottom bar; the gear opens the settings. The user's Matrix spaces are in [OmniaMatrixSpacesSheet].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaSpacesSheet(
    selectedView: OmniaView?,
    selectedNetwork: OmniaNetwork?,
    networks: ImmutableList<OmniaNetwork>,
    barViews: OmniaBarViews,
    startEditing: Boolean,
    onViewClick: (OmniaView) -> Unit,
    onNetworkClick: (OmniaNetwork) -> Unit,
    onDismiss: () -> Unit,
) {
    var editing by remember { mutableStateOf(startEditing) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        scrollable = false,
        // Opened all the way, so every row can be reached and tapped.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = null,
    ) {
        Box {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp),
            ) {
                Header(
                    editing = editing,
                    onClose = onDismiss,
                    onEditClick = { editing = !editing },
                )
                if (editing) {
                    Text(
                        text = stringResource(OmniaR.string.omnia_spaces_edit_hint, OMNIA_MAX_BAR_VIEWS),
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                }
                if (!editing) SheetHeading(stringResource(OmniaR.string.omnia_spaces_lists))
                // While editing, the bar's lists come first in the bar's order, so they can be moved.
                // Hidden isn't listed (a long press on the title opens it), unless the user put it in the bar.
                val listed = OmniaView.entries.filter { it != OmniaView.Hidden || it in barViews.views }
                val shownViews = if (editing) barViews.views + (listed - barViews.views.toSet()) else listed
                shownViews.forEach { view ->
                    val inBar = view in barViews.views
                    SheetRow(
                        label = stringResource(view.labelRes),
                        selected = !editing && selectedNetwork == null && view == selectedView,
                        onClick = { if (editing) barViews.setInBar(view, !inBar) else onViewClick(view) },
                        leading = {
                            Icon(imageVector = view.icon, contentDescription = null, tint = ElementTheme.colors.iconPrimary)
                        },
                        trailing = if (editing) {
                            {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (inBar && barViews.views.indexOf(view) > 0) {
                                        IconButton(onClick = { barViews.moveUp(view) }) {
                                            Icon(
                                                imageVector = CompoundIcons.ArrowUp(),
                                                contentDescription = stringResource(OmniaR.string.omnia_spaces_move_up, stringResource(view.labelRes)),
                                                tint = ElementTheme.colors.iconSecondary,
                                            )
                                        }
                                    }
                                    Checkbox(
                                        checked = inBar,
                                        onCheckedChange = { barViews.setInBar(view, it) },
                                        enabled = inBar || barViews.views.size < OMNIA_MAX_BAR_VIEWS,
                                    )
                                }
                            }
                        } else {
                            null
                        },
                    )
                }
                if (!editing && networks.isNotEmpty()) {
                    SheetHeading(stringResource(OmniaR.string.omnia_spaces_networks))
                    networks.forEach { network ->
                        SheetRow(
                            label = network.displayName,
                            selected = network == selectedNetwork,
                            onClick = { onNetworkClick(network) },
                            leading = { NetworkBadge(network = network, size = 26.dp, outlineColor = Color.Transparent) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Omnia: the user's Matrix spaces (a tap opens the space) and "New space", kept out of the Spaces sheet as the owner
 * rarely uses them. Opened from the "Matrix spaces" item of the title's menu ([OmniaHomeMenu.onMatrixSpaces]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaMatrixSpacesSheet(
    spaces: ImmutableList<SpaceRoom>,
    onSpaceClick: (RoomId) -> Unit,
    onNewSpaceClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        scrollable = false,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
                }
                Text(
                    text = stringResource(OmniaR.string.omnia_matrix_spaces),
                    style = ElementTheme.typography.fontHeadingSmMedium,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (spaces.isEmpty()) {
                Text(
                    text = stringResource(OmniaR.string.omnia_matrix_spaces_empty),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
            spaces.forEach { space ->
                SheetRow(
                    label = space.displayName,
                    selected = false,
                    onClick = { onSpaceClick(space.roomId) },
                    leading = {
                        Avatar(
                            avatarData = space.getAvatarData(AvatarSize.SearchRoomListItem),
                            avatarType = AvatarType.Space(),
                            forcedAvatarSize = 26.dp,
                        )
                    },
                )
            }
            SheetRow(
                label = stringResource(OmniaR.string.omnia_spaces_new),
                selected = false,
                onClick = onNewSpaceClick,
                leading = { Icon(imageVector = CompoundIcons.Plus(), contentDescription = null, tint = ElementTheme.colors.iconPrimary) },
            )
        }
    }
}

@Composable
private fun Header(
    editing: Boolean,
    onClose: () -> Unit,
    onEditClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(imageVector = CompoundIcons.Close(), contentDescription = stringResource(CommonStrings.action_close))
        }
        Text(
            // The clean layout's bar calls this "More".
            text = stringResource(if (omniaCleanLayout()) OmniaR.string.omnia_more else OmniaR.string.omnia_spaces),
            style = ElementTheme.typography.fontHeadingSmMedium,
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp),
        )
        OutlinedButton(
            text = stringResource(if (editing) CommonStrings.action_done else CommonStrings.action_edit),
            onClick = onEditClick,
            size = ButtonSize.Small,
        )
    }
}

@Composable
private fun SheetHeading(text: String) {
    Text(
        text = text,
        style = ElementTheme.typography.fontBodySmMedium,
        color = ElementTheme.colors.textSecondary,
        modifier = Modifier.padding(start = 26.dp, end = 24.dp, top = 12.dp, bottom = 4.dp),
    )
}

@Composable
private fun SheetRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leading: @Composable () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) omniaSelectedHighlight() else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(26.dp), contentAlignment = Alignment.Center) { leading() }
        Spacer(modifier = Modifier.width(18.dp))
        Text(
            text = label,
            style = ElementTheme.typography.fontBodyLgRegular,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}
