plugins {
    id("sir.android.lib")
    id("sir.fuzz")
}

android {
    namespace = "com.cascadiacollections.sir.core.playback"
}

dependencies {
    implementation(libs.androidx.annotation)

    testImplementation(libs.junit)
    testImplementation(libs.assertk)
    // DefaultNetworkWatch and ServiceNetworkResume run on ConnectivityManager and a Handler.
    testImplementation(libs.robolectric)
}
