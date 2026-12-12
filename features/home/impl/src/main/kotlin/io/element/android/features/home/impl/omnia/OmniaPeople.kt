/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.home.impl.omnia

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.element.android.compound.theme.ElementTheme
import io.element.android.compound.tokens.generated.CompoundIcons
import io.element.android.features.home.impl.model.RoomListRoomSummary
import io.element.android.libraries.designsystem.theme.components.Icon
import io.element.android.libraries.designsystem.theme.components.IconButton
import io.element.android.libraries.designsystem.theme.components.Text
import io.element.android.libraries.matrix.api.core.MatrixPatterns
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.core.UserId
import io.element.android.libraries.omnia.NetworkBadge
import io.element.android.libraries.omnia.OmniaContactBook
import io.element.android.libraries.omnia.OmniaFilterChip
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.OmniaPersonCandidate
import io.element.android.libraries.omnia.mergeKeys
import io.element.android.libraries.omnia.omniaPeopleGroups
import io.element.android.libraries.omnia.phoneNumberIn
import io.element.android.libraries.ui.strings.CommonStrings
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import java.text.Collator
import java.text.Normalizer
import java.util.Locale
import io.element.android.libraries.omnia.R as OmniaR

/**
 * Omnia: a person in the People list, a unified contact: their one-to-one chats across networks, one per network and
 * number (a merged chat counts once, with all its networks), newest first.
 */
@Immutable
data class OmniaPerson(
    val chats: ImmutableList<OmniaPersonChat>,
    /** The name the user gave them, if any (the entry's name is this, else their newest chat's). */
    val contactName: String? = null,
) {
    /** Chats not merged with each other yet: "Merge" puts them together. */
    val canMerge: Boolean get() = chats.size >= 2

    /** Every room of every chat, for the contacts store. */
    val roomIds: List<RoomId> get() = chats.flatMap { it.roomIds }

    val phone: String? get() = chats.firstNotNullOfOrNull { it.phone }
}

@Immutable
data class OmniaPersonChat(
    val roomId: RoomId,
    val networks: ImmutableList<OmniaNetwork>,
    val name: String?,
    /** All the chat's rooms: [roomId] and, for a merged chat, the others. */
    val roomIds: ImmutableList<RoomId> = persistentListOf(roomId),
    val phone: String? = null,
    val latestEventTimestamp: Long? = null,
)

private val COMBINING_MARKS = Regex("\\p{Mn}+")

/** Lowercase, accent-stripped key for People sorting and filtering (matching `omnia-windows`'s `searchKey`). */
internal fun omniaPeopleSearchKey(text: String): String =
    COMBINING_MARKS.replace(Normalizer.normalize(text.trim(), Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

/** The letter section header for [name]: its first letter without accents in uppercase, or `#` for anything else. */
internal fun omniaPersonLetter(name: String?): String {
    val first = omniaPeopleSearchKey(name.orEmpty()).firstOrNull() ?: return "#"
    return if (first.isLetter()) first.uppercaseChar().toString() else "#"
}

/** Sorts People A–Z by shown name (case- and accent-insensitive), placing `#` entries last. */
internal fun sortOmniaPeople(rows: List<RoomListRoomSummary>): List<RoomListRoomSummary> {
    val collator = Collator.getInstance(Locale.ENGLISH).apply { strength = Collator.PRIMARY }
    return rows.withIndex()
        .sortedWith { a, b ->
            val rankA = if (omniaPersonLetter(a.value.name) == "#") 1 else 0
            val rankB = if (omniaPersonLetter(b.value.name) == "#") 1 else 0
            if (rankA != rankB) return@sortedWith rankA - rankB
            val cmp = collator.compare(omniaPeopleSearchKey(a.value.name.orEmpty()), omniaPeopleSearchKey(b.value.name.orEmpty()))
            if (cmp != 0) cmp else a.index - b.index
        }
        .map { it.value }
}

/** Filters People to entries whose name (or chat names/phone/networks) contains every word of [query]. */
internal fun filterOmniaPeople(rows: List<RoomListRoomSummary>, query: String): List<RoomListRoomSummary> {
    val words = omniaPeopleSearchKey(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return rows
    return rows.filter { row ->
        val haystack = buildString {
            append(omniaPeopleSearchKey(row.name.orEmpty()))
            row.omniaPerson?.let { person ->
                person.phone?.let { append(' ').append(omniaPeopleSearchKey(it)) }
                person.chats.forEach { chat ->
                    chat.name?.let { append(' ').append(omniaPeopleSearchKey(it)) }
                    chat.networks.forEach { net -> append(' ').append(omniaPeopleSearchKey(net.displayName)) }
                }
            }
        }
        words.all { it in haystack }
    }
}

/**
 * The People list: one-to-one chats grouped by person ([omniaPeopleGroups]: the user's contacts, then phone numbers,
 * then names where they're unambiguous), each shown as the person's newest chat with every network's badge. Of several
 * chats on one network with the same number (or none) only the newest is kept (a bridge's duplicate rooms), unless the
 * user put them in the contact. Sorted A–Z by shown name (`#` last), matching `omnia-windows`.
 */
internal fun List<RoomListRoomSummary>.groupedIntoPeople(book: OmniaContactBook = OmniaContactBook()): List<RoomListRoomSummary> {
    val candidates = map { OmniaPersonCandidate(it.roomIds(), it.name, it.heroes.map { hero -> hero.id }) }
    val grouped = omniaPeopleGroups(candidates, book).map { members ->
        val newestFirst = members.map { this[it] }.sortedByDescending { it.latestEventTimestamp ?: Long.MIN_VALUE }
        val contact = book.contactOf(newestFirst.flatMap { it.roomIds() })
        val covered = HashSet<String>()
        val kept = newestFirst.filter { chat ->
            val heroIds = chat.heroes.map { it.id }
            val phone = mergeKeys(chat.name, heroIds).firstOrNull { it.startsWith("phone:") }.orEmpty()
            // On networks without phone numbers (Telegram, Instagram, Messenger, Discord, Signal), distinct ghost IDs
            // are different accounts with the same name: keep both so the user can separate them ("Not this person").
            val accountId = if (phone.isNotEmpty()) {
                phone
            } else {
                heroIds.firstOrNull { rawId ->
                    if (!MatrixPatterns.isUserId(rawId)) return@firstOrNull false
                    val userId = UserId(rawId)
                    val net = OmniaNetwork.ofUser(userId)
                    net != null && net != OmniaNetwork.GoogleMessages && !OmniaNetwork.isBridgeBot(userId)
                }.orEmpty()
            }
            val slots = chat.networksOf().ifEmpty { listOf(null) }.map { "${it?.name}|$accountId" }
            val inContact = contact != null && chat.roomIds().any { it in contact.rooms }
            ((slots - covered).isNotEmpty() || inContact).also { covered += slots }
        }
        val newest = kept.first()
        val person = OmniaPerson(
            chats = kept.map { chat ->
                OmniaPersonChat(
                    roomId = chat.roomId,
                    networks = chat.networksOf().toImmutableList(),
                    name = chat.name,
                    roomIds = chat.roomIds().toImmutableList(),
                    phone = phoneNumberIn(chat.name, chat.heroes.map { it.id }),
                    latestEventTimestamp = chat.latestEventTimestamp,
                )
            }.toImmutableList(),
            contactName = contact?.name,
        )
        newest.copy(
            name = contact?.name ?: newest.name,
            mergedNetworks = if (kept.size > 1) kept.flatMap { it.networksOf() }.distinct().toImmutableList() else newest.mergedNetworks,
            omniaPerson = person,
            // The person is unread if any of their chats is.
            numberOfUnreadMessages = kept.sumOf { it.numberOfUnreadMessages },
            numberOfUnreadNotifications = kept.sumOf { it.numberOfUnreadNotifications },
            numberOfUnreadMentions = kept.sumOf { it.numberOfUnreadMentions },
            isMarkedUnread = kept.any { it.isMarkedUnread },
        )
    }
    return sortOmniaPeople(grouped)
}

private fun RoomListRoomSummary.roomIds(): List<RoomId> = listOf(roomId) + mergedRoomIds

private fun RoomListRoomSummary.networksOf(): List<OmniaNetwork> = (listOfNotNull(network) + mergedNetworks).distinct()

/** Quick filter box above the People list: narrows entries by name, phone, or network as you type. */
@Composable
internal fun OmniaPeopleFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(ElementTheme.colors.bgSubtleSecondary)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = CompoundIcons.Search(),
            contentDescription = null,
            tint = ElementTheme.colors.iconSecondary,
            modifier = Modifier.size(18.dp),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (query.isEmpty()) {
                Text(
                    text = stringResource(OmniaR.string.omnia_people_filter_placeholder),
                    style = ElementTheme.typography.fontBodyMdRegular,
                    color = ElementTheme.colors.textSecondary,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = ElementTheme.typography.fontBodyMdRegular.copy(color = ElementTheme.colors.textPrimary),
                cursorBrush = SolidColor(ElementTheme.colors.iconAccentPrimary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            IconButton(
                onClick = { onQueryChange("") },
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = CompoundIcons.Close(),
                    contentDescription = stringResource(CommonStrings.action_clear),
                    tint = ElementTheme.colors.iconSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * In the People list, a person's chats as tappable network chips under their name, in place of the message preview.
 * Tapping the row itself opens their contact card ([OmniaContactSheet]).
 */
@Composable
internal fun OmniaPersonChats(
    person: OmniaPerson,
    onOpenChat: (RoomId) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        person.chats.forEach { chat ->
            OmniaFilterChip(
                label = chat.networks.joinToString(" + ") { it.displayName }.ifEmpty { chat.name.orEmpty() },
                selected = false,
                onClick = { onOpenChat(chat.roomId) },
                leadingIcon = chat.networks.firstOrNull()?.let { network -> { NetworkBadge(network = network, size = 16.dp) } },
            )
        }
    }
}
