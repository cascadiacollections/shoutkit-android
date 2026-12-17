plugins {
    id("sir.android.lib")
}

android {
    namespace = "com.cascadiacollections.sir.okhttp.streaming"
}

dependencies {
    implementation(platform(libs.okhttp.bom))
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.assertk)
    // Certificates for the local TLS stream server in the warm-up tests.
    testImplementation(libs.okhttp.tls)
}
