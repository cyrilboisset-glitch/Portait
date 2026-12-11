package app.postfocus.core.diag

/** Prise en charge de la mise au point manuelle (nécessaire à la rafale macro). */
enum class ManualFocus(val message: String) {
    SUPPORTED("Oui"),
    FIXED_FOCUS("Non : objectif à mise au point fixe"),
    NO_MANUAL_MODE("Non : le mode AF désactivé n'est pas proposé"),
    ;

    val isSupported get() = this == SUPPORTED

    companion object {
        const val AF_MODE_OFF = 0

        fun evaluate(minFocusDiopters: Float, afModes: List<Int>): ManualFocus = when {
            minFocusDiopters <= 0f -> FIXED_FOCUS
            AF_MODE_OFF !in afModes -> NO_MANUAL_MODE
            else -> SUPPORTED
        }
    }
}

data class SizeInfo(val width: Int, val height: Int) {
    val megapixels get() = width.toLong() * height / 1_000_000.0
    override fun toString() = "${width}×$height (%.1f Mpx)".format(java.util.Locale.FRANCE, megapixels)
}

/** Rapport d'une caméra (logique ou physique) tel que lu dans CameraCharacteristics. */
data class CameraReport(
    val id: String,
    val facing: String,
    val hardwareLevel: String,
    val capabilities: List<String>,
    val physicalIds: List<String>,
    val focalLengthsMm: List<Float>,
    val equivFocalMm: Float?,
    val apertures: List<Float>,
    val sensorSizeMm: Pair<Float, Float>?,
    val pixelArray: SizeInfo?,
    val minFocusDiopters: Float,
    val hyperfocalDiopters: Float,
    val focusCalibration: String,
    val afModes: List<Int>,
    val zoomRange: Pair<Float, Float>?,
    val hasFlash: Boolean,
    val opticalStabilization: Boolean,
    val jpegMaxSize: SizeInfo?,
    val rawSupported: Boolean,
    val rawMaxSize: SizeInfo?,
    val nativeDepthSupported: Boolean,
    val depthSizes: List<SizeInfo>,
    /** Détails des caméras physiques d'une caméra logique (peut être vide si illisibles). */
    val physical: List<CameraReport> = emptyList(),
    /** Identifiants physiques dont les caractéristiques n'ont pas pu être lues. */
    val unreadablePhysicalIds: List<String> = emptyList(),
) {
    val isLogical get() = physicalIds.isNotEmpty()
    val manualFocus get() = ManualFocus.evaluate(minFocusDiopters, afModes)
}

data class DeviceInfo(
    val manufacturer: String, val model: String, val androidRelease: String, val sdkInt: Int,
)
