package io.github.alamo3.openblue.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * The launcher icon. The manifest has one entry per paint colour plus one with the maker's emblem,
 * and only the chosen one is switched on. The colour entries all draw the same plain logo; they are
 * kept so that an icon already on someone's home screen survives an update.
 */
object AppIcon {
    private const val PREFS = "app_icon"

    fun emblem(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("emblem", false)

    fun setEmblem(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("emblem", on).apply()

    fun apply(context: Context, paint: CarPaint) {
        runCatching {
            val pm = context.packageManager
            val chosen = if (emblem(context)) "EMBLEM" else paint.name
            fun set(name: String, on: Boolean) {
                val want = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                val c = ComponentName(context.packageName, "io.github.alamo3.openblue.Icon_$name")
                if (pm.getComponentEnabledSetting(c) != want) pm.setComponentEnabledSetting(c, want, PackageManager.DONT_KILL_APP)
            }
            // Switch the new one on first, so there's never a moment with no icon at all.
            set(chosen, true)
            (CarPaint.entries.map { it.name } + "EMBLEM").filter { it != chosen }.forEach { set(it, false) }
        }
    }
}
