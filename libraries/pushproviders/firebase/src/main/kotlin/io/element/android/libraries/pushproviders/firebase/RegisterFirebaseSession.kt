/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2023-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.pushproviders.firebase

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import io.element.android.libraries.core.meta.BuildMeta
import io.element.android.libraries.core.meta.BuildType
import io.element.android.libraries.di.annotations.ApplicationContext
import io.element.android.libraries.pushproviders.firebase.util.runFirebaseTask
import timber.log.Timber

fun interface RegisterFirebaseSession {
    /**
     * Register the device to Firebase Messaging.
     */
    suspend operator fun invoke(): Result<Unit>
}

@ContributesBinding(AppScope::class)
class DefaultRegisterFirebaseSession(
    @ApplicationContext private val context: Context,
    private val buildMeta: BuildMeta,
    private val isPlayServiceAvailable: IsPlayServiceAvailable,
) : RegisterFirebaseSession {
    override suspend operator fun invoke(): Result<Unit> {
        // 'app should always check the device for a compatible Google Play services APK before accessing Google Play services features'
        isPlayServiceAvailable.checkAvailableOrThrow()
        // Omnia: guard Firebase calls until runtime config has initialised FirebaseApp.
        val isDebug = buildMeta.buildType == BuildType.DEBUG || context.packageName.endsWith(".debug")
        if (!OmniaFirebaseRuntime.ensureInitialized(context, isDebug)) {
            return Result.failure(IllegalStateException("Firebase is not initialised yet"))
        }
        return runFirebaseTask { FirebaseMessaging.getInstance().register() }
            .onFailure { Timber.e(it, "## registerFirebaseMessaging() : failed") }
            // Change return type from Void! to Unit
            .map {}
    }
}
