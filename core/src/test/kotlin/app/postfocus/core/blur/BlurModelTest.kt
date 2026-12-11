package app.postfocus.core.blur

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BlurModelTest {
    @Test fun sliderMapsEndsAndRoundTrips() {
        assertEquals(1.4f, BlurModel.apertureFromSlider(0f), 1e-4f)
        assertEquals(16f, BlurModel.apertureFromSlider(1f), 1e-3f)
        for (t in listOf(0f, 0.25f, 0.5f, 0.9f, 1f)) {
            assertEquals(t, BlurModel.sliderFromAperture(BlurModel.apertureFromSlider(t)), 1e-4f)
        }
    }

    @Test fun standardStopsLandOnTheCurve() {
        // f/2 est à un « cran » de f/1,4 en diaphragme : le curseur reste monotone.
        val ts = BlurModel.STOPS.map { BlurModel.sliderFromAperture(it) }
        assertTrue(ts.zipWithNext().all { (a, b) -> b > a })
    }

    @Test fun labelsAreFrenchFormatted() {
        assertEquals("f/1,4", BlurModel.label(1.4f))
        assertEquals("f/2", BlurModel.label(2f))
        assertEquals("f/5,6", BlurModel.label(5.6f))
        assertEquals("f/16", BlurModel.label(16f))
    }

    @Test fun closingTheApertureReducesBlur() {
        val radii = BlurModel.STOPS.map { BlurModel.cocRadiusPx(0f, 1f, it, 1000) }
        assertTrue(radii.zipWithNext().all { (a, b) -> b < a }, "rayons : $radii")
        assertTrue(radii.last() < radii.first() / 5f)
    }

    @Test fun focusPlaneIsSharpAndBlurGrowsWithDepthGap() {
        val n = 1.8f
        assertEquals(0f, BlurModel.cocRadiusPx(0.5f, 0.5f, n, 1000))
        assertEquals(0f, BlurModel.cocRadiusPx(0.51f, 0.5f, n, 1000), "dans la zone morte")
        val near = BlurModel.cocRadiusPx(0.7f, 0.5f, n, 1000)
        val far = BlurModel.cocRadiusPx(0.0f, 0.5f, n, 1000)
        assertTrue(far > near && near > 0f)
        // symétrique : avant-plan et arrière-plan à écart égal
        assertEquals(
            BlurModel.cocRadiusPx(0.8f, 0.5f, n, 1000),
            BlurModel.cocRadiusPx(0.2f, 0.5f, n, 1000), 1e-4f,
        )
    }

    @Test fun radiusScalesWithResolutionSoPreviewMatchesExport() {
        val small = BlurModel.cocRadiusPx(0f, 1f, 2f, 1000)
        val big = BlurModel.cocRadiusPx(0f, 1f, 2f, 4000)
        assertEquals(4f, big / small, 1e-3f)
    }

    @Test fun radiusIsCapped() {
        assertTrue(BlurModel.cocRadiusPx(-5f, 1f, 1.4f, 1000) <= BlurModel.maxRadiusPx(1000) + 1e-4f)
    }
}
