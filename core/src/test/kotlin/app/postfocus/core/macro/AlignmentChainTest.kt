package app.postfocus.core.macro

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AlignmentChainTest {
    /** Modèle de vérité : l'image k est la référence grossie du facteur s[k] et décalée de t[k]. */
    private val s = doubleArrayOf(0.97, 0.98, 1.0, 1.01, 1.03, 1.06)
    private val t = doubleArrayOf(-6.0, -3.0, 0.0, 2.0, 5.0, 9.0)
    private val ref = 2

    // vraie transformation référence → image k
    private fun truth(k: Int) = Affine2D(s[k], 0.0, t[k], 0.0, s[k], t[k] / 2)

    @Test fun chainRecoversTrueTransformsFromNeighbourPairs() {
        // Transformations voisines « exactes » : (k−1 → k) = truth(k) ∘ truth(k−1)⁻¹
        val end = { k: Int -> truth(k).compose(truth(k - 1).inverse()) }
        val start = { k: Int -> truth(k).compose(truth(k + 1).inverse()) }
        val w = AlignmentChain.accumulate(s.size, ref, end, start)
        for (k in s.indices) {
            val (x, y) = w[k].apply(100.0, 50.0)
            val (ex, ey) = truth(k).apply(100.0, 50.0)
            assertEquals(ex, x, 1e-9, "k=$k"); assertEquals(ey, y, 1e-9, "k=$k")
        }
        assertEquals(Affine2D.IDENTITY, w[ref])
    }

    @Test fun failedPairFallsBackToNeighbourInsteadOfCrashing() {
        val end = { k: Int -> if (k == 4) null else truth(k).compose(truth(k - 1).inverse()) }
        val w = AlignmentChain.accumulate(s.size, ref, end, { null })
        // frame 4 hérite de la transformation de la frame 3 ; frame 5 en dérive
        assertEquals(w[3], w[4])
        assertEquals(6, w.size)
    }

    @Test fun singleFrameStackIsIdentity() {
        assertEquals(listOf(Affine2D.IDENTITY), AlignmentChain.accumulate(1, 0, { null }, { null }))
    }

    @Test fun plausibilityRejectsWildEstimates() {
        assertTrue(AlignmentChain.isPlausible(Affine2D(1.02, 0.0, 6.0, 0.0, 1.02, -4.0), 1280, 960))
        assertTrue(!AlignmentChain.isPlausible(Affine2D(1.3, 0.0, 0.0, 0.0, 1.3, 0.0), 1280, 960))
        assertTrue(!AlignmentChain.isPlausible(Affine2D(1.0, 0.0, 400.0, 0.0, 1.0, 0.0), 1280, 960))
        assertTrue(!AlignmentChain.isPlausible(Affine2D(1.0, 0.2, 0.0, -0.2, 1.0, 0.0), 1280, 960))
    }
}
