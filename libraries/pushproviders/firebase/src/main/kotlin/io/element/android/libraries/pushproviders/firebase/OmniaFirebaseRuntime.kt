/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

package io.element.android.libraries.pushproviders.firebase

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import io.element.android.libraries.omnia.OmniaFirebaseConfig
import io.element.android.libraries.omnia.OmniaServerConfigStore
import timber.log.Timber

/**
 * Omnia: initialises [FirebaseApp] at runtime from the Firebase options fetched from
 * `/_omnia/provision/client-config` instead of baking Firebase credentials into APK resources.
 * Safe to call repeatedly and when no Firebase config has been fetched yet.
 */
object OmniaFirebaseRuntime {
    private val lock = Any()

    /**
     * Ensures the default [FirebaseApp] is initialised with [config] (choosing `debug` vs `release` appId via
     * [isDebug]). Returns true if a default [FirebaseApp] is ready for Firebase calls.
     */
    fun ensureInitialized(context: Context, config: OmniaFirebaseConfig?, isDebug: Boolean): Boolean {
        val appContext = context.applicationContext
        synchronized(lock) {
            val existing = runCatching { FirebaseApp.getApps(appContext) }
                .getOrDefault(emptyList())
                .firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
            if (config == null || !config.isUsable(isDebug)) {
                return existing != null
            }
            val appId = config.appId(isDebug)
            if (existing != null) {
                val opts = existing.options
                if (opts.projectId == config.projectId &&
                    opts.apiKey == config.apiKey &&
                    opts.applicationId == appId &&
                    opts.gcmSenderId.orEmpty() == config.senderId
                ) {
                    return true
                }
                runCatching { existing.delete() }
            }
            val builder = FirebaseOptions.Builder()
                .setProjectId(config.projectId)
                .setApiKey(config.apiKey)
                .setApplicationId(appId)
            if (config.senderId.isNotBlank()) builder.setGcmSenderId(config.senderId)
            if (config.storageBucket.isNotBlank()) builder.setStorageBucket(config.storageBucket)
            if (config.databaseUrl.isNotBlank()) builder.setDatabaseUrl(config.databaseUrl)
            val initialized = runCatching {
                FirebaseApp.initializeApp(appContext, builder.build()) != null
            }.onFailure {
                Timber.w(it, "Omnia: failed to initialise FirebaseApp at runtime")
            }.getOrDefault(false)
            if (initialized) {
                runCatching { FirebaseMessaging.getInstance().isAutoInitEnabled = true }
            }
            return initialized
        }
    }

    /** Loads cached [OmniaServerConfigStore] if needed and initialises [FirebaseApp] when configured. */
    fun ensureInitialized(context: Context, isDebug: Boolean): Boolean {
        val appContext = context.applicationContext
        OmniaServerConfigStore.ensureLoaded(appContext)
        return ensureInitialized(appContext, OmniaServerConfigStore.current.firebase, isDebug)
    }
}
