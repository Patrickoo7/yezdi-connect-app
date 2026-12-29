package com.yezdiconnect.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.view.ViewGroup.LayoutParams
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.ConsoleMessage
import android.webkit.GeolocationPermissions
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.map.MapProblem

/** The ways to a destination, with number [picked] in front. While [riding] it, the map follows the rider. */
data class Ways(val paths: List<List<Pair<Double, Double>>>, val picked: Int, val riding: Boolean = false)

/**
 * Google's map with [route] on it, or what is still missing for it. A [live] map also shows the rider and follows them,
 * except while there are [ways] to choose from. [guide] is the line of an old ride, to ride it again.
 * [onLeft] is called when the rider has left the way they ride.
 */
@Composable
fun MapArea(
    app: YezdiApp, route: List<Pair<Double, Double>>, live: Boolean, modifier: Modifier = Modifier,
    ways: Ways? = null, guide: List<Pair<Double, Double>> = emptyList(), onLeft: () -> Unit = {},
) {
    val apiKey by app.mapKey.value.collectAsStateWithLifecycle()
    var problem by remember(apiKey) { mutableStateOf<MapProblem?>(null) }
    var showGuide by rememberSaveable { mutableStateOf(false) }

    val key = apiKey
    val reason = problem
    if (key != null && reason == null) {
        WebMap(key, route, guide, ways, live, modifier) { line ->
            if (line == "Map: left the way") onLeft()
            // Google's own line has the reason. The page's line right behind it only says that there is one.
            val found = MapProblem.from(line)
            if (found != null && problem == null) {
                app.diag.log("MAP", line.lineSequence().first())
                problem = found
            }
        }
    } else {
        Box(modifier.padding(16.dp), Alignment.BottomCenter) {
            SurfaceCard {
                Text(stringResource(reason?.text ?: R.string.map_missing), style = MaterialTheme.typography.bodyMedium)
                val again = reason == MapProblem.Offline || reason == MapProblem.UsedUp
                SecondaryButton(
                    stringResource(if (reason == null) R.string.map_set_up else if (again) R.string.obd_try_again else R.string.map_check_key),
                    onClick = { if (again) problem = null else showGuide = true },
                    Modifier.padding(top = 14.dp),
                )
            }
        }
    }
    if (showGuide) {
        MapKeySheet(app.mapKey) {
            showGuide = false
            problem = null // the same key may work now, after a change in Google's console
        }
    }
}

/** With the phone sideways there is no room above or below a map, only beside it. */
@Composable
fun MapBesideCards(map: @Composable (Modifier) -> Unit, modifier: Modifier = Modifier, cards: @Composable ColumnScope.() -> Unit) {
    Row(modifier.fillMaxSize().windowInsetsPadding(sideInsets())) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = cards,
        )
        map(Modifier.weight(1f).fillMaxHeight())
    }
}

/** What a map's page already has, so that nothing is sent twice. */
private class Sent(var points: Int = 0, var guide: List<Pair<Double, Double>> = emptyList(), var ways: Ways? = null)

private fun List<Pair<Double, Double>>.js() = joinToString(",", "[", "]") { "[${it.first},${it.second}]" }

/**
 * Google's map for web pages: its Android library only takes a key that is built into the app, not one that the rider adds.
 * shortcut: every visit loads the map anew and counts as one of Google's free openings; keep one web view if 100 a day get tight.
 */
@SuppressLint("SetJavaScriptEnabled") // the page is the app's own, and its links open in the browser
@Composable
private fun WebMap(
    apiKey: String, route: List<Pair<Double, Double>>, guide: List<Pair<Double, Double>>, ways: Ways?, live: Boolean,
    modifier: Modifier, onConsole: (String) -> Unit,
) {
    val context = LocalContext.current
    val console by rememberUpdatedState(onConsole)
    val resources = LocalResources.current
    val page = remember(apiKey, live) {
        resources.openRawResource(R.raw.map).bufferedReader().use { it.readText() }
            .replace("%LIVE%", "$live").replace("%KEY%", apiKey)
    }
    var restarts by remember { mutableIntStateOf(0) }
    key(page, restarts) {
        var ready by remember { mutableStateOf(false) }
        var web by remember { mutableStateOf<WebView?>(null) }
        // In the background the map needs neither GPS nor battery.
        LifecycleResumeEffect(web) {
            web?.onResume()
            onPauseOrDispose { web?.onPause() }
        }
        AndroidView(
            modifier = modifier,
            factory = {
                WebView(it).apply {
                    tag = Sent()
                    layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT) // or the page has no height
                    setBackgroundColor(YezdiColors.Background.toArgb())
                    settings.javaScriptEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            ready = true
                        }

                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                            if (request.url.scheme == "https") runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                            return true
                        }

                        // Android closes the page's process when memory is short. Unhandled, that would end the app, and a ride with it.
                        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                            restarts++
                            return true
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                            console(message.message())
                            return true
                        }

                        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
                            callback.invoke(origin, Permissions.hasLocation(context), false)
                    }
                    // A web address is needed for GPS. Google keeps this one free for pages inside apps.
                    loadDataWithBaseURL("https://appassets.androidplatform.net/", page, "text/html", "utf-8", null)
                    web = this
                }
            },
            onRelease = WebView::destroy,
            update = { view ->
                if (ready) {
                    val sent = view.tag as Sent
                    fun call(js: String) = view.evaluateJavascript(js, null)
                    if (route.size < sent.points) {
                        call("clear()")
                        sent.points = 0
                    }
                    if (route.size > sent.points) call("add(${route.drop(sent.points).js()})")
                    sent.points = route.size
                    if (guide != sent.guide) call("guide(${guide.js()})")
                    sent.guide = guide
                    when {
                        ways == sent.ways -> {}
                        ways == null -> call("hide()")
                        ways.copy(picked = 0) == sent.ways?.copy(picked = 0) -> call("pick(${ways.picked})")
                        else -> call("show(${ways.paths.joinToString(",", "[", "]") { it.js() }},${ways.picked}${if (ways.riding) ",true" else ""})")
                    }
                    sent.ways = ways
                }
            },
        )
    }
}
