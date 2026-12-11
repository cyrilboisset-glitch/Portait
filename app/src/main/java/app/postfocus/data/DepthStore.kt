package app.postfocus.data

import android.content.Context
import app.postfocus.core.depth.DepthMap
import app.postfocus.core.store.DepthCodec
import app.postfocus.core.store.PhotoMeta
import java.io.File

/**
 * Stockage interne (privé) de l'application : pour chaque photo, `<nom>.depth` (carte de profondeur
 * 16 bits) et `<nom>.json` (réglages) dans `filesDir/depth/`. La photo elle-même reste dans la galerie.
 */
class DepthStore(context: Context) {
    private val dir = File(context.filesDir, "depth").apply { mkdirs() }

    private fun depthFile(key: String) = File(dir, "$key.depth")
    private fun metaFile(key: String) = File(dir, "$key.json")

    fun exists(key: String) = depthFile(key).isFile && metaFile(key).isFile

    @Synchronized
    fun save(meta: PhotoMeta, depth: DepthMap) {
        val key = PhotoMeta.keyFor(meta.photoName)
        writeAtomically(depthFile(key), DepthCodec.encode(depth))
        writeAtomically(metaFile(key), meta.toJson().toByteArray())
    }

    /** Met à jour uniquement les réglages (point net, ouverture…). */
    @Synchronized
    fun saveMeta(meta: PhotoMeta) {
        writeAtomically(metaFile(PhotoMeta.keyFor(meta.photoName)), meta.toJson().toByteArray())
    }

    fun loadMeta(key: String): PhotoMeta? =
        runCatching { PhotoMeta.fromJson(metaFile(key).readText()) }.getOrNull()

    fun loadDepth(key: String): DepthMap? =
        runCatching { DepthCodec.decode(depthFile(key).readBytes()) }.getOrNull()

    fun list(): List<PhotoMeta> =
        (dir.listFiles { f -> f.extension == "json" }?.toList().orEmpty())
            .mapNotNull { f -> runCatching { PhotoMeta.fromJson(f.readText()) }.getOrNull() }
            .filter { exists(PhotoMeta.keyFor(it.photoName)) }
            .sortedByDescending { it.createdAtMs }

    fun delete(key: String) {
        depthFile(key).delete()
        metaFile(key).delete()
    }

    /** Écriture atomique : fichier temporaire puis renommage, pour ne jamais laisser un fichier à moitié écrit. */
    private fun writeAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            check(tmp.renameTo(target)) { "Écriture impossible : ${target.name}" }
        }
    }
}
