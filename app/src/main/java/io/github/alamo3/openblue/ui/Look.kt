package io.github.alamo3.openblue.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import io.github.alamo3.openblue.data.SecureStore

enum class ThemeMode(val label: String) { PHONE("Follow the phone"), LIGHT("Light"), DARK("Dark") }

/** The tiles the home screen can show under the car. */
enum class HomeTile(val label: String) { TIRES("Tire pressure"), BATTERY_12V("12V battery"), TODAY("Energy used today"), CHARGED("Charged this month") }

/** The round buttons on the home screen. */
enum class HomeButton(val label: String) { LOCK("Lock"), CLIMATE("Climate"), PORT("Charge port"), HORN("Horn & lights"), CAMERA("Camera"), WAKE("Wake car"), FIND("Find my car") }

/** The buttons on the home-screen widget. */
enum class WidgetButton(val label: String) { LOCK("Lock"), UNLOCK("Unlock"), CLIMATE("Climate"), CHARGE("Charge") }

/** How the app looks, held where the theme can read it. */
object Look {
    var mode by mutableStateOf(ThemeMode.PHONE)
    /** The car's paint as ARGB, or null for the plain black-and-white accent. */
    var accent by mutableStateOf<Long?>(null)

    fun load(context: Context) {
        runCatching {
            val store = SecureStore(context)
            mode = store.themeMode
            accent = if (store.accentFromPaint) CarPaint.current(context).swatch else null
        }
    }

    /** The paint colour adjusted to read on the background; null for paints with hardly any colour. */
    fun accentColor(dark: Boolean): Color? {
        val argb = accent ?: return null
        val hsv = FloatArray(3)
        rgbToHsv(((argb shr 16) and 0xFF) / 255f, ((argb shr 8) and 0xFF) / 255f, (argb and 0xFF) / 255f, hsv)
        if (hsv[1] < 0.18f) return null
        return Color.hsv(hsv[0], if (dark) hsv[1].coerceAtMost(0.62f) else hsv[1].coerceAtLeast(0.55f), if (dark) 0.92f else hsv[2].coerceAtMost(0.55f))
    }

    private fun rgbToHsv(r: Float, g: Float, b: Float, out: FloatArray) {
        val max = maxOf(r, g, b)
        val d = max - minOf(r, g, b)
        val h = when {
            d == 0f -> 0f
            max == r -> 60f * (((g - b) / d) % 6f)
            max == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        out[0] = if (h < 0) h + 360f else h
        out[1] = if (max == 0f) 0f else d / max
        out[2] = max
    }
}
