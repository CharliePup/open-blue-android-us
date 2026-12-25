package io.github.alamo3.openblue.work

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.alamo3.openblue.MainActivity
import io.github.alamo3.openblue.data.SecureStore
import io.github.alamo3.openblue.data.TripStore
import io.github.alamo3.openblue.ui.CarPaint
import io.github.alamo3.openblue.ui.CarStatus
import io.github.alamo3.openblue.ui.Units
import io.github.alamo3.openblue.ui.reportInfo
import io.github.alamo3.openblue.ui.writePdf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The finished months' PDF reports, saved on the phone, one folder per car. */
object ReportArchive {
    fun file(context: Context, carId: String, month: YearMonth): File =
        File(context.filesDir, "reports/${carId.filter { it.isLetterOrDigit() }}/$month.pdf")

    /** Months before [now] with anything recorded, newest first. */
    fun months(history: List<Reading>, sessions: List<ChargeSession>, now: YearMonth, zone: ZoneId): List<YearMonth> =
        (history.map { it.at } + sessions.map { it.end })
            .map { YearMonth.from(History.day(it, zone)) }
            .filter { it < now }.distinct().sortedDescending()

    /** The month's PDF, made now if it isn't saved yet; null if there's no car or it can't be written. */
    fun ensure(context: Context, month: YearMonth): File? {
        val store = SecureStore(context)
        val car = store.vehicle ?: return null
        val file = file(context, car.id, month)
        if (file.length() > 0) return file
        val detail = Reports.detail(
            month, store.history, store.chargeLog.sessions, TripStore(context, car.id).load(),
            store.chargePrices.packKwh, store.gasPrice ?: store.autoGasPrice, store.gasMpg, ZoneId.systemDefault(),
        )
        val status = store.cachedStatus
            ?.let { runCatching { Json.parseToJsonElement(it) as JsonObject }.getOrNull() }
            ?.let { CarStatus.from(it, emptyList()) }
        val info = reportInfo(context, car, status, Units.of(store).miles, CarPaint.current(context), month)
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        val ok = runCatching { part.outputStream().use { writePdf(it, detail, info) } }.isSuccess
        return file.takeIf { ok && part.renameTo(file) }
    }

    /** Remakes the saved PDFs for [months], after their charges changed. */
    fun rebuild(context: Context, months: Set<YearMonth>) {
        val car = SecureStore(context).vehicle ?: return
        months.forEach { if (file(context, car.id, it).delete()) ensure(context, it) }
    }

    /** Once a month has ended, saves its report and says it's ready. Safe to call often. */
    fun makeDue(context: Context) {
        val store = SecureStore(context)
        val car = store.vehicle ?: return
        io.github.alamo3.openblue.api.GasPrices.refresh(store)
        val last = YearMonth.now().minusMonths(1)
        if (file(context, car.id, last).exists()) return
        if (last !in months(store.history, store.chargeLog.sessions, YearMonth.now(), ZoneId.systemDefault())) return
        ensure(context, last) ?: return
        val open = PendingIntent.getActivity(
            context, 6200,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN_REPORT, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        Notifier.post(
            context, Notifier.CHANNEL_SERVICE, 6200,
            "${last.format(DateTimeFormatter.ofPattern("MMMM"))} report is ready", "Your monthly PDF is saved in the app.", open,
        )
    }
}
