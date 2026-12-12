/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.messages.impl.omnia

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import io.element.android.features.messages.impl.timeline.model.TimelineItem
import io.element.android.features.messages.impl.timeline.model.event.TimelineItemTextBasedContent
import io.element.android.features.messages.impl.timeline.model.event.captionOrNull
import io.element.android.libraries.matrix.api.core.EventId
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.timeline.item.event.getDisambiguatedDisplayName
import io.element.android.libraries.omnia.OmniaNamespace
import io.element.android.libraries.omnia.OmniaNetwork
import io.element.android.libraries.omnia.R as OmniaR

// The To-Do app (github.com/orvoss/todo-app): its quick add window takes shared text, plus who it's from and a link back.
private fun todoPackage(): String {
    val ns = OmniaNamespace.current
    return if (ns.endsWith(".omnia") && ns != OmniaNamespace.DEFAULT) {
        "${ns.removeSuffix(".omnia")}.todo"
    } else {
        "com.orvos.todo"
    }
}

/** The text "Make task" turns into a task: a message's body, or a file's or album's caption. */
internal fun omniaTaskTextOf(item: TimelineItem.Event): String? =
    ((item.content as? TimelineItemTextBasedContent)?.body ?: item.content.captionOrNull())?.takeIf { it.isNotBlank() }

/** A `matrix:` link to [eventId], which omnia opens at that message (https matrix.to links open in the browser). */
internal fun omniaMessageLink(roomId: RoomId, eventId: EventId): String =
    "matrix:roomid/${roomId.value.removePrefix("!")}/e/${eventId.value.removePrefix("$")}"

/** Opens To-Do's quick add with [item]'s text, who sent it, and [link] back to it; a toast when To-Do isn't installed. */
internal fun openOmniaMakeTask(context: Context, item: TimelineItem.Event, link: String?) {
    val text = omniaTaskTextOf(item) ?: return
    val name = if (item.isMine) null else item.senderProfile.getDisambiguatedDisplayName(item.senderId)
    val from = listOfNotNull(name, OmniaNetwork.ofUser(item.senderId)?.displayName).joinToString(" on ").ifEmpty { null }
    val pkg = todoPackage()
    val intent = Intent(Intent.ACTION_SEND)
        .setClassName(pkg, "$pkg.quickadd.QuickAddActivity")
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text)
        .putExtra("$pkg.extra.FROM", from)
        .putExtra("$pkg.extra.LINK", link)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, OmniaR.string.omnia_make_task_no_app, Toast.LENGTH_SHORT).show()
    }
}
