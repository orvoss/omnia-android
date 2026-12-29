/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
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
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.libraries.designsystem.preview.ElementPreview
import io.element.android.libraries.designsystem.preview.PreviewsDayNight
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.Surface
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.omnia.OmniaBottomBarLayout
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber
import io.element.android.libraries.omnia.R as OmniaR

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
        private val DEFAULT = persistentListOf(OmniaView.Inbox, OmniaView.Archive, OmniaView.Reminders, OmniaView.People)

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

/** The light pill behind a selected item, like Beeper's. */
@Composable
internal fun omniaSelectedHighlight(): Color = ElementTheme.colors.iconPrimary.copy(alpha = 0.14f)

/**
 * Omnia: a flat, full-width navigation bar with every list named under its icon, like WhatsApp's and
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
    // Five names side by side: with larger text than this "Reminders" doesn't fit.
    val density = LocalDensity.current
    val barDensity = Density(density.density, density.fontScale.coerceAtMost(NAVIGATION_BAR_MAX_FONT_SCALE))
    Surface(color = ElementTheme.colors.bgCanvasDefault, modifier = modifier.fillMaxWidth()) {
        androidx.compose.foundation.layout.Column {
            androidx.compose.material3.HorizontalDivider(thickness = 0.5.dp, color = ElementTheme.colors.borderDisabled)
            CompositionLocalProvider(LocalDensity provides barDensity) {
                Row(
                    modifier = Modifier
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .heightIn(min = 64.dp)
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
}

private const val NAVIGATION_BAR_MAX_FONT_SCALE = 1.3f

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
                        .align(Alignment.TopStart)
                        // From the icon's top corner outwards, past the pill when it's wide: "99+" covered the icon.
                        .offset(x = 32.dp, y = (-3).dp)
                        .wrapContentWidth(align = Alignment.Start, unbounded = true)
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
 * Omnia: a search field under the title, like WhatsApp's and Telegram's, which opens search, with the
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
            barViews = persistentListOf(OmniaView.Inbox, OmniaView.Archive, OmniaView.Reminders, OmniaView.People),
            selectedView = OmniaView.Inbox,
            onViewClick = {},
            onSpacesClick = {},
            onEditClick = {},
        )
    }
}
