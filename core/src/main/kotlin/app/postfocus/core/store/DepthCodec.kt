package app.postfocus.core.store

import app.postfocus.core.depth.DepthMap
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Format du fichier `.depth` : « PFD1 », largeur (int32), hauteur (int32), puis w·h valeurs
 * uint16 petit-boutiste (0 = loin … 65535 = proche). 16 bits suffisent : l'erreur est < 1/65535.
 */
object DepthCodec {
    private const val MAGIC = 0x31444650 // « PFD1 » en petit-boutiste

    fun encode(map: DepthMap): ByteArray {
        val buf = ByteBuffer.allocate(12 + 2 * map.data.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(MAGIC).putInt(map.width).putInt(map.height)
        for (v in map.data) buf.putShort((v.coerceIn(0f, 1f) * 65535f + 0.5f).toInt().toShort())
        return buf.array()
    }

    fun decode(bytes: ByteArray): DepthMap {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(bytes.size >= 12 && buf.getInt() == MAGIC) { "fichier de profondeur invalide" }
        val w = buf.getInt()
        val h = buf.getInt()
        require(w > 0 && h > 0 && bytes.size == 12 + 2 * w * h) { "fichier de profondeur tronqué" }
        val data = FloatArray(w * h) { (buf.getShort().toInt() and 0xFFFF) / 65535f }
        return DepthMap(w, h, data)
    }
}
