package app.postfocus.macro

import android.graphics.Bitmap
import app.postfocus.core.depth.DepthMap
import app.postfocus.core.depth.DepthMath
import app.postfocus.core.depth.GuidedFilter
import app.postfocus.core.macro.Affine2D
import app.postfocus.core.macro.AlignmentChain
import app.postfocus.core.macro.DepthFromFocus
import app.postfocus.data.ImageLoader
import kotlin.math.max
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.core.TermCriteria
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video

/** Résultat du traitement d'une rafale macro. */
class MacroResult(
    /** Image « empilée » : nette partout (dans le repère de l'image de référence). */
    val fused: Bitmap,
    /** Vraie carte de profondeur issue de la netteté (1 = proche, 0 = loin), même repère que [fused]. */
    val depth: DepthMap,
    /** Nombre de paires d'images voisines que l'alignement n'a pas pu recaler (remplacées par l'identité). */
    val alignmentFailures: Int,
    /** Part (0..1) des pixels dont la profondeur est jugée fiable. */
    val reliableShare: Float,
)

/**
 * Traitement d'une pile de mises au point avec OpenCV :
 *  1. alignement (le grossissement varie avec la mise au point) : ECC affine entre images voisines,
 *     chaînées vers une image de référence centrale ;
 *  2. carte de netteté par image (|Laplacien| lissé) ;
 *  3. profondeur réelle = image de netteté maximale par pixel (sous-image par parabole), affinée par
 *     filtre guidé (les contours suivent l'image) ;
 *  4. empilement : moyenne pondérée des images alignées, poids gaussien autour de l'indice de netteté.
 *
 * Toute la mémoire native (Mat) est libérée explicitement.
 */
class MacroProcessor(private val images: ImageLoader) {

    companion object {
        /** Taille (grand côté) de l'analyse : alignement fin et netteté. */
        const val ANALYSIS_SIDE = 1280
        /** Taille de calcul de la profondeur brute (plus petite = plus robuste au bruit). */
        const val DEPTH_SIDE = 512
        /** Écart-type (en nombre d'images) des poids de fusion. */
        const val FUSION_SIGMA = 0.8f
        /** Pixels de l'image empilée : standard / haute définition. */
        const val FUSION_PIXELS_STANDARD = 8_000_000L
        const val FUSION_PIXELS_HIGH = 24_000_000L

        @Volatile private var opencvReady = false

        /** Charge la bibliothèque native OpenCV (incluse dans l'APK, aucun réseau). */
        fun ensureOpenCv(): Boolean {
            if (!opencvReady) opencvReady = OpenCVLoader.initLocal()
            return opencvReady
        }
    }

    private inline fun <T : Mat, R> T.use(block: (T) -> R): R = try { block(this) } finally { release() }

    /**
     * @param frames images de la rafale, dans l'ordre du balayage (de la plus proche à l'infini)
     * @param diopters distance de mise au point de chaque image (même ordre)
     * @param fusionPixels nombre de pixels maximal de l'image empilée
     * @param onProgress libellé de l'étape et avancement global 0..1
     */
    suspend fun process(
        frames: List<MacroFrame>,
        diopters: FloatArray,
        fusionPixels: Long,
        onProgress: (String, Float) -> Unit,
    ): MacroResult {
        check(ensureOpenCv()) { "OpenCV n'a pas pu être chargé." }
        require(frames.size >= 2 && frames.size == diopters.size)
        val n = frames.size
        val ref = n / 2

        // ---- 1. Images d'analyse (gris 8 bits, ≤ 1280 px) ------------------------------------------
        val gray = ArrayList<Mat>(n)
        val toRelease = ArrayList<Mat>()
        try {
            var aw = 0
            var ah = 0
            for ((i, f) in frames.withIndex()) {
                currentCoroutineContext().ensureActive()
                onProgress("Lecture des images ${i + 1}/$n…", 0.02f + 0.13f * i / n)
                val bmp = images.decodeFile(f.file, maxSide = ANALYSIS_SIDE)
                if (i == 0) { aw = bmp.width; ah = bmp.height }
                val rgba = Mat()
                Utils.bitmapToMat(bmp, rgba)
                bmp.recycle()
                val g = Mat()
                Imgproc.cvtColor(rgba, g, Imgproc.COLOR_RGBA2GRAY)
                rgba.release()
                if (g.cols() != aw || g.rows() != ah) {
                    val r = Mat()
                    Imgproc.resize(g, r, Size(aw.toDouble(), ah.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
                    g.release()
                    gray += r
                } else gray += g
            }
            toRelease += gray

            // ---- 2. Alignement ---------------------------------------------------------------------
            var failures = 0
            fun neighbour(k: Int, from: Int): Affine2D? {
                // from = image « modèle », k = image « à recaler » ; résultat : from → k
                val a = alignPair(gray[from], gray[k])
                val ok = a != null && AlignmentChain.isPlausible(a, aw, ah)
                if (!ok) failures++
                return if (ok) a else null
            }
            var done = 0
            val towardEnd = HashMap<Int, Affine2D?>()
            val towardStart = HashMap<Int, Affine2D?>()
            for (k in ref + 1 until n) {
                currentCoroutineContext().ensureActive()
                onProgress("Alignement des images…", 0.15f + 0.30f * done++ / (n - 1))
                towardEnd[k] = neighbour(k, k - 1)
            }
            for (k in ref - 1 downTo 0) {
                currentCoroutineContext().ensureActive()
                onProgress("Alignement des images…", 0.15f + 0.30f * done++ / (n - 1))
                towardStart[k] = neighbour(k, k + 1)
            }
            val warps = AlignmentChain.accumulate(n, ref, { towardEnd[it] }, { towardStart[it] })

            // ---- 3. Netteté par image, à la résolution de profondeur -------------------------------
            val (dw, dh) = DepthMath.fitWithin(aw, ah, DEPTH_SIDE)
            val sharp = ArrayList<FloatArray>(n)
            for (k in 0 until n) {
                currentCoroutineContext().ensureActive()
                onProgress("Cartes de netteté ${k + 1}/$n…", 0.45f + 0.20f * k / n)
                sharp += sharpnessMap(gray[k], warps[k], dw, dh)
            }

            // ---- 4. Profondeur réelle ----------------------------------------------------------------
            onProgress("Calcul de la profondeur…", 0.67f)
            currentCoroutineContext().ensureActive()
            val small = Mat().also { toRelease += it }
            Imgproc.resize(gray[ref], small, Size(dw.toDouble(), dh.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            val guideSmall = matToFloats(small, 1f / 255f)
            val raw = DepthFromFocus.compute(sharp, dw * dh)
            val (r1, eps1) = DepthMath.guidedParams(dw, dh)
            val refinedSmall = DepthFromFocus.refine(raw, guideSmall, dw, dh, r1, eps1)
            val reliable = raw.confidence.count { it > 0.25f }.toFloat() / raw.confidence.size

            // Montée à la résolution d'analyse, puis un second filtre guidé par l'image fine.
            onProgress("Affinage des contours…", 0.72f)
            val idxFull = DepthMath.resizeBilinear(refinedSmall, dw, dh, aw, ah)
            val guideFull = matToFloats(gray[ref], 1f / 255f)
            val (r2, eps2) = DepthMath.guidedParams(aw, ah)
            val idxGuided = GuidedFilter.filter(guideFull, idxFull, aw, ah, r2, eps2)
            for (i in idxGuided.indices) idxGuided[i] = idxGuided[i].coerceIn(0f, (n - 1).toFloat())
            val depth = DepthMap(aw, ah, DepthFromFocus.toDepth(idxGuided, diopters).also {
                for (i in it.indices) it[i] = it[i].coerceIn(0f, 1f)
            })

            // ---- 5. Empilement ---------------------------------------------------------------------
            val fused = fuse(frames, warps, idxGuided, aw, ah, fusionPixels) { k ->
                onProgress("Empilement ${k + 1}/$n…", 0.76f + 0.22f * k / n)
            }
            onProgress("Terminé", 1f)
            return MacroResult(fused, depth, failures, reliable)
        } finally {
            toRelease.forEach { it.release() }
        }
    }

    // ---- Alignement d'une paire --------------------------------------------------------------------

    /**
     * Transformation affine « modèle → image » (coordonnées de [template] vers celles de [input]),
     * ou null si ECC ne converge pas. Deux niveaux de pyramide (≈320 px puis ≈640 px) pour supporter
     * les décalages d'une prise à main levée.
     */
    private fun alignPair(template: Mat, input: Mat): Affine2D? {
        var current = Affine2D.IDENTITY
        var prevSide = 0.0
        for (side in intArrayOf(320, 640)) {
            val f = side.toDouble() / max(template.cols(), template.rows())
            val size = Size(Math.round(template.cols() * f).toDouble(), Math.round(template.rows() * f).toDouble())
            val t = Mat()
            val i = Mat()
            val warp = Mat.eye(2, 3, CvType.CV_32F)
            try {
                Imgproc.resize(template, t, size, 0.0, 0.0, Imgproc.INTER_AREA)
                Imgproc.resize(input, i, size, 0.0, 0.0, Imgproc.INTER_AREA)
                Imgproc.GaussianBlur(t, t, Size(0.0, 0.0), 1.2)
                Imgproc.GaussianBlur(i, i, Size(0.0, 0.0), 1.2)
                if (prevSide > 0) {
                    // Initialisation avec le résultat du niveau grossier (translation remise à l'échelle).
                    val init = current.rescaled(side / prevSide)
                    val a = floatArrayOf(
                        init.a.toFloat(), init.b.toFloat(), init.tx.toFloat(),
                        init.c.toFloat(), init.d.toFloat(), init.ty.toFloat(),
                    )
                    warp.put(0, 0, a)
                }
                val criteria = TermCriteria(TermCriteria.COUNT + TermCriteria.EPS, 60, 1e-5)
                Video.findTransformECC(t, i, warp, Video.MOTION_AFFINE, criteria, Mat(), 5)
                val m = FloatArray(6)
                warp.get(0, 0, m)
                current = Affine2D(
                    m[0].toDouble(), m[1].toDouble(), m[2].toDouble(),
                    m[3].toDouble(), m[4].toDouble(), m[5].toDouble(),
                )
                prevSide = side.toDouble()
            } catch (e: Exception) {
                // Non-convergence (scène sans texture, flou extrême…) : on abandonne cette paire.
                return null
            } finally {
                t.release(); i.release(); warp.release()
            }
        }
        // `current` est exprimé à l'échelle 640 px : on le ramène à l'échelle de l'image d'analyse.
        val factor = max(template.cols(), template.rows()) / prevSide
        return current.rescaled(factor)
    }

    // ---- Netteté --------------------------------------------------------------------------------------

    /** Matrice 2×3 (double) pour warpAffine. */
    private fun toMat(a: Affine2D): Mat = Mat(2, 3, CvType.CV_64F).also { it.put(0, 0, *a.toArray()) }

    /**
     * |Laplacien| lissé de l'image [gray] ramenée dans le repère de référence par [warp],
     * rééchantillonné à (dw × dh).
     */
    private fun sharpnessMap(gray: Mat, warp: Affine2D, dw: Int, dh: Int): FloatArray {
        val warped = Mat()
        val f = Mat()
        val lap = Mat()
        val small = Mat()
        val m = toMat(warp)
        try {
            Imgproc.warpAffine(
                gray, warped, m, gray.size(),
                Imgproc.INTER_CUBIC or Imgproc.WARP_INVERSE_MAP, Core.BORDER_REPLICATE, Scalar.all(0.0),
            )
            warped.convertTo(f, CvType.CV_32F, 1.0 / 255.0)
            Imgproc.GaussianBlur(f, f, Size(0.0, 0.0), 0.8) // réduit le bruit avant dérivation
            Imgproc.Laplacian(f, lap, CvType.CV_32F, 3)
            Core.absdiff(lap, Scalar.all(0.0), lap)
            Imgproc.GaussianBlur(lap, lap, Size(0.0, 0.0), 3.0)
            Imgproc.resize(lap, small, Size(dw.toDouble(), dh.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
            return matToFloats(small, 1f)
        } finally {
            warped.release(); f.release(); lap.release(); small.release(); m.release()
        }
    }

    private fun matToFloats(mat: Mat, scale: Float): FloatArray {
        val m = if (mat.type() == CvType.CV_32F) mat else Mat().also { mat.convertTo(it, CvType.CV_32F) }
        val out = FloatArray(m.rows() * m.cols())
        m.get(0, 0, out)
        if (m !== mat) m.release()
        if (scale != 1f) for (i in out.indices) out[i] *= scale
        return out
    }

    // ---- Empilement -----------------------------------------------------------------------------------

    /**
     * Fusion par moyenne pondérée : poids de l'image k au pixel p = gaussienne((k − indice(p)) / σ).
     * Images décodées une par une, calcul par bandes de lignes pour limiter la mémoire temporaire.
     */
    private suspend fun fuse(
        frames: List<MacroFrame>,
        warps: List<Affine2D>,
        index: FloatArray,
        aw: Int,
        ah: Int,
        maxPixels: Long,
        onFrame: (Int) -> Unit,
    ): Bitmap {
        // Dimensions de l'image finale : celles du premier décodage (≤ maxPixels).
        val first = images.decodeFile(frames[0].file, maxPixels = maxPixels)
        val fw = first.width
        val fh = first.height
        first.recycle()
        val scale = fw.toDouble() / aw

        val idxSmall = Mat(ah, aw, CvType.CV_32F).also { it.put(0, 0, index) }
        val idx = Mat()
        Imgproc.resize(idxSmall, idx, Size(fw.toDouble(), fh.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
        idxSmall.release()

        val acc = Mat.zeros(fh, fw, CvType.CV_32FC3)
        val wsum = Mat.zeros(fh, fw, CvType.CV_32F)
        val sigma = FUSION_SIGMA
        val band = 256
        try {
            for ((k, f) in frames.withIndex()) {
                currentCoroutineContext().ensureActive()
                onFrame(k)
                val bmp = images.decodeFile(f.file, maxPixels = maxPixels)
                val rgba = Mat()
                Utils.bitmapToMat(bmp, rgba)
                bmp.recycle()
                if (rgba.cols() != fw || rgba.rows() != fh) {
                    val r = Mat()
                    Imgproc.resize(rgba, r, Size(fw.toDouble(), fh.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
                    rgba.release()
                    r.copyTo(rgba)
                    r.release()
                }
                val rgb = Mat()
                Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
                rgba.release()
                val warped = Mat()
                val m = toMat(warps[k].rescaled(scale))
                Imgproc.warpAffine(
                    rgb, warped, m, rgb.size(),
                    Imgproc.INTER_LINEAR or Imgproc.WARP_INVERSE_MAP, Core.BORDER_REPLICATE, Scalar.all(0.0),
                )
                m.release(); rgb.release()

                var y = 0
                while (y < fh) {
                    val h = minOf(band, fh - y)
                    val rect = Rect(0, y, fw, h)
                    val w = Mat()
                    val colour = Mat()
                    val w3 = Mat()
                    val prod = Mat()
                    val idxBand = idx.submat(rect)
                    val accBand = acc.submat(rect)
                    val wsBand = wsum.submat(rect)
                    try {
                        // w = exp(-0.5 ((k - idx)/σ)²)
                        Core.subtract(idxBand, Scalar.all(k.toDouble()), w)
                        Core.multiply(w, w, w)
                        Core.multiply(w, Scalar.all(-0.5 / (sigma * sigma)), w)
                        Core.exp(w, w)
                        warped.submat(rect).use { src -> src.convertTo(colour, CvType.CV_32FC3) }
                        Core.merge(listOf(w, w, w), w3)
                        Core.multiply(colour, w3, prod)
                        Core.add(accBand, prod, accBand)
                        Core.add(wsBand, w, wsBand)
                    } finally {
                        w.release(); colour.release(); w3.release(); prod.release()
                        idxBand.release(); accBand.release(); wsBand.release()
                    }
                    y += h
                }
                warped.release()
            }

            // Normalisation : acc / wsum (poids minimal pour éviter une division par zéro).
            val out = Mat(fh, fw, CvType.CV_8UC4)
            var y = 0
            while (y < fh) {
                val h = minOf(band, fh - y)
                val rect = Rect(0, y, fw, h)
                val a = acc.submat(rect)
                val s = wsum.submat(rect)
                val s3 = Mat()
                val n3 = Mat()
                val n8 = Mat()
                val o = out.submat(rect)
                try {
                    Core.max(s, Scalar.all(1e-6), s)
                    Core.merge(listOf(s, s, s), s3)
                    Core.divide(a, s3, n3)
                    n3.convertTo(n8, CvType.CV_8UC3)
                    Imgproc.cvtColor(n8, o, Imgproc.COLOR_RGB2RGBA)
                } finally {
                    a.release(); s.release(); s3.release(); n3.release(); n8.release(); o.release()
                }
                y += h
            }
            val bitmap = Bitmap.createBitmap(fw, fh, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(out, bitmap)
            out.release()
            return bitmap
        } finally {
            acc.release(); wsum.release(); idx.release()
        }
    }
}
