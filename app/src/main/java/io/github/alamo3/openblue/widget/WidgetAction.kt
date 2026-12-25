package io.github.alamo3.openblue.widget

import android.app.KeyguardManager
import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.github.alamo3.openblue.CommandProgress
import io.github.alamo3.openblue.api.BluelinkClient
import io.github.alamo3.openblue.api.Brand
import io.github.alamo3.openblue.api.UsaBluelinkClient
import io.github.alamo3.openblue.api.ClimateSettings
import io.github.alamo3.openblue.api.CommandResult
import io.github.alamo3.openblue.api.VehicleCaps
import io.github.alamo3.openblue.api.forCar
import io.github.alamo3.openblue.api.withoutMismatchedSeats
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.work.CommandWorker
import io.github.alamo3.openblue.work.Notifier
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A tap on one of the widget's buttons: hand the work to [WidgetCommandWorker]. */
class WidgetAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val what = parameters[WHAT] ?: return
        if (what == UNLOCK) {
            // The widget only offers one-tap unlock when "Confirm before unlocking" is off, but it
            // may have been drawn before that changed, or be showing on a locked phone.
            val phoneLocked = context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == true
            if (phoneLocked || SecureStore(context).confirmUnlock) {
                CarWidget.updateAll(context)
                return
            }
        }
        send(context, what)
        CarWidget.updateAll(context)
    }

    companion object {
        /**
         * Sends [what] in the background; [settingsJson] are the climate settings to start with.
         * One command at a time: a tap while another is waiting for the car is ignored, so a
         * double tap can't send twice.
         */
        fun send(context: Context, what: String, settingsJson: String? = null) {
            val action = actionFor(what)
            if (action != null) {
                val store = SecureStore(context)
                if (WidgetData.pendingAction(store) != null) return
                store.widgetPending = "${action.name}|${System.currentTimeMillis()}"
                store.widgetNote = null
            } else {
                SecureStore(context).widgetNote = "true|${System.currentTimeMillis()}|Refreshing…"
            }
            val req = OneTimeWorkRequestBuilder<WidgetCommandWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(
                    workDataOf(
                        WidgetCommandWorker.KEY_WHAT to what,
                        WidgetCommandWorker.KEY_SETTINGS to settingsJson,
                    ),
                )
                .build()
            val name = if (action != null) "widget-command" else "widget-refresh"
            WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, req)
        }

        val WHAT = ActionParameters.Key<String>("what")
        const val LOCK = "lock"
        const val UNLOCK = "unlock"
        const val CLIMATE_START = "climateStart"
        const val CLIMATE_STOP = "climateStop"
        const val CHARGE_START = "chargeStart"
        const val CHARGE_STOP = "chargeStop"
        const val REFRESH = "refresh"
        const val LOCATE = "locate"
        const val LIGHTS = "lights"

        fun actionFor(what: String) = when (what) {
            LOCK -> CommandProgress.Action.LOCK
            UNLOCK -> CommandProgress.Action.UNLOCK
            CLIMATE_START -> CommandProgress.Action.CLIMATE_START
            CLIMATE_STOP -> CommandProgress.Action.CLIMATE_STOP
            CHARGE_START -> CommandProgress.Action.CHARGE_START
            CHARGE_STOP -> CommandProgress.Action.CHARGE_STOP
            LOCATE -> CommandProgress.Action.LOCATE
            LIGHTS -> CommandProgress.Action.LIGHTS
            else -> null
        }
    }
}

/**
 * Sends the widget's command to the car. Canada leaves waiting for the answer to [CommandWorker];
 * the USA client waits here. Either way the result shows on the widget or as a notification.
 */
class WidgetCommandWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val what = inputData.getString(KEY_WHAT) ?: return Result.failure()
        val store = SecureStore(applicationContext)
        val v = store.vehicle
        if (v == null || store.username == null) {
            store.widgetPending = null
            CarWidget.updateAll(applicationContext)
            return Result.success()
        }
        val car = v.nickname.ifBlank { "Your car" }
        val action = WidgetAction.actionFor(what)
        try {
            if (store.brand == Brand.HYUNDAI_USA) {
                val usa = UsaBluelinkClient(store)
                if (action == null) {
                    // Refresh: what Bluelink already has, without waking the car.
                    val status = usa.cachedStatus(v.id).toString()
                    usa.lastStatusCoord?.let { store.takeStatusLocation(it) }
                    store.cachedStatus = status
                    store.widgetNote = null
                } else if (action == CommandProgress.Action.LOCATE) {
                    store.lastLocation = usa.locate(v.id)
                    store.note(true, "Location updated")
                } else {
                    val tx = when (action) {
                        CommandProgress.Action.LOCK -> usa.lock(v.id)
                        CommandProgress.Action.UNLOCK -> usa.unlock(v.id)
                        CommandProgress.Action.CLIMATE_START -> usa.startClimate(v, climateSettings(store))
                        CommandProgress.Action.CLIMATE_STOP -> usa.stopClimate(v.id)
                        CommandProgress.Action.LIGHTS -> usa.hornLights(v.id, false)
                        CommandProgress.Action.CHARGE_START -> usa.startCharge(v.id)
                        CommandProgress.Action.CHARGE_STOP -> usa.stopCharge(v.id)
                        else -> error("Not a widget command: $action")
                    }
                    val result = usa.awaitResult(v.id, tx)
                    // Without a transaction id Hyundai only said it took the request.
                    val confirmed = result == CommandResult.SUCCESS && tx.isNotBlank()
                    try {
                        store.cachedStatus = usa.cachedStatus(v.id).toString()
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                        // The command's own result still counts; the next refresh catches up.
                    }
                    if (confirmed) applyConfirmed(store, action)
                    report(store, car, action, result, confirmed)
                }
            } else {
                val api = BluelinkClient(store)
                if (action == null) {
                    store.cachedStatus = api.cachedStatus(v.id).toString()
                    store.widgetNote = null
                } else if (action == CommandProgress.Action.LOCATE) {
                    store.lastLocation = api.locate(v.id, isEv = v.fuelKindCode.equals("E", ignoreCase = true))
                    store.note(true, "Location updated")
                } else {
                    val tx = when (action) {
                        CommandProgress.Action.LOCK -> api.lock(v.id)
                        CommandProgress.Action.UNLOCK -> api.unlock(v.id)
                        CommandProgress.Action.CLIMATE_START -> api.startClimate(v, climateSettings(store))
                        CommandProgress.Action.CLIMATE_STOP -> api.stopClimate(v.id)
                        CommandProgress.Action.LIGHTS -> api.hornLights(v.id, false)
                        else -> error("Not a widget command in Canada: $action")
                    }
                    CommandWorker.enqueue(applicationContext, v.id, tx, action, car)
                    return Result.success()  // CommandWorker clears the pending note when the car answers
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            store.note(false, if (action != null) "${action.doing} failed" else "Refresh failed")
            if (action != null) {
                Notifier.post(
                    applicationContext, Notifier.CHANNEL_COMMANDS, what.hashCode(),
                    "$car: ${action.doing.lowercase()} didn't work", e.message ?: "Couldn't reach Bluelink.",
                )
            }
        }
        if (action != null) store.widgetPending = null
        CarWidget.updateAll(applicationContext)
        return Result.success()
    }

    /** The picked settings, or the last ones used without seats that don't suit the weather. */
    private fun climateSettings(store: SecureStore): ClimateSettings {
        val chosen = inputData.getString(KEY_SETTINGS)
            ?.let { runCatching { Json.decodeFromString<ClimateSettings>(it) }.getOrNull() }
        val settings = chosen ?: run {
            val weather = store.lastWeather?.takeIf { System.currentTimeMillis() - it.fetchedAt < 3 * 3600_000L }
            (store.lastClimate ?: ClimateSettings()).withoutMismatchedSeats(weather)
        }
        return settings.forCar(store.caps ?: VehicleCaps())
    }

    /**
     * Bluelink's stored status often lags behind a command the car has just confirmed; show the
     * confirmed state so the buttons don't offer the opposite of what's true.
     */
    private fun applyConfirmed(store: SecureStore, action: CommandProgress.Action) {
        when (action) {
            CommandProgress.Action.CLIMATE_START -> store.climateStartedAt = System.currentTimeMillis()
            CommandProgress.Action.CLIMATE_STOP -> store.climateStartedAt = 0
            else -> {}
        }
        val status = store.cachedStatus?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return
        store.cachedStatus = withConfirmed(status, action).toString()
    }

    private fun report(store: SecureStore, car: String, action: CommandProgress.Action, result: CommandResult, confirmed: Boolean) {
        val (title, text) = when {
            confirmed -> "$car: ${action.done}" to "Done."
            result == CommandResult.SUCCESS -> "$car: request sent" to "${action.doing}. Hyundai accepted it but didn't confirm the result."
            result == CommandResult.FAILED -> "$car: ${action.doing.lowercase()} didn't work" to "The car didn't accept the command."
            else -> "$car: no answer yet" to "${action.doing} hasn't been confirmed. It may still go through."
        }
        store.note(
            result == CommandResult.SUCCESS,
            when {
                confirmed -> action.done
                result == CommandResult.SUCCESS -> "Request sent"
                result == CommandResult.FAILED -> "${action.doing} failed"
                else -> "${action.doing}: no answer"
            },
        )
        // Failures always notify; successes follow the app's setting.
        if (result != CommandResult.SUCCESS || store.notifyCommands) {
            Notifier.post(applicationContext, Notifier.CHANNEL_COMMANDS, action.name.hashCode(), title, text)
        }
    }

    private fun SecureStore.note(ok: Boolean, text: String) {
        widgetNote = "$ok|${System.currentTimeMillis()}|$text"
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        Notifier.createChannels(applicationContext)
        return ForegroundInfo(4202, Notifier.working(applicationContext, "Sending to the car"))
    }

    companion object {
        const val KEY_WHAT = "what"
        const val KEY_SETTINGS = "settings"

        /** [status] with the one field that [action] is known to have changed. */
        internal fun withConfirmed(status: JsonObject, action: CommandProgress.Action): JsonObject {
            fun set(o: JsonObject, key: String, value: Boolean) = JsonObject(o + (key to JsonPrimitive(value)))
            fun charging(on: Boolean): JsonObject {
                val ev = status["evStatus"] as? JsonObject ?: return status
                return JsonObject(status + ("evStatus" to set(ev, "batteryCharge", on)))
            }
            return when (action) {
                CommandProgress.Action.LOCK -> set(status, "doorLock", true)
                CommandProgress.Action.UNLOCK -> set(status, "doorLock", false)
                CommandProgress.Action.CLIMATE_START -> set(status, "airCtrlOn", true)
                CommandProgress.Action.CLIMATE_STOP -> set(status, "airCtrlOn", false)
                CommandProgress.Action.CHARGE_START -> charging(true)
                CommandProgress.Action.CHARGE_STOP -> charging(false)
                else -> status
            }
        }
    }
}
