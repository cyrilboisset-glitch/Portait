package app.postfocus.core.diag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DiagTest {
    @Test fun manualFocusRules() {
        assertEquals(ManualFocus.SUPPORTED, ManualFocus.evaluate(10f, listOf(0, 1, 2, 3, 4)))
        assertEquals(ManualFocus.FIXED_FOCUS, ManualFocus.evaluate(0f, listOf(0)))
        assertEquals(ManualFocus.NO_MANUAL_MODE, ManualFocus.evaluate(10f, listOf(1, 2, 3)))
        assertFalse(ManualFocus.FIXED_FOCUS.isSupported)
    }

    private fun report(id: String, physical: List<CameraReport> = emptyList()) = CameraReport(
        id = id, facing = "arrière", hardwareLevel = "FULL",
        capabilities = listOf("RAW", "MANUAL_SENSOR"), physicalIds = physical.map { it.id },
        focalLengthsMm = listOf(6.9f), equivFocalMm = 24f, apertures = listOf(1.7f),
        sensorSizeMm = 9.8f to 7.3f, pixelArray = SizeInfo(8192, 6144),
        minFocusDiopters = 10f, hyperfocalDiopters = 0.5f, focusCalibration = "approximatif",
        afModes = listOf(0, 1, 2), zoomRange = 0.6f to 10f, hasFlash = true, opticalStabilization = true,
        jpegMaxSize = SizeInfo(8192, 6144), rawSupported = true, rawMaxSize = SizeInfo(8192, 6144),
        nativeDepthSupported = false, depthSizes = emptyList(), physical = physical,
    )

    @Test fun textReportContainsKeyFactsInFrench() {
        val txt = DiagFormatter.format(
            DeviceInfo("Xiaomi", "23078PND5G", "16", 36),
            listOf(report("0", listOf(report("2"))), report("1")),
        )
        assertTrue("Caméra 0" in txt && "Caméra physique 2" in txt && "Caméra 1" in txt)
        assertTrue("Distance minimale de mise au point : 10,00 dioptries ≈ 10,0 cm" in txt, txt)
        assertTrue("Mise au point manuelle : Oui" in txt)
        assertTrue("Capture RAW (DNG) : oui" in txt)
        assertTrue("Carte de profondeur native : non" in txt)
        assertTrue("Android : 16 (API 36)" in txt)
    }

    @Test fun fixedFocusIsExplainedClearly() {
        assertEquals("fixe (pas de mise au point réglable)", DiagFormatter.focusDistanceText(0f))
    }

    @Test fun sizeInfoShowsMegapixels() = assertEquals("4000×3000 (12,0 Mpx)", SizeInfo(4000, 3000).toString())
}
