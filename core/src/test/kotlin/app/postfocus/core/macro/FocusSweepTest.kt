package app.postfocus.core.macro

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FocusSweepTest {
    @Test fun scheduleGoesFromNearToInfinityInclusive() {
        val s = FocusSweep.schedule(10f, 0f, 11)
        assertEquals(11, s.size)
        assertEquals(10f, s.first()); assertEquals(0f, s.last())
        assertEquals(5f, s[5], 1e-5f)
        assertTrue(s.toList().zipWithNext().all { (a, b) -> b < a })
    }

    @Test fun frameCountIsClampedTo8To30() {
        assertEquals(8, FocusSweep.schedule(10f, 0f, 2).size)
        assertEquals(30, FocusSweep.schedule(10f, 0f, 99).size)
    }

    @Test fun reversedBoundsAreAccepted() {
        val s = FocusSweep.schedule(0f, 8f, 8)
        assertEquals(8f, s.first()); assertEquals(0f, s.last())
    }

    @Test fun cmLabels() {
        assertEquals("10,0 cm", FocusSweep.cmLabel(10f))
        assertEquals("∞", FocusSweep.cmLabel(0f))
        assertEquals("2,0 m", FocusSweep.cmLabel(0.5f))
    }
}
