# Lola Gauges

Live gauges for the Corolla from a Bluetooth ELM327 OBD-II adapter, on the phone and on Android Auto.

- Asks the car which readings it supports and only shows those.
- Gauges: battery voltage, coolant, oil temp (if the car reports it), RPM, speed, fuel economy,
  engine load, throttle, fuel level, intake/outside air temp, ECU voltage, air flow, manifold
  pressure, timing, fuel trims, fuel rate, barometer, run time.
- Full-screen dashboard. Hold a gauge to edit: drag to move, drag the corner handle or pinch to
  resize, and change its style (ring, segments, bar, number) and color. Layouts are saved
  separately for landscape and portrait.
- Demo mode (menu) shows simulated data so the screens can be tried without the car.
- Android Auto: grid of dials, refreshed about once a second. Needs "Unknown sources" turned on
  in Android Auto's developer settings (menu > Android Auto setup explains how).

## Build

Every push to `main` builds the APK with GitHub Actions and attaches it to a new entry on the
Releases page. Locally: `gradle assembleDebug` (JDK 17, Android SDK 35).

## Layout

- `obd/ElmSession` - ELM327 protocol (stream in, stream out; no Android code)
- `obd/Gauge` - gauge list, PID decoding, unit conversion
- `obd/ObdManager` - Bluetooth connection, polling loop, demo mode
- `MainActivity`, `DashboardView`, `GaugeRenderer`, `DashStore` - phone UI and saved layouts
- `car/` - Android Auto screen
