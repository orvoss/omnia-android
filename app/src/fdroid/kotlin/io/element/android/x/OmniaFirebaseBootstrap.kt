/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.x

import android.content.Context

/** No-op in F-Droid builds (Firebase is not included). */
object OmniaFirebaseBootstrap {
    fun init(context: Context) = Unit
}
