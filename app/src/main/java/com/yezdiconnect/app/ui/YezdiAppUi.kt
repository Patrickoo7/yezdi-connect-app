package com.yezdiconnect.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.bike.RecorderState
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.nav.RideScreen
import com.yezdiconnect.app.obd.ObdState

private const val RECORDER_ROUTE = "recorder"

private enum class Tab(val route: String, @StringRes val label: Int, @DrawableRes val icon: Int) {
    Map("map", R.string.tab_map, R.drawable.ic_map),
    Rides("rides", R.string.tab_rides, R.drawable.ic_list),
    Bike("bike", R.string.tab_bike, R.drawable.ic_bike),
    Setup("setup", R.string.tab_setup, R.drawable.ic_settings),
}

@Composable
fun YezdiAppUi(app: YezdiApp) {
    YezdiTheme {
        val nav = rememberNavController()
        val liveMap = rememberMap()
        val wish = rememberMapWish()
        val screen by rideScreen(app, wish)
        // Two maps in memory are one too many: Google Maps has its own while it guides. A tap loads ours anew.
        LaunchedEffect(screen) { if (screen != RideScreen.MAP) liveMap.destroy() }
        val dash by app.dash.state.collectAsStateWithLifecycle()
        val turn by NavigationState.maneuver.collectAsStateWithLifecycle()
        val words by NavigationState.words.collectAsStateWithLifecycle()
        val backStack by nav.currentBackStackEntryAsState()
        // Inner screens are not nested under their tab's route, so name their tab here.
        val route = backStack?.destination?.route
        val currentTab = when (route) {
            "ride/{id}" -> Tab.Rides
            RECORDER_ROUTE -> Tab.Bike
            else -> Tab.entries.find { it.route == route }
        }
        // Only the next turn: the bars would be the brightest thing on the screen.
        val bare = currentTab == Tab.Map && screen != RideScreen.MAP
        fun open(tab: Tab) = nav.navigate(tab.route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        Scaffold(
            containerColor = YezdiColors.Background,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                // Without the dash, the rider should know why the phone doesn't rest.
                if (!bare || dash != DashState.Connected) Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                    // Sideways, the content needs all of the height.
                    if (!isSideways()) {
                        if (!bare) Wordmark(Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
                        StatusStrip(app, route)
                    }
                }
            },
            bottomBar = {
                when {
                    bare -> {}
                    // On top of the keyboard it would only take room from the places to choose from.
                    WindowInsets.ime.getBottom(LocalDensity.current) > 0 -> Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.safeDrawing))
                    else -> FloatingNavDock(
                        currentTab = currentTab,
                        onSelect = { tab ->
                            // Tapping the tab you are in goes to its first screen.
                            if (tab == currentTab) nav.popBackStack(tab.route, inclusive = false) else open(tab)
                        },
                    )
                }
            },
        ) { padding ->
            NavHost(nav, startDestination = Tab.Map.route, modifier = Modifier.padding(padding)) {
                composable(Tab.Map.route) {
                    if (screen == RideScreen.MAP) ClearOfSides { MapScreen(app, liveMap, wish) }
                    else TurnView(screen, turn, words, onTap = wish::touch)
                }
                composable(Tab.Rides.route) { ClearOfSides { RidesScreen(app, onOpen = { id -> nav.navigate("ride/$id") }) } }
                composable(
                    "ride/{id}",
                    arguments = listOf(navArgument("id") { type = NavType.LongType }),
                ) { entry ->
                    ClearOfSides {
                        RideDetailScreen(app, entry.arguments!!.getLong("id"), onDeleted = { nav.popBackStack() }, onFollow = { open(Tab.Map) })
                    }
                }
                // Keeps itself clear of the sides, because its rev strip runs to the edges of the screen.
                composable(Tab.Bike.route) { BikeScreen(app, onOpenRecorder = { nav.navigate(RECORDER_ROUTE) }) }
                composable(RECORDER_ROUTE) { ClearOfSides { RecorderScreen(app) } }
                composable(Tab.Setup.route) { ClearOfSides { SetupScreen(app) } }
            }
        }
    }
}

private val DockShape = RoundedCornerShape(28.dp)
private val DockPillShape = RoundedCornerShape(22.dp)
private val DockFill = Brush.verticalGradient(listOf(Color(0xFF161B25), Color(0xFF0E1118)))
private val DockBorder = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.04f)))

/** Floating smoked-glass pill dock kept compact so the riding cockpit still fits at 2x font scale. */
@Composable
private fun FloatingNavDock(currentTab: Tab?, onSelect: (Tab) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(YezdiColors.Background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().height(64.dp),
            shape = DockShape,
            color = Color.Transparent,
            contentColor = YezdiColors.Text,
            border = BorderStroke(1.dp, DockBorder),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(DockFill)
                    .padding(horizontal = 6.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Tab.entries.forEach { tab ->
                    val selected = tab == currentTab
                    val activePill = if (selected) {
                        Modifier
                            .background(YezdiColors.Accent.copy(alpha = 0.16f), DockPillShape)
                            .border(1.dp, YezdiColors.Accent.copy(alpha = 0.28f), DockPillShape)
                    } else {
                        Modifier
                    }
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(DockPillShape)
                            .then(activePill)
                            .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(tab) })
                            .padding(horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            painterResource(tab.icon),
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (selected) YezdiColors.Accent else YezdiColors.Muted,
                        )
                        Text(
                            stringResource(tab.label),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp, lineHeight = 14.sp),
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) YezdiColors.Accent else YezdiColors.Muted,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClearOfSides(content: @Composable () -> Unit) = Box(Modifier.windowInsetsPadding(sideInsets())) { content() }

/** What the app is connected to right now. Shows nothing when there is nothing to say. */
@Composable
private fun StatusStrip(app: YezdiApp, route: String?) {
    val context = LocalContext.current
    // Re-checked on resume so allowing Bluetooth in Setup or Settings updates the banner right away.
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { resumed++; onPauseOrDispose { } }
    val dash by app.dash.state.collectAsStateWithLifecycle()
    // The app is also connected to read the bike's numbers. The Bike tab says so itself.
    val turns = app.dash.wanted.collectAsStateWithLifecycle().value != null
    val obd by app.obd.state.collectAsStateWithLifecycle()
    val recorder by app.bikeRecorder.state.collectAsStateWithLifecycle()
    val rec = recorder
    val o = obd
    when {
        rec is RecorderState.Recording -> StatusBanner(stringResource(R.string.banner_recording, rec.bikeName), BannerKind.Ok)
        rec is RecorderState.Connecting -> StatusBanner(stringResource(R.string.banner_recorder_connecting), BannerKind.Warn)
        turns && dash == DashState.Connected -> StatusBanner(stringResource(R.string.banner_dash_connected), BannerKind.Ok)
        turns && dash == DashState.Searching -> StatusBanner(stringResource(R.string.banner_dash_searching), BannerKind.Warn)
        turns && dash == DashState.NoBike -> {
            val allowed = remember(resumed, route, dash, turns) { Permissions.hasBluetooth(context) }
            StatusBanner(
                stringResource(if (allowed) R.string.banner_dash_no_bike else R.string.banner_dash_no_bluetooth),
                BannerKind.Warn,
            )
        }
        o is ObdState.Connected -> StatusBanner(stringResource(R.string.banner_obd_connected, o.adapterName), BannerKind.Ok)
        o is ObdState.Connecting -> StatusBanner(stringResource(R.string.banner_obd_connecting), BannerKind.Warn)
        // The Bike screen says so itself, in larger words.
        o is ObdState.Failed && route != Tab.Bike.route -> StatusBanner(stringResource(R.string.banner_obd_failed), BannerKind.Warn)
    }
}
