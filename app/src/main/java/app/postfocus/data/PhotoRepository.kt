package app.postfocus.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Size
import androidx.camera.core.ImageCapture
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Accès à la galerie (MediaStore). Les photos sont rangées dans Pictures/PostFocus.
 * Aucune permission de stockage n'est nécessaire : l'application ne lit que ses propres fichiers
 * et ceux que l'utilisateur lui confie via le sélecteur système.
 */
class PhotoRepository(private val context: Context) {
    companion object {
        const val ALBUM = "PostFocus"
        const val RELATIVE_PATH = "Pictures/$ALBUM"
    }

    private val resolver get() = context.contentResolver

    /** Nom unique horodaté, ex. « PF_20261211_101500 » (+ suffixe éventuel, ex. « _flou »). */
    fun timestampName(suffix: String = ""): String =
        "PF_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + suffix

    private fun imageValues(displayName: String, mime: String) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_PATH)
    }

    /** Options de sortie CameraX : la photo est écrite directement dans la galerie. */
    fun jpegCaptureOptions(baseName: String): ImageCapture.OutputFileOptions =
        ImageCapture.OutputFileOptions.Builder(
            resolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            imageValues("$baseName.jpg", "image/jpeg"),
        ).build()

    /** Destination du fichier DNG (capture RAW + JPEG). */
    fun dngCaptureOptions(baseName: String): ImageCapture.OutputFileOptions =
        ImageCapture.OutputFileOptions.Builder(
            resolver,
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            imageValues("$baseName.dng", "image/x-adobe-dng"),
        ).build()

    /** Retrouve dans la galerie le JPEG « <baseName>.jpg » de notre dossier (null s'il n'y est pas). */
    fun findJpeg(baseName: String): Uri? =
        try {
            resolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                arrayOf("$baseName.jpg", "$RELATIVE_PATH%"),
                null,
            )?.use { c ->
                if (c.moveToFirst()) android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) else null
            }
        } catch (e: Exception) {
            null
        }

    /** Enregistre un bitmap en JPEG comme NOUVEAU fichier de la galerie (l'original n'est jamais modifié). */
    fun saveJpeg(bitmap: Bitmap, baseName: String, quality: Int = 95): Uri {
        val values = imageValues("$baseName.jpg", "image/jpeg").apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Impossible de créer le fichier dans la galerie.")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)) throw IOException("Échec de l'encodage JPEG.")
            } ?: throw IOException("Impossible d'écrire le fichier.")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return uri
    }

    /** Copie une photo externe (sélecteur système) dans Pictures/PostFocus ; l'original n'est pas touché. */
    fun importCopy(source: Uri): Uri {
        val mime = resolver.getType(source) ?: "image/jpeg"
        val ext = when (mime) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic", "image/heif" -> "heic"
            else -> "jpg"
        }
        val values = imageValues(timestampName("_import") + "." + ext, mime).apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }
        val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Impossible de créer le fichier dans la galerie.")
        try {
            resolver.openInputStream(source)?.use { input ->
                resolver.openOutputStream(target)?.use { output -> input.copyTo(output) }
                    ?: throw IOException("Impossible d'écrire le fichier.")
            } ?: throw IOException("Photo illisible.")
            resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(target, null, null)
            throw e
        }
        return target
    }

    /** Miniature système d'une photo (null si elle a été supprimée ou est illisible). */
    fun loadThumbnail(uri: Uri, sizePx: Int): Bitmap? =
        try {
            resolver.loadThumbnail(uri, Size(sizePx, sizePx), null)
        } catch (e: Exception) {
            null
        }

    fun displayName(uri: Uri): String? =
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
}
