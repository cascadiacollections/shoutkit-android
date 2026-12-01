import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType

/**
 * Gradle convention plugin configuring standard Android application settings, Java 21
 * compatibility, and shared Lint rules across application modules.
 */
class AndroidApplicationConventionPlugin : Plugin<Project> {
    /** Applies the Android application plugin and shared SDK, toolchain, and Lint configuration to [target]. */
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
                    minSdk = version("minSdk")
                    targetSdk = version("targetSdk")
                    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
                }

                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_21
                    targetCompatibility = JavaVersion.VERSION_21
                }

                configureLint(lint, libs)
                // The app's report also covers the :core and :libs modules it depends on.
                lint.checkDependencies = true
            }
        }
    }
}
