package com.yezdiconnect.app.ui

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.yezdiconnect.app.R
import com.yezdiconnect.app.YezdiApp
import com.yezdiconnect.app.dash.DashState
import com.yezdiconnect.app.nav.Maneuver
import com.yezdiconnect.app.nav.ManeuverType
import com.yezdiconnect.app.nav.NavigationState
import com.yezdiconnect.app.nav.RideScreen
import com.yezdiconnect.app.nav.RideScreens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the map stays after a touch. */
private const val MAP_MS = 20_000L

/** The brightness of the phone while it rests. */
private const val REST_BRIGHTNESS = 0.1f

/** Whether the rider wants the map while Google Maps navigates: for a while after each touch, or all the time. */
@Stable
class MapWish(private val prefs: SharedPreferences, private val scope: CoroutineScope) {
    private var touched by mutableStateOf(false)
    private var timer: Job? = null
    var keepsMap by mutableStateOf(prefs.getBoolean("keepMap", false))
        private set
    val wantsMap get() = keepsMap || touched

    fun touch() {
        touched = true
        timer?.cancel()
        timer = scope.launch {
            delay(MAP_MS)
            touched = false
        }
    }

    /** The tap on Start isn't a wish for this map. */
    fun forget() {
        timer?.cancel()
        touched = false
    }

    fun keepMap(on: Boolean) {
        keepsMap = on
        prefs.edit().putBoolean("keepMap", on).apply()
    }
}

@Composable
fun rememberMapWish(): MapWish {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember { MapWish(context.getSharedPreferences("map", Context.MODE_PRIVATE), scope) }
}

/** Tells about each touch, and leaves it to whatever is below. */
internal fun Modifier.onTouch(then: () -> Unit) = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) then()
    }
}

/** What the Map tab shows right now. In the background, nothing is decided. */
@Composable
fun rideScreen(app: YezdiApp, wish: MapWish): State<RideScreen> {
    val navigating by NavigationState.active.collectAsStateWithLifecycle()
    val plan by app.routePlanner.plan.collectAsStateWithLifecycle()
    val screens = remember(navigating) { RideScreens() }
    fun decide() = screens.next(
        turn = NavigationState.maneuver.value,
        kmh = app.rideRecorder.live.value?.speedKmh,
        onDash = app.dash.state.value == DashState.Connected,
        now = SystemClock.elapsedRealtime(),
    )
    // The first decision comes at once. A moment later, a map would already be loading when the app comes back after Start.
    var decided by remember(screens) { mutableStateOf(decide()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(screens, lifecycle) {
        if (!navigating) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                decided = decide()
                delay(1_000)
            }
        }
    }
    val screen = if (!navigating || plan != null || wish.wantsMap) RideScreen.MAP else decided
    // Shows how long the phone rested, next to what the ride cost.
    LaunchedEffect(navigating, screen) { if (navigating) app.diag.log("VIEW", screen.name.lowercase()) }
    return rememberUpdatedState(screen)
}

/**
 * The next turn on a black screen, so that the phone draws and lights up as little as possible. Nothing on it moves.
 * [words] are Google Maps' own when there is no turn. A tap anywhere brings the map.
 */
@Composable
fun TurnView(screen: RideScreen, turn: Maneuver?, words: String, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val rests = screen == RideScreen.REST
    val window = LocalActivity.current?.window
    DisposableEffect(window, rests) {
        fun brightness(value: Float) = window?.run { attributes = attributes.apply { screenBrightness = value } }
        if (rests) brightness(REST_BRIGHTNESS)
        onDispose { brightness(BRIGHTNESS_OVERRIDE_NONE) }
    }
    Box(
        modifier
            .fillMaxSize()
            .background(YezdiColors.Background)
            .keepScreenOn()
            .clickable(interactionSource = null, indication = null, onClickLabel = stringResource(R.string.turn_show_map), onClick = onTap),
    ) {
        if (screen == RideScreen.NOW && turn != null) EdgeLight(turn.type)
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Alignment.Center) {
            when {
                turn == null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(words, style = fixed(32.dp))
                    Hint()
                }
                rests -> Resting(turn)
                isSideways() -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Arrow(turn, screen, Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { Words(turn) }
                }
                else -> Column(verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Arrow(turn, screen, Modifier.weight(1f).fillMaxWidth())
                    Words(turn)
                }
            }
        }
    }
}

/** Large enough for everyone, and always the same: with the phone's largest letters, the arrow would have no room left. */
@Composable
private fun fixed(size: Dp, color: Color = YezdiColors.Text, family: FontFamily? = null) = TextStyle(
    color = color, fontSize = size.fixed(), lineHeight = 1.2.em, fontWeight = FontWeight.Bold, fontFamily = family, textAlign = TextAlign.Center,
)

@Composable
private fun Resting(turn: Maneuver) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    if (turn.type != ManeuverType.UNKNOWN) Icon(painterResource(turn.type.symbol), contentDescription = null, Modifier.size(72.dp), YezdiColors.Dim)
    Column {
        turn.distance?.let { Text(it.display(), style = fixed(44.dp, YezdiColors.Dim, InstrumentFont)) }
        Text(turn.road ?: turn.instruction, style = fixed(18.dp, YezdiColors.Dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** White means later, yellow means now. Without a known direction there is no arrow: the app never guesses one. */
@Composable
private fun Arrow(turn: Maneuver, screen: RideScreen, modifier: Modifier) {
    if (turn.type == ManeuverType.UNKNOWN) return
    Icon(painterResource(turn.type.symbol), turn.instruction, modifier, if (screen == RideScreen.NOW) YezdiColors.Accent else YezdiColors.Text)
}

@Composable
private fun Words(turn: Maneuver) {
    turn.distance?.let { Text(it.display(), style = fixed(80.dp, family = InstrumentFont), maxLines = 1) }
    Text(turn.road ?: turn.instruction, Modifier.padding(top = 8.dp), style = fixed(32.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
    turn.trip?.let { Text(it, Modifier.padding(top = 16.dp), style = fixed(20.dp, YezdiColors.Muted)) }
    Hint()
}

@Composable
private fun Hint() = Text(stringResource(R.string.turn_tap), Modifier.padding(top = 28.dp), style = fixed(18.dp, YezdiColors.Muted))

/** The edge of the screen on the side of the turn. The rider sees it without looking. */
@Composable
private fun EdgeLight(type: ManeuverType) {
    val left = when (type) {
        ManeuverType.TURN_LEFT, ManeuverType.SLIGHT_LEFT, ManeuverType.SHARP_LEFT, ManeuverType.KEEP_LEFT -> true
        // Traffic keeps left, so a U-turn is made to the right.
        ManeuverType.TURN_RIGHT, ManeuverType.SLIGHT_RIGHT, ManeuverType.SHARP_RIGHT, ManeuverType.KEEP_RIGHT, ManeuverType.U_TURN -> false
        else -> return
    }
    val light = Brush.horizontalGradient(
        0f to YezdiColors.Accent, 0.25f to YezdiColors.Accent, 0.45f to YezdiColors.Accent.copy(alpha = 0.3f), 1f to Color.Transparent,
    )
    Box(Modifier.fillMaxSize(), if (left) Alignment.CenterStart else Alignment.CenterEnd) {
        Box(Modifier.width(48.dp).fillMaxHeight().scale(scaleX = if (left) 1f else -1f, scaleY = 1f).background(light))
    }
}
