package com.example.zombie_map.game

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class FormatTest {

    @Test
    fun `durees`() {
        assertEquals("00:00", Format.duration(0))
        assertEquals("00:59", Format.duration(59_999))
        assertEquals("01:01", Format.duration(61_000))
        assertEquals("59:59", Format.duration(3_599_000))
        assertEquals("1:02:05", Format.duration(3_725_000))
        assertEquals("00:00", Format.duration(-5))
    }

    @Test
    fun `distances`() {
        assertEquals("0 m", Format.distance(0.0, Locale.FRANCE))
        assertEquals("850 m", Format.distance(850.4, Locale.FRANCE))
        assertEquals("2,35 km", Format.distance(2_345.6, Locale.FRANCE))
        assertEquals("2.35 km", Format.distance(2_345.6, Locale.US))
    }
}
