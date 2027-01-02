package com.example.ui.hud

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.example.live.CodeBoard
import com.example.live.CodeStudio
import com.example.live.LiveBridge
import com.example.live.LiveHud
import com.example.service.JarvisVoiceService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** The buttons of the hologram page. Calls arrive on a WebView thread. */
private class HudBridge(private val main: Handler, private val run: (String, Boolean) -> Unit) {
    @JavascriptInterface fun toggle() { main.post { run("toggle", false) } }
    @JavascriptInterface fun hold(on: Boolean) { main.post { run("hold", on) } }
    @JavascriptInterface fun console() { main.post { run("console", false) } }
    @JavascriptInterface fun openResult() { main.post { run("open", false) } }
}

private fun network(context: Context): String {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return "offline"
    return when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
        else -> "online"
    }
}

/** The hologram screen (a local page in a WebView) plus start / stop / permission logic. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun JarvisHudScreen(
    permissions: Array<String>,
    getService: () -> JarvisVoiceService?,
    onStartService: () -> Unit,
    onStopService: () -> Unit,
    onConsole: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[android.Manifest.permission.RECORD_AUDIO] == true) {
            // The user tapped to wake Jarvis, so this is an explicit start.
            getService()?.startByUser() ?: onStartService()
        } else {
            Toast.makeText(context, "Microphone permission is required for Jarvis", Toast.LENGTH_LONG).show()
        }
    }
    val web = remember {
        WebView(context).apply {
            setBackgroundColor(0xFF020C15.toInt())
            settings.javaScriptEnabled = true   // only the page shipped in the app is ever loaded
            webViewClient = WebViewClient()
            addJavascriptInterface(HudBridge(Handler(Looper.getMainLooper())) { action, on ->
                when (action) {
                    "toggle" -> {
                        val service = getService()
                        when {
                            LiveHud.state.value.phase != LiveHud.Phase.OFF -> service?.stopByUser() ?: onStopService()
                            service != null -> service.startByUser()
                            else -> permissionLauncher.launch(permissions)
                        }
                    }
                    "hold" -> LiveBridge.holdToTalk(on)
                    "console" -> onConsole()
                    "open" -> scope.launch { CodeStudio(context).preview("") }
                }
            }, "Android")
            loadUrl("file:///android_asset/hud/index.html")
        }
    }
    // Feeds the page with what is really happening, about twelve times a second and only when something changed.
    LaunchedEffect(web) {
        var last = ""
        var battery = 100
        var net = ""
        var ticks = 0
        var codeVersion = -1
        while (true) {
            if (ticks++ % 60 == 0) {
                battery = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                net = runCatching { network(context) }.getOrDefault("")
                if (ticks > 1) { codeVersion = -1; last = "" }   // sends everything again in case the page loaded late
            }
            val hud = LiveHud.state.value
            val code = CodeBoard.state.value
            val state = JSONObject().put("phase", hud.phase.name).put("inL", hud.inLevel.toDouble()).put("outL", hud.outLevel.toDouble())
                .put("caption", hud.caption).put("steps", JSONArray(hud.steps)).put("battery", battery).put("net", net)
            if (code.version != codeVersion) {
                codeVersion = code.version
                state.put("code", JSONObject().put("status", code.status).put("file", code.file).put("text", code.text.take(20_000)).put("version", code.version)
                    .put("live", code.live).put("log", JSONArray(code.log)))
            }
            val text = state.toString()
            if (text != last) { last = text; web.evaluateJavascript("window.J&&J.state($text)", null) }
            delay(80L)
        }
    }
    AndroidView(factory = { web }, modifier = modifier.fillMaxSize())
}
