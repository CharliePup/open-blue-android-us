package io.github.alamo3.openblue.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Google's map (the Maps JavaScript API in a web view), for routes and chargers that came from
 * Google. It takes the driver's key at run time, which Google's Android map library can't.
 */
@Composable
fun GoogleMapView(
    apiKey: String,
    modifier: Modifier = Modifier,
    pins: List<MapPin> = emptyList(),
    line: List<Pair<Double, Double>> = emptyList(),
    car: MapCar? = null,
    selected: String? = null,
    fitKey: Any? = null,
    onPin: (String) -> Unit = {},
    onMoved: (Double, Double) -> Unit = { _, _ -> },
) {
    if (LocalInspectionMode.current) {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) { Text("Google map") }
        return
    }
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val colors = AppTheme.colors
    var problem by remember(apiKey) { mutableStateOf<String?>(null) }
    val pinClick by rememberUpdatedState(onPin)
    val moved by rememberUpdatedState(onMoved)
    fun hex(c: Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)
    val palette = listOf(hex(colors.charge), hex(colors.heat), "#8A9199", hex(MaterialTheme.colorScheme.primary))

    val data = buildJsonObject {
        put("fit", fitKey.toString())
        putJsonArray("line") { line.forEach { p -> addJsonArray { add(p.first); add(p.second) } } }
        putJsonArray("pins") {
            pins.forEach { p ->
                addJsonObject {
                    put("id", p.id)
                    put("lat", p.lat)
                    put("lng", p.lon)
                    put("color", palette[p.state.coerceIn(0, 3)])
                    put("big", p.id == selected)
                }
            }
        }
        car?.let { c -> putJsonObject("car") { put("lat", c.lat); put("lng", c.lon); put("color", hex(colors.cool)) } }
    }.toString()

    val holder = remember(apiKey, dark) {
        runCatching {
            GoogleMapHolder(context, apiKey, dark, { pinClick(it) }, { la, lo -> moved(la, lo) }, { problem = it })
        }.onFailure { problem = "This phone couldn't open a web view for the map." }.getOrNull()
    }
    DisposableEffect(holder) { onDispose { holder?.view?.destroy() } }

    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        if (holder != null) {
            androidx.compose.runtime.key(holder) {
                AndroidView(factory = { holder.view }, update = { holder.show(data) }, modifier = Modifier.fillMaxSize())
            }
        }
        problem?.let {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant).padding(16.dp), contentAlignment = Alignment.Center) {
                Text(it, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
private class GoogleMapHolder(
    context: android.content.Context,
    apiKey: String,
    dark: Boolean,
    onPin: (String) -> Unit,
    onMoved: (Double, Double) -> Unit,
    onProblem: (String?) -> Unit,
) {
    // Without an explicit size the page is given no height, and the map draws nothing.
    val view = WebView(context).apply {
        layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
    }
    private var drawn = false
    private var failed = false
    private var lastError: String? = null
    private var ready = false
    private var wanted: String? = null
    private var shown: String? = null

    init {
        view.settings.javaScriptEnabled = true
        view.settings.allowFileAccess = false
        view.settings.allowContentAccess = false
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        // Keep drags on the map from scrolling the page around it.
        view.setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
        view.addJavascriptInterface(
            object {
                @JavascriptInterface fun ready() {
                    view.post { this@GoogleMapHolder.ready = true; push() }
                }
                @JavascriptInterface fun pin(id: String) { view.post { onPin(id) } }
                @JavascriptInterface fun moved(lat: Double, lng: Double) { view.post { onMoved(lat, lng) } }
                @JavascriptInterface fun failed(why: String) { view.post { this@GoogleMapHolder.failed = true; onProblem(explain(why)) } }
                @JavascriptInterface fun drawn() { view.post { this@GoogleMapHolder.drawn = true; if (!this@GoogleMapHolder.failed) onProblem(null) } }
            },
            "App",
        )
        view.webChromeClient = object : WebChromeClient() {
            // Google names what's wrong with a key only in the console ("...MapError").
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) lastError = message.message().take(160)
                Regex("[A-Za-z]+MapError").find(message.message())?.let { failed = true; onProblem(explain(it.value)) }
                return true
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                return true
            }
        }
        view.loadDataWithBaseURL("https://appassets.androidplatform.net/", page(Uri.encode(apiKey), dark), "text/html", "utf-8", null)
        // Say something rather than leave an empty box.
        view.postDelayed({
            if (!drawn && !failed) onProblem("Google's map hasn't drawn." + lastError?.let { " It reported: ${it.replace(apiKey, "(key)")}" }.orEmpty())
        }, 15_000)
    }

    fun show(data: String) {
        wanted = data
        push()
    }

    private fun push() {
        val data = wanted ?: return
        if (!ready || data == shown) return
        shown = data
        view.evaluateJavascript("show($data)", null)
    }

    private fun explain(why: String) = when (why) {
        "network" -> "Couldn't load Google's map. Check your connection."
        "ApiNotActivatedMapError" -> "Turn on Maps JavaScript API for your key in Google Cloud."
        "ApiTargetBlockedMapError" -> "Add Maps JavaScript API to the APIs your key is limited to."
        "RefererNotAllowedMapError" -> "Set your key's application restrictions to None in Google Cloud."
        "BillingNotEnabledMapError" -> "Turn on billing for your Google Cloud project."
        "auth" -> "Google wouldn't show the map. Check that Maps JavaScript API is on for your key and application restrictions are None."
        else -> "Google wouldn't show the map ($why)."
    }

    private fun page(key: String, dark: Boolean): String = """
<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
<style>html,body,#map{margin:0;padding:0;height:100%;width:100%}</style></head><body><div id="map"></div>
<script>
var map, items = [], fitted = null, dragged = false;
var dark = [
 {elementType:'geometry',stylers:[{color:'#1d2126'}]},
 {elementType:'labels.text.fill',stylers:[{color:'#9aa3ad'}]},
 {elementType:'labels.text.stroke',stylers:[{color:'#1d2126'}]},
 {featureType:'road',elementType:'geometry',stylers:[{color:'#333a43'}]},
 {featureType:'road.highway',elementType:'geometry',stylers:[{color:'#48515d'}]},
 {featureType:'water',elementType:'geometry',stylers:[{color:'#0f1c2b'}]},
 {featureType:'poi',stylers:[{visibility:'off'}]}
];
function gm_authFailure(){ App.failed('auth'); }
function start(){
  map = new google.maps.Map(document.getElementById('map'), {
    center:{lat:39.5,lng:-98.35}, zoom:3, styles: $dark ? dark : [],
    disableDefaultUI:true, zoomControl:false, clickableIcons:false, gestureHandling:'greedy'
  });
  map.addListener('dragend', function(){ dragged = true; });
  map.addListener('idle', function(){
    if (dragged) { dragged = false; var c = map.getCenter(); App.moved(c.lat(), c.lng()); }
  });
  google.maps.event.addListenerOnce(map, 'tilesloaded', function(){ App.drawn(); });
  App.ready();
}
function dot(at, color, size, id, z){
  var m = new google.maps.Marker({ position:at, map:map, zIndex:z,
    icon:{ path:google.maps.SymbolPath.CIRCLE, scale:size, fillColor:color, fillOpacity:1, strokeColor:'#ffffff', strokeWeight:2 } });
  if (id !== null) m.addListener('click', function(){ App.pin(id); });
  items.push(m);
}
function show(d){
  items.forEach(function(i){ i.setMap(null); }); items = [];
  var bounds = new google.maps.LatLngBounds(), count = 0;
  function seen(p){ bounds.extend(p); count++; }
  if (d.line.length) {
    var path = d.line.map(function(p){ var at = {lat:p[0],lng:p[1]}; seen(at); return at; });
    items.push(new google.maps.Polyline({ path:path, map:map, strokeColor:'#4285F4', strokeWeight:5 }));
  }
  d.pins.forEach(function(p){
    var at = {lat:p.lat,lng:p.lng}; seen(at);
    dot(at, p.color, p.big ? 11 : 7, p.id, p.big ? 3 : 2);
  });
  if (d.car) { var here = {lat:d.car.lat,lng:d.car.lng}; seen(here); dot(here, d.car.color, 9, null, 4); }
  if (d.fit !== fitted && count) {
    fitted = d.fit;
    if (count === 1) { map.setCenter(bounds.getCenter()); map.setZoom(13); } else map.fitBounds(bounds, 32);
  }
}
</script>
<script async src="https://maps.googleapis.com/maps/api/js?key=$key&loading=async&callback=start" onerror="App.failed('network')"></script>
</body></html>
"""
}
