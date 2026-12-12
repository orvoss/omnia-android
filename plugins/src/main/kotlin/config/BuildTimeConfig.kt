/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

package config

object BuildTimeConfig {
    // Omnia: own package ID so it installs next to Element X, and its own name.
    const val APPLICATION_ID = "com.orvos.omnia"
    const val APPLICATION_NAME = "omnia" // Omnia: always written in lowercase.
    val METADATA_HOST_REVERSED: String? = "com.orvos.omnia"
    val OAUTH_CLIENT_URL_PATH: String? = "apps/android"
    val URL_WEBSITE: String? = null
    val URL_LOGO: String? = null
    val URL_COPYRIGHT: String? = null
    val URL_ACCEPTABLE_USE: String? = null
    val URL_PRIVACY: String? = null
    val URL_POLICY: String? = null
    val SERVICES_MAPTILER_BASE_URL: String? = null
    val SERVICES_MAPTILER_APIKEY: String? = null
    val SERVICES_MAPTILER_LIGHT_MAPID: String? = null
    val SERVICES_MAPTILER_DARK_MAPID: String? = null
    val SERVICES_POSTHOG_HOST: String? = null
    val SERVICES_POSTHOG_APIKEY: String? = null
    val SERVICES_SENTRY_DSN: String? = null
    val SERVICES_SENTRY_DSN_RUST: String? = null
    val BUG_REPORT_URL: String? = null
    // Omnia: bug reports go to omnia's own server (DefaultEnterpriseService.bugReportUrlFlow), labelled with this app name.
    val BUG_REPORT_APP_NAME: String? = "omnia-android"
    const val PUSH_CONFIG_INCLUDE_FIREBASE: Boolean = true
    const val PUSH_CONFIG_INCLUDE_UNIFIED_PUSH: Boolean = true
    val PUSHER_APP_ID_RELEASE: String? = null
    val PUSHER_APP_ID_DEBUG: String? = null
    val PUSHER_APP_ID_NIGHTLY: String? = null
    // Omnia: don't claim Element's app.element.io / mobile.element.io web links.
    const val ELEMENT_LINKS_ENABLED: Boolean = false
    const val ELEMENT_MOBILE_LINK_PATH: String = "/element/"
}
