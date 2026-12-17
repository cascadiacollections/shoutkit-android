plugins {
    id("sir.android.lib")
    id("sir.fuzz")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.cascadiacollections.sir.core.directory"
}

dependencies {
    api(projects.core.model)
    // StationUrls: a record's stream address must meet the rule a favourites backup restores by.
    implementation(projects.core.playback)
    api(platform(libs.okhttp.bom))
    api(libs.okhttp)
    // RadioDirectory.discoveryUpdates exposes a Flow, so coroutines are part of the API.
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.assertk)
    testImplementation(libs.kotlinx.coroutines.test)
}
