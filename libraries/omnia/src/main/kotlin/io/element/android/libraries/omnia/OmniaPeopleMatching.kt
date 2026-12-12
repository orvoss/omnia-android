/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import io.element.android.libraries.matrix.api.core.RoomId

/** A one-to-one chat for [omniaPeopleGroups]: its rooms (a merged chat has several), name and members. */
class OmniaPersonCandidate(val roomIds: List<RoomId>, val name: String?, val userIds: List<String>)

/**
 * Which chats are the same person, as groups of indexes into [candidates], strongest evidence first:
 *
 * 1. The user's own contacts ([OmniaContactBook.contacts]) always join their chats.
 * 2. A shared phone number joins chats.
 * 3. A shared name joins chats only when it's safe: never two people with different phone numbers, never a name that
 *    several numbered people share (it's not known which one a chat without a number is), never into a different
 *    contact.
 *
 * Chats the user said are different people ([OmniaContactBook.apart]) are never joined by 2 or 3.
 */
fun omniaPeopleGroups(candidates: List<OmniaPersonCandidate>, book: OmniaContactBook): List<List<Int>> {
    val parent = IntArray(candidates.size) { it }
    fun find(i: Int): Int {
        var root = i
        while (parent[root] != root) root = parent[root]
        var node = i
        while (parent[node] != root) {
            val next = parent[node]
            parent[node] = root
            node = next
        }
        return root
    }

    val keys = candidates.map { mergeKeys(it.name, it.userIds) }
    val phones = keys.map { chatKeys -> chatKeys.filterTo(HashSet()) { it.startsWith("phone:") } }
    val contactIds = candidates.map { candidate -> book.contactOf(candidate.roomIds)?.id }
    // Per group (by its root): its phone numbers, contact and rooms.
    val groupPhones = HashMap<Int, MutableSet<String>>()
    val groupContact = HashMap<Int, String>()
    val groupRooms = HashMap<Int, MutableSet<RoomId>>()
    candidates.forEachIndexed { i, candidate ->
        groupPhones[i] = phones[i].toMutableSet()
        contactIds[i]?.let { groupContact[i] = it }
        groupRooms[i] = candidate.roomIds.toMutableSet()
    }

    fun join(a: Int, b: Int) {
        val ra = find(a)
        val rb = find(b)
        if (ra == rb) return
        parent[rb] = ra
        groupPhones.getValue(ra) += groupPhones.remove(rb).orEmpty()
        groupRooms.getValue(ra) += groupRooms.remove(rb).orEmpty()
        groupContact.remove(rb)?.let { groupContact.putIfAbsent(ra, it) }
    }

    fun keptApart(ra: Int, rb: Int): Boolean {
        val roomsA = groupRooms.getValue(ra)
        val roomsB = groupRooms.getValue(rb)
        return book.apart.any { (x, y) -> (x in roomsA && y in roomsB) || (y in roomsA && x in roomsB) }
    }

    fun differentContacts(ra: Int, rb: Int): Boolean {
        val a = groupContact[ra]
        val b = groupContact[rb]
        return a != null && b != null && a != b
    }

    // 1. The user's contacts.
    candidates.indices.groupBy { contactIds[it] }.forEach { (contactId, members) ->
        if (contactId != null) members.drop(1).forEach { join(members.first(), it) }
    }

    // 2. Phone numbers.
    val byPhone = HashMap<String, MutableList<Int>>()
    phones.forEachIndexed { i, chatPhones -> chatPhones.forEach { byPhone.getOrPut(it) { mutableListOf() } += i } }
    byPhone.values.forEach { members ->
        members.drop(1).forEach { other ->
            val ra = find(members.first())
            val rb = find(other)
            if (ra != rb && !keptApart(ra, rb) && !differentContacts(ra, rb)) join(ra, rb)
        }
    }

    // 3. Names, where they can only mean one person.
    val byName = HashMap<String, MutableList<Int>>()
    keys.forEachIndexed { i, chatKeys -> chatKeys.filter { it.startsWith("name:") }.forEach { byName.getOrPut(it) { mutableListOf() } += i } }
    byName.values.forEach { members ->
        if (members.size < 2) return@forEach
        // Several people with this name and their own numbers: a chat without a number could be any of them.
        val numbered = members.map(::find).filter { groupPhones.getValue(it).isNotEmpty() }.distinct()
        if (numbered.size > 1) return@forEach
        members.drop(1).forEach { other ->
            val ra = find(members.first())
            val rb = find(other)
            if (ra == rb || keptApart(ra, rb) || differentContacts(ra, rb)) return@forEach
            val phonesA = groupPhones.getValue(ra)
            val phonesB = groupPhones.getValue(rb)
            if (phonesA.isNotEmpty() && phonesB.isNotEmpty() && phonesA.none { it in phonesB }) return@forEach
            join(ra, rb)
        }
    }

    return candidates.indices.groupBy(::find).values.toList()
}
