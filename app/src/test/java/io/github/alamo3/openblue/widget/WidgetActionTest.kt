package io.github.alamo3.openblue.widget

import io.github.alamo3.openblue.CommandProgress.Action
import io.github.alamo3.openblue.api.bool
import io.github.alamo3.openblue.api.int
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetActionTest {
    private val status = Json.parseToJsonElement(
        """{"doorLock":false,"airCtrlOn":false,"evStatus":{"batteryCharge":false,"batteryStatus":62}}""",
    ).jsonObject

    @Test fun confirmedCommandChangesOnlyItsOwnField() {
        val locked = WidgetCommandWorker.withConfirmed(status, Action.LOCK)
        assertEquals(true, locked.bool("doorLock"))
        assertEquals(status - "doorLock", locked - "doorLock")
    }

    @Test fun chargingKeepsTheRestOfTheBatteryStatus() {
        val on = WidgetCommandWorker.withConfirmed(status, Action.CHARGE_START)
        assertEquals(true, on.bool("evStatus.batteryCharge"))
        assertEquals(62, on.int("evStatus.batteryStatus"))
    }

    @Test fun everyButtonHasItsOwnCommand() {
        assertEquals(Action.UNLOCK, WidgetAction.actionFor(WidgetAction.UNLOCK))
        assertEquals(Action.CHARGE_STOP, WidgetAction.actionFor(WidgetAction.CHARGE_STOP))
        assertEquals(null, WidgetAction.actionFor(WidgetAction.REFRESH))
    }
}
