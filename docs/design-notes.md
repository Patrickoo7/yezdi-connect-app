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
