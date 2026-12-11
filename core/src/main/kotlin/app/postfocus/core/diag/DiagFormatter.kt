package app.postfocus.core.diag

import java.util.Locale

/** Met le diagnostic en texte brut (copiable / partageable), en français. */
object DiagFormatter {
    private fun f(v: Float, digits: Int = 2) = String.format(Locale.FRANCE, "%.${digits}f", v)
    private fun yn(b: Boolean) = if (b) "oui" else "non"

    fun focusDistanceText(minDiopters: Float): String =
        if (minDiopters <= 0f) "fixe (pas de mise au point réglable)"
        else "${f(minDiopters)} dioptries ≈ ${f(100f / minDiopters, 1)} cm"

    fun format(device: DeviceInfo, cameras: List<CameraReport>): String = buildString {
        appendLine("=== Diagnostic caméra ===")
        appendLine("Appareil : ${device.manufacturer} ${device.model}")
        appendLine("Android : ${device.androidRelease} (API ${device.sdkInt})")
        appendLine("Caméras visibles pour les applications : ${cameras.size}")
        for (cam in cameras) {
            appendLine()
            appendCamera(cam, indent = "", title = "Caméra ${cam.id}")
            for (p in cam.physical) {
                appendLine()
                appendCamera(p, indent = "    ", title = "↳ Caméra physique ${p.id} (de la caméra logique ${cam.id})")
            }
            if (cam.unreadablePhysicalIds.isNotEmpty()) {
                appendLine("    Caméras physiques non lisibles par les applications : ${cam.unreadablePhysicalIds.joinToString()}")
            }
        }
    }.trimEnd()

    private fun StringBuilder.appendCamera(c: CameraReport, indent: String, title: String) {
        fun line(s: String) = appendLine(indent + s)
        line("--- $title ---")
        line("Orientation : ${c.facing}")
        line("Type : " + if (c.isLogical) "logique (regroupe les caméras physiques ${c.physicalIds.joinToString()})" else "simple / physique")
        line("Niveau matériel Camera2 : ${c.hardwareLevel}")
        line("Capacités : ${c.capabilities.joinToString().ifEmpty { "aucune" }}")
        if (c.focalLengthsMm.isNotEmpty()) {
            val eq = c.equivFocalMm?.let { " (≈ ${f(it, 0)} mm en équivalent 24×36)" } ?: ""
            line("Focale : ${c.focalLengthsMm.joinToString { f(it) }} mm$eq")
        }
        if (c.apertures.isNotEmpty()) line("Ouverture : ${c.apertures.joinToString { "f/" + f(it, 1) }}")
        c.sensorSizeMm?.let { line("Capteur : ${f(it.first)} × ${f(it.second)} mm") }
        c.pixelArray?.let { line("Matrice de pixels : $it") }
        line("Distance minimale de mise au point : ${focusDistanceText(c.minFocusDiopters)}")
        if (c.hyperfocalDiopters > 0f) line("Distance hyperfocale : ${f(c.hyperfocalDiopters)} dioptries")
        line("Étalonnage de la distance : ${c.focusCalibration}")
        line("Mise au point manuelle : ${c.manualFocus.message}")
        c.zoomRange?.let { line("Plage de zoom : ×${f(it.first)} à ×${f(it.second)}") }
        line("Flash : ${yn(c.hasFlash)} · Stabilisation optique : ${yn(c.opticalStabilization)}")
        line("JPEG maximal : ${c.jpegMaxSize ?: "inconnu"}")
        line("Capture RAW (DNG) : ${if (c.rawSupported) "oui, ${c.rawMaxSize ?: "taille inconnue"}" else "non"}")
        line(
            "Carte de profondeur native : " +
                if (c.nativeDepthSupported) "oui (${c.depthSizes.joinToString().ifEmpty { "tailles inconnues" }})" else "non",
        )
    }
}
