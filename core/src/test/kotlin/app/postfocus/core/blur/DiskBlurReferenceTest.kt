package app.postfocus.core.blur

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiskBlurReferenceTest {
    private val w = 256
    private val h = 64

    private fun image(f: (x: Int, y: Int) -> Triple<Float, Float, Float>): FloatArray {
        val a = FloatArray(3 * w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val (r, g, b) = f(x, y)
            a[3 * (y * w + x)] = r; a[3 * (y * w + x) + 1] = g; a[3 * (y * w + x) + 2] = b
        }
        return a
    }

    @Test fun uniformColourIsPreservedWhateverTheDepth() {
        val rgb = image { _, _ -> Triple(0.4f, 0.5f, 0.6f) }
        val depth = FloatArray(w * h) { (it % w) / w.toFloat() }
        val out = DiskBlurReference.render(rgb, depth, w, h, BlurParams(1f, 1.4f))
        for (i in 0 until w * h) {
            assertEquals(0.4f, out[3 * i], 2e-3f); assertEquals(0.5f, out[3 * i + 1], 2e-3f)
            assertEquals(0.6f, out[3 * i + 2], 2e-3f)
        }
    }

    @Test fun everythingInFocusLeavesTheImageUntouched() {
        val rgb = image { x, y -> Triple(x / 255f, y / 63f, 0.2f) }
        val depth = FloatArray(w * h) { 0.5f }
        val out = DiskBlurReference.render(rgb, depth, w, h, BlurParams(0.5f, 1.4f))
        assertTrue(out.contentEquals(rgb))
    }

    @Test fun smallApertureSharpensEverythingEvenFarFromFocus() {
        // damier fin en arrière-plan : à f/16 le flou est quasi nul, à f/1,4 il est fort
        val rgb = image { x, y -> if ((x / 2 + y / 2) % 2 == 0) Triple(1f, 1f, 1f) else Triple(0f, 0f, 0f) }
        val depth = FloatArray(w * h) { 0f }
        fun contrast(f: Float): Float {
            val out = DiskBlurReference.render(rgb, depth, w, h, BlurParams(1f, f))
            var s = 0f
            for (x in 100 until 150) s += abs(out[3 * (32 * w + x)] - out[3 * (32 * w + x + 1)])
            return s
        }
        assertTrue(contrast(1.4f) < contrast(16f) * 0.5f, "f/1,4 doit être bien plus flou que f/16")
    }

    /** Test clé : aucun halo — le sujet net ne contamine pas le fond flou. */
    @Test fun sharpSubjectDoesNotBleedIntoBlurredBackground() {
        val mid = w / 2
        val rgb = image { x, _ -> if (x < mid) Triple(1f, 0f, 0f) else Triple(0f, 0f, 1f) }
        val depth = FloatArray(w * h) { if ((it % w) < mid) 1f else 0f }   // sujet proche, fond loin
        val out = DiskBlurReference.render(rgb, depth, w, h, BlurParams(1f, 1.4f))
        for (y in 0 until h) {
            for (x in 0 until mid) assertEquals(1f, out[3 * (y * w + x)], 1e-6f, "sujet inchangé")
            for (x in mid until mid + 12) {
                val red = out[3 * (y * w + x)]
                assertTrue(red < 0.02f, "halo rouge sur le fond en x=$x : $red")
            }
        }
    }

    @Test fun backgroundIsActuallyBlurredAwayFromTheEdge() {
        // fond = rayures verticales ; le flou doit en réduire le contraste
        val rgb = image { x, _ -> if ((x / 3) % 2 == 0) Triple(1f, 1f, 1f) else Triple(0f, 0f, 0f) }
        val depth = FloatArray(w * h) { 0f }
        val out = DiskBlurReference.render(rgb, depth, w, h, BlurParams(1f, 1.4f, highlightBoost = 0f))
        val i = 3 * (32 * w + 128)
        assertTrue(out[i] in 0.15f..0.85f, "valeur lissée attendue, obtenu ${out[i]}")
    }

    @Test fun highlightsAreBoostedLikeBokehBalls() {
        // une petite lumière vive sur fond sombre dans une zone floue reste plus lumineuse avec le boost
        val rgb = image { x, y -> if (abs(x - 128) < 2 && abs(y - 32) < 2) Triple(1f, 1f, 1f) else Triple(0.1f, 0.1f, 0.1f) }
        val depth = FloatArray(w * h) { 0f }
        val flat = DiskBlurReference.render(rgb, depth, w, h, BlurParams(1f, 1.4f, highlightBoost = 0f))
        val boosted = DiskBlurReference.render(rgb, depth, w, h, BlurParams(1f, 1.4f, highlightBoost = 8f))
        val i = 3 * (32 * w + 128)
        assertTrue(boosted[i] > flat[i])
    }
}
