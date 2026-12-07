package com.pocketdigicam.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DateStampTest {

    @Test
    fun formatsMonthDayYearAndTime() {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2005, Calendar.JULY, 9, 6, 4)
        }
        assertEquals("07 09 05  06:04", DateStampText.format(cal))
    }

    @Test
    fun sevenSegmentDigitsMatchClassicLayout() {
        // 1 lights only the right-hand bars; 8 lights all seven segments.
        assertEquals(setOf(1, 2), litSegments(1))
        assertEquals((0..6).toSet(), litSegments(8))
        // 7 is top bar plus right side.
        assertEquals(setOf(0, 1, 2), litSegments(7))
    }

    @Test
    fun everyDigitHasADistinctPattern() {
        val patterns = (0..9).map { SevenSegment.mask(it) }.toSet()
        assertEquals(10, patterns.size)
    }

    @Test
    fun outOfRangeDigitIsRejected() {
        try {
            SevenSegment.mask(10)
            throw AssertionError("expected IllegalArgumentException")
        } catch (expected: IllegalArgumentException) {
            assertTrue(true)
        }
    }

    @Test
    fun segmentLitTestIsConsistentWithMask() {
        for (digit in 0..9) {
            for (seg in 0 until 7) {
                assertEquals(SevenSegment.isLit(digit, seg), (SevenSegment.mask(digit) and (1 shl seg)) != 0)
            }
        }
        assertFalse(SevenSegment.isLit(1, 0))
    }

    private fun litSegments(digit: Int): Set<Int> = (0 until 7).filter { SevenSegment.isLit(digit, it) }.toSet()
}
