package com.treesurvey.app.ui.screens

import android.content.Intent
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.treesurvey.app.ui.viewmodels.SurveyMapViewModel
import com.treesurvey.app.domain.model.MeasurementMode
import org.json.JSONObject

@Composable
fun SurveyMapScreen(viewModel: SurveyMapViewModel, onBack: () -> Unit, onRecords: () -> Unit) {
    val points by viewModel.points.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val message by viewModel.message.collectAsState()
    val records by viewModel.records.collectAsState()
    val context = LocalContext.current
    var setup by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf(viewModel.serverUrl) }
    var token by remember { mutableStateOf(viewModel.token) }
    var mapView by remember { mutableStateOf<WebView?>(null) }
    var ready by remember { mutableStateOf(false) }
    val latestPoints by rememberUpdatedState(points)
    DisposableEffect(Unit) { onDispose { mapView?.stopLoading(); mapView?.destroy(); mapView = null } }
    SurveyScaffold("Survey map", "Tree locations", SurveyTab.MAP, onSurvey = onBack, onRecords = onRecords) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text("Green: this phone  |  Blue: shared surveys. Tap a dot for details.", modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
            AndroidView(modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(), factory = { ctx ->
                WebView(ctx).apply {
                    mapView = this
                    layoutParams = android.view.ViewGroup.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                    // Android 10 WebView can lose its hardware surface inside Compose navigation.
                    if (android.os.Build.VERSION.SDK_INT <= 29) setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.userAgentString = settings.userAgentString + " TreeGrid/1.0"
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest): WebResourceResponse? {
                            val uri = request.url
                            if (uri.host == "appassets.androidplatform.net" && uri.path?.startsWith("/map/") == true) {
                                val name = uri.lastPathSegment ?: ""
                                if (name !in listOf("index.html", "leaflet.js", "leaflet.css")) return WebResourceResponse("text/plain", "UTF-8", null)
                                val mime = if (name.endsWith(".js")) "application/javascript" else if (name.endsWith(".css")) "text/css" else "text/html"
                                return WebResourceResponse(mime, "UTF-8", ctx.assets.open("map/$name"))
                            }
                            if (uri.scheme == "https" && uri.host == "tile.openstreetmap.org") return null
                            return WebResourceResponse("text/plain", "UTF-8", null)
                        }
                        override fun onPageFinished(view: WebView, url: String) {
                            ready = true
                            view.evaluateJavascript("window.setSurveys(JSON.parse(${JSONObject.quote(latestPoints)}));", null)
                        }
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                            if (request.url.scheme == "https" && request.url.host == "www.openstreetmap.org") {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                            }
                            return true
                        }
                    }
                    loadUrl("https://appassets.androidplatform.net/map/index.html")
                }
            }, update = { view -> if (ready) view.evaluateJavascript("window.setSurveys(JSON.parse(${JSONObject.quote(points)}));", null) })
            Text(message, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
            val missing = records.count { it.accepted && it.mode == MeasurementMode.DBH && (it.latitude == null || it.longitude == null) }
            if (missing > 0) Text("$missing accepted trees have no location and are not plotted.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 12.dp))
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { mapView?.evaluateJavascript("window.fitSurveys();", null) }) { Text("Fit trees") }
                Button(enabled = !busy, onClick = { setup = true }) { Text(if (busy) "Connecting..." else "Connect / sync") }
            }
        }
    }
    if (setup) AlertDialog(onDismissRequest = { if (!busy) setup = false }, title = { Text("Shared survey map") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Connect to your team's survey API backed by PostGIS. Read-only tokens can load points; a write token is needed to upload.")
            OutlinedTextField(url, { url = it }, label = { Text("HTTPS server URL") }, singleLine = true)
            OutlinedTextField(token, { token = it }, label = { Text("Access token") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            Text("Upload shares accepted DBH values, dates, IDs and coordinates with server users. Photos stay on this phone. The token is kept only for this screen session.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(enabled = !busy, onClick = { viewModel.connect(url, token, false); setup = false }) { Text("Load shared points") }
        }
    }, confirmButton = { TextButton(enabled = !busy, onClick = { viewModel.connect(url, token, true); setup = false }) { Text("Upload and refresh") } },
        dismissButton = { TextButton(onClick = { setup = false }) { Text("Cancel") } })
}
