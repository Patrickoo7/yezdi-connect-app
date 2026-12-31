# Design notes

Black and yellow, like the owner's bike in "Yellow Falcon". Layout and type scale began with
[MotoBridge](https://motobridge26.web.app/), a browser dashboard for the same bikes. Only the general
visual style was reused. No code, images, logos or text were copied.

## Palette (dark only, suits the Galaxy M31's AMOLED screen)

| Token | Hex | Use |
|---|---|---|
| background | `#060709` | screen background, status bar |
| surface | `#11141B` | search bar, buttons |
| surfaceHigh | `#191E28` | inputs, dialogs |
| outline | `#252B37` | 1 dp borders, the empty rev strip |
| outlineVariant | `#1A1F29` | dividers |
| text | `#F3F4F6` | primary text |
| muted | `#949BA6` | secondary text, section labels, inactive icons, outlines of buttons |
| dim | `#5B616C` | the next turn while the phone rests, nothing else |
| accent | `#F4C414` | primary buttons, active tab, highlights, the line of the ride on the map |
| onAccent | `#060709` | text on accent |
| ok | `#2EC971` | "connected", "allowed" |
| warn | `#FF7A1A` on `#261406` | notice boxes, warnings; orange, so that it isn't taken for the accent |
| error | `#FF7A6B` on `#2D1414` | error / disconnected banner |
| stop | `#E53935` | red zone of the rev strip, engine too hot |
| stopBg | `#C62828` | background of the red warning, with white text |

Text on yellow is dark, with a contrast of about 12 to 1.

## Type

System sans (Roboto on Android). Rough scale at the M31's width (unit ≈ 15 sp):

- **Screen title**: ~30 sp, extra bold, UPPERCASE ("RIDES"), with a muted subtitle under it.
- **Section label**: ~12 sp, bold, UPPERCASE, wide letter spacing (0.12 em), muted.
- **Stat value**: ~28 sp bold; **stat label**: ~13 sp muted.
- **Body**: ~15 sp, line height 1.5.
- **Wordmark**: bold, UPPERCASE, very wide letter spacing; first word in text color, second in accent.

## Shapes and spacing

- Card radius ~22 dp, button/input radius ~14 dp, pills fully rounded.
- Cards (`GlassTile`): a slight gradient, lighter at the top, with a thin light border, ~18 dp inner
  padding, ~12 dp gap between cards.
- Screen side padding 16 dp.

## Layout patterns

- Top bar: wordmark on the left. A full-width status strip sits under it only when there is
  something to say (e.g. connected, connecting, not connected). Sideways, both are hidden. While the
  phone shows only the next turn, there are no bars at all.
- Screen header: big uppercase title + muted subtitle.
- Stats: two-column grid of tiles (big number, small label).
- Primary action: full-width accent button.
- Numbered steps: accent-tinted circle with the number, text beside it.
- Bottom navigation: a floating bar with icon + label; the active tab gets an accent icon/label and a
  tinted pill. While the keyboard is open the bar is gone, so that the places to choose from have its
  room.

## While Google Maps guides

The dash already shows the next turn. So the Map tab shows only what helps right now, and as little of
it as possible (`nav/RideScreens.kt` decides, `ui/TurnView.kt` draws):

| | When | What |
|---|---|---|
| rest | the dash shows the turn, and it is far and not new, or the bike has stood for a minute | symbol, distance and road, small and dim, at 10 % brightness |
| later | the step is new (8 seconds), or the dash isn't connected | large white arrow, distance, road, rest of the trip |
| now | 200 m or 30 seconds before the turn | the same in yellow, and the edge on the side of the turn lights up |
| map | for 20 seconds after a touch, with "Keep the map", and near a turn whose direction the app doesn't know | the app as usual |

- **White means later, yellow means now.** The lit edge is seen without looking at the phone.
- **Black counts, not only dark:** on this screen, black dots are switched off. At rest the phone gives
  off less than half a percent of the light of a white screen, and a test watches that.
- **One map at a time.** Google Maps has to be in memory while it guides, with a map of its own. The app's
  map takes more memory than the rest of the app, so it goes when Google Maps opens, and a tap loads it
  anew. That takes a few seconds and needs the network. When the app comes back, it decides what to show
  before anything is loaded. Outside a navigation the map stays for 5 minutes after the app was left.
- **Nothing moves.** No fading, no countdown: each would draw 60 pictures a second. For the same reason
  the rev strip jumps from value to value.
- **All sizes are fixed** (distance 80 dp, road 32, rest of the trip 20, hint 18; at rest 44 and 18). They
  are large already, and with the phone's largest letters the arrow would have no room left.
- The whole screen is one button: a glove can't miss it.
- Without the dash the phone never rests, and the status strip says why.
- Once a turn is near, the screen stays awake until the next step, also when the rider brakes.

## Bike tab

Built to be read on the handlebar. No uppercase labels on this tab, and cards only for the bike's own
numbers: elsewhere thin dividers, sentence case and space. (The recorder screen it opens keeps the
general style.)

**Two views, no switch to tap.** The riding view fills the screen while a ride records, the engine
runs or the bike reports that it moves. Otherwise the parked check-up comes first. The page jumps
back to the top when the view changes.

**Riding view** (`ui/RidingPanel.kt`), sized to the screen. It ignores the phone's font setting.

- Rev strip at the top, only when the bike gives RPM: 0 to 9 thousand, edge to edge, with a yellow
  needle. From 8,000 it is hatched and numbered in red, and the bar fills red. If the bike stops
  answering for a moment, the strip stays without its needle, so the speed doesn't jump, and an
  old reading keeps its row, with a dash. The riding view then stays for 5 seconds.
- Speed, very large. Its field is always three digits wide, so its size does not change between
  9, 90 and 100. "from GPS" shows above km/h when the phone supplies it.
- A warning strip, only when there is something to say. Fault codes wait for the parked view.
- Four readings at most. From the bike's own Bluetooth: Gear, Fuel, Range, Distance, Battery. With an
  adapter: Engine, Battery, This trip (est.), Distance. With neither: Distance, Time, Top speed.
- Sideways: speed and warning on the left, readings on the right.
- The parked check-up is below; scroll down to it.

**Parked** (`ui/OwnNumbers.kt`): whether the bike is connected, in large words with a lamp, a picture of
the bike (not sideways, where it would push the numbers off the screen), then its own numbers in tiles
and the names of the warning lamps that are on. The fuel arc has seven parts, as many as the dash has
bars. The app judges neither the battery nor the lamps, so the battery gets no green dot: these values
can be 100 seconds old. Below: fuel economy, last ride, the adapter for fault codes, and the dash. With an
adapter in use, its part comes right after the bike's own numbers. The picture of the bike was made with
an AI tool for this app. It isn't a photo of the maker.

**Parked, with an adapter** (`ui/CheckUp.kt`): one verdict in large words, any fault codes, then battery
and engine on their scales.

**B612** (`InstrumentFont`), a typeface made for cockpit screens, is for instrument numbers on this
tab only, never for words.

**Colour** always comes with words.

| Colour | Means here |
|---|---|
| yellow | the rev needle, the fuel and the main button, nothing else |
| green | connected; "Looks fine", only after the fault codes were read and there are none |
| orange | keep an eye on it (engine running hot, battery, faults, no answer, the last fuel bar) |
| red | stop (engine too hot), and the rev red zone |

The orange warning strip is dark with light text between two orange lines. The red one has white text on
the deeper red, because dark text on red is the hardest to read in daylight.

## Talking to the bike

The app writes only to five Bluetooth addresses on the bike (`protocol/BikeUuids.kt`, all in the
bike's family `d6328aea-d630-4a83-b51b-1da8e8da____`):

| Address | What the app writes |
|---|---|
| `8210` | turn arrow number |
| `8220` | metres to the next turn |
| `8230` | remaining distance of the trip |
| `8310` | phone's signal bars (when they change) |
| `8510` | clock (hour, minute, second, on every connection) |

Everything else on the bike is never written to (`8110` and `8620` are unknown; `9100` to `9300` are
probably firmware, and the recorder leaves service `9000` completely alone). A unit test checks that
nothing else is ever written.

**Why a turn always goes first** (`dash/BikeDash.kt`): Android Bluetooth LE allows only one GATT
request at a time, and an unanswered request holds the link for 5 seconds until the connection drops.
So showing a turn takes priority over everything else:

- On every connection, `showTurns` runs immediately while listening for the bike's own numbers and
  sending signal bars wait their turn behind it.
- The clock and all three turn messages go out under one lock, so a read or a signal update cannot
  slip between them; a turn waits for at most one already-running request.
- The app only asks for the slow values while the Bike tab is open. Otherwise it listens, which also
  costs less. Only when the bike sends one, it reads that address once, for the bytes that the message
  leaves out: the bike has just proven to be there.
- If two connections in a row end because the bike left a subscription or read unanswered during
  navigation, the app stops asking for the bike's own numbers until navigation ends.
- If the bike leaves signal-bar writes unanswered twice in a row, the app stops sending signal bars
  so they cannot keep turns off the dash.

## For the first OBD adapter

Nobody has an OBD-2 adapter on the bike yet. These points from the code review wait until there is a
real adapter to test against:

- **A failed scan leaves the search running:** `DeviceScanner`'s `ScanCallback` does not override
  `onScanFailed`, so an asynchronous scan error leaves `scanning` true and the picker stuck on
  "Searching…".
- **Paired Bluetooth LE adapters are missing in the list:** `AdapterPicker` passes `pairedLe = false`
  to `DeviceScanner`, so an already-paired BLE adapter that is not currently advertising is left out.
- **Timeouts on later value pages end the connection:** `ElmSession.initialize` catches timeouts on
  `0100`, but follow-up supported-PID pages (`0120`–`01A0`) do not; a slow or unanswered later page
  drops the whole connection instead of keeping the values already found.
- **Overlapping reads of fault codes:** `ObdManager.readFaultCodes` can launch a second read while
  one is already running; their commands interleave and the first `finally` block can turn `verbose`
  logging off or overwrite the result.
- **An insecure fallback for classic adapters:** `ClassicElmTransport` only opens a secure RFCOMM
  socket (`createRfcommSocketToServiceRecord`); some older adapters need a fallback to
  `createInsecureRfcommSocketToServiceRecord`.
- **Known service addresses first:** `BleElmTransport.pickCharacteristics` picks the first
  non-standard service that has notify and write characteristics; checking known ELM327 BLE service
  UUIDs first avoids landing on an unrelated vendor or update service.
