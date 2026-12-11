package app.postfocus.core.macro

import kotlin.math.abs

/**
 * Alignement d'une pile d'images sur une image de référence, par chaînage de transformations entre
 * images voisines (deux images de mises au point proches se ressemblent : l'alignement est fiable).
 *
 * Convention : une transformation « A : i → j » envoie les coordonnées de l'image i vers celles de l'image j
 * (c'est celle de OpenCV `findTransformECC(template = i, input = j)`).
 * Le résultat W[k] envoie les coordonnées de la **référence** vers celles de l'image k : c'est exactement
 * la matrice à donner à `warpAffine(..., WARP_INVERSE_MAP)` pour ramener l'image k dans le repère de la référence.
 */
object AlignmentChain {

    /**
     * @param towardEnd  pour k > ref : transformation (k−1 → k), ou null si l'alignement a échoué
     * @param towardStart pour k < ref : transformation (k+1 → k), ou null si l'alignement a échoué
     * Un échec est remplacé par l'identité (l'image reste proche de sa voisine).
     */
    fun accumulate(
        n: Int,
        ref: Int,
        towardEnd: (Int) -> Affine2D?,
        towardStart: (Int) -> Affine2D?,
    ): List<Affine2D> {
        require(n >= 1 && ref in 0 until n)
        val w = Array(n) { Affine2D.IDENTITY }
        for (k in ref + 1 until n) w[k] = (towardEnd(k) ?: Affine2D.IDENTITY).compose(w[k - 1])
        for (k in ref - 1 downTo 0) w[k] = (towardStart(k) ?: Affine2D.IDENTITY).compose(w[k + 1])
        return w.toList()
    }

    /**
     * Une transformation estimée est jugée plausible si le grossissement reste proche de 1
     * (la mise au point fait varier le champ de quelques %) et le décalage reste modeste.
     */
    fun isPlausible(a: Affine2D, width: Int, height: Int): Boolean {
        val s = a.scale()
        if (s !in 0.9..1.12) return false
        if (abs(a.tx) > 0.12 * width || abs(a.ty) > 0.12 * height) return false
        // un cisaillement / une rotation importants ne viennent pas d'un changement de mise au point
        return abs(a.b) < 0.05 && abs(a.c) < 0.05
    }
}
