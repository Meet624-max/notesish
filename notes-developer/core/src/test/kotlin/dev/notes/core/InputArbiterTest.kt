package dev.notes.core

import dev.notes.core.input.*
import org.junit.Assert.*
import org.junit.Test

class InputArbiterTest {
    @Test fun fingerNavigatesWithoutPen() = assertEquals(Route.NAVIGATE, InputArbiter().route(Pointer.FINGER, 0, false))
    @Test fun touchAfterPenIsPalm() {
        val a = InputArbiter(); a.route(Pointer.STYLUS, 1000, false)
        assertEquals(Route.IGNORE, a.route(Pointer.FINGER, 1300, false))
        assertEquals(Route.NAVIGATE, a.route(Pointer.FINGER, 1800, false))
    }
    @Test fun touchDuringPenStrokeIgnored() {
        val a = InputArbiter(); assertEquals(Route.IGNORE, a.route(Pointer.FINGER, 5000, true))
    }
    @Test fun pressureNeverFabricated() {
        val g = PressureGate(); g.observe(0.5f); g.observe(0.5f)
        assertNull(g.value(0.5f))
        g.observe(0.8f); assertEquals(0.8f, g.value(0.8f)!!, 1e-6f)
    }
}
