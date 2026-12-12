/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.omnia

/**
 * How long after this phone changes one of Omnia's account data events a refresh leaves it alone: until sync has
 * caught up, the local store can still hold the old value.
 */
const val WRITE_SETTLE_MS = 60_000L
