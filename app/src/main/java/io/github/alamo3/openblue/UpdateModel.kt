package io.github.alamo3.openblue

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Checking for and installing newer builds. */
class UpdateModel(
    private val app: Application,
    private val online: Boolean,
    private val scope: CoroutineScope,
) {
    // ------------------------------------------------------------- app updates

    data class UpdateUi(
        val checking: Boolean = false,
        val release: io.github.alamo3.openblue.update.Release? = null,
        val upToDate: Boolean = false,
        /** 0..1 while downloading. */
        val downloading: Float? = null,
        val error: String? = null,
    )

    var update by mutableStateOf(UpdateUi())
        private set
    // (Screenshot tests run without a real Context, hence the online check.)
    var autoUpdate by mutableStateOf(!online || io.github.alamo3.openblue.update.UpdateState.autoUpdate(app))
        private set

    init {
        if (online) {
            if (autoUpdate) io.github.alamo3.openblue.update.UpdateWorker.schedule(app)
            checkForUpdate(quiet = true)
        }
    }

    fun changeAutoUpdate(on: Boolean) {
        val ctx = app
        autoUpdate = on
        io.github.alamo3.openblue.update.UpdateState.setAutoUpdate(ctx, on)
        if (on) io.github.alamo3.openblue.update.UpdateWorker.schedule(ctx) else io.github.alamo3.openblue.update.UpdateWorker.cancel(ctx)
    }

    /** Said once at start when there's a newer build, with an Install button. */
    var updateNotice by mutableStateOf<String?>(null)

    fun checkForUpdate(quiet: Boolean = false) {
        if (!online || update.checking || update.downloading != null) return
        update = update.copy(checking = true, error = null)
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { io.github.alamo3.openblue.update.Updater.check() } }
                .onSuccess { r ->
                    update = UpdateUi(release = r.takeIf { it.isNewer }, upToDate = !r.isNewer)
                    if (quiet && r.isNewer) updateNotice = "${io.github.alamo3.openblue.ui.AppIcon.name(app)} ${r.versionName} is available."
                }
                .onFailure { update = UpdateUi(error = if (quiet) null else "Couldn't check: ${it.message}") }
        }
    }

    /** Downloads and installs the newer build now; the app closes while Android replaces it. */
    fun installUpdate() {
        val r = update.release ?: return
        if (update.downloading != null) return
        val ctx = app
        update = update.copy(downloading = 0f, error = null)
        scope.launch {
            runCatching {
                val apk = withContext(Dispatchers.IO) {
                    io.github.alamo3.openblue.update.Updater.download(ctx, r) { f -> scope.launch { update = update.copy(downloading = f) } }
                }
                io.github.alamo3.openblue.update.Updater.install(ctx, apk, r)
            }.onFailure { update = update.copy(downloading = null, error = "Couldn't update: ${it.message}") }
                .onSuccess { update = update.copy(downloading = null) }
        }
    }

    /** Screenshots: an update waiting. */
    fun showDemoUpdate() {
        update = UpdateUi(release = io.github.alamo3.openblue.update.Release(999, "0.1.999", message = "Home-screen widget: battery, lock, climate, refresh"))
    }
}
