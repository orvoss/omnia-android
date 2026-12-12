/*
 * Omnia launcher icon, replacing appicon/element. Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
plugins {
    id("io.element.android-library")
}

android {
    namespace = "com.orvos.omnia.appicon"

    buildTypes {
        register("nightly")
    }
}
