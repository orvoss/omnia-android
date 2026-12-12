/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.components.avatar.Avatar
import io.element.android.libraries.designsystem.components.avatar.AvatarData
import io.element.android.libraries.designsystem.components.avatar.AvatarSize
import io.element.android.libraries.designsystem.components.avatar.AvatarType
import io.element.android.libraries.designsystem.components.button.BackButton
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.CircularProgressIndicator
import io.element.android.libraries.designsystem.theme.components.FilledTextField
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.designsystem.theme.components.TopAppBar
import io.element.android.libraries.designsystem.theme.omniaThemeRoles
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.matrix.api.search.MessageSearch
import io.element.android.libraries.matrix.api.search.MessageSearchPaginationState
import io.element.android.libraries.matrix.api.search.MessageSearchResult
import io.element.android.libraries.matrix.api.timeline.item.event.ProfileDetails
import io.element.android.libraries.matrix.api.timeline.item.event.getDisambiguatedDisplayName
import io.element.android.libraries.omnia.isBridgeNoise
import io.element.android.libraries.omnia.omniaHighlightedSearchBody
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import timber.log.Timber
import java.text.DateFormat
import java.util.Date
import io.element.android.libraries.omnia.R as OmniaR

/** One message found by the search of a chat. */
data class OmniaChatSearchResult(
    val eventId: EventId,
    /** The room the message is in: one of a merged chat's. */
    val roomId: RoomId,
    val senderId: UserId,
    val senderName: String,
    val senderAvatarUrl: String?,
    val body: String,
    val timestamp: Long,
)

/**
 * Omnia: search inside one chat ("Search" in its ⋮ menu): a full-screen list of the chat's messages with the typed
 * words, newest first. Another screen can open it with [OmniaChatSearchEvent.Open] through `MessagesState.omniaChatSearch`.
 */
data class OmniaChatSearchState(
    val isShown: Boolean,
    /** The search field's text. */
    val queryState: TextFieldState,
    /** The typed words, as the search was last given them (trimmed), or null before the first search. */
    val query: String?,
    val results: ImmutableList<OmniaChatSearchResult>,
    /** A search or a next page is under way, or the typed words are about to be searched for. */
    val isLoading: Boolean,
    /** Searching failed. */
    val failed: Boolean,
    val eventSink: (OmniaChatSearchEvent) -> Unit,
)

sealed interface OmniaChatSearchEvent {
    data object Open : OmniaChatSearchEvent
    data object Close : OmniaChatSearchEvent

    /** The end of the list is near: load the next page. */
    data object LoadMore : OmniaChatSearchEvent
}

/** Search again with fewer than this many results shown, if there are more pages: the SDK's room filter is applied after its ranking. */
private const val FILL_RESULTS = 12
private const val MAX_PAGE_FAILURES = 3
internal const val OMNIA_CHAT_SEARCH_DEBOUNCE_MS = 300L

/**
 * [createSearch] makes the search when the screen opens ([OmniaChatSearchState.isShown]); it lives until the screen
 * closes. [isMe] tells the user's own messages, shown as "You".
 */
@OptIn(FlowPreview::class)
@Composable
fun presentOmniaChatSearch(
    createSearch: (CoroutineScope) -> MessageSearch,
    isMe: (UserId) -> Boolean,
    debounceMillis: Long = OMNIA_CHAT_SEARCH_DEBOUNCE_MS,
): OmniaChatSearchState {
    val coroutineScope = rememberCoroutineScope()
    var isShown by remember { mutableStateOf(false) }
    val queryState = rememberTextFieldState()
    var search by remember { mutableStateOf<MessageSearch?>(null) }
    var applied by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var wantsMore by remember { mutableStateOf(false) }
    var paginating by remember { mutableStateOf(false) }
    var pageFailures by remember { mutableIntStateOf(0) }

    // The search lives while the screen is open: its scope ends with it, which closes the SDK's search.
    LaunchedEffect(isShown) {
        if (!isShown) return@LaunchedEffect
        coroutineScope {
            search = createSearch(this)
            try {
                awaitCancellation()
            } finally {
                search = null
            }
        }
    }

    val current = search
    val emptyResults = remember { MutableStateFlow<ImmutableList<MessageSearchResult>>(persistentListOf()) }
    val emptyPagination = remember { MutableStateFlow<MessageSearchPaginationState>(MessageSearchPaginationState.Idle(endReached = true)) }
    val rawResults by (current?.results ?: emptyResults).collectAsState()
    val pagination by (current?.paginationState ?: emptyPagination).collectAsState()

    val typed = queryState.text.toString().trim()

    LaunchedEffect(current) {
        val activeSearch = current ?: return@LaunchedEffect
        var hasSearched = false
        snapshotFlow { queryState.text.toString().trim() }
            .distinctUntilChanged()
            // A cleared field clears the results at once; typing waits for a pause.
            .debounce { if (it.isEmpty()) 0L else debounceMillis }
            .collectLatest { query ->
                failed = false
                pageFailures = 0
                wantsMore = false
                // The SDK isn't asked for an empty query it was never given: its search for one is costly.
                if (query.isNotEmpty() || hasSearched) {
                    hasSearched = true
                    activeSearch.setQuery(query).onFailure {
                        Timber.w(it, "Could not search the chat")
                        failed = true
                    }
                }
                applied = query
            }
    }

    val shown = remember(rawResults) {
        // Bridge housekeeping and ads are hidden in the chat, so they aren't found either.
        rawResults
            .filterNot { isBridgeNoise(it.senderId, it.content) }
            .sortedByDescending { it.timestamp }
            .map { it.toChatSearchResult(isMe(it.senderId)) }
            .toImmutableList()
    }

    // The SDK filters one room's results after ranking all rooms', and a merged chat pages each room on its own, so
    // the next page is also asked for while little is shown.
    LaunchedEffect(current, applied, shown.size, pagination, wantsMore, paginating, pageFailures, failed) {
        val activeSearch = current ?: return@LaunchedEffect
        val query = applied?.takeIf { it.isNotEmpty() } ?: return@LaunchedEffect
        val idle = pagination as? MessageSearchPaginationState.Idle ?: return@LaunchedEffect
        if (idle.endReached || failed || paginating || pageFailures >= MAX_PAGE_FAILURES || query != typed) return@LaunchedEffect
        if (shown.size >= FILL_RESULTS && !wantsMore) return@LaunchedEffect
        paginating = true
        wantsMore = false
        // Not in this effect, which restarts at every change of the page's state and would cancel the page being loaded.
        coroutineScope.launch {
            try {
                activeSearch.paginate()
                    .onSuccess { pageFailures = 0 }
                    .onFailure {
                        Timber.w(it, "Could not load more search results")
                        pageFailures++
                    }
            } finally {
                paginating = false
            }
        }
    }

    fun handle(event: OmniaChatSearchEvent) {
        when (event) {
            OmniaChatSearchEvent.Open -> isShown = true
            OmniaChatSearchEvent.Close -> {
                isShown = false
                queryState.clearText()
                applied = null
                failed = false
                wantsMore = false
            }
            OmniaChatSearchEvent.LoadMore -> wantsMore = true
        }
    }

    val isLoading = typed.isNotEmpty() && !failed && (
        applied != typed ||
            pagination is MessageSearchPaginationState.Loading ||
            paginating ||
            // Waiting for the first results, or for pages that may still bring some.
            (shown.isEmpty() && (pagination as? MessageSearchPaginationState.Idle)?.endReached == false && pageFailures < MAX_PAGE_FAILURES)
        )
    return OmniaChatSearchState(
        isShown = isShown,
        queryState = queryState,
        query = applied,
        results = if (typed.isEmpty()) persistentListOf() else shown,
        isLoading = isLoading,
        failed = failed,
        eventSink = ::handle,
    )
}

private fun MessageSearchResult.toChatSearchResult(isMe: Boolean) = OmniaChatSearchResult(
    eventId = eventId,
    roomId = roomId,
    senderId = senderId,
    senderName = if (isMe) "" else senderProfile.getDisambiguatedDisplayName(senderId),
    senderAvatarUrl = (senderProfile as? ProfileDetails.Ready)?.avatarUrl,
    body = previewOf(content),
    timestamp = timestamp,
)

/** The chat search screen; [onResultClick] shows the message in the chat (the search closes first). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmniaChatSearchDialog(state: OmniaChatSearchState, onResultClick: (EventId) -> Unit) {
    if (!state.isShown) return
    val close = { state.eventSink(OmniaChatSearchEvent.Close) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column {
                TopAppBar(
                    navigationIcon = { BackButton(onClick = close) },
                    title = { OmniaChatSearchField(state) },
                )
                OmniaChatSearchContent(
                    state = state,
                    onResultClick = { eventId ->
                        close()
                        onResultClick(eventId)
                    },
                )
            }
        }
    }
}

@Composable
private fun OmniaChatSearchField(state: OmniaChatSearchState) {
    val focusRequester = remember { FocusRequester() }
    val label = stringResource(OmniaR.string.omnia_chat_search_hint)
    FilledTextField(
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .semantics { contentDescription = label },
        state = state.queryState,
        placeholder = { Text(label, color = ElementTheme.colors.textSecondary) },
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent,
        ),
        trailingIcon = if (state.queryState.text.isNotEmpty()) {
            @Composable {
                IconButton(
                    modifier = Modifier
                        .clip(CircleShape)
                        .size(20.dp),
                    onClick = { state.queryState.clearText() },
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = ElementTheme.colors.iconSecondary,
                        contentColor = ElementTheme.colors.iconOnSolidPrimary,
                    ),
                ) {
                    Icon(
                        modifier = Modifier.size(16.dp),
                        imageVector = CompoundIcons.Close(),
                        contentDescription = stringResource(CommonStrings.a11y_clear_search_field),
                    )
                }
            }
        } else {
            null
        },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

@Composable
private fun OmniaChatSearchContent(state: OmniaChatSearchState, onResultClick: (EventId) -> Unit) {
    val typed = state.queryState.text.toString().trim()
    when {
        typed.isEmpty() -> OmniaChatSearchMessage(stringResource(OmniaR.string.omnia_chat_search_empty))
        state.failed -> OmniaChatSearchMessage(stringResource(OmniaR.string.omnia_chat_search_failed))
        state.results.isEmpty() && state.isLoading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            CircularProgressIndicator(modifier = Modifier.padding(32.dp))
        }
        state.results.isEmpty() -> OmniaChatSearchMessage(stringResource(OmniaR.string.omnia_chat_search_none))
        else -> {
            val listState = rememberLazyListState()
            val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }
            // The query the results are for, so the highlight doesn't change while the next ones load.
            val highlighted = state.query.orEmpty()
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            LaunchedEffect(state.results.size, lastVisible) {
                if (lastVisible >= state.results.size - 5) state.eventSink(OmniaChatSearchEvent.LoadMore)
            }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(state.results, key = { "${it.roomId.value}${it.eventId.value}" }) { result ->
                    OmniaChatSearchRow(
                        result = result,
                        query = highlighted,
                        time = dateFormat.format(Date(result.timestamp)),
                        onClick = { onResultClick(result.eventId) },
                    )
                }
                if (state.isLoading) {
                    item(key = "loading") {
                        Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OmniaChatSearchMessage(text: String) {
    Text(
        text = text,
        style = ElementTheme.typography.fontBodyMdRegular,
        color = ElementTheme.colors.textSecondary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
    )
}

@Composable
private fun OmniaChatSearchRow(result: OmniaChatSearchResult, query: String, time: String, onClick: () -> Unit) {
    val name = result.senderName.ifEmpty { stringResource(CommonStrings.common_you) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Avatar(
            avatarData = AvatarData(result.senderId.value, name, result.senderAvatarUrl, AvatarSize.UserListItem),
            avatarType = AvatarType.User,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = name,
                    style = ElementTheme.typography.fontBodyMdMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = time,
                    style = ElementTheme.typography.fontBodySmRegular,
                    color = ElementTheme.colors.textSecondary,
                    maxLines = 1,
                )
            }
            val themeRoles = omniaThemeRoles()
            val highlight = themeRoles?.findHighlightText ?: ElementTheme.colors.textPrimary
            val highlightBg = themeRoles?.findHighlight ?: Color.Unspecified
            Text(
                text = remember(result.body, query, highlight, highlightBg) {
                    omniaHighlightedSearchBody(result.body, query, highlight, background = highlightBg)
                },
                style = ElementTheme.typography.fontBodyMdRegular,
                color = ElementTheme.colors.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal class OmniaChatSearchStateProvider : PreviewParameterProvider<OmniaChatSearchState> {
    private fun aResult(id: String, name: String, body: String, timestamp: Long) = OmniaChatSearchResult(
        eventId = EventId("\$$id"),
        roomId = RoomId("!room:server"),
        senderId = UserId("@$id:server"),
        senderName = name,
        senderAvatarUrl = null,
        body = body,
        timestamp = timestamp,
    )

    private fun aState(
        text: String = "",
        results: List<OmniaChatSearchResult> = emptyList(),
        isLoading: Boolean = false,
        failed: Boolean = false,
    ) = OmniaChatSearchState(
        isShown = true,
        queryState = TextFieldState(text),
        query = text.takeIf { it.isNotEmpty() },
        results = results.toImmutableList(),
        isLoading = isLoading,
        failed = failed,
        eventSink = {},
    )

    override val values = sequenceOf(
        aState(),
        aState(
            text = "dinner",
            results = listOf(
                aResult("ann", "Ann Lee", "Are we still on for dinner on Friday?", 1_700_000_000_000),
                aResult("bob", "Bob", "I booked the dinner place for 7", 1_699_900_000_000),
                aResult("me", "", "Dinner sounds great", 1_699_800_000_000),
            ),
        ),
        aState(text = "dinner", isLoading = true),
        aState(text = "zzzz"),
        aState(text = "dinner", failed = true),
    )
}

@PreviewsDayNight
@Composable
internal fun OmniaChatSearchPreview(@PreviewParameter(OmniaChatSearchStateProvider::class) state: OmniaChatSearchState) = ElementPreview {
    Surface(modifier = Modifier.fillMaxSize()) {
        Column {
            TopAppBar(navigationIcon = { BackButton(onClick = {}) }, title = { OmniaChatSearchField(state) })
            OmniaChatSearchContent(state = state, onResultClick = {})
        }
    }
}
