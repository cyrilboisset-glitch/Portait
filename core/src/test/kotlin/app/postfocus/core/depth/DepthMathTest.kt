package app.postfocus.core.depth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DepthMathTest {
    @Test fun medianIgnoresOutliersInRegion() {
        val w = 50; val h = 50
        val data = FloatArray(w * h) { 0.6f }
        // quelques pixels aberrants autour du point touché
        data[25 * w + 25] = 0f; data[25 * w + 26] = 1f; data[24 * w + 25] = 1f
        val m = DepthMath.medianInRegion(DepthMap(w, h, data), 0.5f, 0.5f, 0.05f)
        assertEquals(0.6f, m, 1e-6f)
    }

    @Test fun medianAtImageCornerStaysInBounds() {
        val d = DepthMap(10, 10, FloatArray(100) { 0.25f })
        assertEquals(0.25f, DepthMath.medianInRegion(d, 0f, 0f, 0.2f))
        assertEquals(0.25f, DepthMath.medianInRegion(d, 1f, 1f, 0.2f))
    }

    @Test fun percentileNormalizeMapsToUnitRangeAndClampsOutliers() {
        val v = FloatArray(1000) { it * 0.01f }   // 0 … 9.99
        v[0] = -1000f; v[999] = 5000f              // valeurs aberrantes
        val n = DepthMath.percentileNormalize(v)
        assertTrue(n.all { it in 0f..1f })
        assertEquals(0f, n[0]); assertEquals(1f, n[999])
        assertEquals(0.5f, n[500], 0.03f)
    }

    @Test fun percentileNormalizeOfFlatInputIsMidGrey() {
        val n = DepthMath.percentileNormalize(FloatArray(10) { 3f })
        assertTrue(n.all { it == 0.5f })
    }

    @Test fun resizeBilinearKeepsRampsAndConstants() {
        val src = FloatArray(4 * 4) { (it % 4) / 3f }
        val up = DepthMath.resizeBilinear(src, 4, 4, 16, 16)
        assertEquals(256, up.size)
        assertTrue(up[0] <= up[15] && up[15] <= 1.0001f)
        val flat = DepthMath.resizeBilinear(FloatArray(9) { 0.4f }, 3, 3, 7, 5)
        flat.forEach { assertEquals(0.4f, it, 1e-6f) }
    }

    @Test fun fitWithinKeepsAspectRatio() {
        assertEquals(1536 to 1152, DepthMath.fitWithin(4000, 3000, 1536))
        assertEquals(800 to 600, DepthMath.fitWithin(800, 600, 1536))
    }

    @Test fun groundRampIsNearAtBottom() {
        val r = DepthMath.groundRamp(4, 10)
        assertEquals(0f, r.data[0]); assertEquals(1f, r.data[39])
    }
}
