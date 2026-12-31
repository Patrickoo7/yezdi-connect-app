# Yezdi Connect

A light, clean Android companion app for Yezdi motorcycles, built on **Google Maps**.

- **Map**: Google's map with your live location and your ride on it. It needs a free key of your own;
  the app explains how to get one (Map tab → Set up the map).
- **Bike routes**: type a destination and pick one of the suggested places. The app shows Google's
  two-wheeler routes with live traffic:
  the fastest and the one that saves fuel, with time, distance and litres (from your own fuel log).
  It picks the kind you prefer. You can add up to nine stops on the way; Google then gives the one
  best way through them. Without a map key, Google Maps opens directly.
- **Saved places and trips**: save a destination, or a whole trip with its stops, under a name of
  your own such as "Home", and start it with one tap.
- **My bike**: remembers where you last parked (kept only on your phone). When the bike isn't
  connected, **My bike** on the Map tab opens walking directions back to it in Google Maps.
- **Navigate**: **Start** begins recording the ride, opens Google Maps for a moment and then lets it
  guide you in the background, in two-wheeler mode and around traffic. The app comes back to the
  front by itself. Between two turns the phone rests, almost black. About 30 seconds before a turn it
  lights up with a large arrow, and the edge of the screen shines on the side of the turn. A tap loads
  the map with your way, what is left of the trip and **End** for 20 seconds; **Keep the map** makes it
  stay. If the dash isn't connected, the phone doesn't rest.
- **On the bike's dash**: while Google Maps navigates, the app reads its next turn from the
  notification's words or its turn picture, connects to the paired bike by itself and shows arrow,
  distance and remaining km on the dash. It learns Google's turn pictures from Google's own words
  and asks you once about unknown ones, so your dash shows their arrows from then on. A turn that
  the app doesn't know yet shows only its distance, never a guessed arrow. When you arrive, the
  dash shows the destination flag for half a minute. On every connection it also sets the bike's
  clock and sends your phone's signal bars. The arrows are those of a Yezdi Adventure; if one looks
  wrong, the arrow test (Bike tab) corrects it.
- **Rides**: starts recording when you tap **Start** (and ends by itself once you've been off the
  bike for 30 minutes), or start and stop it yourself. Route, distance, duration, average and top
  speed are saved on your phone. If the phone closes the app during a ride, the ride is rebuilt the
  next time you open it. **Ride it again** puts an old ride on the map as a blue line to follow.
  **Share as a file** exports a ride as a GPX file for other map apps. You can delete a ride.
- **Bike**: two views that switch by themselves.
  - **Riding view**, while a ride records or the bike is running or moving: a rev strip, a very
    large speed and a few readings. It also works sideways. Without the bike, the speed comes from
    the phone's GPS while a ride records.
  - **Parked**: fuel, range, average, odometer, battery and the warning lamps that are on, then fuel
    economy and your last ride.

  The numbers come from the **bike's own Bluetooth**, without an adapter: speed and revs every second,
  the others when the bike sends them. The gear shows once the bike has proven to tell it at once.
  Exact economy comes from a fill-up log (full tank to full tank); you can delete the newest one.
- **Light on memory and battery**: there is only one map in memory at a time. As soon as Google Maps
  opens, the app's own map goes, and also 5 minutes after you've left the app. While the phone rests,
  nothing is drawn. GPS only looks once a minute when you've been off the bike for 5 minutes, also if you
  forget to stop a ride. The app asks the bike only while you look at the Bike tab. What a ride used of
  your phone's battery is in the diagnostics.
- **Fault codes** (optional): with a Bluetooth OBD-2 adapter in the bike's diagnostic port, the app
  reads them by itself and describes them in plain English. It then also shows engine temperature
  and an estimate of the fuel economy. It never clears codes or changes anything on the bike.
- **Bike data recorder** (Bike tab → Open recorder): guides you step by step through a test at the
  bike, reads the names of its Bluetooth addresses, and records what the bike sends while telling
  you when it is ready for the next step. It never writes to the bike.
- **Maps without network**: Google Maps can also guide you in areas you've downloaded; the Setup tab
  shows how. Google doesn't allow other apps to store its map.
- **Share diagnostics** (Setup tab): one tap sends a text report with the Google Maps turn texts
  and small turn pictures the app saw, the bike's numbers next to the GPS speed of a ride, what the
  ride used of your phone's battery, the OBD adapter conversation, and any crash details. Caller and sender names are never included.

Going to test with the bike? Follow [docs/BIKE-DAY-CHECKLIST.txt](docs/BIKE-DAY-CHECKLIST.txt).

Your rides, places and bike data stay on your phone. There are no accounts and no servers, and the
app never talks to the official app's backends. Only Google gets your position when the map shows,
and what you type when you look for a place, as in Google Maps itself.

> Not affiliated with or endorsed by Classic Legends, Jawa or Yezdi.

<p>
  <img src="docs/screenshots/3a-riding.png" width="200" alt="Bike tab, riding view">
  <img src="docs/screenshots/3b-riding-sideways.png" width="400" alt="Riding view, phone sideways">
  <img src="docs/screenshots/3c-riding-gps.png" width="200" alt="Riding view with speed from GPS">
  <img src="docs/screenshots/3d-riding-too-hot.png" width="200" alt="Riding view, engine too hot">
  <img src="docs/screenshots/3l-own-numbers.png" width="200" alt="Bike tab, parked, with the bike's own numbers">
  <img src="docs/screenshots/3m-own-riding.png" width="200" alt="Riding view with the bike's own numbers">
  <img src="docs/screenshots/3e-parked-fine.png" width="200" alt="Parked check-up with an adapter, looks fine">
  <img src="docs/screenshots/3f-parked-faults.png" width="200" alt="Parked check-up with fault codes">
  <img src="docs/screenshots/3g-not-connected.png" width="200" alt="Bike tab, not connected">
  <img src="docs/screenshots/3j-parked-fuel.png" width="200" alt="Parked check-up, fuel economy">
  <img src="docs/screenshots/1i-suggestions.png" width="200" alt="Map tab, places suggested while typing">
  <img src="docs/screenshots/8a-turn-rest.png" width="200" alt="The phone rests on a long road">
  <img src="docs/screenshots/8c-turn-now.png" width="200" alt="Large arrow about 30 seconds before a turn">
  <img src="docs/screenshots/1g-riding.png" width="200" alt="Map tab while Google Maps navigates, after a tap">
  <img src="docs/screenshots/2-rides.png" width="200" alt="Rides tab">
  <img src="docs/screenshots/4-setup.png" width="200" alt="Setup tab">
  <img src="docs/screenshots/6b-recorder.png" width="200" alt="Bike data recorder">
  <img src="docs/screenshots/7-arrow-test.png" width="200" alt="Arrow test for the dash">
  <img src="docs/screenshots/7b-turn-pictures.png" width="200" alt="Naming an unknown turn picture from Google Maps">
</p>

Screenshots are rendered by the tests in `app/src/test/java/com/yezdiconnect/app/ui/` at Galaxy M31 size with
sample data
(`./gradlew :app:testDebugUnitTest -Pscreenshots`, output in `app/build/screenshots/`).
The design is described in [docs/design-notes.md](docs/design-notes.md).

## Install

On your Android phone, open this link (or scan the QR code) and install the APK:

**[Download Yezdi Connect](https://github.com/Patrickoo7/yezdi-connect-app/releases/latest/download/yezdi-connect.apk)**

<img src="docs/install-qr.png" width="160" alt="QR code for the download link">

The first time, Android asks you to allow installing apps from your browser; allow it once.
If Android says "App not installed", Google Play Protect has probably stopped it. In India it blocks
downloaded apps that can read notifications, and this app reads Google Maps' turns that way. The step
"Install the app" in the [checklist](docs/BIKE-DAY-CHECKLIST.txt) explains what you can do and what to watch out for.
To update later: Setup tab → Look for a new version. Or open the same link again. Requires Android 8 or newer.

## Status

| Feature | State |
|---|---|
| Google map + live location | ✅ with your own free Google key |
| Bike routes with live traffic, fastest or fuel-saving | ✅ |
| Navigate via Google Maps (two-wheeler mode) | ✅ |
| Update from within the app | ✅ |
| Read Google Maps turn instructions | ✅ (English words and turn pictures) |
| Read incoming call / message alerts | ✅ |
| Ride recording + history | ✅ |
| OBD-2 adapter (Bluetooth LE or classic) | ✅ tested with a simulated adapter; real-bike test pending |
| Live engine data, fault codes, battery voltage | ✅ (whatever the bike's ECU supports) |
| Fuel economy: live estimate + fill-up log | ✅ |
| Riding view (rev strip, large speed) | ✅ |
| Bike data recorder | ✅ tried on the bike |
| Share diagnostics + crash reports | ✅ |
| Suggestions while typing | ✅ not yet tried on a real phone |
| Riding with our map | ✅ |
| Phone rests between two turns, GPS rests off the bike | ✅ real ride pending |
| The bike's own numbers over its Bluetooth | ✅ built from a recording; real-bike test pending |
| Turn arrows on the dash | ✅ all arrows tried on a Yezdi Adventure |
| Clock and signal bars on the dash | ✅ real-bike test pending |
| Calls and SMS on the dash | ⏳ needs one more recording |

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
- **Bluetooth**: shows turns on your bike's dash and reads the bike's own numbers on the Bike tab
  (Android 12+).
- **Notifications**: the "recording your ride" notification (Android 13+).
- **Notification access**: lets the app read Google Maps' turn instructions, to show them on its map
  and on the dash. It also notices calls and messages, for a later version. Nothing is uploaded.
  Turn texts and small turn pictures are kept in the diagnostics, which only leave the phone when
  you share them; names of callers and senders are never kept.
- **Come back to Yezdi Connect**: after Start, Google Maps opens for a few seconds. With this, the app
  comes back to the front by itself. Android calls it "Appear on top". Nothing is drawn over other apps.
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
  protocol/   The bike's Bluetooth addresses and what they are for
  map/        The rider's own map key, places, bike routes, and why Google may refuse them (the map's page is res/raw/map.html)
  nav/        Google Maps notification reader, turn parser and turn pictures
  dash/       The Bluetooth connection to the bike: turns on its dash, and its own numbers
  obd/        OBD-2 adapter: connection, readings, fault codes, fuel economy
  bike/       Bike data recorder
  ble/        Bluetooth scanning and helpers
  diag/       Crash reports and the diagnostics file
  rides/      Ride recording service, Room database, distance math
  ui/         Compose screens: Map, Rides, Bike, Setup
  update/     Updating the app from within, from the releases on GitHub
  web/        One HTTPS request, for the bike routes and the update
docs/licenses/  Licences for bundled fonts and symbols
```

Built with Kotlin, Jetpack Compose and Room. The map is Google's Maps JavaScript API in a web view,
because Google's Android library can't take a key that is added while the app runs.
No DI framework or analytics, to keep the app small (release APK ≈ 2 MB).

Numbers on the Bike tab use the B612 typeface (SIL Open Font License,
[docs/licenses/B612-OFL.txt](docs/licenses/B612-OFL.txt)). The symbols are Google's Material icons (Apache License 2.0,
[docs/licenses/Material-icons-Apache-2.0.txt](docs/licenses/Material-icons-Apache-2.0.txt)).
