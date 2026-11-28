import java.util.Properties

plugins {
    id("sir.android.wear")
    alias(libs.plugins.kotlin.compose)
}

// Load keystore.properties for local development (CI uses env vars instead)
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystorePropertiesFile.inputStream().use { keystoreProperties.load(it) }
}

android {
    namespace = "com.cascadiacollections.sir.wear"

    signingConfigs {
        create("release") {
            val alias = System.getenv("KEY_ALIAS")?.takeIf { it.isNotBlank() }
                ?: keystoreProperties["keyAlias"]?.toString()
            val keyPwd = System.getenv("KEY_PASSWORD")?.takeIf { it.isNotBlank() }
                ?: keystoreProperties["keyPassword"]?.toString()
            val storePath = System.getenv("KEYSTORE_PATH")?.takeIf {
                it.isNotBlank()
            }?.let { rootProject.file(it) }
                ?: keystoreProperties["storeFile"]?.toString()?.let { rootProject.file(it) }
            val storePwd = System.getenv("KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
                ?: keystoreProperties["storePassword"]?.toString()
            val hasSigning = listOf(alias, keyPwd, storePath, storePwd).all { it != null }
            if (hasSigning) {
                keyAlias = alias
                keyPassword = keyPwd
                storeFile = storePath
                storePassword = storePwd
            }
        }
    }

    defaultConfig {
        // The Play phone app's applicationId. The Wearable Data Layer only delivers between
        // apps with the same package name and signing key, so phone→watch station sync
        // (StationSyncListenerService) needs the two to match. The foss phone flavor is
        // com.cascadiacollections.sir.foss and does not ship this client. The namespace
        // (R class, Kotlin package) stays .wear.
        applicationId = "com.cascadiacollections.sir"
        missingDimensionStrategy("distribution", "play")
        // Independent of the phone app's version (app/build.gradle.kts): Wear isn't shipped on
        // F-Droid, whose recipe reads the version from app/build.gradle.kts only, and a watch
        // artifact on the same Play listing needs a versionCode distinct from the phone's.
        versionCode = 1
        versionName = "1.0"
    }

    buildFeatures {
        compose = true
    }

    @Suppress("UnstableApiUsage")
    androidResources {
        // Wear only translates English (default) and Simplified Chinese; strip unused library locales.
        localeFilters += listOf("en", "zh-rCN")
    }

    buildTypes {
        release {
            @Suppress("UnstableApiUsage")
            vcsInfo.include = false
            signingConfigs.findByName("release")?.takeIf { it.storeFile != null }?.let {
                signingConfig = it
            }
            proguardFiles("proguard-rules.pro")
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
            excludes += "/META-INF/LICENSE*"
            excludes += "/META-INF/**/LICENSE*"
            excludes += "/META-INF/NOTICE*"
            excludes += "/META-INF/**/NOTICE*"
            excludes += "/META-INF/*.version"
            excludes += "/META-INF/**/*.version"
            excludes += "/META-INF/*.kotlin_module"
            excludes += "/kotlin/**"
            excludes += "/DebugProbesKt.bin"
            excludes += "/*.txt"
            excludes += "/*.properties"
        }
        jniLibs {
            useLegacyPackaging = false
            keepDebugSymbols += "**/*.so"
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-Xno-call-assertions",
            "-Xno-param-assertions",
            "-Xno-receiver-assertions"
        )
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.core.ktx)

    // Wear Compose Material 3
    implementation(libs.wear.compose.material3)
    implementation(libs.wear.compose.foundation)
    implementation(libs.androidx.compose.material.icons.core)

    // Wear Tile (RadioTileService): androidx.wear.tiles.TileService base class, with the
    // layout built via androidx.wear.protolayout builders (the newer, non-deprecated API).
    implementation(libs.androidx.wear.tiles)
    implementation(libs.androidx.wear.tiles.material)
    implementation(libs.androidx.wear.protolayout)
    implementation(libs.androidx.wear.protolayout.material)
    implementation(libs.androidx.wear.protolayout.expression)
    debugImplementation(libs.androidx.wear.tiles.tooling.preview)
    debugImplementation(libs.leakcanary.android)

    // Media3 for standalone streaming
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.session)
    implementation(libs.media3.datasource.okhttp)
    // Directory stations flagged HLS (`.m3u8`) chosen from the synced recents
    implementation(libs.media3.exoplayer.hls)

    // Phone → watch station sync (Wearable Data Layer) and the "Play last" complication
    implementation(projects.core.model)
    implementation(libs.play.services.wearable)
    implementation(libs.kotlinx.coroutines.play.services)
    implementation(libs.androidx.wear.watchface.complications.data.source.ktx)

    // Shared playback policy (stream URL, retry backoff) and OkHttp client factory
    implementation(projects.core.playback)
    implementation(project(":libs:okhttp-streaming"))
    implementation(project(":libs:notification-colors"))
    implementation(platform(libs.okhttp.bom))
    implementation(libs.okhttp)

    implementation(libs.kotlinx.coroutines.guava)

    testImplementation(libs.junit)
    testImplementation(libs.assertk)
    testImplementation(libs.robolectric)
    testImplementation(libs.mockk)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
}
