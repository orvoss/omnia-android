/*
 * Copyright (c) 2025 Element Creations Ltd.
 * Copyright 2022-2025 New Vector Ltd.
 *
 * SPDX-License-Identifier: AGPL-3.0-only OR LicenseRef-Element-Commercial.
 * Please see LICENSE files in the repository root for full details.
 */

@file:Suppress("UnstableApiUsage")

import com.android.build.api.variant.BuildConfigField
import com.android.build.api.variant.FilterConfiguration.FilterType.ABI
import com.android.build.gradle.internal.tasks.factory.dependsOn
import com.google.firebase.appdistribution.gradle.firebaseAppDistribution
import config.BuildTimeConfig
import extension.AssetCopyTask
import extension.GitBranchNameValueSource
import extension.GitRevisionValueSource
import extension.allEnterpriseImpl
import extension.allFeaturesImpl
import extension.allLibrariesImpl
import extension.allServicesImpl
import extension.buildConfigFieldStr
import extension.environmentOrGradleValue
import extension.locales
import extension.setupDependencyInjection
import extension.testCommonDependencies
import org.sonarqube.gradle.SonarResolverTask
import java.util.Locale

plugins {
    id("io.element.android-compose-application")
    // When using precompiled plugins, we need to apply the firebase plugin like this
    id(libs.plugins.firebaseAppDistribution.get().pluginId)
    id("kotlin-parcelize")
    alias(libs.plugins.licensee)
    alias(libs.plugins.kotlin.serialization)
    // To be able to update the firebase.xml files, uncomment and build the project
    // alias(libs.plugins.gms.google.services)
}

// Omnia: see the debug build type.
val omniaOptimizedDebug = providers.gradleProperty("omnia.optimizedDebug").orNull == "true"
// Omnia: the emulator test build (tools/omnia/e2e): "<server name> <base URL>" of the throwaway local Synapse it signs in
// to instead of omnia's server, and an adb-only test push receiver. Never set for a build that's shipped.
val omniaE2eHomeserver = providers.gradleProperty("omnia.e2eHomeserver").orNull
// Omnia: the N of a signed release's v*-omnia.N tag (omnia-release.yml), part of the version code.
val omniaReleaseNumber = providers.gradleProperty("omnia.releaseNumber").orNull?.toInt()?.also { require(it in 0..99) } ?: 0
// Omnia: only these ABIs ("arm64-v8a", comma-separated), with no universal APK. CI publishes only the arm64 APK, and
// packaging all five takes several minutes.
val omniaAbis = providers.gradleProperty("omnia.abis").orNull?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }

android {
    namespace = "io.element.android.x"

    // Omnia: release builds skip lint, to keep CI's release build within the small runner.
    lint {
        checkReleaseBuilds = false
    }

    defaultConfig {
        applicationId = BuildTimeConfig.APPLICATION_ID
        targetSdk = Versions.TARGET_SDK
        // Omnia: Element's version (YYMMRR) followed by two digits for omnia's release of it (the N of a v*-omnia.N tag,
        // -Pomnia.releaseNumber, 0 for other builds), so two omnia releases of one Element version can update each
        // other. With the ABI digit added below, 26.10.1 omnia.3 on arm64 is 261001032, above Element's 202610012 scheme.
        versionCode = (Versions.VERSION_CODE - 20_000_000) * 100 + omniaReleaseNumber
        versionName = if (omniaReleaseNumber > 0) "${Versions.VERSION_NAME}-omnia.$omniaReleaseNumber" else Versions.VERSION_NAME

        // Used by the activity-alias ".ElementLinksActivity" in AndroidManifest.xml
        manifestPlaceholders["elementLinksEnabled"] = BuildTimeConfig.ELEMENT_LINKS_ENABLED.toString()
        val elementMobileLinkPath = BuildTimeConfig.ELEMENT_MOBILE_LINK_PATH
        // The value is used with android:path, which is an exact match, so ensure it is a valid exact path.
        require(elementMobileLinkPath.startsWith("/") && elementMobileLinkPath.none { it == '*' || it.isWhitespace() }) {
            "BuildTimeConfig.ELEMENT_MOBILE_LINK_PATH must be an exact path starting with '/' and without wildcard, got '$elementMobileLinkPath'"
        }
        manifestPlaceholders["elementMobileLinkPath"] = elementMobileLinkPath

        // Keep abiFilter for the universalApk
        ndk {
            // Omnia: not for the emulator test build, whose only (x86_64) split can't be built with them (see splits).
            // Nor with omnia.abis, as AGP refuses an ABI that's both here and in the splits without a universal APK.
            if (omniaE2eHomeserver == null && omniaAbis == null) {
                abiFilters += listOf("armeabi-v7a", "x86", "arm64-v8a", "x86_64")
            }
        }

        // Ref: https://developer.android.com/studio/build/configure-apk-splits.html#configure-abi-split
        splits {
            // Configures multiple APKs based on ABI.
            abi {
                val buildingAppBundle = gradle.startParameter.taskNames.any { it.contains("bundle") }

                // Enables building multiple APKs per ABI. This should be disabled when building an AAB.
                isEnable = !buildingAppBundle

                // By default all ABIs are included, so use reset() and include to specify that we only
                // want APKs for armeabi-v7a, x86, arm64-v8a and x86_64.
                // Resets the list of ABIs that Gradle should create APKs for to none.
                reset()

                if (omniaE2eHomeserver != null) {
                    // Omnia: the emulator test build only needs the emulator's APK; packaging all five unminified debug
                    // APKs at once uses too much heap.
                    include("x86_64")
                } else if (omniaAbis != null && !buildingAppBundle) {
                    include(*omniaAbis.toTypedArray())
                } else if (!buildingAppBundle) {
                    // Specifies a list of ABIs that Gradle should create APKs for.
                    include("armeabi-v7a", "x86", "arm64-v8a", "x86_64")
                    // Generate a universal APK that includes all ABIs, so user who installs from CI tool can use this one by default.
                    isUniversalApk = true
                }
            }
        }

        androidResources {
            localeFilters += locales
        }
    }

    signingConfigs {
        getByName("debug") {
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeFile = file("./signature/debug.keystore")
            storePassword = "android"
        }
        // Omnia: the release key, given to CI as secrets (omnia-release.yml). Kept off the repo.
        register("omniaRelease") {
            System.getenv("OMNIA_RELEASE_STOREFILE")?.let { storeFile = file(it) }
            storeType = "pkcs12"
            storePassword = System.getenv("OMNIA_RELEASE_STORE_PASSWORD")
            keyAlias = System.getenv("OMNIA_RELEASE_KEY_ALIAS")
            keyPassword = System.getenv("OMNIA_RELEASE_KEY_PASSWORD")
        }
        register("nightly") {
            keyAlias = environmentOrGradleValue("ELEMENT_ANDROID_NIGHTLY_KEYID", "signing.element.nightly.keyId")
            keyPassword = environmentOrGradleValue("ELEMENT_ANDROID_NIGHTLY_KEYPASSWORD", "signing.element.nightly.keyPassword")
            storeFile = file(
                environmentOrGradleValue("ELEMENT_ANDROID_NIGHTLY_STOREFILE", "signing.element.nightly.storeFile")
                    ?.ifBlank { null }
                    ?: "./signature/nightly.keystore"
            )
            storePassword = environmentOrGradleValue("ELEMENT_ANDROID_NIGHTLY_STOREPASSWORD", "signing.element.nightly.storePassword")
        }
    }

    val baseAppName = BuildTimeConfig.APPLICATION_NAME
    val buildType = if (isEnterpriseBuild) "Enterprise" else "FOSS"
    logger.warnInBox("Building ${defaultConfig.applicationId} ($baseAppName) [$buildType]")

    buildTypes {
        val oAuthRedirectSchemeBase = BuildTimeConfig.METADATA_HOST_REVERSED ?: "io.element.android"
        getByName("debug") {
            // Omnia: CI's debug builds are named after their release ("omnia .64", the Actions run number).
            val omniaRunNumber = System.getenv("GITHUB_RUN_NUMBER")
            val omniaDebugName = when {
                omniaE2eHomeserver != null -> "omnia e2e"
                omniaRunNumber != null -> "omnia .$omniaRunNumber"
                else -> "$baseAppName dbg"
            }
            resValue("string", "app_name", omniaDebugName)
            resValue(
                "string",
                "login_redirect_scheme",
                "$oAuthRedirectSchemeBase.debug",
            )
            applicationIdSuffix = ".debug"
            signingConfig = signingConfigs.getByName("debug")
            if (omniaE2eHomeserver != null) {
                resValue("string", "omnia_e2e_homeserver", omniaE2eHomeserver)
                resValue("bool", "omnia_e2e", "true")
            }
            // Omnia: CI ships the debug build to the phone, so it builds it optimised (-Pomnia.optimizedDebug=true): an
            // unoptimised, debuggable Compose app is laggy. Package and signing key stay the same, so it updates in place.
            if (omniaOptimizedDebug) {
                isDebuggable = false
                optimization {
                    enable = true
                    keepRules {
                        includeDefault = true
                    }
                }
            }
        }

        getByName("release") {
            resValue("string", "app_name", baseAppName)
            resValue(
                "string",
                "login_redirect_scheme",
                oAuthRedirectSchemeBase,
            )
            // Omnia: signed with Omnia's release key when CI provides it.
            signingConfig = signingConfigs.getByName(if (System.getenv("OMNIA_RELEASE_STOREFILE") != null) "omniaRelease" else "debug")

            optimization {
                enable = true
                keepRules {
                    // Equivalent of adding `getDefaultProguardFile("proguard-android-optimize.txt")` (this is the default value).
                    includeDefault = true
                }
                // Our custom keep rules are registered as `keepRules` source folders in the `androidComponents` block below,
                // as the former `keepRules.files` DSL is deprecated since AGP 9.
            }
        }

        register("nightly") {
            val release = getByName("release")
            initWith(release)
            applicationIdSuffix = ".nightly"
            versionNameSuffix = "-nightly"
            resValue("string", "app_name", "$baseAppName nightly")
            resValue(
                "string",
                "login_redirect_scheme",
                "$oAuthRedirectSchemeBase.nightly",
            )
            matchingFallbacks += listOf("release")
            signingConfig = signingConfigs.getByName("nightly")

            firebaseAppDistribution {
                artifactType = "APK"
                // We upload the universal APK to fix this error:
                // "App Distribution found more than 1 output file for this variant.
                // Please contact firebase-support@google.com for help using APK splits with App Distribution."
                artifactPath = "$rootDir/app/build/outputs/apk/gplay/nightly/app-gplay-universal-nightly.apk"
                // artifactType = "AAB"
                // artifactPath = "$rootDir/app/build/outputs/bundle/nightly/app-nightly.aab"
                releaseNotesFile = "tools/release/ReleaseNotesNightly.md"
                groups = if (isEnterpriseBuild) {
                    "enterprise-testers"
                } else {
                    "external-testers"
                }
                // This should not be required, but if I do not add the appId, I get this error:
                // "App Distribution halted because it had a problem uploading the APK: [404] Requested entity was not found."
                appId = if (isEnterpriseBuild) {
                    "1:912726360885:android:3f7e1fe644d99d5a00427c"
                } else {
                    "1:912726360885:android:e17435e0beb0303000427c"
                }
            }
        }
    }

    buildFeatures {
        buildConfig = true
        resValues = true
    }
    flavorDimensions += "store"
    productFlavors {
        create("gplay") {
            dimension = "store"
            isDefault = true
            buildConfigFieldStr("SHORT_FLAVOR_DESCRIPTION", "G")
            buildConfigFieldStr("FLAVOR_DESCRIPTION", "GooglePlay")
        }
        create("fdroid") {
            dimension = "store"
            buildConfigFieldStr("SHORT_FLAVOR_DESCRIPTION", "F")
            buildConfigFieldStr("FLAVOR_DESCRIPTION", "FDroid")
        }
    }

    packaging {
        resources.pickFirsts += setOf(
            "META-INF/versions/9/OSGI-INF/MANIFEST.MF",
        )

        jniLibs {
            useLegacyPackaging = project.findProperty("useLegacyPackaging")?.toString()?.toBoolean()
        }
    }
}

androidComponents {
    // map for the version codes last digit
    // x86 must have greater values than arm
    // 64 bits have greater value than 32 bits
    val abiVersionCodes = mapOf(
        "armeabi-v7a" to 1,
        "arm64-v8a" to 2,
        "x86" to 3,
        "x86_64" to 4,
    )

    // Keep the git info lazy: these providers are only evaluated when the BuildConfig task runs, so they're task inputs
    // and not configuration cache inputs. Calling `.get()` at configuration time would invalidate the configuration cache
    // on every commit or branch switch.
    val gitRevision = providers.of(GitRevisionValueSource::class.java) {}
    val gitBranchName = providers.of(GitBranchNameValueSource::class.java) {}

    onVariants { variant ->
        variant.buildConfigFields?.put("GIT_REVISION", gitRevision.map { BuildConfigField("String", "\"$it\"", null) })
        variant.buildConfigFields?.put("GIT_BRANCH_NAME", gitBranchName.map { BuildConfigField("String", "\"$it\"", null) })

        // Register the R8 keep rules source folders for optimized build types (release, nightly).
        // Replaces the deprecated `optimization.keepRules.files` DSL (AGP 9+).
        if (variant.buildType != "debug" || omniaOptimizedDebug) {
            variant.sources.keepRules?.let { keepRules ->
                // Common rules, always applied.
                keepRules.addStaticSourceDirectory("proguard/common")

                // Depending on whether the app flavor is enterprise or not we want to use different proguard rules.
                val flavorProguardDir = if (isEnterpriseBuild) {
                    // Custom rules for enterprise builds
                    "../enterprise/proguard"
                } else {
                    // Custom fules for FOSS builds
                    "proguard/foss"
                }

                if (File(projectDir, flavorProguardDir).exists()) {
                    keepRules.addStaticSourceDirectory(flavorProguardDir)
                } else {
                    logger.warn("Proguard folder ${File(projectDir, flavorProguardDir).absolutePath} does not exist")
                }
            }
        }

        // Assigns a different version code for each output APK
        // other than the universal APK.
        variant.outputs.forEach { output ->
            val name = output.filters.find { it.filterType == ABI }?.identifier

            // Stores the value of abiCodes that is associated with the ABI for this variant.
            val abiCode = abiVersionCodes[name] ?: 0
            // Assigns the new version code to output.versionCode, which changes the version code
            // for only the output APK, not for the variant itself.
            output.versionCode.set((output.versionCode.orNull ?: 0) * 10 + abiCode)
        }
    }

    val reportingExtension: ReportingExtension = project.extensions.getByType(ReportingExtension::class.java)
    configureLicensesTasks(reportingExtension)
}

// Configure the SonarQube plugin to wait for the resource generation tasks to complete before running the analysis.
tasks.withType<SonarResolverTask>().configureEach {
    dependsOn("generateGplayDebugResValues")
}

setupDependencyInjection(generateNodeFactories = false)

dependencies {
    allLibrariesImpl()
    allServicesImpl(project)
    if (isEnterpriseBuild) {
        allEnterpriseImpl(project)
    } else {
        implementation(projects.features.enterprise.implFoss)
    }
    // Omnia: own launcher icon (replaces appicon:element and appicon:enterprise).
    implementation(projects.appicon.omnia)
    allFeaturesImpl(project)
    // Omnia: so the app's DI graph sees Omnia's injectable classes (e.g. OmniaMergedChats).
    implementation(projects.libraries.omnia)
    implementation(projects.features.migration.api)
    implementation(projects.appnav)
    implementation(projects.appconfig)
    implementation(projects.services.analytics.compose)

    if (ModulesConfig.pushProvidersConfig.includeFirebase) {
        "gplayImplementation"(projects.libraries.pushproviders.firebase)
    }
    if (ModulesConfig.pushProvidersConfig.includeUnifiedPush) {
        implementation(projects.libraries.pushproviders.unifiedpush)
    }

    // The native call's PostHog client. F-Droid builds must not include PostHog, see https://github.com/element-hq/element-x-android/issues/7801
    "gplayImplementation"(projects.features.callnative.posthog)

    // Google Play Services fused location backend. Discovered at runtime via ServiceLoader by the
    // location feature.
    "gplayImplementation"(libs.maplibre.compose.location.runtime.gms)

    implementation(libs.appyx.core)
    implementation(libs.androidx.splash)
    implementation(libs.androidx.core)
    implementation(libs.androidx.corektx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.startup)
    implementation(libs.androidx.preference)

    implementation(platform(libs.network.okhttp.bom))
    implementation(libs.network.okhttp.logging)

    testCommonDependencies(libs)
    testImplementation(projects.libraries.matrix.test)
    testImplementation(projects.services.toolbox.test)
}

licensee {
    allow("Apache-2.0")
    allow("MIT")
    allow("BSD-2-Clause")
    allow("BSD-3-Clause")
    allow("EPL-1.0")
    allowUrl("https://opensource.org/license/bsd-3-clause")
    allowUrl("https://opensource.org/license/bsd-2-clause")
    allowUrl("https://opensource.org/licenses/MIT")
    allowUrl("https://developer.android.com/studio/terms.html")
    allowUrl("https://www.zetetic.net/sqlcipher/license/")
    allowUrl("https://jsoup.org/license")
    allowUrl("https://asm.ow2.io/license.html")
    allowUrl("https://www.gnu.org/licenses/agpl-3.0.txt")
    allowUrl("https://github.com/mhssn95/compose-color-picker/blob/main/LICENSE")
    // Omnia: Google ML Kit, for on-phone translation.
    allowUrl("https://developers.google.com/ml-kit/terms")
    ignoreDependencies("com.github.matrix-org", "matrix-analytics-events")
    // Ignore dependency that are not third-party licenses to us.
    ignoreDependencies(groupId = "io.element.android")
    // The rustls-platform-verifier dependency does not provide a license file in their maven repo, but there are MIT and Apache licenses in
    // the source code repo: see https://github.com/rustls/rustls-platform-verifier
    ignoreDependencies(groupId = "org.rustls", artifactId = "rustls-platform-verifier")
}

fun Project.configureLicensesTasks(reportingExtension: ReportingExtension) {
    androidComponents {
        onVariants { variant ->
            val capitalizedVariantName = variant.name.replaceFirstChar {
                if (it.isLowerCase()) {
                    it.titlecase(Locale.getDefault())
                } else {
                    it.toString()
                }
            }
            val artifactsFile = reportingExtension.baseDirectory.file("licensee/android$capitalizedVariantName/artifacts.json")

            val copyArtifactsTask =
                project.tasks.register<AssetCopyTask>("copy${capitalizedVariantName}LicenseeReportToAssets") {
                    inputFile.set(artifactsFile)
                    targetFileName.set("licensee-artifacts.json")
                }
            variant.sources.assets?.addGeneratedSourceDirectory(
                copyArtifactsTask,
                AssetCopyTask::outputDirectory,
            )
            copyArtifactsTask.dependsOn("licenseeAndroid$capitalizedVariantName")
        }
    }
}

configurations.all {
    resolutionStrategy {
        dependencySubstitution {
            val tink = libs.google.tink.get()
            substitute(module("com.google.crypto.tink:tink")).using(module("${tink.group}:${tink.name}:${tink.version}"))
        }
    }
}
