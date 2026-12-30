package com.yezdiconnect.app.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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
        val backStack by nav.currentBackStackEntryAsState()
        // Inner screens are not nested under their tab's route, so name their tab here.
        val route = backStack?.destination?.route
        val currentTab = when (route) {
            "ride/{id}" -> Tab.Rides
            RECORDER_ROUTE -> Tab.Bike
            else -> Tab.entries.find { it.route == route }
        }
        fun open(tab: Tab) = nav.navigate(tab.route) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        Scaffold(
            containerColor = YezdiColors.Background,
            contentWindowInsets = WindowInsets(0.dp),
            topBar = {
                Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                    // Sideways, the content needs all of the height.
                    if (!isSideways()) {
                        Wordmark(Modifier.padding(horizontal = 16.dp, vertical = 14.dp))
                        StatusStrip(app, route)
                    }
                }
            },
            bottomBar = {
                Column {
                    HorizontalDivider(color = YezdiColors.OutlineVariant)
                    NavigationBar(containerColor = YezdiColors.Surface) {
                        Tab.entries.forEach { tab ->
                            val selected = tab == currentTab
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    // Tapping the tab you are in goes to its first screen.
                                    if (selected) nav.popBackStack(tab.route, inclusive = false) else open(tab)
                                },
                                icon = { Icon(painterResource(tab.icon), contentDescription = null) },
                                label = { Text(stringResource(tab.label), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = YezdiColors.Accent,
                                    selectedTextColor = YezdiColors.Accent,
                                    indicatorColor = YezdiColors.Accent.copy(alpha = 0.16f),
                                    unselectedIconColor = YezdiColors.Muted,
                                    unselectedTextColor = YezdiColors.Muted,
                                ),
                            )
                        }
                    }
                }
            },
        ) { padding ->
            NavHost(nav, startDestination = Tab.Map.route, modifier = Modifier.padding(padding)) {
                composable(Tab.Map.route) { ClearOfSides { MapScreen(app, liveMap) } }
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
