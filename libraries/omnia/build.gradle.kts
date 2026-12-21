import extension.setupDependencyInjection
import extension.testCommonDependencies

/*
 * Copyright 2026 orvoss.
 *
 * SPDX-License-Identifier: AGPL-3.0-only.
 * Please see LICENSE files in the repository root for full details.
 */

// Omnia: code specific to the Omnia server and its bridges, kept out of upstream modules.
plugins {
    id("io.element.android-compose-library")
}

android {
    namespace = "io.element.android.libraries.omnia"
    // Omnia: Robolectric tests (e.g. OmniaClipboardPendingTest) read the module's strings.
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }
}

setupDependencyInjection()

dependencies {
    implementation(projects.libraries.di)
    implementation(projects.libraries.core)
    implementation(projects.libraries.matrix.api)
    implementation(projects.libraries.sessionStorage.api)
    implementation(projects.libraries.designsystem)
    implementation(libs.serialization.json)
    implementation(libs.omnia.mlkit.translate)
    implementation(libs.omnia.mlkit.languageid)
    // Omnia: the delivery check reads the networks' apps' notifications (OmniaDeliveryCheck).
    implementation(libs.androidx.corektx)
    implementation(libs.coroutines.core)
    // Omnia: chat themes' colours (OmniaChatPalette).
    implementation(libs.omnia.material)

    testCommonDependencies(libs)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.libraries.sessionStorage.test)
    testImplementation(projects.libraries.htmlrenderer.api)
}
