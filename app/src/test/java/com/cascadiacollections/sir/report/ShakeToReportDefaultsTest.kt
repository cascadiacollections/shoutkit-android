package com.cascadiacollections.sir.report

import assertk.assertThat
import assertk.assertions.isFalse
import assertk.assertions.isTrue
import org.junit.Test

class ShakeToReportDefaultsTest {

    @Test
    fun `debug builds default shake to report on`() {
        assertThat(
            ShakeToReportDefaults.enabledByDefault(
                debug = true,
                versionName = "1.4.0",
                buildType = "debug"
            )
        ).isTrue()
    }

    @Test
    fun `release builds default shake to report off`() {
        assertThat(
            ShakeToReportDefaults.enabledByDefault(
                debug = false,
                versionName = "1.4.0",
                buildType = "release"
            )
        ).isFalse()
    }

    @Test
    fun `pre-release version names default shake to report on`() {
        assertThat(
            ShakeToReportDefaults.enabledByDefault(
                debug = false,
                versionName = "1.5.0-beta1",
                buildType = "release"
            )
        ).isTrue()
        assertThat(
            ShakeToReportDefaults.enabledByDefault(
                debug = false,
                versionName = "1.5.0-rc.1",
                buildType = "release"
            )
        ).isTrue()
        assertThat(ShakeToReportDefaults.isPreReleaseVersion("1.4.0")).isFalse()
    }

    @Test
    fun `internal build types default shake to report on`() {
        assertThat(
            ShakeToReportDefaults.enabledByDefault(
                debug = false,
                versionName = "1.4.0",
                buildType = "internal"
            )
        ).isTrue()
    }
}
