plugins {
    id("sir.android.lib")
    id("sir.fuzz")
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.cascadiacollections.sir.core.persistence"
}

dependencies {
    api(projects.core.model)
    api(projects.core.playback)
    api(libs.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)

    // StationUrlRules reads Radio-Browser records through the real client.
    testImplementation(projects.core.directory)
    testImplementation(libs.junit)
    testImplementation(libs.assertk)
}
