/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.startchat.impl.omnia

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.async.AsyncActionViewDefaults
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.ListSectionHeader
import io.element.android.libraries.designsystem.theme.components.Scaffold
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextField
import io.element.android.libraries.designsystem.theme.components.TextFieldValidity
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.utils.scaffoldScrollableContentInsets
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaBridgeContact
import io.element.android.libraries.omnia.OmniaIdentifierKind
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaNewChatError
import io.element.android.libraries.omnia.R
import io.element.android.libraries.omnia.identifierKind

// Omnia: the "New chat on a network" screen: pick a network, type a number or username, pick a person or message what was typed.
@Composable
fun OmniaNewChatView(
    state: OmniaNewChatState,
    onCloseClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val onBack = {
        if (state.backGoesToNetworks) state.eventSink(OmniaNewChatEvent.SelectNetwork(null)) else onCloseClick()
    }
    BackHandler(enabled = state.backGoesToNetworks, onBack = onBack)
    Scaffold(
        modifier = modifier.fillMaxWidth(),
        topBar = {
            TopAppBar(
                titleStr = state.network?.displayName ?: stringResource(R.string.omnia_new_chat_title),
                navigationIcon = { BackButton(onClick = onBack) },
            )
        },
        contentWindowInsets = scaffoldScrollableContentInsets,
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .padding(paddingValues)
                .consumeWindowInsets(paddingValues)
                .fillMaxWidth(),
        ) {
            val network = state.network
            when {
                state.networks == null -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                state.networks.isEmpty() -> Text(
                    text = stringResource(R.string.omnia_new_chat_no_networks),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                    modifier = Modifier.padding(16.dp),
                )
                network == null -> NetworkList(
                    networks = state.networks,
                    onSelect = { state.eventSink(OmniaNewChatEvent.SelectNetwork(it)) },
                )
                else -> PeopleList(state = state, network = network)
            }
            if (state.isStarting) {
                AsyncActionViewDefaults.ProgressDialog(progressText = stringResource(R.string.omnia_new_chat_starting))
            }
        }
    }
}

@Composable
private fun NetworkList(
    networks: List<OmniaNetwork>,
    onSelect: (OmniaNetwork) -> Unit,
) {
    LazyColumn {
        item { ListSectionHeader(title = stringResource(R.string.omnia_new_chat_pick_network), hasDivider = false) }
        items(networks) { network ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clickable { onSelect(network) }
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NetworkBadge(network = network, size = 36.dp)
                Text(text = network.displayName, style = ElementTheme.typography.fontBodyLgRegular)
            }
        }
    }
}

@Composable
private fun PeopleList(
    state: OmniaNewChatState,
    network: OmniaNetwork,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(network) { focusRequester.requestFocus() }
    val typed = state.query.trim()
    LazyColumn {
        item {
            val phone = network.identifierKind == OmniaIdentifierKind.Phone
            TextField(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .focusRequester(focusRequester),
                value = state.query,
                onValueChange = { state.eventSink(OmniaNewChatEvent.UpdateQuery(it)) },
                placeholder = stringResource(if (phone) R.string.omnia_new_chat_phone_hint else R.string.omnia_new_chat_text_hint),
                supportingText = state.error?.let { errorText(it, network) },
                validity = if (state.error != null) TextFieldValidity.Invalid else TextFieldValidity.None,
                singleLine = true,
                trailingIcon = if (state.isSearching) {
                    { CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp) }
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(
                    capitalization = if (phone) KeyboardCapitalization.None else KeyboardCapitalization.Words,
                    autoCorrectEnabled = false,
                    keyboardType = if (phone) KeyboardType.Phone else KeyboardType.Text,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { state.eventSink(OmniaNewChatEvent.StartWithTyped) }),
            )
        }
        if (typed.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .clickable { state.eventSink(OmniaNewChatEvent.StartWithTyped) }
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NetworkBadge(network = network, size = 36.dp)
                    Text(
                        text = stringResource(R.string.omnia_new_chat_message_typed, typed),
                        style = ElementTheme.typography.fontBodyLgRegular,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (state.people.isNotEmpty()) {
            item {
                ListSectionHeader(
                    title = stringResource(if (typed.isEmpty()) R.string.omnia_new_chat_contacts else R.string.omnia_new_chat_results),
                    hasDivider = false,
                )
            }
            items(state.people) { person ->
                PersonRow(person = person, onClick = { state.eventSink(OmniaNewChatEvent.StartWith(person)) })
            }
        }
    }
}

@Composable
private fun PersonRow(
    person: OmniaBridgeContact,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(
            avatarData = AvatarData(
                id = person.mxid ?: person.id ?: person.displayName,
                name = person.displayName,
                url = person.avatarUrl,
                size = AvatarSize.UserListItem,
            ),
            avatarType = AvatarType.User,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = person.displayName,
                style = ElementTheme.typography.fontBodyLgRegular,
                color = ElementTheme.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val detail = person.dmIdentifier?.takeIf { it != person.displayName }
            if (detail != null) {
                Text(
                    text = detail,
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun errorText(error: OmniaNewChatError, network: OmniaNetwork): String = when (error) {
    OmniaNewChatError.BridgeDown -> stringResource(R.string.omnia_new_chat_error_bridge_down, network.displayName)
    OmniaNewChatError.NotFound -> stringResource(R.string.omnia_new_chat_error_not_found, network.displayName)
    OmniaNewChatError.NotLoggedIn -> stringResource(R.string.omnia_new_chat_error_not_logged_in, network.displayName)
    is OmniaNewChatError.Other ->
        error.message?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.omnia_new_chat_error_other, it) }
            ?: stringResource(R.string.omnia_new_chat_error_unknown)
}

@PreviewsDayNight
@Composable
internal fun OmniaNewChatViewPreview(@PreviewParameter(OmniaNewChatStatePreviewParam::class) state: OmniaNewChatState) =
    ElementPreview {
        OmniaNewChatView(state = state, onCloseClick = {})
    }
