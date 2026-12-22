package io.github.alamo3.openblue.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * The launcher icon follows the paint chosen in the app: the manifest has one entry per colour and
 * only the chosen one is switched on.
 */
object AppIcon {
    private fun alias(context: Context, paint: CarPaint) =
        ComponentName(context.packageName, "io.github.alamo3.openblue.Icon_${paint.name}")

    fun apply(context: Context, paint: CarPaint) {
        runCatching {
            val pm = context.packageManager
            // Switch the new one on first, so there's never a moment with no icon at all.
            fun set(p: CarPaint, on: Boolean) {
                val want = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                val c = alias(context, p)
                if (pm.getComponentEnabledSetting(c) != want) pm.setComponentEnabledSetting(c, want, PackageManager.DONT_KILL_APP)
            }
            set(paint, true)
            CarPaint.entries.filter { it != paint }.forEach { set(it, false) }
        }
    }
}
