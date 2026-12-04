@file:Suppress("UnstableApiUsage")

plugins {
    alias(libs.plugins.android.test)
}

android {
    namespace = "com.cascadiacollections.sir.benchmark"
    compileSdk {
        version = release(libs.versions.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.compileSdkMinor.get().toInt()
        }
    }

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        // -Psir.benchmark.flavor=foss targets the FOSS build (com.cascadiacollections.sir.foss),
        // which installs beside a phone's own copy of the app instead of over it. Pass the
        // same package to the tests: -Pandroid.testInstrumentationRunnerArguments.sirPackage=...
        missingDimensionStrategy(
            "distribution",
            providers.gradleProperty("sir.benchmark.flavor").getOrElse("play")
        )

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Required for Macrobenchmark
        testInstrumentationRunnerArguments["androidx.benchmark.suppressErrors"] = "EMULATOR"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildTypes {
        // Benchmark build type for running benchmarks
        create("benchmark") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

dependencies {
    // Patched minimum for Wire, which benchmark-common pulls in transitively.
    constraints {
        implementation(libs.wire.runtime.benchmark)
        implementation(libs.wire.runtime.jvm.benchmark)
    }
    implementation(libs.androidx.junit)
    implementation(libs.androidx.espresso.core)
    implementation(libs.androidx.uiautomator)
    implementation(libs.androidx.benchmark.macro.junit4)
}

androidComponents {
    beforeVariants(selector().all()) {
        it.enable = it.buildType == "benchmark"
    }
}
