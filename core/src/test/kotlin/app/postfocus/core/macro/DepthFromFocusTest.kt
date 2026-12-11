package app.postfocus.core.macro

import kotlin.math.exp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DepthFromFocusTest {
    /** Netteté en cloche autour de l'image [peak], pour [n] images. */
    private fun stack(n: Int, peaks: FloatArray, amp: Float = 1f): List<FloatArray> =
        List(n) { k -> FloatArray(peaks.size) { p -> amp * exp(-0.5f * (k - peaks[p]) * (k - peaks[p]) / 1.5f) } }

    @Test fun findsIntegerPeak() {
        val r = DepthFromFocus.compute(stack(10, floatArrayOf(3f, 7f)), 2)
        assertEquals(3f, r.index[0], 0.05f); assertEquals(7f, r.index[1], 0.05f)
    }

    @Test fun subFramePeakIsInterpolated() {
        val r = DepthFromFocus.compute(stack(12, floatArrayOf(4.4f)), 1)
        assertEquals(4.4f, r.index[0], 0.1f)
    }

    @Test fun peaksAtTheEndsAreHandled() {
        val r = DepthFromFocus.compute(stack(8, floatArrayOf(0f, 7f)), 2)
        assertEquals(0f, r.index[0], 0.05f); assertEquals(7f, r.index[1], 0.05f)
    }

    @Test fun flatTextureHasLowConfidenceAndSharpPeakHasHigh() {
        val s = stack(10, floatArrayOf(5f, 5f)).toMutableList()
        // pixel 1 : zone sans texture → netteté plate et quasi nulle sur toutes les images
        for (k in 0 until 10) s[k][1] = 1e-6f
        val r = DepthFromFocus.compute(s, 2)
        assertTrue(r.confidence[0] > 0.8f, "pic net : ${r.confidence[0]}")
        assertTrue(r.confidence[1] < 0.05f, "zone plate : ${r.confidence[1]}")
    }

    @Test fun indexToDiopterInterpolates() {
        val d = floatArrayOf(10f, 6f, 2f, 0f)
        assertEquals(10f, DepthFromFocus.indexToDiopter(0f, d))
        assertEquals(8f, DepthFromFocus.indexToDiopter(0.5f, d), 1e-5f)
        assertEquals(0f, DepthFromFocus.indexToDiopter(99f, d))
    }

    @Test fun depthIsOneAtNearEndAndZeroAtFarEnd() {
        val d = floatArrayOf(10f, 5f, 0f)
        val depth = DepthFromFocus.toDepth(floatArrayOf(0f, 1f, 2f), d)
        assertEquals(1f, depth[0], 1e-5f); assertEquals(0.5f, depth[1], 1e-5f); assertEquals(0f, depth[2], 1e-5f)
    }

    @Test fun fusionWeightsPeakAtIndexAndSumIsStable() {
        val idx = 3.3f
        val ws = (0 until 8).map { DepthFromFocus.fusionWeight(it, idx, 0.8f) }
        assertEquals(3, ws.indexOf(ws.max()))
        val s1 = ws.sum()
        val s2 = (0 until 8).sumOf { DepthFromFocus.fusionWeight(it, 3.7f, 0.8f).toDouble() }.toFloat()
        assertEquals(s1, s2, s1 * 0.15f)
    }

    @Test fun refineFillsUnreliablePixelsFromNeighbours() {
        val w = 24; val h = 24
        val idx = FloatArray(w * h) { 5f }
        val conf = FloatArray(w * h) { 1f }
        for (y in 8..15) for (x in 8..15) { idx[y * w + x] = 0f; conf[y * w + x] = 0f }
        val out = DepthFromFocus.refine(FocusDepthResult(idx, conf), FloatArray(w * h) { 0.5f }, w, h, 6, 1e-3f)
        assertEquals(5f, out[12 * w + 12], 0.1f)
    }
}
