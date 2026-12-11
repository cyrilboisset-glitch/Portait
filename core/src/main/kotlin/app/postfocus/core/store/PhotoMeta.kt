package app.postfocus.core.store

import org.json.JSONObject

/** Origine de la carte de profondeur d'une photo. */
object DepthSource {
    const val MODEL = "depth-anything-v2-small"
    const val FOCUS_STACK = "focus-stack"
    const val FALLBACK_RAMP = "fallback-ramp"
}

/**
 * Réglages d'une photo, stockés en JSON à côté de la carte de profondeur
 * (`filesDir/depth/<nom>.json` et `<nom>.depth`) : on peut rouvrir la photo et tout modifier.
 */
data class PhotoMeta(
    val photoName: String,
    val photoUri: String,
    val imageWidth: Int,
    val imageHeight: Int,
    val depthWidth: Int,
    val depthHeight: Int,
    val depthSource: String,
    val focusX: Float = 0.5f,
    val focusY: Float = 0.5f,
    val focusDepth: Float = 0.5f,
    val fNumber: Float = 2.8f,
    val createdAtMs: Long = 0L,
    val version: Int = 1,
) {
    fun toJson(): String = JSONObject().apply {
        put("version", version)
        put("photoName", photoName)
        put("photoUri", photoUri)
        put("imageWidth", imageWidth)
        put("imageHeight", imageHeight)
        put("depthWidth", depthWidth)
        put("depthHeight", depthHeight)
        put("depthSource", depthSource)
        put("focusX", focusX.toDouble())
        put("focusY", focusY.toDouble())
        put("focusDepth", focusDepth.toDouble())
        put("fNumber", fNumber.toDouble())
        put("createdAtMs", createdAtMs)
    }.toString(2)

    companion object {
        fun fromJson(text: String): PhotoMeta {
            val o = JSONObject(text)
            return PhotoMeta(
                photoName = o.getString("photoName"),
                photoUri = o.getString("photoUri"),
                imageWidth = o.getInt("imageWidth"),
                imageHeight = o.getInt("imageHeight"),
                depthWidth = o.getInt("depthWidth"),
                depthHeight = o.getInt("depthHeight"),
                depthSource = o.optString("depthSource", DepthSource.MODEL),
                focusX = o.optDouble("focusX", 0.5).toFloat(),
                focusY = o.optDouble("focusY", 0.5).toFloat(),
                focusDepth = o.optDouble("focusDepth", 0.5).toFloat(),
                fNumber = o.optDouble("fNumber", 2.8).toFloat(),
                createdAtMs = o.optLong("createdAtMs", 0L),
                version = o.optInt("version", 1),
            )
        }

        /** Clé de fichier : nom de la photo sans extension, caractères sûrs uniquement. */
        fun keyFor(photoName: String): String =
            photoName.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_.-]"), "_")
    }
}
