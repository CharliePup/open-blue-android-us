package io.github.alamo3.openblue.watch

import android.Manifest
import android.content.Intent
import android.location.Location
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import io.github.alamo3.openblue.shared.WatchLink
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

class WatchActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        setContent { MaterialTheme(colors = WatchColors) { App(asked.value, onShown = { asked.value = null }) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        take(intent)
    }

    /** The screen the tile asked for, until it's shown. */
    private val asked = mutableStateOf<String?>(null)

    private fun take(intent: Intent?) {
        asked.value = intent?.getStringExtra(EXTRA_SCREEN)
    }

    companion object {
        const val EXTRA_SCREEN = "screen"
    }
}

@Composable
private fun App(asked: String?, onShown: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val nav = rememberSwipeDismissableNavController()
    val car by remember { Car.flow(context) }.collectAsStateWithLifecycle(remember { Car.load(context) })
    var reachable by remember { mutableStateOf(true) }
    var allowed by remember { mutableStateOf(Finder.allowed(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { allowed = Finder.allowed(context) }
    val here: Location? by remember(allowed) { if (allowed) Finder.location(context) else emptyFlow() }.collectAsStateWithLifecycle(null)

    fun send(what: String) {
        scope.launch {
            reachable = Car.send(context, what)
            if (!reachable) Toast.makeText(context, "Can't reach your phone", Toast.LENGTH_SHORT).show()
        }
    }
    LaunchedEffect(Unit) {
        Car.fetch(context)
        reachable = Car.send(context, WatchLink.SYNC)
    }

    LaunchedEffect(asked) {
        if (asked == "find" && nav.currentDestination?.route != "find") nav.navigate("find")
        if (asked == "car") nav.popBackStack("car", inclusive = false)
        if (asked != null) onShown()
    }

    SwipeDismissableNavHost(nav, startDestination = "car") {
        composable("car") {
            CarScreen(
                car, reachable, here,
                onFind = { nav.navigate("find") },
                onUnlock = { nav.navigate("unlock") },
                onSend = ::send,
                onUpdate = { nav.navigate("update") },
            )
        }
        composable("update") { UpdateScreen() }
        composable("find") {
            LaunchedEffect(Unit) {
                if (!allowed) ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
            val heading: Float? by remember { Finder.heading(context) }.collectAsStateWithLifecycle(null)
            FindScreen(
                car, here, heading, allowed,
                onAllow = { ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                onDirections = {
                    val c = car
                    if (c?.lat != null && c.lon != null) {
                        val maps = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${c.lat},${c.lon}&mode=w")).setPackage("com.google.android.apps.maps")
                        runCatching { context.startActivity(maps) }
                            .onFailure { Toast.makeText(context, "Install Google Maps on the watch for directions", Toast.LENGTH_LONG).show() }
                    }
                },
                onSend = ::send,
            )
        }
        composable("unlock") {
            UnlockScreen(car?.name ?: "your car", onCancel = { nav.popBackStack() }) {
                send(WatchLink.UNLOCK)
                nav.popBackStack()
            }
        }
    }
}
