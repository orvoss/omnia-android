/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.KeyboardDoubleArrowDown
import androidx.compose.material.icons.outlined.Password
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.OmniaBottomBarLayout
import io.element.android.libraries.omnia.omniaCleanLayout
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber
import io.element.android.libraries.omnia.R as OmniaR

/** The bottom bar's height, which is also the round filter and search buttons' size, like Beeper's. */
internal val OMNIA_BAR_HEIGHT = 44.dp
private val ITEM_HEIGHT = 32.dp
private val BAR_PADDING = (OMNIA_BAR_HEIGHT - ITEM_HEIGHT) / 2

/** The lists the user can put in the bottom bar; the Spaces button (which opens the sheet with all of them) is always there. */
const val OMNIA_MAX_BAR_VIEWS = 4

/** A list's name and outlined icon, as in Beeper's bar and Spaces sheet. */
val OmniaView.labelRes: Int
    get() = when (this) {
        OmniaView.Inbox -> OmniaR.string.omnia_view_inbox
        OmniaView.Archive -> OmniaR.string.omnia_view_archive
        OmniaView.Reminders -> OmniaR.string.omnia_view_reminders
        OmniaView.SendLater -> OmniaR.string.omnia_view_send_later
        OmniaView.Requests -> OmniaR.string.omnia_view_requests
        OmniaView.LowPriority -> OmniaR.string.omnia_low_priority
        OmniaView.Hidden -> OmniaR.string.omnia_view_hidden
        OmniaView.Codes -> OmniaR.string.omnia_view_codes
        OmniaView.People -> OmniaR.string.omnia_view_people
    }

val OmniaView.icon: ImageVector
    get() = when (this) {
        OmniaView.Inbox -> Icons.Outlined.Inbox
        OmniaView.Archive -> Icons.Outlined.Archive
        OmniaView.Reminders -> Icons.Outlined.Schedule
        OmniaView.SendLater -> Icons.Outlined.Update
        OmniaView.Requests -> Icons.Outlined.Email
        OmniaView.LowPriority -> Icons.Outlined.KeyboardDoubleArrowDown
        OmniaView.Hidden -> Icons.Outlined.VisibilityOff
        OmniaView.Codes -> Icons.Outlined.Password
        OmniaView.People -> Icons.Outlined.People
    }

/** The list's id in account data `app.omnia.bottom_bar` ([OmniaBottomBarLayout]), shared with the desktop clients. */
val OmniaView.syncId: String
    get() = when (this) {
        OmniaView.Inbox -> "inbox"
        OmniaView.Archive -> "archive"
        OmniaView.Reminders -> "reminders"
        OmniaView.SendLater -> "send_later"
        OmniaView.Requests -> "requests"
        OmniaView.LowPriority -> "low_priority"
        OmniaView.Hidden -> "hidden"
        OmniaView.Codes -> "codes"
        OmniaView.People -> "people"
    }

/**
 * Which lists the user put in the bottom bar (chosen with Edit in the Spaces sheet), in the bar's order. Synced to every
 * omnia device through [layout] (account data); also kept in SharedPreferences `omnia`, so the bar shows at once on
 * start and stays this phone's own until a list has been synced.
 */
@Stable
class OmniaBarViews(
    private val preferences: SharedPreferences?,
    private val layout: OmniaBottomBarLayout? = null,
    private val coroutineScope: CoroutineScope? = null,
) {
    var views: ImmutableList<OmniaView> by mutableStateOf(read())
        private set

    fun setInBar(view: OmniaView, inBar: Boolean) {
        val chosen = if (inBar) (views - view) + view else views - view
        if (chosen.size > OMNIA_MAX_BAR_VIEWS) return
        save(chosen)
    }

    /** Moves [view] one place towards the start of the bar. */
    fun moveUp(view: OmniaView) {
        val index = views.indexOf(view)
        if (index <= 0) return
        save(views.toMutableList().apply { add(index - 1, removeAt(index)) })
    }

    /** Takes the list another device synced ([OmniaBottomBarLayout.views]); ids this app doesn't know are left out. */
    fun applySynced(ids: List<String>) {
        val synced = fromIds(ids)
        if (synced == views) return
        views = synced
        preferences?.edit()?.putString(KEY, synced.joinToString(",") { it.name })?.apply()
    }

    private fun save(chosen: List<OmniaView>) {
        views = chosen.toImmutableList()
        preferences?.edit()?.putString(KEY, views.joinToString(",") { it.name })?.apply()
        val layout = layout ?: return
        val known = views.map { it.syncId }
        val all = OmniaView.entries.map { it.syncId }.toSet()
        coroutineScope?.launch { layout.setKnown(known, all).onFailure { Timber.w(it, "Could not sync the bottom bar") } }
    }

    private fun read(): ImmutableList<OmniaView> {
        val saved = preferences?.getString(KEY, null) ?: return DEFAULT
        // Saved in the bar's order (older versions saved them in the sheet's order, which reads the same way).
        return saved.split(',').mapNotNull { name -> OmniaView.entries.firstOrNull { it.name == name } }.distinct().toImmutableList()
    }

    companion object {
        private const val KEY = "bottom_bar_views"

        // Not Hidden: a button for it would show anyone holding the phone that there are hidden chats.
        private val DEFAULT = persistentListOf(OmniaView.Inbox, OmniaView.Archive, OmniaView.Reminders, OmniaView.LowPriority)

        internal fun fromIds(ids: List<String>): ImmutableList<OmniaView> =
            ids.mapNotNull { id -> OmniaView.entries.firstOrNull { it.syncId == id } }.distinct().take(OMNIA_MAX_BAR_VIEWS).toImmutableList()
    }
}

/** The bar's lists; [layout] (from the room list's state) syncs them, and is null in previews. */
@Composable
fun rememberOmniaBarViews(layout: OmniaBottomBarLayout? = null): OmniaBarViews {
    val context = LocalContext.current
    val inPreview = LocalInspectionMode.current
    val coroutineScope = rememberCoroutineScope()
    val barViews = remember(layout) {
        OmniaBarViews(if (inPreview) null else context.getSharedPreferences("omnia", Context.MODE_PRIVATE), layout, coroutineScope)
    }
    if (layout != null) {
        LaunchedEffect(layout) { layout.refresh() }
        val synced by layout.views.collectAsState()
        LaunchedEffect(synced) { synced?.let(barViews::applySynced) }
    }
    return barViews
}

/**
 * Omnia: Beeper's bottom bar: a round filter button, a pill with the chosen lists and the Spaces button (which opens the
 * Spaces sheet), and a round search button. A long press on the pill opens the sheet to choose the lists.
 */
@Composable
fun OmniaBottomBar(
    barViews: ImmutableList<OmniaView>,
    selectedView: OmniaView?,
    filtersShown: Boolean,
    onFilterClick: () -> Unit,
    onViewClick: (OmniaView) -> Unit,
    onSpacesClick: () -> Unit,
    onEditClick: () -> Unit,
    onSearchClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OmniaRoundBarButton(
            icon = CompoundIcons.Filter(),
            contentDescription = stringResource(OmniaR.string.omnia_filters),
            onClick = onFilterClick,
            size = OMNIA_BAR_HEIGHT,
            selected = filtersShown,
        )
        Surface(
            shape = CircleShape,
            color = ElementTheme.colors.bgSubtleSecondary,
            shadowElevation = omniaBarShadow(),
            border = omniaBarBorder(),
        ) {
            // Four items get Beeper's wide buttons; more are narrower so the bar still fits. The clean layout's are
            // narrower still, as its selected list also shows its name.
            val clean = omniaCleanLayout()
            val itemWidth = when {
                clean -> 40.dp
                barViews.size < OMNIA_MAX_BAR_VIEWS -> 56.dp
                else -> 48.dp
            }
            Row(modifier = Modifier.padding(BAR_PADDING)) {
                barViews.forEach { view ->
                    BarItem(
                        icon = view.icon,
                        contentDescription = stringResource(view.labelRes),
                        selected = view == selectedView,
                        showLabel = clean && view == selectedView,
                        width = itemWidth,
                        onClick = { onViewClick(view) },
                        onLongClick = onEditClick,
                    )
                }
                BarItem(
                    icon = Icons.Outlined.GridView,
                    contentDescription = stringResource(OmniaR.string.omnia_spaces),
                    selected = false,
                    width = itemWidth,
                    onClick = onSpacesClick,
                    onLongClick = onEditClick,
                )
            }
        }
        OmniaRoundBarButton(
            icon = CompoundIcons.Search(),
            contentDescription = stringResource(CommonStrings.action_search),
            onClick = onSearchClick,
            size = OMNIA_BAR_HEIGHT,
        )
    }
}

/**
 * Omnia: the list fades into the background behind the floating bar, so chats don't show through around it. Drawn over
 * the bottom of the chat list (`HomeView`); it takes no touches.
 */
@Composable
fun OmniaBottomFade(modifier: Modifier = Modifier) {
    val canvas = ElementTheme.colors.bgCanvasDefault
    val navigationBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Box(
        modifier = modifier
            .fillMaxWidth()
            // Solid from the bar's top edge, so a row under the bar fades out rather than showing cut text (the UI hill
            // climb jury, 2 of 3).
            .height(navigationBar + OMNIA_BAR_HEIGHT + 16.dp + 40.dp)
            .background(Brush.verticalGradient(0f to canvas.copy(alpha = 0f), 0.3f to canvas.copy(alpha = 0.85f), 0.5f to canvas, 1f to canvas)),
    )
}

/** Beeper's bar floats on a shadow; the clean layout's is flat, with a hairline border. */
@Composable
internal fun omniaBarShadow(): Dp = if (omniaCleanLayout()) 0.dp else 4.dp

@Composable
internal fun omniaBarBorder(): BorderStroke? =
    if (omniaCleanLayout()) BorderStroke(0.5.dp, ElementTheme.colors.borderInteractiveSecondary) else null

/** The light pill behind a selected item, like Beeper's. */
@Composable
internal fun omniaSelectedHighlight(): Color = ElementTheme.colors.iconPrimary.copy(alpha = 0.14f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BarItem(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    width: Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    showLabel: Boolean = false,
) {
    Row(
        modifier = Modifier
            .height(ITEM_HEIGHT)
            .then(if (showLabel) Modifier else Modifier.width(width))
            .clip(CircleShape)
            .background(if (selected) omniaSelectedHighlight() else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onClickLabel = contentDescription)
            .then(if (showLabel) Modifier.padding(horizontal = 12.dp) else Modifier),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = if (showLabel) null else contentDescription,
            tint = if (selected) ElementTheme.colors.iconPrimary else ElementTheme.colors.iconSecondary,
            modifier = Modifier.size(if (showLabel) 20.dp else 22.dp),
        )
        // The clean layout names the open list beside its icon.
        if (showLabel) {
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = contentDescription,
                style = ElementTheme.typography.fontBodySmMedium,
                color = ElementTheme.colors.textPrimary,
                maxLines = 1,
            )
        }
    }
}

/**
 * Omnia, clean layout: a flat, full-width navigation bar with every list named under its icon, like WhatsApp's and
 * Telegram's tabs, and More (the Spaces sheet) last. Search and filters move to the top ([OmniaSearchPill]). A long
 * press on any item opens the sheet to choose the lists. From the UI hill climb (round 5): the floating pill of unnamed
 * icons between two round buttons was the inbox's busiest part.
 */
@Composable
fun OmniaNavigationBar(
    barViews: ImmutableList<OmniaView>,
    selectedView: OmniaView?,
    onViewClick: (OmniaView) -> Unit,
    onSpacesClick: () -> Unit,
    onEditClick: () -> Unit,
    modifier: Modifier = Modifier,
    inboxUnreadCount: Int = 0,
) {
    Surface(color = ElementTheme.colors.bgCanvasDefault, modifier = modifier.fillMaxWidth()) {
        androidx.compose.foundation.layout.Column {
            androidx.compose.material3.HorizontalDivider(thickness = 0.5.dp, color = ElementTheme.colors.borderDisabled)
            Row(
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .height(64.dp)
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                barViews.forEach { view ->
                    NavigationItem(
                        icon = view.icon,
                        label = stringResource(view.labelRes),
                        selected = view == selectedView,
                        badgeCount = if (view == OmniaView.Inbox) inboxUnreadCount else 0,
                        onClick = { onViewClick(view) },
                        onLongClick = onEditClick,
                    )
                }
                NavigationItem(
                    icon = Icons.Outlined.GridView,
                    label = stringResource(OmniaR.string.omnia_more),
                    selected = false,
                    badgeCount = 0,
                    onClick = onSpacesClick,
                    onLongClick = onEditClick,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun androidx.compose.foundation.layout.RowScope.NavigationItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    androidx.compose.foundation.layout.Column(
        modifier = Modifier
            .weight(1f)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(width = 56.dp, height = 30.dp)
                    .clip(CircleShape)
                    .background(if (selected) ElementTheme.colors.bgAccentRest.copy(alpha = 0.16f) else Color.Transparent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) ElementTheme.colors.iconAccentPrimary else ElementTheme.colors.iconSecondary,
                    modifier = Modifier.size(22.dp),
                )
            }
            if (badgeCount > 0) {
                val badgeText = if (badgeCount > 99) "99+" else badgeCount.toString()
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 4.dp)
                        .clip(CircleShape)
                        .background(ElementTheme.colors.bgAccentRest)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = badgeText,
                        style = ElementTheme.typography.fontBodyXsMedium,
                        color = Color.White,
                        maxLines = 1,
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = ElementTheme.typography.fontBodyXsMedium,
            color = if (selected) ElementTheme.colors.textPrimary else ElementTheme.colors.textSecondary,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
}

/**
 * Omnia, clean layout: a search field under the title, like WhatsApp's and Telegram's, which opens search, with the
 * filter chips' toggle at its end (both were round buttons beside the bottom bar).
 */
@Composable
fun OmniaSearchPill(
    filtersShown: Boolean,
    onSearchClick: () -> Unit,
    onFilterClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
            .height(44.dp)
            .clip(CircleShape)
            .background(ElementTheme.colors.bgSubtleSecondary)
            .clickable(onClick = onSearchClick)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = CompoundIcons.Search(),
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
            modifier = Modifier.size(20.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = stringResource(OmniaR.string.omnia_search_chats),
            style = ElementTheme.typography.fontBodyLgRegular,
            color = ElementTheme.colors.textSecondary,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        androidx.compose.material3.IconButton(
            onClick = onFilterClick,
            modifier = Modifier
                .size(36.dp)
                .background(if (filtersShown) omniaSelectedHighlight() else Color.Transparent, CircleShape),
        ) {
            Icon(
                imageVector = CompoundIcons.Filter(),
                contentDescription = stringResource(OmniaR.string.omnia_filters),
                tint = if (filtersShown) ElementTheme.colors.iconPrimary else ElementTheme.colors.iconSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaNavigationBarPreview() = ElementPreview {
    androidx.compose.foundation.layout.Column {
        OmniaSearchPill(filtersShown = false, onSearchClick = {}, onFilterClick = {})
        OmniaNavigationBar(
            barViews = persistentListOf(OmniaView.Inbox, OmniaView.Archive, OmniaView.Reminders, OmniaView.LowPriority),
            selectedView = OmniaView.Inbox,
            onViewClick = {},
            onSpacesClick = {},
            onEditClick = {},
        )
    }
}

@PreviewsDayNight
@Composable
internal fun OmniaBottomBarPreview() = ElementPreview {
    OmniaBottomBar(
        barViews = persistentListOf(OmniaView.Inbox, OmniaView.Archive, OmniaView.Reminders),
        selectedView = OmniaView.Inbox,
        filtersShown = false,
        onFilterClick = {},
        onViewClick = {},
        onSpacesClick = {},
        onEditClick = {},
        onSearchClick = {},
    )
}
