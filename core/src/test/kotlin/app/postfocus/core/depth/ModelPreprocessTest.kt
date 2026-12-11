package app.postfocus.core.depth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModelPreprocessTest {
    @Test fun inputSizeIsMultipleOf14AndKeepsAspect() {
        val (w, h) = ModelPreprocess.inputSize(4000, 3000)
        assertEquals(0, w % 14); assertEquals(0, h % 14)
        assertEquals(518, w)
        assertEquals(4f / 3f, w.toFloat() / h, 0.05f)
        val (pw, ph) = ModelPreprocess.inputSize(3000, 4000)
        assertEquals(h, pw); assertEquals(w, ph)
    }

    @Test fun chwNormalizationUsesImageNetStats() {
        // pixel unique : rouge pur
        val out = ModelPreprocess.toChw(intArrayOf(0xFFFF0000.toInt()), 1, 1)
        assertEquals((1f - 0.485f) / 0.229f, out[0], 1e-5f)
        assertEquals((0f - 0.456f) / 0.224f, out[1], 1e-5f)
        assertEquals((0f - 0.406f) / 0.225f, out[2], 1e-5f)
        assertTrue(out.size == 3)
    }
}
