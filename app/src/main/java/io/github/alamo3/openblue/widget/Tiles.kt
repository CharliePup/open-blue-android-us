package io.github.alamo3.openblue.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.alamo3.openblue.data.SecureStore

/** Lock, unlock and climate in Android's Quick Settings, without opening the app. */
abstract class CarQuickTile : TileService() {
    protected fun signedIn() = runCatching { SecureStore(this).let { it.vehicle != null && it.username != null } }.getOrDefault(false)

    protected open fun active(): Boolean = false

    override fun onStartListening() {
        val tile = qsTile ?: return
        tile.state = when {
            !signedIn() -> Tile.STATE_UNAVAILABLE
            active() -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }

    /** Runs [what] once the phone is unlocked, so a passer-by can't use it. */
    protected fun whenUnlocked(what: () -> Unit) {
        if (!signedIn()) return
        if (isLocked) unlockAndRun { what() } else what()
    }
}

class LockTile : CarQuickTile() {
    override fun onClick() = whenUnlocked { WidgetAction.send(this, WidgetAction.LOCK) }
}

/** Always asks for the fingerprint, whatever the in-app setting says. */
class UnlockTile : CarQuickTile() {
    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() = whenUnlocked {
        val i = Intent(this, UnlockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(i)
        }
    }
}

class ClimateTile : CarQuickTile() {
    override fun active() = runCatching { WidgetData.load(this).climateOn }.getOrDefault(false)

    override fun onClick() = whenUnlocked {
        val on = active()
        WidgetAction.send(this, if (on) WidgetAction.CLIMATE_STOP else WidgetAction.CLIMATE_START)
        qsTile?.run {
            state = if (on) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            updateTile()
        }
    }
}
