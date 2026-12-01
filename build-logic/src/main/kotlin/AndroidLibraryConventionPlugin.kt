import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType

/**
 * Gradle convention plugin configuring Android library modules with shared SDK versions,
 * Java 21 compatibility, and Lint rules.
 */
class AndroidLibraryConventionPlugin : Plugin<Project> {
    /** Applies the Android library plugin and shared SDK, toolchain, and Lint configuration to [target]. */
    override fun apply(target: Project) {
        with(target) {
            pluginManager.apply("com.android.library")

            val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
            fun version(alias: String) = libs.findVersion(alias).get().requiredVersion.toInt()
            val compileSdkLevel = version("compileSdk")
            val compileSdkMinorLevel = version("compileSdkMinor")

            configure<LibraryExtension> {
                compileSdk {
                    version = release(compileSdkLevel) {
                        minorApiLevel = compileSdkMinorLevel
                    }
                }

                defaultConfig {
                    minSdk = version("minSdk")
                    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
