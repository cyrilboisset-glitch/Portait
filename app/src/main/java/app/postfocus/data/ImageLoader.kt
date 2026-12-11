package app.postfocus.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import app.postfocus.core.depth.DepthMath
import java.io.IOException

/**
 * Décodage des photos : toujours en ARGB_8888 « logiciel » (lisible pixel par pixel), avec
 * l'orientation EXIF appliquée par ImageDecoder, et réduit pour tenir dans la mémoire.
 */
class ImageLoader(private val context: Context) {

    /** Dimensions de la photo une fois l'orientation EXIF appliquée (sans la décoder entièrement). */
    fun orientedSize(uri: Uri): Pair<Int, Int> {
        val resolver = context.contentResolver
        val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IOException("Photo illisible.")
        val orientation = try {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val swap = orientation == ExifInterface.ORIENTATION_ROTATE_90 || orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE || orientation == ExifInterface.ORIENTATION_TRANSVERSE
        return if (swap) opts.outHeight to opts.outWidth else opts.outWidth to opts.outHeight
    }

    /**
     * Décode la photo avec un grand côté ≤ [maxSide] (ou, si [maxPixels] est donné, au plus ce nombre
     * de pixels). L'échantillonnage est identique sur les deux axes : il ne dépend donc pas de l'orientation.
     */
    fun decode(uri: Uri, maxSide: Int = Int.MAX_VALUE, maxPixels: Long = Long.MAX_VALUE): Bitmap =
        decodeSource(ImageDecoder.createSource(context.contentResolver, uri), maxSide, maxPixels)

    /** Idem pour un fichier local (images de la rafale macro dans le cache). */
    fun decodeFile(file: java.io.File, maxSide: Int = Int.MAX_VALUE, maxPixels: Long = Long.MAX_VALUE): Bitmap =
        decodeSource(ImageDecoder.createSource(file), maxSide, maxPixels)

    private fun decodeSource(source: ImageDecoder.Source, maxSide: Int, maxPixels: Long): Bitmap {
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            var sample = 1
            fun tooBig(s: Int): Boolean {
                val w = info.size.width / s
                val h = info.size.height / s
                return maxOf(w, h) >= 2L * maxSide || w.toLong() * h > maxPixels
            }
            while (tooBig(sample)) sample *= 2
            if (sample > 1) decoder.setTargetSampleSize(sample)
        }
        val (w, h) = DepthMath.fitWithin(bitmap.width, bitmap.height, maxSide)
        if (w == bitmap.width && h == bitmap.height) return bitmap
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }
}
