package io.github.alamo3.openblue.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ParkedLossTest {
    @Test fun roundingAloneNeverStandsOut() {
        // About 1% a day, reported as 0, 1 or 2.
        assertEquals(emptyList<Int>(), standoutDays(listOf(1.0, 0.0, 2.0, 1.0, 1.0, 2.0, 0.0), 1.0))
    }

    @Test fun aBadDayStandsOut() {
        assertEquals(listOf(3), standoutDays(listOf(1.0, 1.0, 0.0, 5.0, 1.0, 2.0), 1.2))
    }

    @Test fun aHighAverageNeedsDoubleIt() {
        // With 3% a day, 5% is not double the average.
        assertEquals(listOf(2), standoutDays(listOf(3.0, 5.0, 7.0), 3.0))
    }
}
