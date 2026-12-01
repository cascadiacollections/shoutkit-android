import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType

/**
 * Gradle convention plugin configuring the Wear OS application module with Wear OS 2+
 * minimum SDK, release shrinking, Java 21 compatibility, and shared Lint rules.
 */
class AndroidWearConventionPlugin : Plugin<Project> {
    /** Applies the Android application plugin and Wear-specific configuration to [target]. */
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.application")

            val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
            fun version(alias: String) = libs.findVersion(alias).get().requiredVersion.toInt()
            val compileSdkLevel = version("compileSdk")
            val compileSdkMinorLevel = version("compileSdkMinor")

            configure<ApplicationExtension> {
                compileSdk {
                    version = release(compileSdkLevel) {
                        minorApiLevel = compileSdkMinorLevel
                    }
                }

                defaultConfig {
                    minSdk = 30 // Wear OS 2+
                    targetSdk = version("targetSdk")
                    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                }

                buildTypes {
                    release {
                        isMinifyEnabled = true
                        isShrinkResources = true
                        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
                    }
                }

                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_21
                    targetCompatibility = JavaVersion.VERSION_21
                }

                configureLint(lint, libs)
            }
        }
    }
}
