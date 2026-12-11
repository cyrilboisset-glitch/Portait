package app.postfocus.core.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LensSelectorTest {
    @Test fun equivalentFocalUsesSensorDiagonal() {
        // capteur 1/1,31" ≈ 9,8×7,3 mm, focale 6,9 mm → ≈ 24 mm équivalent
        val eq = LensSelector.equivalentFocalMm(6.9f, 9.8f, 7.3f)
        assertEquals(24f, eq, 1.5f)
    }

    @Test fun rolesFromEquivalentFocal() {
        assertEquals(LensRole.ULTRA_GRAND_ANGLE, LensSelector.roleFor(15f))
        assertEquals(LensRole.PRINCIPAL, LensSelector.roleFor(24f))
        assertEquals(LensRole.TELE, LensSelector.roleFor(50f))
    }

    /** Cas typique : une caméra logique « 0 » qui regroupe ultra grand-angle, principal, télé. */
    @Test fun logicalCameraGivesThreeLensesViaZoom() {
        val c = { phys: String?, eq: Float -> LensCandidate("0", phys, eq, 24f, 0.6f, 10f) }
        val choices = LensSelector.select(listOf(c(null, 24f), c("2", 15f), c("3", 24f), c("4", 50f)))
        assertEquals(3, choices.size)
        val uw = choices.first { it.role == LensRole.ULTRA_GRAND_ANGLE }
        val tele = choices.first { it.role == LensRole.TELE }
        assertEquals(0.625f, uw.zoomRatio, 0.01f)
        assertEquals(2.08f, tele.zoomRatio, 0.02f)
        assertEquals(1f, choices.first { it.role == LensRole.PRINCIPAL }.zoomRatio)
    }

    @Test fun standaloneCameraIsPreferredOverZoomTrick() {
        val list = listOf(
            LensCandidate("0", null, 24f, 24f, 0.6f, 10f),
            LensCandidate("0", "2", 15f, 24f, 0.6f, 10f),
            LensCandidate("2", null, 15f, 15f, 1f, 4f),
        )
        val uw = LensSelector.select(list).first { it.role == LensRole.ULTRA_GRAND_ANGLE }
        assertEquals("2", uw.cameraId); assertEquals(1f, uw.zoomRatio); assertNull(uw.physicalId)
    }

    @Test fun lensOutsideZoomRangeIsDropped() {
        // la caméra logique ne descend pas sous ×1 : l'ultra grand-angle n'est pas accessible
        val list = listOf(
            LensCandidate("0", null, 24f, 24f, 1f, 10f),
            LensCandidate("0", "2", 15f, 24f, 1f, 10f),
        )
        val roles = LensSelector.select(list).map { it.role }
        assertEquals(listOf(LensRole.PRINCIPAL), roles)
    }

    @Test fun duplicatePhysicalOfTheMainLensIsIgnored() {
        val list = listOf(
            LensCandidate("0", null, 24f, 24f, 0.6f, 10f),
            LensCandidate("0", "4", 24.5f, 24f, 0.6f, 10f),
        )
        assertEquals(1, LensSelector.select(list).size)
    }
}
