package app.postfocus.core.depth

/**
 * Filtre guidé (He et al.) en O(N) : lisse une carte (ici la profondeur) tout en collant aux
 * contours de l'image « guide » (ici la luminance de la photo). C'est ce qui évite les halos
 * autour du sujet : la transition sujet/fond suit le vrai contour de l'image.
 */
object GuidedFilter {

    /** Moyenne glissante sur une fenêtre (2r+1)² ; la fenêtre est tronquée aux bords. */
    fun boxMean(src: FloatArray, w: Int, h: Int, r: Int, out: FloatArray = FloatArray(w * h)): FloatArray {
        require(src.size == w * h) { "taille incohérente" }
        if (r <= 0) {
            src.copyInto(out)
            return out
        }
        val tmp = FloatArray(w * h)
        // Passe horizontale (somme glissante en double pour éviter la dérive numérique).
        for (y in 0 until h) {
            val row = y * w
            var sum = 0.0
            for (x in 0..minOf(r, w - 1)) sum += src[row + x]
            for (x in 0 until w) {
                val count = minOf(x + r, w - 1) - maxOf(x - r, 0) + 1
                tmp[row + x] = (sum / count).toFloat()
                if (x + r + 1 < w) sum += src[row + x + r + 1]
                if (x - r >= 0) sum -= src[row + x - r]
            }
        }
        // Passe verticale.
        for (x in 0 until w) {
            var sum = 0.0
            for (y in 0..minOf(r, h - 1)) sum += tmp[y * w + x]
            for (y in 0 until h) {
                val count = minOf(y + r, h - 1) - maxOf(y - r, 0) + 1
                out[y * w + x] = (sum / count).toFloat()
                if (y + r + 1 < h) sum += tmp[(y + r + 1) * w + x]
                if (y - r >= 0) sum -= tmp[(y - r) * w + x]
            }
        }
        return out
    }

    /**
     * Filtre guidé classique : [guide] et [src] sont des cartes w×h.
     * @param r rayon de la fenêtre en pixels
     * @param eps régularisation (variance minimale à partir de laquelle un contour est « suivi »)
     */
    fun filter(guide: FloatArray, src: FloatArray, w: Int, h: Int, r: Int, eps: Float): FloatArray {
        val n = w * h
        val meanI = boxMean(guide, w, h, r)
        val meanP = boxMean(src, w, h, r)
        val ip = FloatArray(n) { guide[it] * src[it] }
        val ii = FloatArray(n) { guide[it] * guide[it] }
        val corrIp = boxMean(ip, w, h, r)
        val corrI = boxMean(ii, w, h, r)
        val a = FloatArray(n)
        val b = FloatArray(n)
        for (i in 0 until n) {
            val varI = corrI[i] - meanI[i] * meanI[i]
            val covIp = corrIp[i] - meanI[i] * meanP[i]
            a[i] = covIp / (varI + eps)
            b[i] = meanP[i] - a[i] * meanI[i]
        }
        val meanA = boxMean(a, w, h, r)
        val meanB = boxMean(b, w, h, r)
        return FloatArray(n) { meanA[it] * guide[it] + meanB[it] }
    }

    /**
     * Filtre guidé pondéré par une confiance (convolution normalisée) : les pixels peu fiables
     * (zones sans texture en macro, par exemple) sont remplis à partir de leurs voisins fiables.
     */
    fun filterWeighted(
        guide: FloatArray, src: FloatArray, confidence: FloatArray,
        w: Int, h: Int, r: Int, eps: Float,
    ): FloatArray {
        val n = w * h
        val num = filter(guide, FloatArray(n) { src[it] * confidence[it] }, w, h, r, eps)
        val den = filter(guide, confidence, w, h, r, eps)
        return FloatArray(n) { i ->
            val d = den[i]
            if (d > 1e-4f) (num[i] / d) else src[i]
        }
    }
}
