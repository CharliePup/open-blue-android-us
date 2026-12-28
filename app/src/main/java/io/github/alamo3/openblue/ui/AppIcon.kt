package io.github.alamo3.openblue.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import io.github.alamo3.openblue.R
import io.github.alamo3.openblue.api.Brand
import io.github.alamo3.openblue.data.SecureStore

/**
 * The launcher icon. The manifest has one entry per paint colour plus one with the maker's emblem,
 * and only the chosen one is switched on. The colour entries all draw the same plain logo; they are
 * kept so that an icon already on someone's home screen survives an update.
 */
object AppIcon {
    private const val PREFS = "app_icon"

    fun isEv6(context: Context): Boolean = CarBody.current(context) == CarBody.EV6

    private fun isKia(context: Context): Boolean = runCatching { SecureStore(context).brand == Brand.KIA_USA }.getOrDefault(false)

    /** What the app calls itself on screen. */
    fun name(context: Context): String = when {
        isEv6(context) -> "My EV6"
        isKia(context) -> "My Kia"
        else -> "My IONIQ 5"
    } + if (io.github.alamo3.openblue.BuildConfig.BETA) " Beta" else ""

    /** The maker's badge on the icon: off to start with on the IONIQ 5 logo, on with the EV6's, which was drawn with it. */
    fun emblem(context: Context): Boolean {
        val ev6 = isEv6(context)
        if (!ev6 && isKia(context)) return false // never a Hyundai badge on a Kia
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(if (ev6) "emblem_ev6" else "emblem", ev6)
    }

    fun setEmblem(context: Context, on: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(if (isEv6(context)) "emblem_ev6" else "emblem", on).apply()

    /** The logo used on documents. */
    @DrawableRes fun logo(context: Context): Int = when {
        isEv6(context) -> if (emblem(context)) R.mipmap.ic_logo_ev6_emblem else R.drawable.ic_logo_art_ev6
        else -> if (emblem(context)) R.mipmap.ic_logo_emblem else R.drawable.ic_logo_art
    }

    fun apply(context: Context) {
        runCatching {
            val pm = context.packageManager
            val chosen = when {
                isEv6(context) -> if (emblem(context)) "EV6_EMBLEM" else "EV6"
                emblem(context) -> "EMBLEM"
                else -> CarPaint.current(context).name.takeIf { it != "YACHT_BLUE" } ?: "WHITE"
            }
            fun set(name: String, on: Boolean) {
                val want = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                val c = ComponentName(context.packageName, "io.github.alamo3.openblue.Icon_$name")
                if (pm.getComponentEnabledSetting(c) != want) pm.setComponentEnabledSetting(c, want, PackageManager.DONT_KILL_APP)
            }
            // Switch the new one on first, so there's never a moment with no icon at all.
            set(chosen, true)
            (CarPaint.entries.filter { it != CarPaint.YACHT_BLUE }.map { it.name } + listOf("EMBLEM", "EV6", "EV6_EMBLEM")).filter { it != chosen }.forEach { set(it, false) }
        }
    }
}
