package com.yezdiconnect.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.view.ViewGroup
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.map.MapProblem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long a map stays in memory after the app has gone to the background. */
private const val AWAY_MS = 5 * 60_000L

/**
 * Google's map in a web view. The live one outlives its screen: loading it anew takes seconds, needs the network and costs one of
 * Google's free openings. But it also takes more memory than the rest of the app, so it goes when nobody needs it.
 */
class KeptMap {
    private var web: WebView? = null
    private var page: String? = null
    /** Whether the page has failed while no screen showed it. */
    private var failed = false
    var ready by mutableStateOf(false)
    private var closing: Job? = null
    /** Whether nobody needs it any more once the app is in the background. */
    var done = false
    /** Goes up when a screen that shows the map needs a new web view, because the old one is dead. */
    var generation by mutableIntStateOf(0)
        private set
    /** Gets the page's console lines, for whichever screen shows the map. */
    var onConsole: (String) -> Unit = {}

    /** The web view with [page]: the same as before, as long as page and process are the same. */
    fun take(page: String, make: () -> WebView): WebView {
        if (page != this.page || failed) destroy()
        val kept = web ?: make().also { web = it; this.page = page }
        (kept.parent as? ViewGroup)?.removeView(kept)
        return kept
    }
    /** The screen goes. A failure that comes after that would be lost, and the dead page shown again on the next visit. */
    fun leave() { onConsole = { if (MapProblem.from(it) != null) failed = true } }
    /** The app has gone to the background. */
    fun away(scope: CoroutineScope) {
        if (done) return destroy()
        closing = scope.launch {
            delay(AWAY_MS)
            destroy()
        }
    }
    /** The app is back. Only now is it clear whether it still shows a map, so nothing was loaded for nothing. */
    fun back() {
        closing?.cancel()
        done = false
        if (web == null) generation++
    }
    fun processGone() { destroy(); generation++ }
    fun destroy() {
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        web = null; page = null; ready = false; failed = false
    }
}

/** Keeps a map while this composable is on screen, and destroys it when it leaves. */
@Composable
fun rememberMap(): KeptMap {
    val kept = remember { KeptMap() }
    val scope = rememberCoroutineScope()
    LifecycleStartEffect(kept) {
        kept.back()
        onStopOrDispose { kept.away(scope) }
    }
    DisposableEffect(kept) { onDispose { kept.destroy() } }
    return kept
}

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
    kept: KeptMap = rememberMap(), located: Boolean = true,
) {
    val apiKey by app.mapKey.value.collectAsStateWithLifecycle()
    var problem by remember(apiKey) { mutableStateOf<MapProblem?>(null) }
    var showGuide by rememberSaveable { mutableStateOf(false) }

    val key = apiKey
    val reason = problem
    // Destroy outside the console callback so "Try again" or a saved key loads the page anew.
    LaunchedEffect(kept, key, reason) { if (key == null || reason != null) kept.destroy() }
    if (key != null && reason == null) {
        WebMap(key, route, guide, ways, live, kept, located, modifier) { line ->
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
private class Sent(
    var points: Int = 0,
    var first: Pair<Double, Double>? = null,
    var guide: List<Pair<Double, Double>> = emptyList(),
    var ways: Ways? = null,
    var located: Boolean = false,
)

private fun List<Pair<Double, Double>>.js() = joinToString(",", "[", "]") { "[${it.first},${it.second}]" }

/** Google's map for web pages: its Android library only takes a key that is built into the app, not one that the rider adds. */
@SuppressLint("SetJavaScriptEnabled") // the page is the app's own, and its links open in the browser
@Composable
private fun WebMap(
    apiKey: String, route: List<Pair<Double, Double>>, guide: List<Pair<Double, Double>>, ways: Ways?, live: Boolean,
    kept: KeptMap, located: Boolean, modifier: Modifier, onConsole: (String) -> Unit,
) {
    val resources = LocalResources.current
    val page = remember(apiKey, live) {
        resources.openRawResource(R.raw.map).bufferedReader().use { it.readText() }
            .replace("%LIVE%", "$live").replace("%KEY%", apiKey)
    }
    SideEffect { kept.onConsole = onConsole }
    DisposableEffect(kept) { onDispose { kept.leave() } }
    key(page, kept.generation) {
        var web by remember { mutableStateOf<WebView?>(null) }
        // In the background the map needs neither GPS nor battery.
        LifecycleResumeEffect(web) {
            web?.onResume()
            onPauseOrDispose { web?.onPause() }
        }
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                kept.take(page) {
                    WebView(ctx).apply {
                        tag = Sent()
                        // While nobody sees the map, Android may take its memory back. It then loads anew.
                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
                        layoutParams = LayoutParams(MATCH_PARENT, MATCH_PARENT) // or the page has no height
                        setBackgroundColor(YezdiColors.Background.toArgb())
                        settings.javaScriptEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                kept.ready = true
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean {
                                if (request.url.scheme == "https") runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                                return true
                            }

                            // Android closes the page's process when memory is short. Unhandled, that would end the app, and a ride with it.
                            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                kept.processGone()
                                return true
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                kept.onConsole(message.message())
                                return true
                            }

                            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) =
                                callback.invoke(origin, Permissions.hasLocation(ctx), false)
                        }
                        // A web address is needed for GPS. Google keeps this one free for pages inside apps.
                        loadDataWithBaseURL("https://appassets.androidplatform.net/", page, "text/html", "utf-8", null)
                    }
                }.also { web = it }
            },
            update = { view ->
                if (kept.ready) {
                    val sent = view.tag as Sent
                    fun call(js: String) = view.evaluateJavascript(js, null)
                    if (live && located != sent.located) call(if (located) "locate()" else "unlocate()")
                    sent.located = located
                    if (sent.points > 0 && (route.size < sent.points || route.firstOrNull() != sent.first)) {
                        call("clear()")
                        sent.points = 0
                        sent.first = null
                    }
                    if (route.size > sent.points) {
                        call("add(${route.drop(sent.points).js()})")
                        sent.points = route.size
                        sent.first = route.first()
                    }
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
