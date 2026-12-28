package io.github.alamo3.openblue.watch

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Checks for a newer watch app and installs it. */
@Composable
fun UpdateScreen() {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var release by remember { mutableStateOf<WatchRelease?>(null) }
    var busy by remember { mutableStateOf<String?>("Checking…") }
    var error by remember { mutableStateOf<String?>(null) }
    val installError by Updater.installError.collectAsState()

    // A download stops if the watch goes to sleep.
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(Unit) {
        Updater.installError.value = null
        if (BuildConfig.BETA) {
            // An update would install the main watch app beside this test build.
            error = "This is a test build. New test builds come from the pull request on GitHub."
            busy = null
            return@LaunchedEffect
        }
        runCatching { withContext(Dispatchers.IO) { Updater.check() } }
            .onSuccess { release = it }
            .onFailure { error = "Couldn't check: ${it.message}" }
        busy = null
    }

    fun install(r: WatchRelease) {
        error = null
        Updater.installError.value = null
        if (!Updater.allowedToInstall(context)) {
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            runCatching { context.startActivity(settings) }
                .onFailure { error = "The watch needs permission first. With ADB, run: appops set ${context.packageName} REQUEST_INSTALL_PACKAGES allow" }
            return
        }
        scope.launch {
            busy = "Downloading…"
            runCatching {
                withContext(Dispatchers.IO) {
                    val apk = Updater.download(context, r, alive = { ensureActive() }) { busy = "Downloading ${(it * 100).toInt()}%" }
                    Updater.install(context, apk)
                }
            }.onSuccess { busy = null }
                .onFailure { busy = null; error = "Update failed: ${it.message}" }
        }
    }

    val r = release
    UpdateContent(BuildConfig.VERSION_CODE, r, busy, error ?: installError) { r?.let(::install) }
}

@Composable
fun UpdateContent(installed: Int, release: WatchRelease?, busy: String?, error: String?, onInstall: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val newer = release != null && release.versionCode > installed
        Text(
            busy ?: when {
                release == null -> "App update"
                newer -> "Version ${release.versionName} is ready"
                else -> "Up to date"
            },
            textAlign = TextAlign.Center, fontSize = 17.sp,
        )
        if (busy == null && release != null) {
            Chip(onClick = onInstall, label = { Text(if (newer) "Install" else "Reinstall") })
        }
        if (error != null) Text(error, textAlign = TextAlign.Center, fontSize = 12.sp)
        Text("Installed: 0.1.$installed", textAlign = TextAlign.Center, fontSize = 12.sp)
    }
}
