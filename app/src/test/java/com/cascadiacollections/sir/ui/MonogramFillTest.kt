package com.cascadiacollections.sir.ui

import androidx.compose.ui.graphics.Color
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThan
import org.junit.Test

/** The colour behind a station's initials, which are white on every tile. */
class MonogramFillTest {

    @Test
    fun `white initials stand out by the small-text minimum on every hue`() {
        val short = (0 until 360).filter { hue ->
            monogramFill(hue.toFloat()).contrastWithWhite() < MONOGRAM_MIN_CONTRAST
        }

        assertThat(short).isEmpty()
    }

    @Test
    fun `a hue that was already dark enough keeps its colour`() {
        // Blue and red: white on these was over 4.5 to 1 at the usual lightness.
        assertThat(monogramFill(240f)).isEqualTo(Color.hsl(240f, 0.45f, 0.40f))
        assertThat(monogramFill(0f)).isEqualTo(Color.hsl(0f, 0.45f, 0.40f))
    }

    @Test
    fun `a bright hue is darkened only as far as it needs`() {
        // Yellow, the brightest: 3.2 to 1 at the usual lightness.
        val yellow = monogramFill(60f)

        assertThat(Color.hsl(60f, 0.45f, 0.40f).contrastWithWhite()).isLessThan(MONOGRAM_MIN_CONTRAST)
        assertThat(yellow.contrastWithWhite()).isGreaterThan(MONOGRAM_MIN_CONTRAST)
        assertThat(yellow.contrastWithWhite()).isLessThan(5f)
    }
}
