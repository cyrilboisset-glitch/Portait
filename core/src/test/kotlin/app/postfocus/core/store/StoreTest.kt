package app.postfocus.core.store

import app.postfocus.core.depth.DepthMap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StoreTest {
    @Test fun depthCodecRoundTripIsAccurateTo16Bits() {
        val data = FloatArray(12) { it / 11f }
        val back = DepthCodec.decode(DepthCodec.encode(DepthMap(4, 3, data)))
        assertEquals(4, back.width); assertEquals(3, back.height)
        for (i in data.indices) assertTrue(abs(back.data[i] - data[i]) < 1f / 65535f + 1e-7f)
    }

    @Test fun depthCodecRejectsGarbageAndTruncation() {
        assertFailsWith<IllegalArgumentException> { DepthCodec.decode(ByteArray(20)) }
        val ok = DepthCodec.encode(DepthMap(2, 2, FloatArray(4)))
        assertFailsWith<IllegalArgumentException> { DepthCodec.decode(ok.copyOf(ok.size - 2)) }
    }

    @Test fun photoMetaJsonRoundTrip() {
        val m = PhotoMeta(
            "PF_20261211_101500.jpg", "content://media/external/images/media/42", 4000, 3000, 1536, 1152,
            DepthSource.MODEL, 0.3f, 0.6f, 0.72f, 2.8f, 1_765_000_000_000L,
        )
        assertEquals(m, PhotoMeta.fromJson(m.toJson()))
    }

    @Test fun photoMetaToleratesMissingOptionalFields() {
        val m = PhotoMeta.fromJson(
            """{"photoName":"a.jpg","photoUri":"u","imageWidth":1,"imageHeight":1,"depthWidth":1,"depthHeight":1}""",
        )
        assertEquals(2.8f, m.fNumber); assertEquals(DepthSource.MODEL, m.depthSource)
    }

    @Test fun keyIsFileSafe() {
        assertEquals("PF_2026_01", PhotoMeta.keyFor("PF_2026_01.jpg"))
        assertEquals("a_b_c", PhotoMeta.keyFor("a b/c.jpeg"))
    }
}
