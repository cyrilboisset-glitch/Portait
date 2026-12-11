package app.postfocus.core.depth

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GuidedFilterTest {
    private fun naiveBox(src: FloatArray, w: Int, h: Int, r: Int): FloatArray = FloatArray(w * h) { i ->
        val x = i % w; val y = i / w
        var s = 0.0; var n = 0
        for (yy in maxOf(0, y - r)..minOf(h - 1, y + r)) for (xx in maxOf(0, x - r)..minOf(w - 1, x + r)) {
            s += src[yy * w + xx]; n++
        }
        (s / n).toFloat()
    }

    @Test fun boxMeanMatchesNaiveImplementation() {
        val w = 13; val h = 9
        val rnd = Random(1)
        val src = FloatArray(w * h) { rnd.nextFloat() }
        for (r in listOf(1, 2, 5, 20)) {
            val fast = GuidedFilter.boxMean(src, w, h, r)
            val ref = naiveBox(src, w, h, r)
            for (i in src.indices) assertEquals(ref[i], fast[i], 1e-5f, "r=$r i=$i")
        }
    }

    @Test fun constantImageStaysConstant() {
        val w = 20; val h = 20
        val out = GuidedFilter.filter(FloatArray(w * h) { 0.3f }, FloatArray(w * h) { 0.7f }, w, h, 3, 1e-3f)
        out.forEach { assertEquals(0.7f, it, 1e-4f) }
    }

    /** Une carte de profondeur floue doit retrouver le contour net de l'image guide. */
    @Test fun blurredDepthSnapsToGuideEdge() {
        val w = 64; val h = 16
        val guide = FloatArray(w * h) { if (it % w < 32) 0.1f else 0.9f }
        // Profondeur imprécise : rampe douce de 20 à 44 autour du vrai contour (x = 32).
        val depth = FloatArray(w * h) { ((it % w - 20) / 24f).coerceIn(0f, 1f) }
        val out = GuidedFilter.filter(guide, depth, w, h, 6, 1e-4f)
        val row = 8 * w
        val before = abs(depth[row + 29] - depth[row + 35])
        val after = abs(out[row + 29] - out[row + 35])
        assertTrue(after > before * 1.3f, "contour plus net : avant=$before après=$after")
        // et loin du contour les valeurs gardent leur sens
        assertTrue(out[row + 5] < 0.3f && out[row + 60] > 0.7f)
    }

    @Test fun weightedFilterFillsLowConfidencePixels() {
        val w = 32; val h = 32
        val guide = FloatArray(w * h) { 0.5f }
        val src = FloatArray(w * h) { 0.8f }
        val conf = FloatArray(w * h) { 1f }
        // un carré non fiable, rempli de valeurs aberrantes
        for (y in 12..19) for (x in 12..19) { src[y * w + x] = 0f; conf[y * w + x] = 0f }
        val out = GuidedFilter.filterWeighted(guide, src, conf, w, h, 8, 1e-3f)
        assertEquals(0.8f, out[16 * w + 16], 0.02f)
    }
}
