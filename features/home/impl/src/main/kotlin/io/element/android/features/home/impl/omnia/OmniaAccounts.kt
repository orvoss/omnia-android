/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.zacsweers.metro.Inject
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.datasource.RoomListDataSource
import io.element.android.libraries.architecture.Presenter
import io.element.android.libraries.designsystem.components.ProgressDialog
import io.element.android.libraries.designsystem.components.dialogs.ConfirmationDialog
import io.element.android.libraries.designsystem.components.dialogs.ErrorDialog
import io.element.android.libraries.designsystem.components.list.ListItemContent
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Button
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.HorizontalDivider
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.IconSource
import io.element.android.libraries.designsystem.theme.components.ListItem
import io.element.android.libraries.designsystem.theme.components.ModalBottomSheet
import io.element.android.libraries.designsystem.theme.components.OutlinedButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TextButton
import io.element.android.libraries.matrix.api.MatrixClient
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.sync.SyncState
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaBridgeAccount
import io.element.android.libraries.omnia.OmniaBridgeLogins
import io.element.android.libraries.omnia.OmniaHealth
import io.element.android.libraries.omnia.OmniaLinkState
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaNetworkHealth
import io.element.android.libraries.omnia.OmniaNetworkNotifications
import io.element.android.libraries.omnia.OmniaNotifyLevel
import io.element.android.libraries.omnia.OmniaServiceStatus
import io.element.android.libraries.omnia.OmniaSettingsGroup
import io.element.android.libraries.omnia.openOmniaNetworkChannelSettings
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import timber.log.Timber
import java.text.DateFormat
import java.util.Date
import io.element.android.libraries.omnia.R as OmniaR

/** Omnia: in-app account management for all bridged networks (live accounts, login, reconnect, per-account logout, notifications). */
data class OmniaAccountsState(
    val isShown: Boolean,
    val networks: ImmutableList<Network>,
    /** The bridge bot's chat to open, only used as a last-resort fallback for unsupported login steps. */
    val openRoom: RoomId?,
    /** Google Messages' legacy sign-in screen (only used on unsupported-step fallback). */
    val isGoogleSignInShown: Boolean,
    /** The network whose notification options the sheet shows directly (bell shortcut). */
    val notificationsFor: OmniaNetwork? = null,
    /** The network currently open in the in-app management detail view. */
    val managingNetwork: OmniaNetwork? = null,
    /** Live individual accounts fetched from the bridge for [managingNetwork]. */
    val networkAccounts: NetworkAccounts = NetworkAccounts.Idle,
    /** True while a manual refresh is in progress. */
    val isRefreshing: Boolean = false,
    /** The server's status, when its status service reports one ([OmniaServiceStatus]). */
    val server: Server? = null,
    /** The in-app login window, when one is open ([OmniaNetworkLoginWindow]). */
    val login: OmniaNetworkLoginState? = null,
    /** Bridges the server lets the app log in to and out of (`OmniaBridgeLogins.available`); empty until known. */
    val appLoginBridges: Set<String> = emptySet(),
    /** Logging out of an account or network: asked, running, or failed ([LogOut]). */
    val logOut: LogOut? = null,
    val eventSink: (OmniaAccountsEvent) -> Unit,
) {
    data class Network(
        val network: OmniaNetwork,
        val chatCount: Int,
        val notifyLevel: OmniaNotifyLevel = OmniaNotifyLevel.All,
        /** From the server's status service; without it, a network counts as connected if it has chats. */
        val health: OmniaNetworkHealth? = null,
    ) {
        val isConnected
            get() = health?.let {
                it.state in setOf(OmniaLinkState.Connected, OmniaLinkState.Reconnecting, OmniaLinkState.Quiet, OmniaLinkState.PhoneNeeded)
            } ?: (chatCount > 0)
    }

    /** Live accounts state for [managingNetwork], fetched via the bridge provisioning API. */
    sealed interface NetworkAccounts {
        data object Idle : NetworkAccounts
        data object Loading : NetworkAccounts
        data class Loaded(val accounts: ImmutableList<OmniaBridgeAccount>) : NetworkAccounts
        data class Error(val message: String) : NetworkAccounts
    }

    /**
     * [isStale]: the status service hasn't reported for a while. [phoneOffline]: this phone can't sync with the server.
     * [allWorking]: every logged-in network is connected and getting messages.
     */
    data class Server(
        val isStale: Boolean,
        val checkedAt: Long?,
        val bridgesDown: Int,
        val phoneOffline: Boolean = false,
        val allWorking: Boolean = false,
    )

    /**
     * [accountId] & [accountName] identify a single logged-in account on [network]; null logs out every account on [network].
     * [error] is the bridge's message when logging out failed.
     */
    data class LogOut(
        val network: OmniaNetwork,
        val accountId: String? = null,
        val accountName: String? = null,
        val inProgress: Boolean = false,
        val error: String? = null,
    )

    companion object {
        val Hidden = OmniaAccountsState(isShown = false, networks = persistentListOf(), openRoom = null, isGoogleSignInShown = false, eventSink = {})
    }
}

sealed interface OmniaAccountsEvent {
    data object Show : OmniaAccountsEvent

    /** Opens the Accounts sheet directly to [network]'s in-app management view. */
    data class ShowNetwork(val network: OmniaNetwork) : OmniaAccountsEvent
    data object Hide : OmniaAccountsEvent

    /** Refreshes server status, bridge availability, and the currently managed network's live accounts. */
    data object Refresh : OmniaAccountsEvent

    /** Opens or closes [network]'s in-app account management view. */
    data class ManageNetwork(val network: OmniaNetwork?) : OmniaAccountsEvent

    /** Opens the bridge bot's chat (used only as a last-resort fallback for unsupported login steps). */
    data class OpenBridge(val network: OmniaNetwork, val login: Boolean) : OmniaAccountsEvent
    data object RoomOpened : OmniaAccountsEvent

    /** Starts the native in-app login window for [network] (connect, reconnect, or add another account). */
    data class LogIn(val network: OmniaNetwork) : OmniaAccountsEvent

    /** Legacy Google Messages cookie sign-in (only used on unsupported-step fallback). */
    data object SignInToGoogle : OmniaAccountsEvent
    data object CancelGoogleSignIn : OmniaAccountsEvent
    data class GoogleSignedIn(val cookies: Map<String, String>) : OmniaAccountsEvent

    /** A network's notifications: all messages, mentions and replies only, or none. */
    data class ShowNotifications(val network: OmniaNetwork?) : OmniaAccountsEvent
    data class SetNotifyLevel(val network: OmniaNetwork, val level: OmniaNotifyLevel) : OmniaAccountsEvent

    /** Asks to log out of [network] (or one specific [accountId] on it); [ConfirmLogOut] executes via provisioning API. */
    data class LogOut(val network: OmniaNetwork, val accountId: String? = null, val accountName: String? = null) : OmniaAccountsEvent
    data object ConfirmLogOut : OmniaAccountsEvent
    data object DismissLogOut : OmniaAccountsEvent
}

private val OmniaNetwork.loginCommand: String
    get() = when (this) {
        // Never pass `messenger-lite-android`: Facebook locks accounts on Messenger Lite password logins.
        // Plain `login` lets the Meta bridge present its safe web/cookie login flow.
        OmniaNetwork.Meta -> "login"
        OmniaNetwork.Instagram -> "login android"
        else -> "login"
    }

/** The bridge bot of [network] on [client]'s server, e.g. `@whatsappbot:example.com`. */
private fun MatrixClient.bridgeBot(network: OmniaNetwork) = UserId("@${network.bridge}bot:${userIdServerName()}")

@Inject
class OmniaAccountsPresenter(
    private val client: MatrixClient,
    private val roomListDataSource: RoomListDataSource,
    private val networkNotifications: OmniaNetworkNotifications,
    private val serviceStatus: OmniaServiceStatus,
    private val bridgeLogins: OmniaBridgeLogins,
) : Presenter<OmniaAccountsState> {
    @Composable
    override fun present(): OmniaAccountsState {
        val coroutineScope = rememberCoroutineScope()
        var isShown by remember { mutableStateOf(false) }
        var openRoom by remember { mutableStateOf<RoomId?>(null) }
        var isGoogleSignInShown by remember { mutableStateOf(false) }
        var notificationsFor by remember { mutableStateOf<OmniaNetwork?>(null) }
        var managingNetwork by remember { mutableStateOf<OmniaNetwork?>(null) }
        var networkAccounts by remember { mutableStateOf<OmniaAccountsState.NetworkAccounts>(OmniaAccountsState.NetworkAccounts.Idle) }
        var accountsJob by remember { mutableStateOf<Job?>(null) }
        var isRefreshing by remember { mutableStateOf(false) }
        var loginFor by remember { mutableStateOf<OmniaNetwork?>(null) }
        var returnToNetworkAfterLogin by remember { mutableStateOf<OmniaNetwork?>(null) }
        var logOut by remember { mutableStateOf<OmniaAccountsState.LogOut?>(null) }
        var appLoginBridges by remember { mutableStateOf(emptySet<String>()) }
        val loginModel = remember(loginFor) {
            loginFor?.let { OmniaNetworkLoginModel(it, bridgeLogins, coroutineScope, onExit = { loginFor = null }) }
        }
        val loginContent = loginModel?.content?.collectAsState()?.value
        val notifyLevels by networkNotifications.levels.collectAsState()
        val status by serviceStatus.status.collectAsState()
        val syncState by client.syncService.syncState.collectAsState()

        fun loadAccounts(network: OmniaNetwork) {
            accountsJob?.cancel()
            networkAccounts = OmniaAccountsState.NetworkAccounts.Loading
            accountsJob = coroutineScope.launch {
                val result = bridgeLogins.accounts(network.bridge)
                if (managingNetwork != network) return@launch
                networkAccounts = result.fold(
                    onSuccess = { OmniaAccountsState.NetworkAccounts.Loaded(it.toImmutableList()) },
                    onFailure = { OmniaAccountsState.NetworkAccounts.Error(it.message.orEmpty().ifBlank { "Could not reach bridge" }) },
                )
            }
        }

        // Re-read when the sheet opens, so it's current.
        LaunchedEffect(isShown) {
            if (isShown) {
                launch { appLoginBridges = bridgeLogins.available().orEmpty() }
                serviceStatus.refresh()
            }
        }
        // Only watch the counts while the sheet is open.
        val counts = if (isShown) roomListDataSource.omnia.networkCounts.collectAsState().value else emptyMap()

        fun handleEvent(event: OmniaAccountsEvent) {
            when (event) {
                OmniaAccountsEvent.Show -> isShown = true
                is OmniaAccountsEvent.ShowNetwork -> {
                    isShown = true
                    notificationsFor = null
                    managingNetwork = event.network
                    loadAccounts(event.network)
                }
                is OmniaAccountsEvent.ManageNetwork -> {
                    notificationsFor = null
                    managingNetwork = event.network
                    if (event.network != null) {
                        loadAccounts(event.network)
                    } else {
                        accountsJob?.cancel()
                        networkAccounts = OmniaAccountsState.NetworkAccounts.Idle
                    }
                }
                OmniaAccountsEvent.Refresh -> {
                    if (isRefreshing) return
                    isRefreshing = true
                    bridgeLogins.clearCache()
                    val currentNetwork = managingNetwork
                    if (currentNetwork != null) loadAccounts(currentNetwork)
                    coroutineScope.launch {
                        try {
                            appLoginBridges = bridgeLogins.available().orEmpty()
                            serviceStatus.refresh()
                        } finally {
                            isRefreshing = false
                        }
                    }
                }
                is OmniaAccountsEvent.LogIn -> {
                    returnToNetworkAfterLogin = managingNetwork ?: if (isShown) event.network else null
                    isShown = false
                    loginFor = event.network
                }
                OmniaAccountsEvent.Hide -> {
                    isShown = false
                    notificationsFor = null
                    managingNetwork = null
                    accountsJob?.cancel()
                    networkAccounts = OmniaAccountsState.NetworkAccounts.Idle
                }
                is OmniaAccountsEvent.ShowNotifications -> notificationsFor = event.network
                is OmniaAccountsEvent.SetNotifyLevel -> coroutineScope.launch {
                    networkNotifications.set(event.network, event.level).onFailure { Timber.e(it, "Could not save notification settings") }
                }
                is OmniaAccountsEvent.OpenBridge -> coroutineScope.launch(
                    CoroutineExceptionHandler { _, e -> Timber.e(e, "Could not open the bridge chat") }
                ) {
                    openRoom = client.openBridgeChat(event.network, if (event.login) listOf(event.network.loginCommand) else emptyList())
                    isShown = false
                }
                OmniaAccountsEvent.RoomOpened -> openRoom = null
                is OmniaAccountsEvent.LogOut -> logOut = OmniaAccountsState.LogOut(
                    network = event.network,
                    accountId = event.accountId,
                    accountName = event.accountName,
                )
                OmniaAccountsEvent.DismissLogOut -> if (logOut?.inProgress != true) logOut = null
                OmniaAccountsEvent.ConfirmLogOut -> {
                    val target = logOut ?: return
                    if (target.inProgress) return
                    logOut = target.copy(inProgress = true, error = null)
                    coroutineScope.launch {
                        val result = if (target.accountId != null) {
                            bridgeLogins.logOutAccount(target.network.bridge, target.accountId)
                        } else {
                            bridgeLogins.logOut(target.network.bridge)
                        }
                        result
                            .onSuccess {
                                logOut = null
                                if (managingNetwork == target.network) loadAccounts(target.network)
                                serviceStatus.refresh()
                            }
                            .onFailure {
                                Timber.w(it, "Could not log out of ${target.network.bridge}")
                                logOut = target.copy(inProgress = false, error = it.message.orEmpty())
                            }
                    }
                }
                OmniaAccountsEvent.SignInToGoogle -> {
                    isShown = false
                    isGoogleSignInShown = true
                }
                OmniaAccountsEvent.CancelGoogleSignIn -> isGoogleSignInShown = false
                is OmniaAccountsEvent.GoogleSignedIn -> {
                    isGoogleSignInShown = false
                    coroutineScope.launch(CoroutineExceptionHandler { _, e -> Timber.e(e, "Could not log in to Google Messages") }) {
                        val messages = listOf("login google", googleMessagesLoginReply(event.cookies))
                        openRoom = client.openBridgeChat(OmniaNetwork.GoogleMessages, messages)
                    }
                }
            }
        }

        return OmniaAccountsState(
            isShown = isShown,
            networks = OmniaNetwork.entries.map {
                OmniaAccountsState.Network(it, counts[it] ?: 0, notifyLevels[it] ?: OmniaNotifyLevel.All, status?.networks?.get(it))
            }.toImmutableList(),
            openRoom = openRoom,
            isGoogleSignInShown = isGoogleSignInShown,
            notificationsFor = notificationsFor,
            managingNetwork = managingNetwork,
            networkAccounts = networkAccounts,
            isRefreshing = isRefreshing,
            appLoginBridges = appLoginBridges,
            logOut = logOut,
            server = status?.let { s ->
                OmniaAccountsState.Server(
                    isStale = s.isStale(),
                    checkedAt = s.checkedAt,
                    bridgesDown = s.networks.values.count { it.state == OmniaLinkState.BridgeDown },
                    phoneOffline = syncState == SyncState.Offline,
                    allWorking = s.overall() == OmniaHealth.Good,
                )
            },
            login = if (loginFor != null && loginModel != null && loginContent != null) {
                OmniaNetworkLoginState(loginFor!!, loginContent) { loginEvent ->
                    when (loginEvent) {
                        OmniaNetworkLoginEvent.Close, OmniaNetworkLoginEvent.Done, OmniaNetworkLoginEvent.UseBot -> {
                            val network = loginFor!!
                            val returnTo = returnToNetworkAfterLogin
                            returnToNetworkAfterLogin = null
                            loginModel.close()
                            loginFor = null
                            coroutineScope.launch { serviceStatus.refresh() }
                            when (loginEvent) {
                                OmniaNetworkLoginEvent.Done -> if (returnTo != null) {
                                    isShown = true
                                    managingNetwork = returnTo
                                    loadAccounts(returnTo)
                                }
                                OmniaNetworkLoginEvent.Close -> if (returnTo != null) {
                                    isShown = true
                                    if (managingNetwork == returnTo) loadAccounts(returnTo)
                                }
                                OmniaNetworkLoginEvent.UseBot -> handleEvent(
                                    if (network == OmniaNetwork.GoogleMessages) {
                                        OmniaAccountsEvent.SignInToGoogle
                                    } else {
                                        OmniaAccountsEvent.OpenBridge(network, login = true)
                                    }
                                )
                                else -> Unit
                            }
                        }
                        else -> loginModel.onEvent(loginEvent)
                    }
                }
            } else {
                null
            },
            eventSink = ::handleEvent,
        )
    }
}

/** Finds or creates the chat with [network]'s bridge bot and sends it [messages], in order. Null if it can't. */
private suspend fun MatrixClient.openBridgeChat(network: OmniaNetwork, messages: List<String>): RoomId? {
    val bot = bridgeBot(network)
    val roomId = findDM(bot).getOrNull() ?: createDM(bot, isEncrypted = false).getOrElse {
        Timber.e(it, "Could not open a chat with $bot")
        return null
    }
    if (messages.isNotEmpty()) {
        getJoinedRoom(roomId)?.use { room ->
            for (message in messages) {
                room.liveTimeline.sendMessage(body = message, htmlBody = null, intentionalMentions = emptyList())
                    .onFailure { Timber.e(it, "Could not send a login message to $bot") }
            }
        }
    }
    return roomId
}

/** The Accounts sheet; [onOpenRoom] is only used if a user falls back to a bot on an unsupported login step. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaAccountsSheet(state: OmniaAccountsState, onOpenRoom: (RoomId) -> Unit) {
    LaunchedEffect(state.openRoom) {
        state.openRoom?.let {
            onOpenRoom(it)
            state.eventSink(OmniaAccountsEvent.RoomOpened)
        }
    }
    state.login?.let { OmniaNetworkLoginWindow(it) }
    state.logOut?.let { OmniaLogOutDialogs(it, state.eventSink) }
    if (state.isGoogleSignInShown) {
        OmniaGoogleSignInDialog(
            onCookies = { state.eventSink(OmniaAccountsEvent.GoogleSignedIn(it)) },
            onDismiss = { state.eventSink(OmniaAccountsEvent.CancelGoogleSignIn) },
        )
    }
    if (!state.isShown) return
    // Fully open and scrollable: eight networks and the server row don't fit half a screen (LinkedIn was cut off).
    ModalBottomSheet(
        onDismissRequest = { state.eventSink(OmniaAccountsEvent.Hide) },
        scrollable = true,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        val notificationsItem = state.notificationsFor?.let { shown -> state.networks.firstOrNull { it.network == shown } }
        val managingItem = state.managingNetwork?.let { shown -> state.networks.firstOrNull { it.network == shown } }
        when {
            notificationsItem != null -> OmniaNetworkNotificationsContent(notificationsItem, state.eventSink)
            managingItem != null -> OmniaNetworkDetailContent(
                item = managingItem,
                accountsState = state.networkAccounts,
                isRefreshing = state.isRefreshing,
                eventSink = state.eventSink,
            )
            else -> OmniaAccountsContent(state)
        }
    }
}

@Composable
private fun OmniaAccountsContent(state: OmniaAccountsState) {
    Column(modifier = Modifier.padding(bottom = 16.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 4.dp),
        ) {
            Text(
                text = stringResource(OmniaR.string.omnia_accounts),
                style = ElementTheme.typography.fontHeadingSmMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { state.eventSink(OmniaAccountsEvent.Refresh) },
                enabled = !state.isRefreshing,
            ) {
                Icon(
                    imageVector = CompoundIcons.Restart(),
                    contentDescription = stringResource(OmniaR.string.omnia_accounts_refresh),
                    tint = ElementTheme.colors.iconSecondary,
                )
            }
        }
        Text(
            text = stringResource(OmniaR.string.omnia_accounts_hint),
            style = ElementTheme.typography.fontBodySmRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        state.server?.let { OmniaServerRow(it) }
        OmniaSettingsGroup {
            state.networks.forEach { item ->
                ListItem(
                    leadingContent = ListItemContent.Custom {
                        NetworkBadge(network = item.network, size = 32.dp, outlineColor = Color.Transparent, modifier = Modifier.size(32.dp))
                    },
                    supportingContent = {
                        val health = item.health
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (health != null && health.state != OmniaLinkState.Unknown) {
                                OmniaStatusDot(health.state)
                            }
                            Text(
                                listOfNotNull(
                                    when {
                                        health != null && health.state != OmniaLinkState.Unknown -> health.label()
                                        item.isConnected -> null
                                        else -> stringResource(OmniaR.string.omnia_accounts_not_connected)
                                    },
                                    health?.account?.takeIf { item.isConnected },
                                    // Proof that messages are getting through, not just that the bridge says it's connected.
                                    health?.lastMessageAt?.takeIf { item.isConnected && health.state != OmniaLinkState.Quiet }?.let {
                                        stringResource(OmniaR.string.omnia_status_last_message, relativeTime(it))
                                    },
                                    item.chatCount.takeIf { it > 0 }?.let { pluralStringResource(OmniaR.plurals.omnia_accounts_chats, it, it) },
                                    item.notifyLevel.takeIf { it != OmniaNotifyLevel.All }?.let { stringResource(it.label) },
                                ).joinToString(" · ")
                            )
                        }
                    },
                    trailingContent = ListItemContent.Custom {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { state.eventSink(OmniaAccountsEvent.ShowNotifications(item.network)) }) {
                                Icon(
                                    // Omnia: the bell shows the level: filled for all, outlined for mentions only, slashed for off.
                                    imageVector = when (item.notifyLevel) {
                                        OmniaNotifyLevel.All -> CompoundIcons.NotificationsSolid()
                                        OmniaNotifyLevel.MentionsOnly -> CompoundIcons.Notifications()
                                        OmniaNotifyLevel.Off -> CompoundIcons.NotificationsOff()
                                    },
                                    contentDescription = stringResource(
                                        OmniaR.string.omnia_network_notifications_state,
                                        item.network.displayName,
                                        stringResource(item.notifyLevel.label),
                                    ),
                                )
                            }
                            // Google Messages' chats stay after a logout, so without the server's status the chat count says nothing.
                            val statusKnown = item.health?.let { it.state != OmniaLinkState.Unknown } == true
                            val showsManage = item.isConnected && (item.network != OmniaNetwork.GoogleMessages || statusKnown)
                            if (showsManage) {
                                TextButton(
                                    text = stringResource(OmniaR.string.omnia_accounts_manage),
                                    onClick = { state.eventSink(OmniaAccountsEvent.ManageNetwork(item.network)) },
                                )
                            } else {
                                TextButton(
                                    text = stringResource(OmniaR.string.omnia_accounts_log_in),
                                    onClick = { state.eventSink(OmniaAccountsEvent.LogIn(item.network)) },
                                )
                            }
                        }
                    },
                    onClick = { state.eventSink(OmniaAccountsEvent.ManageNetwork(item.network)) },
                ) {
                    Text(item.network.displayName)
                }
            }
        }
    }
}

/** In-app management view for one network: connection health, live accounts with per-account logout/reconnect, add account, and notifications. */
@Composable
private fun OmniaNetworkDetailContent(
    item: OmniaAccountsState.Network,
    accountsState: OmniaAccountsState.NetworkAccounts,
    isRefreshing: Boolean,
    eventSink: (OmniaAccountsEvent) -> Unit,
) {
    val context = LocalContext.current
    Column(modifier = Modifier.padding(bottom = 24.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
        ) {
            IconButton(onClick = { eventSink(OmniaAccountsEvent.ManageNetwork(null)) }) {
                Icon(imageVector = CompoundIcons.ArrowLeft(), contentDescription = stringResource(CommonStrings.action_back))
            }
            NetworkBadge(network = item.network, size = 28.dp, outlineColor = Color.Transparent, modifier = Modifier.size(28.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = item.network.displayName,
                style = ElementTheme.typography.fontHeadingSmMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { eventSink(OmniaAccountsEvent.Refresh) },
                enabled = !isRefreshing && accountsState !is OmniaAccountsState.NetworkAccounts.Loading,
            ) {
                Icon(
                    imageVector = CompoundIcons.Restart(),
                    contentDescription = stringResource(OmniaR.string.omnia_accounts_refresh),
                    tint = ElementTheme.colors.iconSecondary,
                )
            }
        }

        // Connection status summary card.
        val health = item.health
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .background(ElementTheme.colors.bgSubtleSecondary, RoundedCornerShape(12.dp))
                .padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (health != null && health.state != OmniaLinkState.Unknown) {
                    OmniaStatusDot(health.state)
                }
                Text(
                    text = when {
                        health != null && health.state != OmniaLinkState.Unknown -> health.label()
                        item.isConnected -> stringResource(OmniaR.string.omnia_status_connected)
                        else -> stringResource(OmniaR.string.omnia_accounts_not_connected)
                    },
                    style = ElementTheme.typography.fontBodyMdMedium,
                )
            }
            val meta = listOfNotNull(
                health?.lastMessageAt?.takeIf { item.isConnected }?.let {
                    stringResource(OmniaR.string.omnia_status_last_message, relativeTime(it))
                },
                item.chatCount.takeIf { it > 0 }?.let { pluralStringResource(OmniaR.plurals.omnia_accounts_chats, it, it) },
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    text = meta,
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
        }

        // Connected accounts section.
        Text(
            text = stringResource(OmniaR.string.omnia_accounts_connected_accounts),
            style = ElementTheme.typography.fontBodySmMedium,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        )
        when (accountsState) {
            OmniaAccountsState.NetworkAccounts.Idle,
            OmniaAccountsState.NetworkAccounts.Loading -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = stringResource(OmniaR.string.omnia_accounts_loading),
                        style = ElementTheme.typography.fontBodyMdRegular,
                        color = ElementTheme.colors.textSecondary,
                    )
                }
            }
            is OmniaAccountsState.NetworkAccounts.Error -> {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = stringResource(OmniaR.string.omnia_accounts_load_failed, accountsState.message),
                        style = ElementTheme.typography.fontBodySmRegular,
                        color = ElementTheme.colors.textCriticalPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            text = stringResource(OmniaR.string.omnia_login_try_again),
                            onClick = { eventSink(OmniaAccountsEvent.Refresh) },
                        )
                        Button(
                            text = stringResource(OmniaR.string.omnia_accounts_log_in),
                            onClick = { eventSink(OmniaAccountsEvent.LogIn(item.network)) },
                        )
                    }
                }
            }
            is OmniaAccountsState.NetworkAccounts.Loaded -> {
                if (accountsState.accounts.isEmpty()) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = stringResource(OmniaR.string.omnia_accounts_none_connected, item.network.displayName),
                            style = ElementTheme.typography.fontBodyMdRegular,
                            color = ElementTheme.colors.textSecondary,
                        )
                        Button(
                            text = stringResource(OmniaR.string.omnia_accounts_log_in_to, item.network.displayName),
                            onClick = { eventSink(OmniaAccountsEvent.LogIn(item.network)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    accountsState.accounts.forEach { account ->
                        val needsReconnect = account.state == OmniaLinkState.NeedsLogin ||
                            account.state == OmniaLinkState.Error ||
                            account.state == OmniaLinkState.NotLoggedIn
                        ListItem(
                            supportingContent = {
                                val statusText = account.state.statusLabel()
                                val summary = listOfNotNull(statusText.takeIf { it.isNotEmpty() }, account.detail, account.message).joinToString(" · ")
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (account.state != OmniaLinkState.Unknown) {
                                        OmniaStatusDot(account.state)
                                    }
                                    if (summary.isNotEmpty()) Text(summary)
                                }
                            },
                            trailingContent = ListItemContent.Custom {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (needsReconnect) {
                                        TextButton(
                                            text = stringResource(OmniaR.string.omnia_accounts_reconnect),
                                            onClick = { eventSink(OmniaAccountsEvent.LogIn(item.network)) },
                                        )
                                    }
                                    TextButton(
                                        text = stringResource(OmniaR.string.omnia_accounts_log_out),
                                        destructive = true,
                                        onClick = {
                                            eventSink(
                                                OmniaAccountsEvent.LogOut(
                                                    network = item.network,
                                                    accountId = account.id,
                                                    accountName = account.name,
                                                )
                                            )
                                        },
                                    )
                                }
                            },
                        ) {
                            Text(account.name)
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    OutlinedButton(
                        text = stringResource(
                            if (item.network == OmniaNetwork.Discord) {
                                OmniaR.string.omnia_accounts_switch_account
                            } else {
                                OmniaR.string.omnia_accounts_add_account
                            }
                        ),
                        onClick = { eventSink(OmniaAccountsEvent.LogIn(item.network)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))

        // Notifications section inline for this network.
        Text(
            text = stringResource(OmniaR.string.omnia_accounts_notifications),
            style = ElementTheme.typography.fontBodySmMedium,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
        )
        OmniaNotifyLevel.entries.forEach { level ->
            ListItem(
                leadingContent = ListItemContent.RadioButton(selected = item.notifyLevel == level),
                onClick = { eventSink(OmniaAccountsEvent.SetNotifyLevel(item.network, level)) },
            ) {
                Text(stringResource(level.label))
            }
        }
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Settings())),
            supportingContent = { Text(stringResource(OmniaR.string.omnia_network_sound_hint)) },
            onClick = { context.openOmniaNetworkChannelSettings(item.network) },
        ) {
            Text(stringResource(OmniaR.string.omnia_network_sound))
        }
    }
}

/** Asks before logging out of an account or network, shows a spinner while it runs and the bridge's message if it fails. */
@Composable
private fun OmniaLogOutDialogs(logOut: OmniaAccountsState.LogOut, eventSink: (OmniaAccountsEvent) -> Unit) {
    val networkName = logOut.network.displayName
    val targetLabel = logOut.accountName?.takeIf { it.isNotBlank() } ?: networkName
    when {
        logOut.error != null -> ErrorDialog(
            content = stringResource(OmniaR.string.omnia_accounts_log_out_failed, targetLabel, logOut.error),
            onSubmit = { eventSink(OmniaAccountsEvent.DismissLogOut) },
        )
        logOut.inProgress -> ProgressDialog(text = stringResource(OmniaR.string.omnia_accounts_logging_out, targetLabel))
        else -> ConfirmationDialog(
            title = if (logOut.accountName != null) {
                stringResource(OmniaR.string.omnia_accounts_log_out_account_title, logOut.accountName)
            } else {
                stringResource(OmniaR.string.omnia_accounts_log_out_title, networkName)
            },
            content = if (logOut.accountName != null) {
                stringResource(OmniaR.string.omnia_accounts_log_out_account_message, logOut.accountName, networkName)
            } else {
                stringResource(OmniaR.string.omnia_accounts_log_out_message, networkName)
            },
            submitText = stringResource(OmniaR.string.omnia_accounts_log_out),
            destructiveSubmit = true,
            onSubmitClick = { eventSink(OmniaAccountsEvent.ConfirmLogOut) },
            onDismiss = { eventSink(OmniaAccountsEvent.DismissLogOut) },
        )
    }
}

/** The server's row at the top of the Accounts sheet: whether its status service is reporting, and bridges down. */
@Composable
private fun OmniaServerRow(server: OmniaAccountsState.Server) {
    val problem = server.isStale || server.bridgesDown > 0 || server.phoneOffline
    ListItem(
        leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Host())),
        supportingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OmniaStatusDot(if (problem) OmniaLinkState.Error else OmniaLinkState.Connected)
                Text(
                    when {
                        server.phoneOffline -> stringResource(OmniaR.string.omnia_status_phone_offline)
                        server.isStale -> stringResource(
                            OmniaR.string.omnia_status_server_stale,
                            server.checkedAt?.let { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)) } ?: "?",
                        )
                        server.bridgesDown > 0 -> pluralStringResource(OmniaR.plurals.omnia_status_bridges_down, server.bridgesDown, server.bridgesDown)
                        server.allWorking && server.checkedAt != null -> stringResource(OmniaR.string.omnia_status_checked, relativeTime(server.checkedAt))
                        else -> stringResource(OmniaR.string.omnia_status_server_ok)
                    }
                )
            }
        },
    ) {
        Text(stringResource(OmniaR.string.omnia_status_server))
    }
}

/** A small coloured dot: green when connected, amber when quiet, grey while reconnecting or logged out, red when something's wrong. */
@Composable
private fun OmniaStatusDot(state: OmniaLinkState) {
    val color = when (state) {
        OmniaLinkState.Connected -> ElementTheme.colors.iconSuccessPrimary
        OmniaLinkState.NeedsLogin, OmniaLinkState.Error, OmniaLinkState.BridgeDown -> ElementTheme.colors.iconCriticalPrimary
        OmniaLinkState.Quiet, OmniaLinkState.PhoneNeeded -> ElementTheme.colors.iconWarningPrimary
        else -> ElementTheme.colors.iconTertiary
    }
    Box(
        modifier = Modifier
            .padding(end = 6.dp)
            .size(8.dp)
            .background(color, CircleShape)
    )
}

@Composable
private fun OmniaLinkState.statusLabel(): String = when (this) {
    OmniaLinkState.Connected -> stringResource(OmniaR.string.omnia_status_connected)
    OmniaLinkState.Reconnecting -> stringResource(OmniaR.string.omnia_status_reconnecting)
    OmniaLinkState.NeedsLogin -> stringResource(OmniaR.string.omnia_status_needs_login)
    OmniaLinkState.Error -> stringResource(OmniaR.string.omnia_status_error)
    OmniaLinkState.NotLoggedIn -> stringResource(OmniaR.string.omnia_status_not_logged_in)
    OmniaLinkState.BridgeDown -> stringResource(OmniaR.string.omnia_status_bridge_down)
    OmniaLinkState.Quiet -> stringResource(OmniaR.string.omnia_status_quiet, "?")
    OmniaLinkState.PhoneNeeded -> stringResource(OmniaR.string.omnia_status_phone_needed)
    OmniaLinkState.Unknown -> ""
}

@Composable
private fun OmniaNetworkHealth.label(): String = when (state) {
    OmniaLinkState.Connected -> stringResource(OmniaR.string.omnia_status_connected)
    OmniaLinkState.Reconnecting -> stringResource(OmniaR.string.omnia_status_reconnecting)
    OmniaLinkState.NeedsLogin -> stringResource(OmniaR.string.omnia_status_needs_login)
    OmniaLinkState.Error -> listOfNotNull(stringResource(OmniaR.string.omnia_status_error), message).joinToString(": ")
    OmniaLinkState.NotLoggedIn -> stringResource(OmniaR.string.omnia_status_not_logged_in)
    OmniaLinkState.BridgeDown -> stringResource(OmniaR.string.omnia_status_bridge_down)
    OmniaLinkState.Quiet -> stringResource(OmniaR.string.omnia_status_quiet, lastMessageAt?.let { relativeTime(it) } ?: "?")
    // The bridge's own words say what to do (e.g. "Your phone hasn't been seen in over 12 days...").
    OmniaLinkState.PhoneNeeded -> message ?: stringResource(OmniaR.string.omnia_status_phone_needed)
    OmniaLinkState.Unknown -> ""
}

/** E.g. "12 minutes ago". */
@Composable
private fun relativeTime(time: Long): String =
    DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

/** A network's notification options, shown in the Accounts sheet in place of the list. */
@Composable
private fun OmniaNetworkNotificationsContent(item: OmniaAccountsState.Network, eventSink: (OmniaAccountsEvent) -> Unit) {
    val context = LocalContext.current
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            IconButton(onClick = { eventSink(OmniaAccountsEvent.ShowNotifications(null)) }) {
                Icon(imageVector = CompoundIcons.ArrowLeft(), contentDescription = stringResource(CommonStrings.action_back))
            }
            Text(
                text = stringResource(OmniaR.string.omnia_network_notifications, item.network.displayName),
                style = ElementTheme.typography.fontHeadingSmMedium,
            )
        }
        OmniaNotifyLevel.entries.forEach { level ->
            ListItem(
                leadingContent = ListItemContent.RadioButton(selected = item.notifyLevel == level),
                onClick = { eventSink(OmniaAccountsEvent.SetNotifyLevel(item.network, level)) },
            ) {
                Text(stringResource(level.label))
            }
        }
        ListItem(
            leadingContent = ListItemContent.Icon(IconSource.Vector(CompoundIcons.Settings())),
            supportingContent = { Text(stringResource(OmniaR.string.omnia_network_sound_hint)) },
            onClick = { context.openOmniaNetworkChannelSettings(item.network) },
        ) {
            Text(stringResource(OmniaR.string.omnia_network_sound))
        }
    }
}

private val OmniaNotifyLevel.label: Int
    get() = when (this) {
        OmniaNotifyLevel.All -> OmniaR.string.omnia_notify_all
        OmniaNotifyLevel.MentionsOnly -> OmniaR.string.omnia_notify_mentions
        OmniaNotifyLevel.Off -> OmniaR.string.omnia_notify_off
    }

@PreviewsDayNight
@Composable
internal fun OmniaAccountsContentPreview() = ElementPreview {
    OmniaAccountsContent(
        OmniaAccountsState(
            isShown = true,
            networks = OmniaNetwork.entries.mapIndexed { index, network -> OmniaAccountsState.Network(network, index * 3) }.toImmutableList(),
            openRoom = null,
            isGoogleSignInShown = false,
            eventSink = {},
        )
    )
}

@PreviewsDayNight
@Composable
internal fun OmniaNetworkDetailContentPreview() = ElementPreview {
    OmniaNetworkDetailContent(
        item = OmniaAccountsState.Network(
            network = OmniaNetwork.WhatsApp,
            chatCount = 12,
            health = OmniaNetworkHealth(state = OmniaLinkState.Connected, account = "+61 400 000 000"),
        ),
        accountsState = OmniaAccountsState.NetworkAccounts.Loaded(
            persistentListOf(
                OmniaBridgeAccount(id = "61400000000", name = "+61 400 000 000", state = OmniaLinkState.Connected),
                OmniaBridgeAccount(
                    id = "61411111111",
                    name = "Work phone",
                    detail = "+61 411 111 111",
                    state = OmniaLinkState.NeedsLogin,
                    message = "Session expired"
                ),
            )
        ),
        isRefreshing = false,
        eventSink = {},
    )
}
