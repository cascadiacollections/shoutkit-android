import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType

/**
 * Gradle convention plugin for modules that carry Jazzer fuzz tests (`*FuzzTest`, see
 * CONTRIBUTING.md).
 *
 * Jazzer's `@FuzzTest` needs the JUnit Platform, so the module's unit tests move onto it:
 * the Jupiter engine runs the fuzz tests and the Vintage engine keeps running the existing
 * JUnit 4 tests unchanged. Everything is added to the unit-test classpath only, so none of
 * it can reach an AAR, APK or bundle.
 *
 * A normal test run replays each fuzz test's committed inputs as plain regression tests.
 * `JAZZER_FUZZ=1` switches Jazzer to coverage-guided fuzzing instead, one fuzz test per run.
 */
class FuzzTestConventionPlugin : Plugin<Project> {
    /** Adds Jazzer and the JUnit Platform to [target]'s unit tests and wires up fuzzing mode. */
    override fun apply(target: Project) {
        with(target) {
            val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
            fun library(alias: String) = libs.findLibrary(alias).get()

            pluginManager.withPlugin("com.android.library") {
                dependencies.apply {
                    add("testImplementation", platform(library("junit-bom")))
                    add("testImplementation", library("jazzer-junit"))
                    add("testRuntimeOnly", library("junit-jupiter-engine"))
                    add("testRuntimeOnly", library("junit-vintage-engine"))
                    add("testRuntimeOnly", library("junit-platform-launcher"))
                }
            }

            // Read through providers so the configuration cache keys on both variables.
            val fuzzing = providers.environmentVariable(FUZZ_SWITCH).orElse("")
            val maxDuration = providers.environmentVariable(FUZZ_MAX_DURATION).orElse("")
            tasks.withType<Test>().configureEach {
                useJUnitPlatform()
                // Jazzer attaches its instrumentation agent to the running test JVM, which
                // JDK 21 allows but warns about unless this is set.
                jvmArgs("-XX:+EnableDynamicAgentLoading")
                // A finding is only as useful as its stack trace, and the HTML report of a
                // fuzzing run is overwritten by the next target's, so print it in full.
                testLogging.exceptionFormat = TestExceptionFormat.FULL
                // Fuzzing is not a function of the sources: every run explores new inputs, so
                // it must never be skipped as up to date or restored from the build cache.
                inputs.property("jazzerFuzz", fuzzing)
                inputs.property("jazzerMaxDuration", maxDuration)
                val isFuzzing = fuzzing.map { it.isNotEmpty() }
                outputs.upToDateWhen { !isFuzzing.get() }
                outputs.cacheIf { !isFuzzing.get() }
            }
        }
    }

    private companion object {
        /** Jazzer's own switch: any non-empty value makes `@FuzzTest` methods fuzz. */
        const val FUZZ_SWITCH = "JAZZER_FUZZ"

        /** Jazzer's override for `@FuzzTest(maxDuration)`, for example `10m`. */
        const val FUZZ_MAX_DURATION = "JAZZER_MAX_DURATION"
    }
}
