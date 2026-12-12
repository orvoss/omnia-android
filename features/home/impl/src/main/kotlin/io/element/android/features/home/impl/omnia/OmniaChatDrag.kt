/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.RoomId
import kotlin.math.hypot
import kotlin.math.roundToInt
import io.element.android.libraries.omnia.R as OmniaR

/** Where a dragged chat (or multi-selection) is hovering: a folder, the pinned circles, or the plain list. */
sealed interface OmniaDropTarget {
    data class Folder(val folderId: String) : OmniaDropTarget
    data object Pinned : OmniaDropTarget
    data object List : OmniaDropTarget
}

/** What dropping dragged chats onto a target does (matching `omnia-windows`'s `chatDrop.ts`). */
sealed interface OmniaDropAction {
    data class AddToFolder(val folderId: String, val roomIds: List<RoomId>) : OmniaDropAction
    data class Pin(val roomIds: List<RoomId>) : OmniaDropAction
    data class RemoveFromFolder(val roomIds: List<RoomId>) : OmniaDropAction
}

/**
 * Pure drop-action rules matching `omnia-windows/ui/src/lib/chatDrop.ts`:
 * - On a folder: chats not in that folder move into it.
 * - On the pinned circles: top-level chats not pinned yet get pinned (a chat inside a folder wouldn't show as a circle).
 * - On the plain list: chats currently inside a folder leave it.
 */
internal fun omniaDropAction(items: List<RoomListRoomSummary>, target: OmniaDropTarget): OmniaDropAction? {
    val chats = items.filter { it.omniaCanSelect() }
    if (chats.isEmpty()) return null
    fun pick(predicate: (RoomListRoomSummary) -> Boolean): List<RoomId> =
        chats.filter(predicate).map { it.roomId }.distinct()
    return when (target) {
        is OmniaDropTarget.Folder -> {
            val rooms = pick { it.omniaFolderParentId != target.folderId }
            if (rooms.isNotEmpty()) OmniaDropAction.AddToFolder(target.folderId, rooms) else null
        }
        OmniaDropTarget.Pinned -> {
            val rooms = pick { it.omniaFolderParentId == null && !it.isFavorite }
            if (rooms.isNotEmpty()) OmniaDropAction.Pin(rooms) else null
        }
        OmniaDropTarget.List -> {
            val rooms = pick { it.omniaFolderParentId != null }
            if (rooms.isNotEmpty()) OmniaDropAction.RemoveFromFolder(rooms) else null
        }
    }
}

/** The chats a drag starting on [row] carries: all selected chats if [row] is selected, else just [row]. */
internal fun omniaDragItems(
    row: RoomListRoomSummary,
    selected: Set<RoomId>,
    listed: List<RoomListRoomSummary>,
): List<RoomListRoomSummary> {
    if (!row.omniaCanSelect()) return emptyList()
    if (row.roomId !in selected) return listOf(row)
    return listed.filter { it.roomId in selected && it.omniaCanSelect() }
}

/** State holder for chat list drag-and-drop into folders, out of folders, and onto the pinned circles. */
@Stable
class OmniaChatDragState {
    var draggingItems by mutableStateOf<List<RoomListRoomSummary>>(emptyList())
        private set
    var pointerInRoot by mutableStateOf(Offset.Zero)
        private set
    var hoveredTarget by mutableStateOf<OmniaDropTarget?>(null)
        private set
    var containerPositionInRoot by mutableStateOf(Offset.Zero)

    private val folderBounds = LinkedHashMap<String, MutableMap<String, Rect>>()
    private var pinnedBounds: Rect? = null
    private var listBounds: Rect? = null

    val isDragging: Boolean get() = draggingItems.isNotEmpty()

    fun canDropOn(target: OmniaDropTarget): Boolean =
        isDragging && omniaDropAction(draggingItems, target) != null

    fun registerFolderBound(folderId: String, key: String, rect: Rect) {
        folderBounds.getOrPut(folderId) { LinkedHashMap() }[key] = rect
    }

    fun unregisterFolderBound(folderId: String, key: String) {
        folderBounds[folderId]?.remove(key)
        if (folderBounds[folderId]?.isEmpty() == true) folderBounds.remove(folderId)
    }

    fun registerPinnedBounds(rect: Rect?) {
        pinnedBounds = rect
    }

    fun registerListBounds(rect: Rect?) {
        listBounds = rect
    }

    fun start(items: List<RoomListRoomSummary>, positionInRoot: Offset) {
        if (items.isEmpty()) return
        draggingItems = items
        pointerInRoot = positionInRoot
        updateHover(positionInRoot)
    }

    fun move(positionInRoot: Offset) {
        if (!isDragging) return
        pointerInRoot = positionInRoot
        updateHover(positionInRoot)
    }

    fun finish(): OmniaDropAction? {
        val action = hoveredTarget?.let { omniaDropAction(draggingItems, it) }
        cancel()
        return action
    }

    fun cancel() {
        draggingItems = emptyList()
        hoveredTarget = null
    }

    private fun updateHover(point: Offset) {
        val target = targetAt(point)
        hoveredTarget = target?.takeIf { omniaDropAction(draggingItems, it) != null }
    }

    private fun targetAt(point: Offset): OmniaDropTarget? {
        for ((folderId, rects) in folderBounds) {
            if (rects.values.any { it.contains(point) }) {
                return OmniaDropTarget.Folder(folderId)
            }
        }
        if (pinnedBounds?.contains(point) == true) return OmniaDropTarget.Pinned
        if (listBounds?.contains(point) == true) return OmniaDropTarget.List
        return null
    }
}

@Composable
internal fun rememberOmniaChatDragState(): OmniaChatDragState = remember { OmniaChatDragState() }

/**
 * Attaches long-press-to-drag onto a chat row while preserving normal tap, vertical scroll, horizontal swipe, and
 * long-press-without-drag (which invokes [onLongClick] when released).
 */
@Composable
internal fun Modifier.omniaChatDragSource(
    enabled: Boolean,
    dragState: OmniaChatDragState,
    itemsProvider: () -> List<RoomListRoomSummary>,
    onLongClick: () -> Unit,
    onDrop: (OmniaDropAction) -> Unit,
): Modifier {
    if (!enabled) return this
    val haptic = LocalHapticFeedback.current
    val latestItemsProvider by rememberUpdatedState(itemsProvider)
    val latestOnLongClick by rememberUpdatedState(onLongClick)
    val latestOnDrop by rememberUpdatedState(onDrop)
    var rowCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return this
        .onGloballyPositioned { rowCoords = it }
        .pointerInput(dragState) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val longPress = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val items = latestItemsProvider()
                val startLocal = longPress.position
                var dragging = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            if (dragging) {
                                dragState.finish()?.let(latestOnDrop)
                            } else {
                                latestOnLongClick()
                            }
                            break
                        }
                        val dx = change.position.x - startLocal.x
                        val dy = change.position.y - startLocal.y
                        val rootPos = (rowCoords?.takeIf { it.isAttached }?.positionInRoot() ?: Offset.Zero) + change.position
                        if (!dragging && items.isNotEmpty() && hypot(dx.toDouble(), dy.toDouble()) > slop) {
                            dragging = true
                            dragState.start(items, rootPos)
                        }
                        if (dragging) {
                            change.consume()
                            dragState.move(rootPos)
                        }
                    }
                } finally {
                    if (dragging && dragState.isDragging) {
                        dragState.cancel()
                    }
                }
            }
        }
}

/** Floating pill following the pointer while dragging one or more chats. */
@Composable
internal fun OmniaDragGhost(
    dragState: OmniaChatDragState,
    modifier: Modifier = Modifier,
) {
    val items = dragState.draggingItems
    if (items.isEmpty()) return
    val localOffset = dragState.pointerInRoot - dragState.containerPositionInRoot
    val label = if (items.size == 1) {
        items.first().name.orEmpty().ifEmpty { items.first().roomId.value }
    } else {
        stringResource(OmniaR.string.omnia_drag_chats_count, items.size)
    }
    val shape = RoundedCornerShape(20.dp)
    Row(
        modifier = modifier
            .offset { IntOffset((localOffset.x - 48f).roundToInt(), (localOffset.y - 72f).roundToInt()) }
            .shadow(8.dp, shape)
            .background(ElementTheme.colors.bgCanvasDefault, shape)
            .border(1.5.dp, ElementTheme.colors.bgAccentRest, shape)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = ElementTheme.typography.fontBodyMdMedium,
            color = ElementTheme.colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
