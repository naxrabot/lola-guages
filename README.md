# Lolla Gauges

Read-only by design: see [SAFETY.md](SAFETY.md) for the full list of what is ever sent to the car.

Live gauges for the Corolla from a Bluetooth OBD-II adapter (Bluetooth LE such as the Veepeak
OBDCheck BLE, or classic ELM327), on the phone and on Android Auto.

- Asks the car which readings it supports and only shows those.
- Gauges: battery voltage, coolant, oil temp (if the car reports it), RPM, speed, fuel economy,
  engine load, throttle, fuel level, intake/outside air temp, ECU voltage, air flow, manifold
  pressure, timing, fuel trims, fuel rate, barometer, run time.
- Full-screen dashboard. Hold a gauge to edit: drag to move, drag the corner handle or pinch to
  resize, and change its style (ring, segments, bar, number) and color. Layouts are saved
  separately for landscape and portrait.
- Edit toolbar: Size (type exact position and size as % of the screen), Layouts (premade
  layouts: Driver, Minimal, Engine health, Bars, or the automatic grid), and Style/Color with
  a choice of this gauge or all gauges.
- Only gauges that are on screen are polled, readings that stop arriving turn to `--` instead
  of freezing, and the status bar shows live readings per second.
- Themes change the whole look, not only colours: Midnight (neon), Inferno (animated flames),
  Asphalt (dark and gritty), Tuner (white-face needle dials), Neko (blinking cats), Sakura
  (candy stripes and hearts). All drawn in code, no image files.
- Size panel with sliders and +/- buttons; gauges stay square unless "Keep square" is unticked.
- When the car is off the app asks the car less and less often, and lets go of the adapter
  after 15 minutes with no screen showing, so a parked car is not kept awake.
- Sections (menu): Engine codes (stored/pending/permanent codes with meanings, readiness),
  Performance (0-60, 1/8 and 1/4 mile, 60-0, peaks), Battery (rest, cranking dip, charging,
  history), Service (reminders by distance and time).
- Health check: keeps a daily history of readings taken under known conditions (warm idle,
  cruising, charging, engine starts) and flags likely problems and trends: air leaks, lean or
  rich running, cooling, charging, a weakening battery, pending codes. Educated guesses, not
  a diagnosis.
- Android Auto: gauge grid, warning pop-ups, and a More menu with codes, battery and service.
- Ten themes.
- Demo mode (menu) shows simulated data so the screens can be tried without the car.
- Android Auto: grid of dials, refreshed about once a second. Needs "Unknown sources" turned on
  in Android Auto's developer settings (menu > Android Auto setup explains how).

## Read-only by design

The app can only read from the car. Every command goes through `obd/CommandGuard` before it is
written to the adapter, and only OBD-II service 01 ("show current data") requests plus eight
fixed adapter-setup commands are allowed, plus the three report-only trouble-code requests. Clearing codes (04), controlling systems (08),
manufacturer diagnostics, custom headers and raw CAN messages are refused. `CommandGuardTest`
runs on every build and stops the APK from being produced if a write-capable command could
get through.

## Build

Every push to `main` builds the APK with GitHub Actions and attaches it to a new entry on the
Releases page. Locally: `gradle assembleDebug` (JDK 17, Android SDK 35).

## Layout

- `obd/CommandGuard` - the read-only allowlist
- `obd/BleLink`, `obd/ByteQueue` - Bluetooth LE serial link
- `obd/ElmSession` - ELM327 protocol (stream in, stream out; no Android code)
- `obd/Gauge` - gauge list, PID decoding, unit conversion
- `obd/ObdManager` - Bluetooth connection, polling loop, demo mode
- `MainActivity`, `DashboardView`, `DashStore` - phone UI and saved layouts
- `Theme`, `GaugeRenderer` - themes and all drawing
- `Layouts`, `Presets` - automatic grid, square fitting, premade layouts
- `car/` - Android Auto screen
