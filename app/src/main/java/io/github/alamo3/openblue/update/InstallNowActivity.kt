package io.github.alamo3.openblue.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The "Install" button on the update notification. An activity, so the app is on screen
 * when Android wants to ask "Update this app?" and the question can be shown right away.
 */
class InstallNowActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return finish()
        if (!Updater.allowedToInstall(this)) {
            toast("Allow installs from ${io.github.alamo3.openblue.ui.AppIcon.name(this)}, then tap Install again")
            runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
            return finish()
        }
        toast("Installing the update…")
        val ctx: Context = applicationContext
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val release = Updater.check()
                    if (release.isNewer) Updater.install(ctx, Updater.download(ctx, release), release)
                    release.isNewer
                }
            }.onSuccess { newer ->
                if (!newer) toast("Already up to date")
                else delay(3000) // stay on screen until Android has answered
            }.onFailure { toast("Couldn't install the update: ${it.message}") }
            finish()
        }
    }

    private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
}
