# Design notes

The app's look is inspired by [MotoBridge](https://motobridge26.web.app/), a browser dashboard for
the same bikes. Only the general visual style is reused (dark palette, card layout, type scale).
No code, images, logos or text were copied.

## Palette (dark only, suits the Galaxy M31's AMOLED screen)

| Token | Hex | Use |
|---|---|---|
| background | `#0F1115` | screen background, status bar |
| surface | `#171A21` | cards, bottom bar |
| surfaceHigh | `#1E2330` | inputs, nested cards, selected states |
| outline | `#2A2F3A` | 1 dp card borders |
| outlineVariant | `#232836` | dividers |
| text | `#E8EAF0` | primary text |
| muted | `#8A90A2` | secondary text, section labels, inactive icons |
| accent | `#FF5A1F` | primary buttons, active tab, highlights |
| onAccent | `#0F1115` | text on accent |
| ok | `#2FB673` | "connected", "allowed" |
| warn | `#E8C547` on `#3A3420` | notice boxes |
| error | `#FF7A6B` on `#3A1F1F` | error / disconnected banner |
| stop | `#F03A31` | red zone of the rev strip, engine too hot |
| stopBg | `#D32F2F` | background of the red warning, with white text |

Text on orange is dark: white on this orange has a contrast of only 3.1 to 1, which is hard to read
in the sun. Dark has 6.1 to 1.

## Type

System sans (Roboto on Android). Rough scale at the M31's width (unit ≈ 15 sp):

- **Screen title**: ~30 sp, extra bold, UPPERCASE ("RIDES"), with a muted subtitle under it.
- **Section label**: ~12 sp, bold, UPPERCASE, wide letter spacing (0.12 em), muted.
- **Stat value**: ~28 sp bold; **stat label**: ~13 sp muted.
- **Body**: ~15 sp, line height 1.5.
- **Wordmark**: bold, UPPERCASE, very wide letter spacing; first word in text color, second in accent.

## Shapes and spacing

- Card radius ~18 dp, button/input radius ~13 dp, pills fully rounded.
- Cards: surface color + 1 dp outline, ~18 dp inner padding, ~12 dp gap between cards.
- Screen side padding 16 dp.

## Layout patterns

- Top bar: wordmark on the left. A full-width status strip sits under it only when there is
  something to say (e.g. connected, connecting, not connected). Sideways, both are hidden.
- Screen header: big uppercase title + muted subtitle.
- Stats: two-column grid of tiles (big number, small label).
- Primary action: full-width accent button.
- Numbered steps: accent-tinted circle with the number, text beside it.
- Bottom navigation: icon + label; the active tab gets an accent icon/label and a tinted pill.

## Bike tab

Built to be read on the handlebar. No cards and no uppercase labels on this tab: thin dividers,
sentence case and space instead. (The recorder screen it opens keeps the general style.)

**Two views, no switch to tap.** The riding view fills the screen while a ride records, the engine
runs or the bike reports that it moves. Otherwise the parked check-up comes first. The page jumps
back to the top when the view changes.

**Riding view** (`ui/RidingPanel.kt`), sized to the screen. It ignores the phone's font setting.

- Rev strip at the top, only when the bike gives RPM: 0 to 9 thousand, edge to edge, with an orange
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

**Parked** (`ui/OwnNumbers.kt`): whether the bike is connected, in large words with a lamp, then its own
numbers and the names of the warning lamps that are on. The app judges neither the battery nor the
lamps: these values can be 100 seconds old. Below: fuel economy, last ride, the adapter for fault
codes, and the dash. With an adapter in use, its part comes right after the bike's own numbers.

**Parked, with an adapter** (`ui/CheckUp.kt`): one verdict in large words, any fault codes, then battery
and engine on their scales.

**B612** (`InstrumentFont`), a typeface made for cockpit screens, is for instrument numbers on this
tab only, never for words.

**Colour** always comes with words.

| Colour | Means here |
|---|---|
| orange | the rev needle and the main button, nothing else |
| green | connected; "Looks fine", only after the fault codes were read and there are none |
| amber | keep an eye on it (engine running hot, battery, faults, no answer) |
| red | stop (engine too hot), and the rev red zone |

The amber warning strip has dark text. The red one has white text on the deeper red, because
dark text on red is the hardest to read in daylight.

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
- While navigating with the map (unless the Bike tab is open), the app stops reading slow values so
  an open question cannot block a turn.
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
