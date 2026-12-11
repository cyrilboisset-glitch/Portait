package app.postfocus.camera

import androidx.camera.core.CameraInfo
import androidx.camera.core.ImageCapture
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.util.concurrent.Executor

/**
 * Capture DNG + JPEG (étape 6, optionnelle) avec l'API RAW de CameraX 1.5
 * (`OUTPUT_FORMAT_RAW_JPEG`, `getImageCaptureCapabilities`, `takePicture` à deux sorties).
 *
 * Cette API n'a pas pu être compilée ni testée lors de l'écriture : elle est donc appelée par
 * **réflexion**. Si un nom ou une signature diffère, la fonction se déclare simplement
 * « indisponible » (le bouton DNG n'est pas proposé) et la capture JPEG normale reste intacte :
 * le projet compile et fonctionne dans tous les cas. Tout est isolé dans ce seul fichier.
 */
object RawCapture {

    private const val FORMAT_FIELD = "OUTPUT_FORMAT_RAW_JPEG"

    /** Valeur de `ImageCapture.OUTPUT_FORMAT_RAW_JPEG`, ou null si cette version de CameraX ne l'a pas. */
    private fun rawJpegFormat(): Int? = try {
        ImageCapture::class.java.getField(FORMAT_FIELD).getInt(null)
    } catch (e: Throwable) {
        null
    }

    /** La caméra liée (via CameraX) sait-elle enregistrer RAW + JPEG simultanément ? */
    fun isSupported(info: CameraInfo): Boolean = try {
        val format = rawJpegFormat()
        if (format == null) {
            false
        } else {
            val caps = ImageCapture::class.java.getMethod("getImageCaptureCapabilities", CameraInfo::class.java).invoke(null, info)
            val formats = caps!!.javaClass.getMethod("getSupportedOutputFormats").invoke(caps) as Collection<*>
            formats.any { (it as? Number)?.toInt() == format }
        }
    } catch (e: Throwable) {
        false
    }

    /** Demande au constructeur d'`ImageCapture` le format RAW + JPEG. Retourne false si impossible. */
    fun configure(builder: ImageCapture.Builder): Boolean = try {
        val format = rawJpegFormat() ?: return false
        builder.javaClass.getMethod("setOutputFormat", Int::class.javaPrimitiveType).invoke(builder, format)
        true
    } catch (e: Throwable) {
        false
    }

    /**
     * Déclenche la capture : [dng] reçoit le fichier RAW, [jpeg] le JPEG.
     * [onSaved] est appelé à la fin de l'enregistrement ; [onError] reçoit un message en français.
     * @return false si l'appel n'a pas pu être fait (signature inconnue) : rien n'a été capturé.
     */
    fun take(
        capture: ImageCapture,
        dng: ImageCapture.OutputFileOptions,
        jpeg: ImageCapture.OutputFileOptions,
        executor: Executor,
        onSaved: () -> Unit,
        onError: (String) -> Unit,
    ): Boolean {
        val method = capture.javaClass.methods.firstOrNull { m ->
            m.name == "takePicture" && m.parameterTypes.size == 4 &&
                m.parameterTypes[0] == ImageCapture.OutputFileOptions::class.java &&
                m.parameterTypes[1] == ImageCapture.OutputFileOptions::class.java &&
                m.parameterTypes[2] == Executor::class.java && m.parameterTypes[3].isInterface
        } ?: return false
        val callbackType = method.parameterTypes[3]
        var finished = false
        val handler = InvocationHandler { _, m, args ->
            when (m.name) {
                "onImageSaved" -> if (!finished) { finished = true; onSaved() }
                "onError" -> if (!finished) {
                    finished = true
                    onError("Échec de la capture DNG : ${(args?.firstOrNull() as? Throwable)?.message ?: "erreur inconnue"}")
                }
            }
            null
        }
        val callback = Proxy.newProxyInstance(callbackType.classLoader, arrayOf(callbackType), handler)
        return try {
            method.invoke(capture, dng, jpeg, executor, callback)
            true
        } catch (e: Throwable) {
            false
        }
    }
}
