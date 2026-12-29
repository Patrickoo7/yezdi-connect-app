# Yezdi Connect

A light, clean Android companion app for Yezdi motorcycles, built on **Google Maps**.

- **Map**: Google's map with your live location and your ride on it. It needs a free key of your own;
  the app explains how to get one (Map tab → Set up the map).
- **Bike routes**: type a destination, and the app shows Google's two-wheeler routes with live traffic:
  the fastest and the one that saves fuel, with time, distance and litres (from your own fuel log).
  It picks the kind you prefer. You can add up to nine stops on the way; Google then gives the one
  best way through them. Without a map key, Google Maps opens directly.
- **Saved places and trips**: save a destination, or a whole trip with its stops, under a name of
  your own such as "Home", and start it with one tap.
- **Navigate**: Google Maps takes over with turn-by-turn in two-wheeler mode and steers around traffic.
- **Turns on the bike's dash**: while Google Maps navigates, the app reads its next turn from the
  notification, connects to the paired bike by itself and shows arrow, distance and remaining km on
  the dash. Each dash has its own numbers for the arrows; the rider finds them once with the arrow
  test (Bike tab). A turn whose arrow isn't known shows only its distance, never a guessed arrow.
- **Rides**: start/stop ride recording. Route, distance, duration, average and top speed are saved
  on your phone. If the phone closes the app during a ride, the ride is rebuilt the next time you
  open it. **Ride it again** puts an old ride on the map as a blue line to follow. You can delete a
  ride.
- **Bike**: two views that switch by themselves.
  - **Riding view**, while a ride records or the bike is running or moving: a rev strip, a very
    large speed and a few readings. It also works sideways. With no adapter, the speed comes from
    the phone's GPS while a ride records.
  - **Parked check-up**: says whether the bike reports a problem, shows battery and engine against
    their normal range, then fuel economy and your last ride.

  Live engine data needs a Bluetooth OBD-2 adapter in the bike's diagnostic port. The app reads
  **fault codes** by itself and describes them in plain English, and estimates **fuel economy**.
  Exact economy comes from a fill-up log (full tank to full tank); you can delete the newest one.
  Read-only: the app never clears codes or changes anything on the bike.
- **Bike data recorder** (Bike tab → Open recorder): records what the bike sends over its own
  Bluetooth, with rider markers ("Engine started", "Revving", …). It never writes to the bike. That
  is how the app will learn to show gear, fuel, range and odometer without an adapter.
- **Maps without network**: Google Maps can also guide you in areas you've downloaded; the Setup tab
  shows how. Google doesn't allow other apps to store its map.
- **Share diagnostics** (Setup tab): one tap sends a text report with the OBD adapter
  conversation, the Google Maps turn texts the app saw, and any crash details. Caller and sender
  names are never included.

Going to test with the bike? Follow [docs/BIKE-DAY-CHECKLIST.txt](docs/BIKE-DAY-CHECKLIST.txt).

Your rides, places and bike data stay on your phone. There are no accounts and no servers, and the
app never talks to the official app's backends. Only Google gets your position when the map shows,
and your destination when you look for a route, as in Google Maps itself.

> Not affiliated with or endorsed by Classic Legends, Jawa or Yezdi.

<p>
  <img src="docs/screenshots/3a-riding.png" width="200" alt="Bike tab, riding view">
  <img src="docs/screenshots/3b-riding-sideways.png" width="400" alt="Riding view, phone sideways">
  <img src="docs/screenshots/3c-riding-gps.png" width="200" alt="Riding view with speed from GPS">
  <img src="docs/screenshots/3d-riding-too-hot.png" width="200" alt="Riding view, engine too hot">
  <img src="docs/screenshots/3e-parked-fine.png" width="200" alt="Parked check-up, looks fine">
  <img src="docs/screenshots/3f-parked-faults.png" width="200" alt="Parked check-up with fault codes">
  <img src="docs/screenshots/3g-not-connected.png" width="200" alt="Bike tab, not connected">
  <img src="docs/screenshots/3j-parked-fuel.png" width="200" alt="Parked check-up, fuel economy">
  <img src="docs/screenshots/1-map.png" width="200" alt="Map tab">
  <img src="docs/screenshots/2-rides.png" width="200" alt="Rides tab">
  <img src="docs/screenshots/4-setup.png" width="200" alt="Setup tab">
  <img src="docs/screenshots/6b-recorder.png" width="200" alt="Bike data recorder">
  <img src="docs/screenshots/7-arrow-test.png" width="200" alt="Arrow test for the dash">
</p>

Screenshots are rendered by `BikeScreenTest`, `ScreensScreenshotTest` and `ArrowTestTest` at Galaxy M31 size with
sample data
(`./gradlew :app:testDebugUnitTest -Pscreenshots`, output in `app/build/screenshots/`).
The design is described in [docs/design-notes.md](docs/design-notes.md).

## Install

On your Android phone, open this link (or scan the QR code) and install the APK:

**[Download Yezdi Connect](https://github.com/Patrickoo7/yezdi-connect-app/releases/latest/download/yezdi-connect.apk)**

<img src="docs/install-qr.png" width="160" alt="QR code for the download link">

The first time, Android asks you to allow installing apps from your browser; allow it once.
If Android says "App not installed", Google Play Protect has probably stopped it. In India it blocks
downloaded apps that can read notifications, and this app reads Google Maps' turns that way. Step A5 of
the [checklist](docs/BIKE-DAY-CHECKLIST.txt) explains what you can do and what to watch out for.
To update later: Setup tab → Look for a new version. Or open the same link again. Requires Android 8 or newer.

## Status

| Feature | State |
|---|---|
| Google map + live location | ✅ with your own free Google key |
| Bike routes with live traffic, fastest or fuel-saving | ✅ untested with a real key yet |
| Navigate via Google Maps (two-wheeler mode) | ✅ |
| Update from within the app | ✅ untested on a phone yet |
| Read Google Maps turn instructions | ✅ (English) |
| Read incoming call / message alerts | ✅ |
| Ride recording + history | ✅ |
| OBD-2 adapter (Bluetooth LE or classic) | ✅ tested with a simulated adapter; real-bike test pending |
| Live engine data, fault codes, battery voltage | ✅ (whatever the bike's ECU supports) |
| Fuel economy: live estimate + fill-up log | ✅ |
| Riding view (rev strip, large speed) | ✅ not yet tried on a real phone or bike |
| Parked check-up | ✅ not yet tried on a real phone or bike |
| Bike data recorder (for mapping the bike's protocol) | ✅ untested on a real bike yet |
| Share diagnostics + crash reports | ✅ |
| Bluetooth connection to the bike | ⏳ waiting for bike data |
| Live bike stats | ⏳ waiting for bike data |
| Turn arrows / call / SMS on the dash | ⏳ waiting for bike data |

## Building

Requirements: JDK 17+ and the Android SDK (Android Studio installs both).

Build and install on a phone connected with USB debugging:
```bash
./gradlew :app:installDebug
```
Or build only, then find the APK in `app/build/outputs/apk/debug/`:
```bash
./gradlew :app:assembleDebug
```

Run the unit tests:
```bash
./gradlew :app:testDebugUnitTest
```

No map key is needed for building: each rider adds their own in the app, and it stays on their phone.

### CI

GitHub Actions ([.github/workflows/android.yml](.github/workflows/android.yml)) runs the unit tests
and lint, and builds a debug APK, on every push. Download it from the run's **Artifacts**.

## First run on the phone

Open the **Setup** tab and allow:

- **Location**: map position, ride recording and the start of a bike route. Google gets your position and
  destination when you look for a route.
- **Notifications**: the "recording your ride" notification (Android 13+).
- **Notification access**: lets the app read Google Maps' turn instructions and call/message
  alerts so it can forward them to the dash. Nothing is uploaded. Turn texts are kept in the
  diagnostics, which only leave the phone when you share them; names of callers and senders are
  never kept.
- **Run in background**: turns off battery optimization so rides and the dash link keep working
  with the screen off.

When you tap **Update**, the app loads the newest release from this project on GitHub and hands it to Android,
which may ask you to allow installing from Yezdi Connect. Android only accepts it with the same signing key.

**Samsung phones (main target: Galaxy M31, One UI 4 / Android 12).** One UI puts apps to sleep
on top of Android's battery optimization. The Setup tab shows the extra steps: in the app's
settings set **Battery → Unrestricted**, then add Yezdi Connect to **Settings → Battery and device
care → Battery → Background usage limits → Never sleeping apps**.

## Project layout

```
app/src/main/java/com/yezdiconnect/app/
  protocol/   Bike Bluetooth UUIDs (from analysis of the official app)
  map/        The rider's own map key, bike routes, and why Google may refuse them (the map's page is res/raw/map.html)
  nav/        Google Maps notification reader + turn instruction parser
  alerts/     Call / message alert model
  dash/       What gets shown on the bike dash (logging stand-in until the protocol is known)
  obd/        OBD-2 adapter: connection, readings, fault codes, fuel economy
  bike/       Bike data recorder
  ble/        Bluetooth scanning and helpers
  diag/       Crash reports and the diagnostics file
  rides/      Ride recording service, Room database, distance math
  ui/         Compose screens: Map, Rides, Bike, Setup
  update/     Updating the app from within, from the releases on GitHub
  web/        One HTTPS request, for the bike routes and the update
docs/licenses/  Licences for bundled fonts
```

Built with Kotlin, Jetpack Compose and Room. The map is Google's Maps JavaScript API in a web view,
because Google's Android library can't take a key that is added while the app runs.
No DI framework or analytics, to keep the app small (release APK ≈ 2 MB).

Numbers on the Bike tab use the B612 typeface (SIL Open Font License,
[docs/licenses/B612-OFL.txt](docs/licenses/B612-OFL.txt)).
