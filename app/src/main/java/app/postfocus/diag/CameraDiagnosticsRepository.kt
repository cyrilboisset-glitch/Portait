package app.postfocus.diag

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import app.postfocus.core.camera.LensSelector
import app.postfocus.core.diag.CameraReport
import app.postfocus.core.diag.DeviceInfo
import app.postfocus.core.diag.SizeInfo

/**
 * Lit, via Camera2, tout ce que le téléphone expose réellement sur ses caméras.
 * Aucune permission n'est nécessaire pour lire les CameraCharacteristics.
 */
class CameraDiagnosticsRepository(private val context: Context) {

    fun deviceInfo() = DeviceInfo(Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT)

    fun readAll(): List<CameraReport> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return manager.cameraIdList.mapNotNull { id ->
            runCatching { report(manager, id, manager.getCameraCharacteristics(id), withPhysical = true) }.getOrNull()
        }
    }

    private fun report(
        manager: CameraManager,
        id: String,
        c: CameraCharacteristics,
        withPhysical: Boolean,
    ): CameraReport {
        val physicalIds = c.physicalCameraIds.toList().sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }
        val physical = mutableListOf<CameraReport>()
        val unreadable = mutableListOf<String>()
        if (withPhysical) {
            for (pid in physicalIds) {
                try {
                    physical += report(manager, pid, manager.getCameraCharacteristics(pid), withPhysical = false)
                } catch (e: Exception) {
                    // Certaines caméras physiques sont masquées aux applications tierces.
                    unreadable += pid
                }
            }
        }

        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        fun maxSize(format: Int): SizeInfo? {
            val sizes = (map?.getOutputSizes(format)?.toList().orEmpty()) +
                (map?.getHighResolutionOutputSizes(format)?.toList().orEmpty())
            return sizes.maxByOrNull { it.width.toLong() * it.height }?.let { SizeInfo(it.width, it.height) }
        }

        val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
        val rawMax = maxSize(ImageFormat.RAW_SENSOR)
        val depthSizes = map?.getOutputSizes(ImageFormat.DEPTH16)?.map { SizeInfo(it.width, it.height) }.orEmpty()
        // DEPTH_JPEG (Android 14+) : photo + carte de profondeur dynamique dans un seul JPEG.
        val depthJpeg = if (Build.VERSION.SDK_INT >= 34) map?.getOutputSizes(ImageFormat.DEPTH_JPEG)?.isNotEmpty() == true else false

        val focals = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList().orEmpty()
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val equiv = if (focals.isNotEmpty() && sensor != null && sensor.width > 0f && sensor.height > 0f) {
            LensSelector.equivalentFocalMm(focals.first(), sensor.width, sensor.height)
        } else null
        val pixels = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
        val zoom = if (Build.VERSION.SDK_INT >= 30) c.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null
        val stabilization = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?.any { it == CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON } == true

        return CameraReport(
            id = id,
            facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> "arrière"
                CameraCharacteristics.LENS_FACING_FRONT -> "avant"
                CameraCharacteristics.LENS_FACING_EXTERNAL -> "externe"
                else -> "inconnue"
            },
            hardwareLevel = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
                else -> "inconnu"
            },
            capabilities = caps.map { capabilityName(it) } + if (depthJpeg) listOf("DEPTH_JPEG") else emptyList(),
            physicalIds = physicalIds,
            focalLengthsMm = focals,
            equivFocalMm = equiv,
            apertures = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.toList().orEmpty(),
            sensorSizeMm = sensor?.let { it.width to it.height },
            pixelArray = pixels?.let { SizeInfo(it.width, it.height) },
            minFocusDiopters = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
            hyperfocalDiopters = c.get(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE) ?: 0f,
            focusCalibration = when (c.get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)) {
                CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED -> "étalonnée"
                CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_APPROXIMATE -> "approximative"
                CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED -> "non étalonnée (valeurs relatives)"
                else -> "inconnue"
            },
            afModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.toList().orEmpty(),
            zoomRange = zoom?.let { it.lower to it.upper },
            hasFlash = c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
            opticalStabilization = stabilization,
            jpegMaxSize = maxSize(ImageFormat.JPEG),
            rawSupported = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW) && rawMax != null,
            rawMaxSize = rawMax,
            nativeDepthSupported = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DEPTH_OUTPUT) || depthJpeg,
            depthSizes = depthSizes,
            physical = physical,
            unreadablePhysicalIds = unreadable,
        )
    }

    private fun capabilityName(v: Int) = when (v) {
        0 -> "BACKWARD_COMPATIBLE"
        1 -> "MANUAL_SENSOR"
        2 -> "MANUAL_POST_PROCESSING"
        3 -> "RAW"
        4 -> "PRIVATE_REPROCESSING"
        5 -> "READ_SENSOR_SETTINGS"
        6 -> "BURST_CAPTURE"
        7 -> "YUV_REPROCESSING"
        8 -> "DEPTH_OUTPUT"
        9 -> "CONSTRAINED_HIGH_SPEED_VIDEO"
        10 -> "MOTION_TRACKING"
        11 -> "LOGICAL_MULTI_CAMERA"
        12 -> "MONOCHROME"
        13 -> "SECURE_IMAGE_DATA"
        14 -> "SYSTEM_CAMERA"
        15 -> "OFFLINE_PROCESSING"
        16 -> "ULTRA_HIGH_RESOLUTION_SENSOR"
        17 -> "REMOSAIC_REPROCESSING"
        18 -> "DYNAMIC_RANGE_TEN_BIT"
        19 -> "STREAM_USE_CASE"
        20 -> "COLOR_SPACE_PROFILES"
        else -> "inconnue($v)"
    }
}
