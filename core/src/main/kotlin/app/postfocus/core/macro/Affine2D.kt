package app.postfocus.core.macro

/**
 * Transformation affine 2D (x', y') = (a·x + b·y + tx, c·x + d·y + ty).
 * Sert à représenter le grossissement + décalage qui varient entre deux mises au point.
 */
data class Affine2D(
    val a: Double = 1.0, val b: Double = 0.0, val tx: Double = 0.0,
    val c: Double = 0.0, val d: Double = 1.0, val ty: Double = 0.0,
) {
    fun apply(x: Double, y: Double): Pair<Double, Double> = (a * x + b * y + tx) to (c * x + d * y + ty)

    /** this ∘ other : applique d'abord [other], puis this. */
    fun compose(other: Affine2D) = Affine2D(
        a * other.a + b * other.c, a * other.b + b * other.d, a * other.tx + b * other.ty + tx,
        c * other.a + d * other.c, c * other.b + d * other.d, c * other.tx + d * other.ty + ty,
    )

    fun inverse(): Affine2D {
        val det = a * d - b * c
        require(kotlin.math.abs(det) > 1e-12) { "transformation non inversible" }
        val ia = d / det
        val ib = -b / det
        val ic = -c / det
        val id = a / det
        return Affine2D(ia, ib, -(ia * tx + ib * ty), ic, id, -(ic * tx + id * ty))
    }

    /** Même transformation exprimée pour une image [factor] fois plus grande (ou plus petite). */
    fun rescaled(factor: Double) = Affine2D(a, b, tx * factor, c, d, ty * factor)

    /** Facteur d'échelle moyen (racine du déterminant) — le « grossissement » relatif. */
    fun scale(): Double = kotlin.math.sqrt(kotlin.math.abs(a * d - b * c))

    fun toArray() = doubleArrayOf(a, b, tx, c, d, ty)

    companion object {
        val IDENTITY = Affine2D()
        fun fromArray(m: DoubleArray) = Affine2D(m[0], m[1], m[2], m[3], m[4], m[5])
    }
}
