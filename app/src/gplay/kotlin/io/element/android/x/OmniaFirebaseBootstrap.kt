/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.x

import android.content.Context
import io.element.android.libraries.omnia.OmniaServerConfigStore
import io.element.android.libraries.pushproviders.firebase.OmniaFirebaseRuntime

/** Initialises Firebase at runtime from cached/refreshed server client-config in gplay builds. */
object OmniaFirebaseBootstrap {
    fun init(context: Context) {
        val appContext = context.applicationContext
        val isDebug = BuildConfig.DEBUG || appContext.packageName.endsWith(".debug")
        OmniaFirebaseRuntime.ensureInitialized(appContext, OmniaServerConfigStore.current.firebase, isDebug)
        OmniaServerConfigStore.addListener { config ->
            OmniaFirebaseRuntime.ensureInitialized(appContext, config.firebase, isDebug)
        }
    }
}
