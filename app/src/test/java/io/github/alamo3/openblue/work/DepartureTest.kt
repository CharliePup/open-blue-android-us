package io.github.alamo3.openblue.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class DepartureTest {
    private val ny = ZoneId.of("America/New_York")
    private fun at(y: Int, mo: Int, d: Int, h: Int, m: Int) = ZonedDateTime.of(y, mo, d, h, m, 0, 0, ny)
    private val weekdays = Departure(1) // 7:30, 15 min ahead

    @Test fun laterToday() = assertEquals(at(2026, 12, 21, 7, 15), weekdays.nextStart(at(2026, 12, 21, 6, 0)))
    @Test fun afterItRanGoesToTomorrow() = assertEquals(at(2026, 12, 22, 7, 15), weekdays.nextStart(at(2026, 12, 21, 7, 15)))
    @Test fun fridaySkipsTheWeekend() = assertEquals(at(2026, 12, 28, 7, 15), weekdays.nextStart(at(2026, 12, 25, 9, 0)))
    @Test fun sundayIsDayZero() = assertEquals(at(2026, 12, 27, 7, 15), weekdays.copy(days = setOf(0)).nextStart(at(2026, 12, 21, 9, 0)))
    @Test fun onceWithNoDays() = assertEquals(at(2026, 12, 22, 7, 15), weekdays.copy(days = emptySet()).nextStart(at(2026, 12, 21, 9, 0)))
    @Test fun justAfterMidnightStartsTheDayBefore() =
        assertEquals(at(2026, 12, 21, 23, 50), weekdays.copy(hour = 0, minute = 5).nextStart(at(2026, 12, 21, 20, 0)))
    @Test fun off() = assertNull(weekdays.copy(on = false).nextStart(at(2026, 12, 21, 6, 0)))
}
