/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.matrix.api.todevice

import io.element.android.libraries.matrix.api.core.UserId

/**
 * Omnia: a to-device message of a type the SDK doesn't use itself, from [MatrixClient.customToDeviceMessages].
 *
 * @param content the message's content, as raw JSON.
 * @param isEncrypted whether it was sent encrypted; an unencrypted one's [senderId] is only what the homeserver says.
 */
data class CustomToDeviceMessage(
    val eventType: String,
    val senderId: UserId,
    val content: String,
    val isEncrypted: Boolean,
)
