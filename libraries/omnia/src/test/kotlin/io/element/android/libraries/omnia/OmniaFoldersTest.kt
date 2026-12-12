/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import com.google.common.truth.Truth.assertThat
import io.element.android.libraries.matrix.api.core.RoomId
import org.junit.Test

class OmniaFoldersTest {
    private val a = RoomId("!a:example.com")
    private val b = RoomId("!b:example.com")
    private val c = RoomId("!c:example.com")
    private val d = RoomId("!d:example.com")

    private val work = OmniaFolder(id = "work", name = "Work", rooms = listOf(a, b))
    private val family = OmniaFolder(id = "family", name = "Family", rooms = listOf(c))

    @Test
    fun `moving chats into a folder takes them out of any other`() {
        val moved = OmniaFolders.moved(listOf(work, family), 1, listOf(b, d))
        assertThat(moved).containsExactly(work.copy(rooms = listOf(a)), family.copy(rooms = listOf(c, b, d))).inOrder()
    }

    @Test
    fun `moving a merged chat also removes its secondary rooms from other folders`() {
        // Room a is a secondary room of the merged chat whose main room is d.
        val moved = OmniaFolders.moved(listOf(work, family), 1, listOf(d), alsoRemove = listOf(a))
        assertThat(moved).containsExactly(work.copy(rooms = listOf(b)), family.copy(rooms = listOf(c, d))).inOrder()
    }

    @Test
    fun `removing chats leaves the folder`() {
        assertThat(OmniaFolders.removed(listOf(work), listOf(a, b))).containsExactly(work.copy(rooms = emptyList()))
    }

    @Test
    fun `a chat's folder is found by any of its rooms`() {
        assertThat(OmniaFolders.folderOf(listOf(work, family), listOf(d, c))).isEqualTo(family)
        assertThat(OmniaFolders.folderOf(listOf(work, family), listOf(d))).isNull()
    }

    @Test
    fun `folders survive being stored`() {
        val folders = listOf(work, family.copy(muted = true, pinned = true), OmniaFolder(id = "empty", name = "Empty \"quoted\"", rooms = emptyList()))
        assertThat(OmniaFolders.parse(OmniaFolders.serialize(folders))).isEqualTo(folders)
    }

    @Test
    fun `bad stored data is ignored`() {
        assertThat(OmniaFolders.parse("not json")).isEmpty()
        assertThat(OmniaFolders.parse("""{"folders":[{"name":"No id"}, 3]}""")).isEmpty()
        // A room in two folders only counts in the first.
        val twice = """{"folders":[{"id":"1","name":"One","rooms":["${a.value}"]},{"id":"2","name":"Two","rooms":["${a.value}","${b.value}"]}]}"""
        assertThat(OmniaFolders.parse(twice)).containsExactly(
            OmniaFolder("1", "One", listOf(a)),
            OmniaFolder("2", "Two", listOf(b)),
        ).inOrder()
    }

    @Test
    fun `chats in folders are replaced by one entry per folder, where its first chat was`() {
        val list = listOf(listOf(d), listOf(b), listOf(c), listOf(a))
        val grouped = list.groupedIntoFolders(listOf(work, family), { it }) { folder, chats -> listOf(RoomId("!${folder.id}:x.y")) + chats.flatten() }
        assertThat(grouped).containsExactly(listOf(d), listOf(RoomId("!work:x.y"), b, a), listOf(RoomId("!family:x.y"), c)).inOrder()
    }

    @Test
    fun `without folders the list is unchanged`() {
        val list = listOf(listOf(a), listOf(b))
        assertThat(list.groupedIntoFolders(emptyList(), { it }) { _, _ -> error("no folders") }).isSameInstanceAs(list)
    }
}
