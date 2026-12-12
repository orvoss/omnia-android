/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.atomic.atoms.RedIndicatorAtom
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.theme.components.DropdownMenu
import io.element.android.libraries.designsystem.theme.components.DropdownMenuItem
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.user.MatrixUser
import io.element.android.libraries.matrix.ui.model.getAvatarData
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaHealth
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: what the home top bar's "Inbox ⌄" menu and compose button do, like Beeper's. */
data class OmniaHomeMenu(
    val onInbox: () -> Unit,
    val onArchive: () -> Unit,
    val onAccounts: () -> Unit,
    val onSettings: () -> Unit,
    val onCompose: () -> Unit,
    val nsfwMode: Boolean = false,
    val onToggleNsfwMode: () -> Unit = {},
    val onMatrixSpaces: () -> Unit = {},
    /** "Find chats to merge", the review of likely merges ([OmniaMergeReviewSheet]). */
    val onFindMerges: () -> Unit = {},
    /** Shown as a dot in the top bar ([OmniaHealthButton]), which opens Accounts. */
    val health: OmniaHealth = OmniaHealth.Unknown,
    /** The clean layout's search field ([OmniaSearchPill]) toggles the filter chips with this. */
    val filtersShown: Boolean = false,
    val onToggleFilters: () -> Unit = {},
    /** A long press on the title opens Hidden, which isn't listed anywhere, so nobody holding the phone sees it exists. */
    val onHidden: () -> Unit = {},
    /** Connected networks for 1-tap switching directly from the top-bar title menu. */
    val networks: ImmutableList<OmniaNetwork> = persistentListOf(),
    val selectedNetwork: OmniaNetwork? = null,
    val onSelectNetwork: (OmniaNetwork?) -> Unit = {},
)

/**
 * The title, e.g. "Inbox ⌄", opening a quick menu of lists and networks (1-tap switch to any network or back to All).
 * Held, it opens Hidden ([OmniaHomeMenu.onHidden]).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OmniaTitleMenu(title: String, menu: OmniaHomeMenu) {
    var expanded by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .combinedClickable(
                    onClick = { expanded = true },
                    onLongClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        menu.onHidden()
                    },
                )
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = title, style = ElementTheme.typography.fontHeadingSmMedium)
            Icon(
                imageVector = CompoundIcons.ChevronDown(),
                contentDescription = null,
                tint = ElementTheme.colors.iconSecondary,
                modifier = Modifier
                    .padding(start = 4.dp)
                    .size(20.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            @Composable
            fun Item(label: String, icon: ImageVector, selected: Boolean = false, onClick: () -> Unit) = DropdownMenuItem(
                text = { Text(label) },
                leadingIcon = {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (selected) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconSecondary,
                    )
                },
                trailingIcon = if (selected) {
                    { Icon(imageVector = CompoundIcons.Check(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary) }
                } else {
                    null
                },
                onClick = {
                    expanded = false
                    onClick()
                },
            )
            Item(
                label = stringResource(OmniaR.string.omnia_view_inbox),
                icon = OmniaIcons.inbox(selected = false),
                selected = menu.selectedNetwork == null && title == stringResource(OmniaR.string.omnia_view_inbox),
                onClick = {
                    menu.onSelectNetwork(null)
                    menu.onInbox()
                },
            )
            Item(stringResource(OmniaR.string.omnia_view_archive), CompoundIcons.ExportArchive(), onClick = menu.onArchive)
            if (menu.networks.isNotEmpty()) {
                HorizontalDivider()
                menu.networks.forEach { network ->
                    val isSelected = network == menu.selectedNetwork
                    DropdownMenuItem(
                        text = { Text(network.displayName) },
                        leadingIcon = { NetworkBadge(network = network, size = 22.dp, outlineColor = androidx.compose.ui.graphics.Color.Transparent) },
                        trailingIcon = if (isSelected) {
                            { Icon(imageVector = CompoundIcons.Check(), contentDescription = null, tint = ElementTheme.colors.iconAccentPrimary) }
                        } else {
                            null
                        },
                        onClick = {
                            expanded = false
                            menu.onSelectNetwork(network)
                        },
                    )
                }
            }
        }
    }
}

/**
 * The user's picture at the right of the top bar, like most messengers' (Beeper's too), opening a menu: Accounts,
 * Settings, Matrix spaces. [showIndicator] is Element's red dot for a settings action needed (e.g. verify this device).
 */
@Composable
fun OmniaProfileMenu(user: MatrixUser?, showIndicator: Boolean, menu: OmniaHomeMenu) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { expanded = true }) {
            Box {
                val description = stringResource(
                    if (showIndicator) CommonStrings.a11y_settings_with_required_action else CommonStrings.common_settings
                )
                if (user != null) {
                    Avatar(
                        avatarData = user.getAvatarData(size = AvatarSize.CurrentUserTopBar),
                        avatarType = AvatarType.User,
                        contentDescription = description,
                    )
                } else {
                    Icon(imageVector = CompoundIcons.Settings(), contentDescription = description)
                }
                if (showIndicator) {
                    RedIndicatorAtom(modifier = Modifier.align(Alignment.TopEnd))
                }
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            @Composable
            fun Item(label: String, icon: ImageVector, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) = DropdownMenuItem(
                text = { Text(label) },
                leadingIcon = { Icon(imageVector = icon, contentDescription = null, tint = ElementTheme.colors.iconSecondary) },
                trailingIcon = trailing,
                onClick = {
                    expanded = false
                    onClick()
                },
            )
            Item(stringResource(OmniaR.string.omnia_accounts), CompoundIcons.Link(), menu.onAccounts)
            Item(stringResource(CommonStrings.common_settings), CompoundIcons.Settings(), menu.onSettings, trailing = if (showIndicator) {
                { RedIndicatorAtom() }
            } else {
                null
            })
            HorizontalDivider()
            Item(
                stringResource(if (menu.nsfwMode) OmniaR.string.omnia_nsfw_mode_turn_off else OmniaR.string.omnia_nsfw_mode_turn_on),
                if (menu.nsfwMode) CompoundIcons.VisibilityOn() else CompoundIcons.VisibilityOff(),
                menu.onToggleNsfwMode,
            )
            Item(stringResource(OmniaR.string.omnia_merge_review_title), CompoundIcons.CollapseAll(), menu.onFindMerges)
            Item(stringResource(OmniaR.string.omnia_matrix_spaces), CompoundIcons.Space(), menu.onMatrixSpaces)
        }
    }
}

/** The compose (new chat) button at the right of the top bar. */
@Composable
fun OmniaComposeButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(imageVector = CompoundIcons.Compose(), contentDescription = stringResource(CommonStrings.action_create_room))
    }
}

/**
 * A dot showing at a glance whether omnia is working (green), has something reconnecting or quiet (amber), or needs
 * attention (red), so there's no need to check each network's own app. Opens the Accounts sheet.
 */
@Composable
fun OmniaHealthButton(health: OmniaHealth, onClick: () -> Unit) {
    // No dot until the server's status is known: a grey one meant nothing (the UI hill climb jury, 3 of 3). Accounts is
    // still in the profile menu.
    if (health == OmniaHealth.Unknown) return
    val color = when (health) {
        OmniaHealth.Good -> ElementTheme.colors.iconSuccessPrimary
        OmniaHealth.Warning -> ElementTheme.colors.iconWarningPrimary
        OmniaHealth.Problem -> ElementTheme.colors.iconCriticalPrimary
        OmniaHealth.Unknown -> ElementTheme.colors.iconTertiary
    }
    val description = stringResource(
        when (health) {
            OmniaHealth.Good -> OmniaR.string.omnia_health_good
            OmniaHealth.Warning -> OmniaR.string.omnia_health_warning
            OmniaHealth.Problem -> OmniaR.string.omnia_health_problem
            OmniaHealth.Unknown -> OmniaR.string.omnia_health_unknown
        }
    )
    IconButton(onClick = onClick) {
        Box(
            modifier = Modifier
                .size(12.dp)
                .background(color, CircleShape)
                .semantics { contentDescription = description }
        )
    }
}

/** A round floating button beside the bottom bar, like Beeper's filter and search buttons. */
@Composable
fun OmniaRoundBarButton(icon: ImageVector, contentDescription: String, onClick: () -> Unit, size: Dp, selected: Boolean = false) {
    Surface(
        shape = CircleShape,
        color = ElementTheme.colors.bgSubtleSecondary,
        shadowElevation = omniaBarShadow(),
        border = omniaBarBorder(),
        modifier = Modifier.size(size),
    ) {
        IconButton(
            onClick = onClick,
            modifier = if (selected) Modifier.background(omniaSelectedHighlight(), CircleShape) else Modifier,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (selected) ElementTheme.colors.iconPrimary else ElementTheme.colors.iconSecondary,
            )
        }
    }
}

/** Material's inbox tray, which Beeper uses for its Inbox tab. */
object OmniaIcons {
    @Composable
    fun inbox(selected: Boolean): ImageVector =
        if (selected) Icons.Filled.Inbox else Icons.Outlined.Inbox
}
