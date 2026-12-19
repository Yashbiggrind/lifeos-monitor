package com.lifeos.monitor

import com.lifeos.monitor.collect.Iv
import org.junit.Assert.*
import org.junit.Test

class IntervalsTest {
    private fun iv(a: Long, b: Long) = longArrayOf(a, b)
    @Test fun mergeOverlapsAndSmallGaps() {
        val m = Iv.merge(listOf(iv(0, 10), iv(5, 20), iv(22, 30), iv(100, 110)), gap = 3)
        assertEquals(3, m.size); assertArrayEquals(longArrayOf(0, 20), m[0]); assertArrayEquals(longArrayOf(22, 30), m[1])
    }
    @Test fun mergeIsIdempotent() {
        val once = Iv.merge(listOf(iv(0, 10), iv(5, 20)))
        val twice = Iv.merge(once)
        assertEquals(once.size, twice.size); assertArrayEquals(once[0], twice[0])
    }
    @Test fun clipAcrossMidnight() {
        // session 23:50 -> 00:20 split across two days (minutes)
        val s = iv(1430, 1460)
        assertEquals(10L, Iv.sum(listOf(s), 0, 1440))
        assertEquals(20L, Iv.sum(listOf(s), 1440, 2880))
    }
    @Test fun noDoubleCountWhenUnioned() {
        val union = Iv.merge(listOf(iv(0, 100), iv(50, 150)))
        assertEquals(150L, Iv.sum(union, 0, 1000))
    }
    @Test fun emptyAndOutsideClip() {
        assertNull(Iv.clip(iv(10, 20), 30, 40)); assertEquals(0L, Iv.sum(emptyList(), 0, 10))
    }
}
