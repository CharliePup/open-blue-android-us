package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.ChargerGrade
import io.github.alamo3.openblue.api.GoogleTrip
import io.github.alamo3.openblue.api.PastCharge
import io.github.alamo3.openblue.api.TripChoices
import io.github.alamo3.openblue.api.TripMath
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChargerGradeTest {
    private val now = 1_800_000_000_000L
    private fun site(total: Int?, down: Int = 0, free: Int? = total, updated: Long? = now - 3 * 60_000) =
        TripDemo.station("X", "Electrify America", 350.0, 39.63, -106.07).copy(total = total, outOfService = down, available = free, statusAt = updated)

    @Test fun aHealthyBigSiteIsAnA() {
        val g = ChargerGrade.of(site(8), emptyList(), now)
        assertEquals('A', g.letter)
        assertTrue(g.reasons.any { "updated 3 min ago" in it.text })
    }

    @Test fun brokenPlugsPullTheGradeDown() {
        assertEquals('F', ChargerGrade.of(site(2, down = 1, free = 1), emptyList(), now).letter)
        val some = ChargerGrade.of(site(8, down = 3, free = 4), emptyList(), now)
        assertTrue(some.letter in 'C'..'D')
        assertTrue(some.reasons.any { !it.good && "3 of 8 plugs out of service" in it.text })
    }

    @Test fun yourOwnChargesCount() {
        val good = listOf(PastCharge(39.6301, -106.0701, now - 86_400_000, 15, 70, 236.0), PastCharge(39.63, -106.07, now - 9 * 86_400_000L, 20, 80, 230.0))
        val g = ChargerGrade.of(site(null), good, now)
        assertTrue(g.reasons.first().text.startsWith("You charged here twice and got up to 236 kW"))
        val slow = listOf(PastCharge(39.63, -106.07, now, 15, 50, 48.0))
        assertTrue(ChargerGrade.of(site(null), slow, now).score < g.score - 15)
        // A charge somewhere else doesn't count.
        assertEquals(ChargerGrade.of(site(null), emptyList(), now).score, ChargerGrade.of(site(null), listOf(PastCharge(40.0, -106.0, now, 10, 80, 200.0)), now).score)
    }

    @Test fun readsGooglesUpdateTime() {
        val found = GoogleTrip.parseChargers(
            Json.parseToJsonElement(
                """{"places":[{"id":"a","displayName":{"text":"IONNA Rechargery"},"location":{"latitude":39.6,"longitude":-106.0},
                "evChargeOptions":{"connectorAggregation":[{"type":"EV_CONNECTOR_TYPE_CCS_COMBO_1","maxChargeRateKw":400,"count":8,"availableCount":5,"outOfServiceCount":1,"availabilityLastUpdateTime":"2026-12-28T13:57:00Z"}]}}]}""",
            ) as JsonObject,
        ).single()
        assertEquals(java.time.Instant.parse("2026-12-28T13:57:00Z").toEpochMilli(), found.statusAt)
        assertEquals(1, found.outOfService)
    }

    @Test fun eachStopGetsABackupAndBrokenSitesAreAvoided() {
        val good = TripDemo.station("Good", "Electrify America", 350.0, 39.63, -106.07)
        val other = TripDemo.station("Other", "Tesla", 250.0, 39.68, -105.90)
        fun graded(list: List<io.github.alamo3.openblue.api.Station>, bad: String?) = TripMath.place(TripDemo.road, list).map {
            it.copy(grade = ChargerGrade.of(if (it.station.id == bad) it.station.copy(total = 4, outOfService = 3, available = 1, statusAt = now) else it.station, emptyList(), now))
        }
        val plan = TripMath.plan(TripDemo.road, TripDemo.heights, graded(listOf(good, other), null), 72, TripChoices(), 84.0, 3.2, 28.0)
        val stop = plan.stops.single()
        assertEquals("Good", stop.charger.station.id)
        assertNotNull(stop.backup)
        assertEquals("Other", stop.backup!!.station.id)
        val avoided = TripMath.plan(TripDemo.road, TripDemo.heights, graded(listOf(good, other), "Good"), 72, TripChoices(), 84.0, 3.2, 28.0)
        assertNotEquals("Good", avoided.stops.single().charger.station.id)
        val ignored = TripMath.plan(TripDemo.road, TripDemo.heights, graded(listOf(good, other), "Good"), 72, TripChoices(reliableFirst = false), 84.0, 3.2, 28.0)
        assertEquals("Good", ignored.stops.single().charger.station.id)
    }
}
