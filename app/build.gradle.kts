plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
    alias(libs.plugins.baselineprofile)
}

android {
    namespace = "com.jagapathi.immichtv"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    val enableUpdateCheck = providers.gradleProperty("immichtv.enableUpdateCheck")
        .orElse(providers.environmentVariable("IMMICHTV_ENABLE_UPDATE_CHECK"))
        .map { !it.equals("false", ignoreCase = true) }
        .getOrElse(true)

    defaultConfig {
        applicationId = "com.jagapathi.immichtv"
        minSdk = 28
        targetSdk = 37
        versionCode = 5
        versionName = "3.0.1"

        buildConfigField("boolean", "ENABLE_UPDATE_CHECK", enableUpdateCheck.toString())
    }

    // Omit Google's encrypted dependency-tree signing block so APKs are reproducible and pass
    // F-Droid / IzzyOnDroid verification scans.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // The release key is kept out of the repository. It can be configured via Gradle properties
    // (e.g. in ~/.gradle/gradle.properties) or IMMICHTV_RELEASE_* environment variables in CI.
    // Without them the release build is left unsigned.
    val releaseStoreFile = providers.gradleProperty("immichtv.release.storeFile")
        .orElse(providers.environmentVariable("IMMICHTV_RELEASE_STORE_FILE"))
        .orNull
        ?.takeIf { it.isNotBlank() }
    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = file(releaseStoreFile)
                storePassword = providers.gradleProperty("immichtv.release.storePassword")
                    .orElse(providers.environmentVariable("IMMICHTV_RELEASE_STORE_PASSWORD"))
                    .get()
                keyAlias = providers.gradleProperty("immichtv.release.keyAlias")
                    .orElse(providers.environmentVariable("IMMICHTV_RELEASE_KEY_ALIAS"))
                    .get()
                // A PKCS12 keystore has one password for the store and its keys; allow an override for JKS.
                keyPassword = providers.gradleProperty("immichtv.release.keyPassword")
                    .orElse(providers.environmentVariable("IMMICHTV_RELEASE_KEY_PASSWORD"))
                    .orNull
                    ?.takeIf { it.isNotEmpty() }
                    ?: storePassword
            }
        }
    }

    buildTypes {
        release {
            optimization {
                enable = true
            }
            signingConfig = signingConfigs.findByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests {
            // ViewModels log failures with android.util.Log, which does nothing in unit tests.
            isReturnDefaultValues = true
            // Required for Robolectric Compose UI tests to load app resources and strings.
            isIncludeAndroidResources = true
            all {
                if (System.getProperty("robolectric.dependency.repo.url") == null &&
                    !it.systemProperties.containsKey("robolectric.dependency.repo.url")
                ) {
                    it.systemProperty(
                        "robolectric.dependency.repo.url",
                        "https://maven-central.storage-download.googleapis.com/maven2"
                    )
                }
                listOf(
                    "immichtv.generateScreenshots",
                    "immichtv.screenshots.serverUrl",
                    "immichtv.screenshots.outputDir"
                ).forEach { prop ->
                    System.getProperty(prop)?.let { value ->
                        it.systemProperty(prop, value)
                    }
                }
            }
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "META-INF/INDEX.LIST"
        }
    }
}

baselineProfile {
    // Keep checked-in profiles under app/src/main/baselineProfiles/ for deterministic CI builds;
    // run `./gradlew :app:generateReleaseBaselineProfile` on a connected TV/emulator to refresh.
    automaticGenerationDuringBuild = false
    mergeIntoMain = true
}

composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.core)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.material3)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.datasource.okhttp)
    implementation(libs.androidx.media3.ui.compose)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    implementation(libs.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.zxing.core)
    implementation(libs.androidx.profileinstaller)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)

    baselineProfile(project(":baselineprofile"))

    constraints {
        // Hilt 2.61 ships kotlin-metadata-jvm 2.4; align with Kotlin 2.5 (google/dagger#5415).
        ksp(libs.kotlin.metadata.jvm)
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.ext.junit)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}