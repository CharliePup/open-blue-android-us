package io.github.alamo3.openblue.work

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.alamo3.openblue.MainActivity

/** The reminder to type in what a public charge cost. Tapping it opens that charge. */
object ChargeCostNotice {
    private const val ID = 6300

    fun post(context: Context, s: ChargeSession) {
        val open = PendingIntent.getActivity(
            context, ID,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHARGE_COST, s.after)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        Notifier.post(
            context, Notifier.CHANNEL_SERVICE, ID, "What did that public charge cost?",
            "About %.0f kWh added (%d%% to %d%%). Tap to enter the total.".format(s.kwh, s.from, s.to), open,
        )
    }
}
