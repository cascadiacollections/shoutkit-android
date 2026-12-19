package com.cascadiacollections.sir.report

/**
 * Default for the Shake to Report setting before the user has changed it.
 *
 * Debug builds, and any version or build type marked as a pre-release or internal build,
 * start with the gesture on so testers can file reports quickly. Store and GitHub release
 * builds start with it off; the Settings toggle can still turn it on.
 */
object ShakeToReportDefaults {

    fun enabledByDefault(debug: Boolean, versionName: String, buildType: String): Boolean {
        val debugBuild = debug || buildType.equals("debug", ignoreCase = true)
        return debugBuild || isInternalBuildType(buildType) || isPreReleaseVersion(versionName)
    }

    internal fun isPreReleaseVersion(versionName: String): Boolean {
        val normalized = versionName.lowercase()
        return PRE_RELEASE_MARKERS.any { marker -> marker in normalized }
    }

    private fun isInternalBuildType(buildType: String): Boolean {
        val normalized = buildType.lowercase()
        return INTERNAL_BUILD_TYPES.any { it == normalized }
    }

    private val PRE_RELEASE_MARKERS = listOf(
        "-alpha",
        "-beta",
        "-rc",
        "-dev",
        "-pre",
        "snapshot",
        "nightly"
    )

    private val INTERNAL_BUILD_TYPES = setOf("internal", "qa", "preview")
}
