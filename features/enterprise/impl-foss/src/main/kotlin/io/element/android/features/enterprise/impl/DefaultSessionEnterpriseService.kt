/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.features.enterprise.impl

import dev.zacsweers.metro.ContributesBinding
import io.element.android.features.enterprise.api.SessionEnterpriseService
import io.element.android.libraries.di.SessionScope

@ContributesBinding(SessionScope::class)
class DefaultSessionEnterpriseService : SessionEnterpriseService {
    override suspend fun init() = Unit
    override suspend fun tweakMasUrl(url: String): String = url
    override suspend fun isElementCallAvailable(): Boolean = true

    // Omnia: new rooms and DMs are not encrypted. The bridges on omnia's own server read every message anyway, and an
    // unencrypted room lets the server search it, send scheduled messages and filter pushes (omnia-server docs/PLAN.md).
    override suspend fun isEncryptionDisabledByHomeserver(): Boolean = true
    override suspend fun arePublicRoomsDisabledByHomeserver(): Boolean = false
}
