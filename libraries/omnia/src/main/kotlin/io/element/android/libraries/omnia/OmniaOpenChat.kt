/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

import androidx.compose.runtime.compositionLocalOf
import io.element.android.libraries.matrix.api.core.RoomId

/** The chat open beside the chat list (appnav's `OmniaTwoPane`), which the list marks; null when the list is alone. */
val LocalOmniaOpenChat = compositionLocalOf<RoomId?> { null }
