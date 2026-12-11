package app.postfocus.depth

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import app.postfocus.core.depth.ModelPreprocess
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer

/** Le fichier du modèle n'est pas dans les assets (voir README, section « Modèle de profondeur »). */
class ModelMissingException : Exception("Modèle de profondeur absent des assets.")

/** Sortie brute du réseau : valeurs de profondeur inverse (grand = proche), échelle arbitraire. */
class RawDepth(val width: Int, val height: Int, val values: FloatArray)

/**
 * Estimation de profondeur monoculaire avec Depth Anything V2 Small (Apache-2.0) exécuté
 * localement par ONNX Runtime Mobile (CPU). Aucun accès réseau.
 */
class DepthEstimator(private val context: Context) {
    companion object {
        const val MODEL_NAME = "depth_anything_v2_small.onnx"
        const val MODEL_ASSET = "models/$MODEL_NAME"
    }

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    /** Vrai si le modèle a été placé dans app/src/main/assets/models/ avant la compilation. */
    fun isModelAvailable(): Boolean =
        try {
            context.assets.open(MODEL_ASSET).close()
            true
        } catch (e: IOException) {
            false
        }

    /** ORT lit un fichier : on copie l'asset (≈ 100 Mo) dans le stockage interne une seule fois. */
    private fun modelFile(): File {
        val target = File(context.filesDir, "models/$MODEL_NAME")
        val assetSize = try {
            context.assets.openFd(MODEL_ASSET).use { it.length }
        } catch (e: IOException) {
            throw ModelMissingException()
        }
        if (target.isFile && target.length() == assetSize) return target
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "$MODEL_NAME.tmp")
        context.assets.open(MODEL_ASSET).use { input -> tmp.outputStream().use { input.copyTo(it) } }
        check(tmp.renameTo(target)) { "Copie du modèle impossible." }
        return target
    }

    @Synchronized
    private fun ensureSession(): OrtSession {
        session?.let { return it }
        val file = modelFile()
        val environment = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        val s = environment.createSession(file.absolutePath, options)
        env = environment
        session = s
        return s
    }

    /** Taille d'entrée adaptée à la photo, ou la taille fixe imposée par le modèle s'il n'est pas dynamique. */
    fun inputSizeFor(imageWidth: Int, imageHeight: Int): Pair<Int, Int> {
        val s = ensureSession()
        val info = s.inputInfo[s.inputNames.first()]?.info as? TensorInfo
        val shape = info?.shape
        if (shape != null && shape.size == 4 && shape[2] > 0 && shape[3] > 0) {
            return shape[3].toInt() to shape[2].toInt()
        }
        return ModelPreprocess.inputSize(imageWidth, imageHeight)
    }

    /**
     * @param image bitmap déjà redimensionné à [inputSizeFor] (ARGB_8888)
     */
    @Synchronized
    fun estimate(image: Bitmap): RawDepth {
        val s = ensureSession()
        val environment = env ?: OrtEnvironment.getEnvironment()
        val inputName = s.inputNames.first()
        val info = s.inputInfo[inputName]?.info as? TensorInfo
        if (info != null && info.type != OnnxJavaType.FLOAT) {
            error("Le modèle attend des entrées ${info.type} ; seul le format float32 est géré (voir README).")
        }
        val w = image.width
        val h = image.height
        val pixels = IntArray(w * h)
        image.getPixels(pixels, 0, w, 0, 0, w, h)
        val chw = ModelPreprocess.toChw(pixels, w, h)

        OnnxTensor.createTensor(environment, FloatBuffer.wrap(chw), longArrayOf(1, 3, h.toLong(), w.toLong())).use { input ->
            s.run(mapOf(inputName to input)).use { result ->
                val out = result[0] as OnnxTensor
                val shape = out.info.shape            // [1,H,W] ou [1,1,H,W]
                val outH = shape[shape.size - 2].toInt()
                val outW = shape[shape.size - 1].toInt()
                val buffer = out.floatBuffer
                val values = FloatArray(buffer.remaining())
                buffer.get(values)
                check(values.size == outW * outH) { "Sortie du modèle inattendue : ${shape.joinToString("×")}" }
                return RawDepth(outW, outH, values)
            }
        }
    }
}
