package app.postfocus.core.macro

import kotlin.test.Test
import kotlin.test.assertEquals

class Affine2DTest {
    private fun assertPoint(exp: Pair<Double, Double>, act: Pair<Double, Double>) {
        assertEquals(exp.first, act.first, 1e-9); assertEquals(exp.second, act.second, 1e-9)
    }

    @Test fun identityDoesNothing() = assertPoint(3.0 to 4.0, Affine2D.IDENTITY.apply(3.0, 4.0))

    @Test fun inverseUndoesTransform() {
        val t = Affine2D(1.02, 0.01, 5.0, -0.01, 1.02, -3.0)
        val (x, y) = t.apply(10.0, 20.0)
        assertPoint(10.0 to 20.0, t.inverse().apply(x, y))
    }

    @Test fun composeAppliesRightOperandFirst() {
        val scale = Affine2D(2.0, 0.0, 0.0, 0.0, 2.0, 0.0)
        val shift = Affine2D(1.0, 0.0, 10.0, 0.0, 1.0, 0.0)
        assertPoint(12.0 to 4.0, shift.compose(scale).apply(1.0, 2.0))  // d'abord ×2, puis +10
        assertPoint(22.0 to 4.0, scale.compose(shift).apply(1.0, 2.0))  // d'abord +10, puis ×2
    }

    /** Une transformation estimée à basse résolution doit donner le même résultat à haute résolution. */
    @Test fun rescalingMatchesResolutionChange() {
        val t = Affine2D(1.01, 0.002, 7.0, -0.002, 1.01, -4.0)
        val k = 4.0
        val (x, y) = t.apply(30.0, 50.0)
        assertPoint((x * k) to (y * k), t.rescaled(k).apply(30.0 * k, 50.0 * k))
    }

    @Test fun scaleIsRelativeMagnification() = assertEquals(1.05, Affine2D(1.05, 0.0, 0.0, 0.0, 1.05, 0.0).scale(), 1e-9)

    @Test fun arrayRoundTrip() {
        val t = Affine2D(1.0, 2.0, 3.0, 4.0, 5.0, 6.0)
        assertEquals(t, Affine2D.fromArray(t.toArray()))
    }
}
