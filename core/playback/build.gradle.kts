plugins {
    id("sir.android.lib")
    id("sir.fuzz")
}

android {
    namespace = "com.cascadiacollections.sir.core.playback"
}

dependencies {
    implementation(libs.androidx.annotation)
    // Playlist entries are parsed and resolved with HttpUrl; OkHttpPlaylistSource fetches them.
    api(platform(libs.okhttp.bom))
    api(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.assertk)
    testImplementation(libs.kotlinx.serialization.json)
    // DefaultNetworkWatch and ServiceNetworkResume run on ConnectivityManager and a Handler.
    testImplementation(libs.robolectric)
}
