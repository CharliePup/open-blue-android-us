package io.github.alamo3.openblue

import io.github.alamo3.openblue.api.Brand
import io.github.alamo3.openblue.data.Backup
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.ui.DistanceUnit
import io.github.alamo3.openblue.work.ChargeLog
import io.github.alamo3.openblue.work.ChargeLogState
import io.github.alamo3.openblue.work.ChargeSession
import io.github.alamo3.openblue.work.History
import io.github.alamo3.openblue.work.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class BackupTest {
    private fun signedIn() = SecureStore(DocsPrefs()).apply {
        brand = Brand.HYUNDAI_USA
        username = "driver@example.com"
        password = "secret"
        pin = "0000"
        refreshToken = "r"
    }

    private fun session(after: Long, end: Long, to: Int = 80) = ChargeSession(after, end, 20, to, home = true, packKwh = 84.0)

    @Test fun backupLeavesOutTheLoginAndUnlockProtections() {
        val s = signedIn().apply { distanceUnit = DistanceUnit.MI; confirmUnlock = false }
        val values = s.backupValues()
        listOf("username", "password", "pin", "refreshToken", "confirmUnlock", "brand").forEach { assertFalse(it, it in values) }
        assertEquals("MI", values["distanceUnit"])
    }

    @Test fun restoreCannotSetALogin() {
        val s = SecureStore(DocsPrefs())
        s.restoreValues(mapOf("password" to "x", "confirmUnlock" to false, "distanceUnit" to "MI"))
        assertNull(s.password)
        assertEquals(true, s.confirmUnlock)
        assertEquals(DistanceUnit.MI, s.distanceUnit)
    }

    @Test fun restoreAddsToWhatIsHere() {
        val old = signedIn().apply {
            history = listOf(Reading(1_000, battery = 50))
            chargeLog = ChargeLogState(sessions = listOf(session(100, 200)))
        }
        val now = signedIn().apply {
            history = listOf(Reading(2_000, battery = 60))
            chargeLog = ChargeLogState(sessions = listOf(session(300, 400)))
        }
        now.restoreValues(Backup.decode(Backup.encode(old.backupValues())))
        assertEquals(listOf(1_000L, 2_000L), now.history.map { it.at })
        assertEquals(listOf(100L, 300L), now.chargeLog.sessions.map { it.after })
    }

    @Test fun aChargeInBothStaysAsItIsHere() {
        val merged = ChargeLog.merge(
            ChargeLogState(sessions = listOf(session(100, 200, to = 90))),
            ChargeLogState(sessions = listOf(session(150, 250))),
        )
        assertEquals(listOf(90), merged.sessions.map { it.to })
        assertEquals(1, History.merge(listOf(Reading(5)), listOf(Reading(5))).size)
    }

    @Test fun typesSurviveTheRoundTrip() {
        val values = mapOf<String, Any>("b" to true, "i" to 3, "l" to 4L, "f" to 0.5f, "s" to "x", "set" to setOf("a"))
        assertEquals(values, Backup.decode(Backup.encode(values)))
    }
}
