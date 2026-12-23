package io.github.alamo3.openblue.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MaintenanceTest {
    private val delivered = LocalDate.of(2026, 1, 15)
    private val data = ServiceData(delivered = delivered.toEpochDay())
    private fun due(d: ServiceData, odometer: Int, today: LocalDate, job: Job) =
        Maintenance.due(d, odometer, today).first { it.job == job }

    @Test fun firstServiceByMilesOrTime() {
        assertEquals(DueState.LATER, due(data, 5000, delivered.plusMonths(3), Job.ROTATE).state)
        assertEquals(DueState.SOON, due(data, 7500, delivered.plusMonths(3), Job.ROTATE).state)
        assertEquals(DueState.OVERDUE, due(data, 8112, delivered.plusMonths(3), Job.ROTATE).state)
        assertEquals(DueState.SOON, due(data, 100, delivered.plusMonths(12).minusDays(30), Job.ROTATE).state)
        assertEquals(DueState.OVERDUE, due(data, 100, delivered.plusMonths(12), Job.ROTATE).state)
    }

    @Test fun loggingMovesTheNextOne() {
        val day = delivered.plusMonths(6)
        val logged = data.copy(records = listOf(ServiceRecord("a", day.toEpochDay(), 8100, listOf(Job.ROTATE.name))))
        val d = due(logged, 8112, day.plusDays(1), Job.ROTATE)
        assertEquals(16_100, d.miles)
        assertEquals(day.plusMonths(12), d.date)
        assertEquals(DueState.LATER, d.state)
        assertEquals(DueState.OVERDUE, due(logged, 8112, day.plusDays(1), Job.INSPECT).state)
    }

    @Test fun chartColumns() {
        val m = Maintenance.milestones(data, 8112, 5)
        assertEquals(listOf(16_000, 24_000, 32_000, 40_000, 48_000), m.map { it.miles })
        assertTrue(Job.CABIN_FILTER in m[0].jobs)
        assertFalse(Job.CABIN_FILTER in m[1].jobs)
        assertTrue(Job.REDUCER_INSPECT in m[2].jobs)
        assertTrue(Job.BRAKE_FLUID in m[4].jobs)
        val far = Maintenance.milestones(data, 119_000, 6).associateBy { it.miles }
        assertTrue(Job.COOLANT in far.getValue(120_000).jobs)
        assertTrue(Job.COOLANT in far.getValue(144_000).jobs)
        assertFalse(Job.COOLANT in far.getValue(128_000).jobs)
    }

    @Test fun severeAddsReducerReplacement() {
        assertFalse(Job.REDUCER_REPLACE in Maintenance.jobs(false))
        assertTrue(Job.REDUCER_REPLACE in Maintenance.jobs(true))
    }

    @Test fun eachReminderOnce() {
        val due = Maintenance.due(data, 7600, delivered.plusMonths(2))
        val first = Maintenance.reminders(data, due)
        assertTrue(first.isNotEmpty())
        assertTrue(Maintenance.reminders(data.copy(notified = first.map { it.first }), due).isEmpty())
    }
}
